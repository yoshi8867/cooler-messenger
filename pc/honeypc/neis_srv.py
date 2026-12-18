# -*- coding: utf-8 -*-
"""나이스 일일근무상황(학교 전체 복무) 받아 오기 — 에이전트 없이 돈다.

디버그 크롬(포트 9223, 별도 프로필)을 크롬 디버깅 통로(CDP)로 조종한다.
  1. 디버그 크롬 확인 → 없으면 띄움
  2. 전용 탭을 새로 열어 나이스 메인으로 → 세션이 살아 있으면 바로 조회
  3. 세션이 없으면(로그아웃·만료·처음) 업무포털 인증서 로그인 → [나이스] 링크로 진입
  4. 일일근무상황조회 요청(srv_mym_mm01_001.do) → 사유는 버리고 돌려준다
  5. 전용 탭 닫기

인증서 암호는 이 PC 어디에도 두지 않는다. 로그인이 필요할 때만 run 에 넘겨받은 password()
(꿀메신저PC 에서는 폰에 묻는 함수 — bridge.ask_cert_pw)를 불러 받고, 입력하자마자 버린다.
암호는 로그·화면 저장·결과 어디에도 쓰지 않는다. 틀리면 다시 넣지 않는다(인증서 잠김 방지).

시험(직접 실행 — 암호는 필요할 때 콘솔에서 묻는다):
  python -X utf8 -m honeypc.neis_srv                  # 오늘
  python -X utf8 -m honeypc.neis_srv --date 20261218
  python -X utf8 -m honeypc.neis_srv --simulate neis  # 나이스 쿠키만 지워 만료 흉내(업무포털은 살아 있음)
  python -X utf8 -m honeypc.neis_srv --simulate all   # 나이스·업무포털 쿠키 모두 지워 로그아웃 흉내
"""
from __future__ import annotations

import asyncio
import base64
import datetime as dt
import json
import os
import re
import subprocess
import time

import aiohttp

PORT = 9223
DEVTOOLS = f"http://127.0.0.1:{PORT}"
CHROME_PATHS = (r"C:\Program Files (x86)\Google\Chrome\Application\chrome.exe",
                r"C:\Program Files\Google\Chrome\Application\chrome.exe")
PROFILE = os.path.join(os.path.expanduser("~"), "chrome-debug-profile")
PORTAL_LOGIN = "https://sen.eduptl.kr/bpm_lgn_lg00_001.do"
PORTAL_MAIN = "bpm_man_mn00_001.do"
NEIS_MAIN = "https://sen.neis.go.kr/jsp/main.jsp"
TOTAL_TIMEOUT = 240          # 한 번 받기 전체 한도(초)


class Fail(Exception):
    """받기 실패. 문장은 폰에 그대로 보여 줄 수 있다."""
    code = 1


class ChromeFail(Fail):
    code = 2


class LoginFail(Fail):
    code = 3


class PasswordFail(Fail):
    """인증서가 암호를 거부함 — 사람이 확인하기 전에는 다시 넣지 않는다."""
    code = 4


class QueryFail(Fail):
    code = 5


class NoPassword(Fail):
    """암호를 받지 못함(폰 연결 없음·폰에 저장 안 됨·폰이 거절)."""
    code = 6


class NeedLogin(Exception):
    """세션 없음 — 로그인하고 한 번 더."""


# ───────────────────────── 디버그 크롬 ─────────────────────────
async def _version(http: aiohttp.ClientSession) -> dict | None:
    try:
        async with http.get(f"{DEVTOOLS}/json/version", timeout=aiohttp.ClientTimeout(total=3)) as r:
            return await r.json() if r.status == 200 else None
    except Exception:
        return None


def _profile_chrome_running() -> bool:
    try:
        out = subprocess.run(
            ["powershell", "-NoProfile", "-Command",
             "(Get-CimInstance Win32_Process -Filter \"Name='chrome.exe'\" | "
             "Where-Object { $_.CommandLine -like '*chrome-debug-profile*' } | Measure-Object).Count"],
            capture_output=True, text=True, timeout=20, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        ).stdout.strip()
        return out.isdigit() and int(out) > 0
    except Exception:
        return False


async def ensure_chrome(http: aiohttp.ClientSession, log) -> dict:
    v = await _version(http)
    if v:
        return v
    if await asyncio.to_thread(_profile_chrome_running):
        # 포트 없이 떠 있는(또는 멈춘) 같은 프로필 크롬 — 새로 띄우면 그 창으로 흡수돼 포트가 안 열린다
        raise ChromeFail("디버그 크롬이 디버깅 포트 없이 떠 있습니다 — 그 크롬 창을 닫고 다시 받아 주세요.")
    chrome = next((p for p in CHROME_PATHS if os.path.exists(p)), None)
    if not chrome:
        raise ChromeFail("이 PC 에서 크롬을 찾지 못했습니다.")
    log("나이스: 디버그 크롬이 내려가 있음 → 띄움")
    subprocess.Popen([
        chrome, f"--remote-debugging-port={PORT}", f"--user-data-dir={PROFILE}",
        "--no-first-run", "--disable-background-timer-throttling",
        "--disable-renderer-backgrounding", "--disable-backgrounding-occluded-windows",
        "about:blank",
    ], close_fds=True)
    for _ in range(40):
        await asyncio.sleep(0.5)
        v = await _version(http)
        if v:
            return v
    raise ChromeFail("디버그 크롬을 띄웠지만 20초 안에 열리지 않았습니다.")


# ───────────────────────── CDP ─────────────────────────
class CDP:
    """브라우저 웹소켓 하나로 연결하고, 탭은 세션(flatten)으로 다룬다."""

    def __init__(self, http: aiohttp.ClientSession, ws_url: str, log, shot_dir: str | None):
        self.http, self.ws_url, self.log, self.shot_dir = http, ws_url, log, shot_dir
        self.ws: aiohttp.ClientWebSocketResponse | None = None
        self._id = 0
        self._pending: dict[int, asyncio.Future] = {}
        self._reader: asyncio.Task | None = None
        self.session: str | None = None
        self.target: str | None = None
        self.dialogs: list[str] = []
        self.new_targets: list[dict] = []
        self.nav_count = 0  # 주 프레임 이동(새 문서) 횟수

    async def connect(self):
        self.ws = await self.http.ws_connect(self.ws_url, max_msg_size=0, heartbeat=None)
        self._reader = asyncio.create_task(self._read())

    async def _read(self):
        async for msg in self.ws:
            if msg.type != aiohttp.WSMsgType.TEXT:
                continue
            m = json.loads(msg.data)
            if "id" in m:
                fut = self._pending.pop(m["id"], None)
                if fut and not fut.done():
                    fut.set_result(m)
                continue
            meth = m.get("method")
            if meth == "Page.javascriptDialogOpening" and m.get("sessionId") == self.session:
                text = m["params"].get("message", "")
                self.dialogs.append(text)
                self.log(f"나이스: 대화상자 자동 확인 {text[:120]!r}")
                asyncio.create_task(self.send("Page.handleJavaScriptDialog", {"accept": True}, session=True, quiet=True))
            elif meth == "Page.frameNavigated" and m.get("sessionId") == self.session:
                if not m["params"]["frame"].get("parentId"):
                    self.nav_count += 1
            elif meth == "Target.targetCreated":
                ti = m["params"]["targetInfo"]
                if ti.get("type") == "page" and ti.get("openerId") == self.target:
                    self.new_targets.append(ti)
        for fut in self._pending.values():
            if not fut.done():
                fut.set_exception(ChromeFail("크롬 연결이 끊겼습니다."))

    async def send(self, method: str, params: dict | None = None, *, session: bool = False,
                   timeout: float = 30, quiet: bool = False) -> dict:
        self._id += 1
        mid = self._id
        msg = {"id": mid, "method": method, "params": params or {}}
        if session:
            msg["sessionId"] = self.session
        fut = asyncio.get_running_loop().create_future()
        self._pending[mid] = fut
        try:
            await self.ws.send_str(json.dumps(msg))
            res = await asyncio.wait_for(fut, timeout)
        except asyncio.TimeoutError:
            self._pending.pop(mid, None)
            if quiet:
                return {}
            raise ChromeFail(f"크롬이 답하지 않습니다({method}).")
        if "error" in res:
            if quiet:
                return {}
            raise ChromeFail(f"크롬 오류 {method}: {res['error'].get('message')}")
        return res.get("result", {})

    async def open_tab(self):
        # 격리 창(createBrowserContext)은 쓰지 않는다: 보안프로그램 로컬 연결 권한이 없어 로딩이 끝나지 않음(2026-12-17 확인)
        self.target = (await self.send("Target.createTarget", {"url": "about:blank", "background": True}))["targetId"]
        self.session = (await self.send("Target.attachToTarget", {"targetId": self.target, "flatten": True}))["sessionId"]
        await self.send("Target.setDiscoverTargets", {"discover": True})
        await self.send("Page.enable", session=True)
        await self.send("Runtime.enable", session=True)

    async def close_tab(self):
        try:
            if self.target:
                await self.send("Target.closeTarget", {"targetId": self.target}, quiet=True, timeout=5)
            for t in self.new_targets:  # 우리 탭이 연 팝업 정리
                await self.send("Target.closeTarget", {"targetId": t["targetId"]}, quiet=True, timeout=5)
        finally:
            if self.ws:
                await self.ws.close()

    async def drop_cookies(self, suffixes: tuple[str, ...]) -> int:
        """시험용: 해당 도메인 쿠키를 지워 만료·로그아웃 상태를 흉내 낸다."""
        cookies = (await self.send("Network.getAllCookies", session=True)).get("cookies", [])
        n = 0
        for c in cookies:
            if c["domain"].lstrip(".").endswith(suffixes):
                await self.send("Network.deleteCookies", {"name": c["name"], "domain": c["domain"], "path": c["path"]}, session=True)
                n += 1
        return n

    async def eval(self, expr: str, timeout: float = 30):
        r = await self.send("Runtime.evaluate", {
            "expression": expr, "awaitPromise": True, "returnByValue": True,
        }, session=True, timeout=timeout)
        if "exceptionDetails" in r:
            ex = r["exceptionDetails"]
            raise RuntimeError(ex.get("exception", {}).get("description") or ex.get("text"))
        return r.get("result", {}).get("value")

    async def eval_soft(self, expr: str):
        """이동 중에는 실행 문맥이 사라져 실패하므로 None 으로 넘긴다."""
        try:
            return await self.eval(expr, timeout=10)
        except (RuntimeError, ChromeFail):
            return None

    async def navigate(self, url: str, timeout: float = 30):
        """이동하고 새 문서가 실제로 뜰 때까지 기다린다(이전 화면의 주소·상태를 읽는 실수 방지)."""
        before = self.nav_count
        r = await self.send("Page.navigate", {"url": url}, session=True)
        if r.get("errorText"):
            raise ChromeFail(f"페이지를 열지 못했습니다({r['errorText']}).")
        await self.wait_nav(before, timeout)

    async def wait_nav(self, before: int, timeout: float = 30):
        end = time.monotonic() + timeout
        while self.nav_count == before:
            if time.monotonic() > end:
                raise ChromeFail(f"{timeout:.0f}초 동안 페이지가 넘어가지 않았습니다.")
            await asyncio.sleep(0.2)
        while time.monotonic() < end:
            if await self.eval_soft("document.readyState") in ("interactive", "complete"):
                return
            await asyncio.sleep(0.3)

    async def url(self) -> str:
        return await self.eval_soft("location.href") or ""

    async def poll(self, expr: str, timeout: float, interval: float = 0.5):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            v = await self.eval_soft(expr)
            if v:
                return v
            await asyncio.sleep(interval)
        return None

    async def type_text(self, text: str):
        for ch in text:
            await self.send("Input.dispatchKeyEvent", {"type": "keyDown", "text": ch, "unmodifiedText": ch}, session=True)
            await self.send("Input.dispatchKeyEvent", {"type": "keyUp"}, session=True)

    async def press_enter(self):
        base = {"key": "Enter", "code": "Enter", "windowsVirtualKeyCode": 13, "nativeVirtualKeyCode": 13}
        await self.send("Input.dispatchKeyEvent", {"type": "keyDown", "text": "\r", **base}, session=True)
        await self.send("Input.dispatchKeyEvent", {"type": "keyUp", **base}, session=True)

    async def screenshot(self, name: str):
        """실패한 화면을 남긴다(나중에 사람이 보려고). 암호 칸은 점으로만 보인다."""
        if not self.shot_dir:
            return
        try:
            r = await self.send("Page.captureScreenshot", {"format": "jpeg", "quality": 60}, session=True, timeout=15)
            os.makedirs(self.shot_dir, exist_ok=True)
            p = os.path.join(self.shot_dir, f"{dt.datetime.now():%Y%m%d-%H%M%S}-{name}.jpg")
            with open(p, "wb") as f:
                f.write(base64.b64decode(r["data"]))
            self.log(f"나이스: 화면 저장 {os.path.basename(p)}")
        except Exception as e:
            self.log(f"나이스: 화면 저장 실패 {type(e).__name__}")


# ───────────────────────── 나이스 ─────────────────────────
JS_NEIS_USER = r"""(() => { try {
  const a = cpr.core.Platform.INSTANCE.getAllRunningAppInstances().find(x => x.app.id === 'app/com/main/Index');
  if (!a) return null;
  const d = a.lookup('dmUserInfo'); const v = d && d.getDatas ? d.getDatas() : null;
  return v && v.invlNo ? {invlNo: v.invlNo, org: v.orgdpOrgCd || v.instCd, cddc: v.cntnCddcCd} : null;
} catch (e) { return null; } })()"""

# 세션 끊김 알림(화면 안 cpr 알림창)
JS_NEIS_ENDED = r"""(() => { try {
  for (const a of cpr.core.Platform.INSTANCE.getAllRunningAppInstances()) {
    if (a.app.id === 'app/cmn/alert') { const m = a.lookup('optMsg'); if (m && /종료|로그인/.test(m.value)) return m.value; }
  } } catch (e) {} return null; })()"""

# 세션 없이 main.jsp 에 오면 같은 주소에서 나이스 자체 로그인 화면이 뜬다(제목 "로그인", 앱 app/com/inc/login).
# (보안프로그램 로딩 덮개가 떠 있는 동안에도 제목은 이미 "로그인"이다.)
JS_NEIS_LOGIN = r"""(() => {
  if (document.title === '로그인') return 'title';
  try { if (cpr.core.Platform.INSTANCE.getAllRunningAppInstances().some(a => a.app.id === 'app/com/inc/login')) return 'app'; } catch (e) {}
  return null; })()"""


async def open_neis(cdp: CDP, url: str | None, timeout: float = 40) -> dict:
    """url 로 이동해(None 이면 지금 화면 그대로) 나이스 메인이 사용자 정보를 갖출 때까지 기다린다. 세션이 없으면 NeedLogin."""
    if url:
        await cdp.navigate(url)
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        await asyncio.sleep(0.7)
        here = await cdp.url()
        user = await cdp.eval_soft(JS_NEIS_USER)
        if user:
            return user
        if "sen.eduptl.kr" in here and "bpm_lgn" in here:
            raise NeedLogin("업무포털 로그인 화면으로 돌아감")
        lg = await cdp.eval_soft(JS_NEIS_LOGIN)
        if lg:
            raise NeedLogin(f"나이스 로그인 화면({lg})")
        ended = await cdp.eval_soft(JS_NEIS_ENDED)
        if ended:
            raise NeedLogin(f"나이스 세션 종료 알림: {ended[:60]}")
        if any("세션" in d or "로그인" in d for d in cdp.dialogs):
            raise NeedLogin(f"대화상자: {cdp.dialogs[-1][:60]}")
    here = await cdp.url()
    if "neis.go.kr" not in here:
        raise NeedLogin(f"나이스 메인에 닿지 못함({here[:80]})")
    await cdp.screenshot("neis-timeout")
    raise QueryFail(f"나이스 메인이 {timeout:.0f}초 안에 준비되지 않았습니다.")


def _query_js(user: dict, ymd: str) -> str:
    body = {"data": {
        "dmSearch": {"invlNo": user["invlNo"], "workYmd": ymd, "dptCd": user["org"], "srvPsnScCd": "",
                     "lwprtInstInclsYn": "N", "cddcCd": user["cddc"]},
        "_AUTHDATA": {"menuId": "AMCMC40044", "MENU_ID": "AMCMC40044",
                      "V_MENU_ID": "edu/ga/srv/mym/mm/srv_mymmm01_m00", "pgeId": "srv_mymmm01_m00",
                      "pgePathNm": "ga.srv.mym.mm", "ayr": "", "shlDptCd": "", "shlDptWrkCd": "", "rptdYn": "",
                      "dataAuthScCd": "", "orgCd": user["org"], "orgScCd": "1", "dataAuthAplcnYn": ""},
    }}
    return f"""(async () => {{
      const r = await fetch('/srv_mym_mm01_001.do', {{method: 'POST', credentials: 'include',
        headers: {{'content-type': 'application/json; charset=UTF-8', 'accept': 'application/json',
                  'x-requested-with': 'XMLHttpRequest', 'ui': 'eXbuilder'}},
        body: {json.dumps(json.dumps(body, ensure_ascii=False), ensure_ascii=False)}}});
      return {{status: r.status, text: await r.text()}};
    }})()"""


async def query(cdp: CDP, user: dict, ymd: str) -> list[dict]:
    r = await cdp.eval(_query_js(user, ymd), timeout=40)
    status, text = r["status"], r["text"]
    try:
        data = json.loads(text)
    except ValueError:
        if status in (401, 403) or "login" in text.lower():
            raise NeedLogin(f"조회 응답 {status}(HTML)")
        raise QueryFail(f"나이스 조회 응답이 이상합니다(상태 {status}).")
    if status == 401 or data.get("ErrorCode") == -99999:
        raise NeedLogin(str(data.get("ErrorMsg", "세션 종료"))[:80])
    if "dsMain" not in data:
        raise QueryFail(f"나이스 조회 실패(상태 {status}): {str(data.get('ErrorMsg') or '')[:120]}")
    return data["dsMain"] or []


# ───────────────────────── 업무포털 로그인 ─────────────────────────
JS_LOGIN_STATE = r"""(() => {
  if (location.href.includes('bpm_man_mn00_001')) return 'main';
  const btn = document.querySelector('#btnLgn');
  // "보안프로그램 로딩중" 덮개는 position:fixed 라 offsetParent 가 늘 null — 계산된 스타일로 본다
  const ov = document.querySelector('.isloading-overlay');
  const loading = ov && getComputedStyle(ov).display !== 'none' && getComputedStyle(ov).visibility !== 'hidden';
  if (btn && btn.offsetParent && !loading) return 'login';
  return null; })()"""

JS_CERT_READY = r"""(() => {
  const pw = document.querySelector('input[name=certPassword]');
  if (!pw || !pw.getClientRects().length) return null;
  return document.querySelector('tr.kc-tableview-selected-row') ? 'ready' : 'nocert'; })()"""

# 인증서 설치 안내 같은 화면 안 모달
JS_INSTALL_MODAL = r"""(() => {
  const t = [...document.querySelectorAll('body *')].find(e => e.childElementCount === 0 && /인증서 로그인을 위해/.test(e.textContent || '') && e.getClientRects().length);
  if (!t) return false;
  const b = [...document.querySelectorAll('button, a')].find(x => x.getClientRects().length && x.textContent.trim() === '확인');
  if (b) { b.click(); return true; } return false; })()"""

# 인증서 창 안의 오류 문구(암호 틀림 등)
JS_CERT_ERROR = r"""(() => {
  const el = [...document.querySelectorAll('[class*=kc] *, [id*=kc] *')].find(e => e.childElementCount === 0 && e.getClientRects().length && /(암호|비밀번호).*(틀|일치하지|오류|잘못)|잠금|횟수/.test(e.textContent || ''));
  return el ? el.textContent.trim().slice(0, 120) : null; })()"""

PORTAL_LOGOUT_JS = r"""(() => { const a = document.querySelector('#btn-logout');
  if (a) { a.click(); return true; } return false; })()"""

# 업무포털 화면 안 확인창(epAlert)의 [예]/[확인]
PORTAL_CONFIRM_JS = r"""(() => {
  const b = [...document.querySelectorAll('button, a, input[type=button]')].filter(x => x.getClientRects().length && x.id !== 'btn-logout')
    .find(x => /^(예|확인)$/.test((x.textContent || x.value || '').trim()));
  if (b) { b.click(); return true; } return false; })()"""

JS_PW_CLEAR = "(() => { const p = document.querySelector('input[name=certPassword]'); p.focus(); p.value = ''; return true; })()"
JS_PW_LEN = "document.querySelector('input[name=certPassword]').value.length"


async def portal_login(cdp: CDP, password, force: bool = False) -> bool:
    """업무포털 인증서 로그인. 실제로 암호를 넣었으면 True, 이미 로그인 상태라 건너뛰었으면 False.
    force: 업무포털은 살아 있으나 SSO 가 끊긴 경우 — 지금 떠 있는 로그인 화면에서 바로 로그인하고,
           로그인 화면이 아니면 로그아웃한 뒤 새로 로그인한다."""
    log = cdp.log
    log("나이스: 업무포털 로그인 시작" + (" (SSO 끊김 → 다시 로그인)" if force else ""))
    state = None
    if force and "bpm_lgn" in await cdp.url():
        state = await cdp.poll(JS_LOGIN_STATE, timeout=60)  # 튕겨 온 로그인 화면 그대로 사용
    if state is None:
        await cdp.navigate(PORTAL_LOGIN)
        state = await cdp.poll(JS_LOGIN_STATE, timeout=60)
    if state == "main" and force:
        before = cdp.nav_count
        if await cdp.eval_soft(PORTAL_LOGOUT_JS):
            await asyncio.sleep(1)
            ok = await cdp.eval_soft(PORTAL_CONFIRM_JS)  # "로그아웃 하시겠습니까?" 화면 안 확인창
            log(f"나이스: 업무포털 로그아웃 누름(확인창 {'예' if ok else '못 찾음'})")
            try:
                await cdp.wait_nav(before, 15)
            except ChromeFail:
                log("나이스: 로그아웃 뒤 이동이 없음")
            await asyncio.sleep(1)
        await cdp.navigate(PORTAL_LOGIN)
        state = await cdp.poll(JS_LOGIN_STATE, timeout=60)
        if state == "main":
            raise LoginFail("업무포털 로그아웃이 되지 않아 다시 로그인할 수 없습니다.")
    if state == "main":
        log("나이스: 업무포털은 이미 로그인 상태")
        return False
    if state != "login":
        await cdp.screenshot("portal-login-page")
        raise LoginFail("업무포털 로그인 화면(보안프로그램)이 60초 안에 준비되지 않았습니다.")

    # 암호는 로그인 화면이 준비된 것을 본 뒤에야 폰에 묻는다(필요 없으면 묻지 않는다)
    try:
        pw = await password()
    except Fail:
        raise
    except Exception as e:
        raise NoPassword(str(e) or "인증서 암호를 받지 못했습니다.")
    if not pw:
        raise NoPassword("인증서 암호를 받지 못했습니다.")
    try:
        ready = None
        for round_no in (1, 2):  # 두 번 눌러도 안 뜨면 로그인 화면을 새로 열어 한 바퀴 더(암호는 아직 넣기 전)
            if round_no == 2:
                log("나이스: 인증서 창이 끝내 안 떠서 로그인 화면을 새로 엶")
                await cdp.navigate(PORTAL_LOGIN)
                state = await cdp.poll(JS_LOGIN_STATE, timeout=60)
                if state == "main":
                    log("나이스: 그사이 업무포털 로그인이 되어 있음")
                    return False
                if state != "login":
                    break
            await cdp.send("Page.bringToFront", session=True, quiet=True)
            await asyncio.sleep(1.5)  # 덮개가 걷힌 직후엔 인증서 모듈이 덜 깨어 있어 첫 클릭이 무시되곤 함
            for _ in (1, 2):  # 눌러도 창이 안 뜨면 한 번 더
                await cdp.eval_soft("document.querySelector('#btnLgn') && document.querySelector('#btnLgn').click()")
                end = time.monotonic() + 15
                while time.monotonic() < end and ready != "ready":  # 인증서 줄은 창보다 늦게 채워진다 → nocert 는 기다림
                    await asyncio.sleep(0.5)
                    if await cdp.eval_soft(JS_INSTALL_MODAL):
                        await cdp.screenshot("cert-install-modal")
                        raise LoginFail("인증서 프로그램 설치 안내가 떴습니다 — PC 의 인증서 프로그램을 확인해 주세요.")
                    ready = await cdp.eval_soft(JS_CERT_READY)
                if ready in ("ready", "nocert"):  # 창은 떴음 — 다시 누르지 않는다
                    break
                log("나이스: 인증서 창이 안 떠서 로그인 버튼을 다시 누름")
            if ready in ("ready", "nocert"):
                break
        if ready == "nocert":
            await cdp.screenshot("cert-no-row")
            raise LoginFail("인증서 창에 고를 인증서가 나타나지 않았습니다.")
        if ready != "ready":
            await cdp.screenshot("cert-window")
            raise LoginFail("로그인 화면을 새로 열어 가며 여러 번 눌러도 인증서 창이 뜨지 않았습니다.")

        # 암호 입력은 실행당 한 번만(틀리면 반복 시 인증서 잠김 위험)
        await asyncio.sleep(1)  # 인증서 창이 다 그려지기를
        await cdp.send("Page.bringToFront", session=True, quiet=True)  # 크롬 안에서 이 탭을 앞으로(포커스 없으면 키가 안 먹음)
        box = await cdp.eval("""(() => { const p = document.querySelector('input[name=certPassword]');
            p.scrollIntoView({block: 'center'}); const r = p.getBoundingClientRect();
            return {x: r.left + r.width / 2, y: r.top + r.height / 2}; })()""")
        for t in ("mousePressed", "mouseReleased"):
            await cdp.send("Input.dispatchMouseEvent", {"type": t, "x": box["x"], "y": box["y"], "button": "left", "clickCount": 1}, session=True)
        await cdp.eval(JS_PW_CLEAR)
        dialogs_before = len(cdp.dialogs)
        await cdp.type_text(pw)
        filled = await cdp.eval(JS_PW_LEN)
        if filled != len(pw):
            log(f"나이스: 키 입력으로 {filled}/{len(pw)}자만 들어감 → 한꺼번에 다시")
            await cdp.eval(JS_PW_CLEAR)
            await cdp.send("Input.insertText", {"text": pw}, session=True)
            filled = await cdp.eval(JS_PW_LEN)
    finally:
        pw = None   # 넣자마자 버린다
    if not filled:
        await cdp.screenshot("cert-password-empty")
        raise LoginFail("인증서 암호 칸에 글자가 들어가지 않았습니다.")
    await cdp.press_enter()

    end = time.monotonic() + 40
    while time.monotonic() < end:
        await asyncio.sleep(0.7)
        here = await cdp.url()
        if PORTAL_MAIN in here or "://sen.neis.go.kr/" in here:
            # 나이스에서 튕겨 온 로그인 화면이면 SSO 요청이 살아 있어 곧장 나이스로 간다
            log("나이스: 업무포털 로그인 성공" + (" → 나이스로 바로 이동" if "neis" in here else ""))
            return True
        err = await cdp.eval_soft(JS_CERT_ERROR)
        bad = next((d for d in cdp.dialogs[dialogs_before:] if re.search(r"암호|비밀번호|잠금|횟수", d)), None)
        if err or bad:
            await cdp.screenshot("cert-password")
            raise PasswordFail(f"인증서가 암호를 거부했습니다 — 폰에 저장한 암호를 확인해 주세요. ({(err or bad)[:80]})")
    await cdp.screenshot("portal-after-login")
    raise LoginFail("암호를 넣은 뒤 40초 안에 업무포털로 넘어가지 않았습니다.")


async def neis_link(cdp: CDP) -> str:
    """업무포털 메인의 [나이스] 링크 주소(세션마다 다른 토큰이 붙음)."""
    js = r"""(() => { const a = [...document.querySelectorAll('a')].find(x => x.textContent.trim() === '[나이스]');
                    return a && /^https:\/\/sen\.neis\.go\.kr\//.test(a.id) ? a.id : null; })()"""
    link = await cdp.poll(js, timeout=20)
    if not link:
        await cdp.screenshot("portal-main")
        raise LoginFail("업무포털에서 [나이스] 링크를 찾지 못했습니다.")
    return link


# ───────────────────────── 결과 정리 ─────────────────────────
def tidy(rows: list[dict]) -> list[dict]:
    out = []
    for r in rows:
        prd = (r.get("workSittnPrd") or "").strip()
        out.append({
            "name": r.get("invlFlnm"),
            "rank": r.get("rksNm"),
            "kind": r.get("workSittnNm"),
            "period": re.sub(r"\s+", " ", prd) or None,
            "dest": r.get("destiNm") or None,
            "status": r.get("atrzStsNm"),
            "periodHidden": r.get("prdClsdrYn") == "Y",
            "destHidden": r.get("destiClsdrYn") == "Y",
            # 사유(workSittnRsnCn)는 비공개 건까지 들어 있어 일부러 버린다
        })
    return out


# ───────────────────────── 본체 ─────────────────────────
SIMULATE = {
    "neis": ("neis.go.kr",),                 # 나이스·SSO 만료, 업무포털은 살아 있음
    "all": ("neis.go.kr", "eduptl.kr"),      # 전부 로그아웃 → 업무포털부터 로그인
}


async def _fetch(ymds: list[str], password, log, shot_dir, simulate) -> list[dict]:
    """ymds 를 한 번 들어가서(로그인은 많아야 한 번) 차례로 조회한다. 첫 날짜가 실패하면 Fail,
    뒤 날짜가 실패하면 그 날짜만 빼고 돌려준다."""
    ymd = ymds[0]
    async with aiohttp.ClientSession() as http:
        ver = await ensure_chrome(http, log)
        cdp = CDP(http, ver["webSocketDebuggerUrl"], log, shot_dir)
        await cdp.connect()
        try:
            await cdp.open_tab()
            if simulate:
                n = await cdp.drop_cookies(SIMULATE[simulate])
                log(f"나이스: [시험] 쿠키 {n}개 삭제({simulate})")
            t0 = time.monotonic()
            # 경우: ① 나이스 살아 있음 → 바로 조회
            #       ② 나이스만 끊김, 업무포털 살아 있음 → [나이스] 링크로 SSO 시도 → 안 되면(SSO도 끊김) 인증서 로그인
            #       ③ 둘 다 끊김(로그아웃·60분 만료) → 인증서 로그인 → [나이스] 링크
            logged_in_now = False   # 이번 실행에서 실제로 인증서 암호를 넣었는가(한 번만 넣는다)
            rows = None
            for attempt in (1, 2, 3):
                try:
                    if attempt == 1:
                        user = await open_neis(cdp, NEIS_MAIN)
                    elif "://sen.neis.go.kr/" in await cdp.url():
                        user = await open_neis(cdp, None)  # 로그인 뒤 SSO 로 이미 나이스에 와 있음
                    else:
                        user = await open_neis(cdp, await neis_link(cdp))
                    rows = await query(cdp, user, ymd)
                    break
                except NeedLogin as e:
                    if logged_in_now or attempt == 3:
                        raise LoginFail(f"인증서 로그인 뒤에도 나이스에 들어가지 못했습니다({e}).")
                    log(f"나이스: 세션 없음({e}) → 업무포털로")
                    cdp.dialogs.clear()
                    # 두 번째 실패면 업무포털 세션이 살아 있어도 SSO 가 끊긴 것 → 강제로 인증서 로그인
                    logged_in_now = await portal_login(cdp, password, force=attempt == 2)
            def done(day, rows):
                items = tidy(rows)
                res = {"date": day, "at": dt.datetime.now().isoformat(timespec="seconds"),
                       "loggedIn": logged_in_now, "seconds": round(time.monotonic() - t0, 1), "items": items}
                log(f"나이스: {day} 복무 {len(items)}건, {res['seconds']}초, 로그인 {'함' if logged_in_now else '안 함'}")
                return res
            out = [done(ymd, rows)]
            for day in ymds[1:]:
                try:
                    out.append(done(day, await query(cdp, user, day)))
                except (NeedLogin, QueryFail) as e:
                    log(f"나이스: {day} 조회 실패({e}) — 그 날짜만 뺀다")
            return out
        finally:
            await cdp.close_tab()


async def fetch(ymd: str, password, log=print, shot_dir: str | None = None, simulate: str | None = None) -> dict:
    """그날(YYYYMMDD) 학교 전체 복무 → {"date","at","loggedIn","seconds","items":[…]}.
    password: 인자 없는 async 함수 — 인증서 로그인이 필요할 때만 한 번 불린다.
    실패는 Fail(문장은 폰에 그대로 보여도 된다)."""
    return (await fetch_days([ymd], password, log, shot_dir, simulate))[0]


async def fetch_days(ymds: list[str], password, log=print, shot_dir: str | None = None, simulate: str | None = None) -> list[dict]:
    """여러 날짜를 한 번 들어가서 받는다 → 날짜마다 fetch 와 같은 꼴의 목록(뒤 날짜는 실패하면 빠진다)."""
    if not ymds or not all(re.fullmatch(r"\d{8}", y or "") for y in ymds):
        raise Fail("날짜는 YYYYMMDD 꼴이어야 합니다.")
    try:
        return await asyncio.wait_for(_fetch(list(ymds), password, log, shot_dir, simulate), TOTAL_TIMEOUT)
    except asyncio.TimeoutError:
        raise Fail(f"나이스 복무 받기가 {TOTAL_TIMEOUT // 60}분 안에 끝나지 않았습니다.")
    except aiohttp.ClientError as e:
        raise ChromeFail(f"디버그 크롬과 통신하지 못했습니다({type(e).__name__}).")


def main() -> int:
    import argparse
    import getpass

    ap = argparse.ArgumentParser()
    ap.add_argument("--date", default=dt.date.today().strftime("%Y%m%d"))
    ap.add_argument("--simulate", choices=sorted(SIMULATE), help="시험용: 쿠키를 지워 만료(neis)·로그아웃(all) 흉내")
    a = ap.parse_args()

    async def ask():
        return await asyncio.to_thread(getpass.getpass, "인증서 암호(화면에 보이지 않음): ")

    try:
        res = asyncio.run(fetch(a.date, ask, simulate=a.simulate))
    except Fail as e:
        print(f"실패[{type(e).__name__}]: {e}")
        return e.code
    for it in res["items"]:
        print(it["kind"], it["rank"], it["period"] or "", it["status"] or "")
    print(f"{len(res['items'])}건, {res['seconds']}초")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
