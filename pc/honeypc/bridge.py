# -*- coding: utf-8 -*-
"""꿀메신저 — PC 연결부. 중계 서버에 붙어, 폰이 보낸 요청을 꿀메신저PC 부품에 넘긴다.

  폰 ⇄ (중계 서버: 암호문만 건넴) ⇄ 이 파일 ⇄ db(쪽지 읽기) · org(조직도) · compose(발송) · attach(첨부) · survey(설문) · neis_srv(나이스 복무)

지키는 것
  · 봉투는 wire 규약으로만 풀고 싼다. 못 푸는 것은 버린다(답도 하지 않는다).
  · 폰의 명령은 id(한 번만)와 ts(2분 이내)를 본다 — 같은 발송 명령이 두 번 와도 한 번만 보낸다.
  · 설정의 cooler_allow 에 이름이 적혀 있으면 그 사람들에게만 발송한다(개발 중 잠금).
  · udb 는 읽기 전용. 쿨메신저 창을 건드리는 것은 compose·attach·survey 뿐이고, 한 번에 하나만 한다.

실행: python -X utf8 -m honeypc.bridge            (설정의 cooler_url·cooler_key 사용)
      python -X utf8 -m honeypc.bridge --pair     (열쇠가 없으면 만들고, 연동 글자를 보여 준다)
"""
import asyncio
import base64
import collections
import datetime
import hashlib
import json
import os
import re
import secrets
import threading
import time
import unicodedata
import urllib.parse

import aiohttp

from . import agent, attach, compose, config, db, neis_srv, org, survey, timetable, wire

TS_WINDOW_MS = 120_000          # 이보다 오래된(또는 앞선) 명령은 버린다
SEEN_MAX = 500                  # 기억해 둘 명령 id 수
BATCH = 30                      # 한 봉투에 담는 쪽지 수
BATCH_BYTES = 200_000           # 한 봉투 알맹이 크기 한도(중계 서버 프레임 한도 512KB 아래로)
TEXT_MAX = 60_000               # 쪽지 한 통 본문 한도(넘으면 자르고 표시)
FIRST_SYNC = 200                # 처음 연결한 폰에 주는 최근 쪽지 수
POLL = 2.0                      # 새 쪽지 확인 간격(초)
QUOTE_MAX = 3000                # 전달할 때 붙이는 원문 길이 한도
AWAKE = 300                     # 중계 서버 /health 를 두드리는 간격(초). Render 무료는 15분 조용하면 잠든다
HTML_PART = 60_000              # 서식 원문 한 조각(글자) — UTF-8 로 많아야 180KB
FILE_PART = 192 * 1024          # 첨부 한 조각(원본 바이트) — 봉투에 싸면 약 1.8배, 프레임 한도 512KB 아래
FILE_MAX = 50 * 1024 * 1024     # 폰으로 보내는 첨부 상한
FILE_FETCH_WAIT = 300           # 쿨메신저가 첨부를 내려받기를 기다리는 한도(초)
SEND_FILE_WAIT = 300            # 파일을 붙인 발송이 보낸함에 기록되기를 기다리는 한도(초)
UNREAD_MAX = 500                # 폰에 알려 주는 안 읽은 쪽지 번호 수(최신부터)
MGR_IDLE = 4                    # 수신 처리로 연 관리함을, 다음 요청이 이만큼(초) 없으면 닫는다
CERT_PW_WAIT = 45               # 폰에 인증서 암호를 묻고 답을 기다리는 한도(초)
SRV_FILE = os.path.join(config.APP_DIR, "srv_last.json")   # 받아 둔 나이스 복무 {"days":{YYYYMMDD: …}}(사유 없음)
SRV_SHOTS = os.path.join(config.APP_DIR, "neis_shots")     # 나이스 받기가 실패한 화면
SCHED_FILE = os.path.join(config.APP_DIR, "srv_sched.json")  # 복무 자동 받기 시간표(폰 설정에서 정해 보낸다)
SCHED_DEFAULT = {"on": True, "from": "07:00", "to": "16:00", "every": 30}
SCHED_TICK = 20                 # 자동 받기 때가 되었는지 보는 간격(초)


def hm_min(s):
    """"07:30" → 450. 틀리면 ValueError"""
    m = re.fullmatch(r"(\d{1,2}):(\d{2})", str(s).strip())
    if not m or int(m.group(1)) > 23 or int(m.group(2)) > 59:
        raise ValueError(f"시각은 07:00 꼴이어야 합니다: {s}")
    return int(m.group(1)) * 60 + int(m.group(2))


def check_sched(s):
    """폰이 보낸 시간표를 고르게 다듬는다. 틀리면 ValueError"""
    f, t = hm_min(s.get("from")), hm_min(s.get("to"))
    every = int(s.get("every"))
    if f >= t:
        raise ValueError("자동 받기 시작이 끝보다 앞이어야 합니다.")
    if not 10 <= every <= 240:
        raise ValueError("자동 받기 주기는 10~240분이어야 합니다.")
    return {"on": bool(s.get("on")), "from": "%02d:%02d" % divmod(f, 60), "to": "%02d:%02d" % divmod(t, 60), "every": every}


def due_slot(now, sched):
    """now(datetime)에 받아야 할 회차 → (회차 "YYYYMMDD HH:MM", 그날 마지막 회차인가) 또는 None.
    토·일은 쉰다. 회차는 from 부터 every 분마다 to 까지. 지난 회차는 다음 회차 때가 되기 전까지만 따라잡는다
    (꿀PC 를 낮에 켜면 곧장 한 번, 밤에 켜면 받지 않는다)."""
    if not sched.get("on") or now.weekday() >= 5:
        return None
    f, t, every = hm_min(sched["from"]), hm_min(sched["to"]), int(sched["every"])
    m = now.hour * 60 + now.minute
    if m < f:
        return None
    slot = f + (min(m, t) - f) // every * every
    if m - slot >= every:
        return None
    return now.strftime("%Y%m%d") + " %02d:%02d" % divmod(slot, 60), slot + every > t


def week_rest(today):
    """today(date)부터 그 주 금요일까지(주말이면 today 하나) — 받을 때마다 남은 평일을 함께 받아 시간표에 보인다"""
    out = [today]
    while out[-1].weekday() < 4:
        out.append(out[-1] + datetime.timedelta(days=1))
    return out


def skip_days(today):
    """today(date) 다음부터 이어지는 쉬는 날(토·일) — 그날 마지막 회차에 미리 받아 둔다"""
    out, d = [], today
    while True:
        d += datetime.timedelta(days=1)
        if d.weekday() < 5:
            return out
        out.append(d)


def msg_dict(m):
    """db.Message → 폰으로 보낼 dict."""
    text = m.text or ""
    cut = len(text) > TEXT_MAX
    return {"key": m.key, "from": m.sender, "title": m.title, "text": text[:TEXT_MAX], "cut": cut,
            "at": m.received, "to": m.to_line, "cc": m.cc_line, "link": m.link,
            "files": [{"name": n, "size": (m.sizes[i] if i < len(m.sizes) else None)}
                      for i, n in enumerate(m.files)]}


def parse_person(text):
    """'(홍길동:부장(겸))내선 711' → ('홍길동', '부장(겸)', '내선 711', '711')."""
    depth, end = 0, -1
    for i, ch in enumerate(text):
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                end = i
                break
    inner, tail = (text[1:end], text[end + 1:]) if end > 0 else (text.strip("()"), "")
    name, _, role = inner.partition(":")
    ext = re.search(r"\d{3,4}(?:/\d{3,4})*", tail)
    return name.strip(), role.strip(), tail.strip(" _"), (ext.group(0) if ext else "")


def _nfc(s):
    return unicodedata.normalize("NFC", s)


def find_file(folders, name, size):
    """폴더들에서 그 첨부를 찾는다. 이름이 같고(또는 '이름 (2).확장자' 꼴이고) 크기가 같은 것.
    크기를 모르면 이름이 똑같은 것만. 없으면 None."""
    want = _nfc(name)
    stem, ext = os.path.splitext(want)
    alt = re.compile(re.escape(stem) + r" ?\(\d+\)" + re.escape(ext) + "$")
    best = None
    for folder in folders:
        if not folder or not os.path.isdir(folder):
            continue
        for root, dirs, files in os.walk(folder):
            if root[len(folder):].count(os.sep) >= 2:
                dirs[:] = []
            for f in files:
                n = _nfc(f)
                exact = n == want
                if not exact and (size is None or not alt.match(n)):
                    continue
                path = os.path.join(root, f)
                try:
                    st = os.stat(path)
                except OSError:
                    continue
                if size is not None and st.st_size != size:
                    continue
                rank = (exact, st.st_mtime)
                if best is None or rank > best[0]:
                    best = (rank, path)
    return best[1] if best else None


def _sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def _read_part(path, off):
    with open(path, "rb") as f:
        f.seek(off)
        return f.read(FILE_PART)


def org_groups():
    """조직도 → [{"dept": 바로 위 폴더, "path": 뿌리부터의 길, "people": [...]}] (쿨메신저 순서).
    길에는 맨 위 묶음(학교 이름)도 넣는다 — 쿨메신저가 주는 글자 그대로, 여기서 정해 두지 않는다."""
    groups, stack, cur = [], [], None
    for depth, text, img, status in org.read_org():
        if text.startswith("("):
            if cur is None:
                cur = {"dept": stack[-1] if stack else "", "path": " › ".join(stack), "people": []}
                groups.append(cur)
            name, role, tail, ext = parse_person(text)
            cur["people"].append({"name": name, "role": role, "tail": tail, "ext": ext, "st": status})
        else:
            del stack[depth:]
            stack.append(text)
            cur = None
    return groups


ORG_CACHE = os.path.join(config.APP_DIR, "org_cache.json")


def org_groups_whole():
    """조직도 전체. 쿨메신저에서 조직도를 검색하는 중이면 트리에 걸러진 사람만 남아 있다 —
    그때는 읽은 것을 쓰지 않고, 마지막으로 온전히 읽어 둔 것(파일에도 적어 둔다)을 준다(상태는 그때 것)."""
    groups = org_groups()
    try:
        with open(ORG_CACHE, encoding="utf-8") as f:
            kept = json.load(f)
    except (OSError, ValueError):
        kept = None
    count = lambda gs: sum(len(g["people"]) for g in gs)
    searching = bool(org.search_text())
    if searching and kept and count(groups) < count(kept):
        return kept
    if searching and not kept:
        raise org.OrgError("PC 쿨메신저의 조직도가 검색 중이라 전체를 읽지 못했습니다. 쿨메신저 창을 열어 조직도 검색어를 지워 주세요.")
    if groups != kept and not searching:        # 검색 중에 읽은 것은 적어 두지 않는다
        try:
            os.makedirs(config.APP_DIR, exist_ok=True)
            with open(ORG_CACHE + ".tmp", "w", encoding="utf-8") as f:
                json.dump(groups, f, ensure_ascii=False)
            os.replace(ORG_CACHE + ".tmp", ORG_CACHE)
        except OSError:
            pass
    return groups


class Bridge:
    def __init__(self, url, key, db_path, allow=None, log=print, tt_dir=""):
        self.url = url.rstrip("/")
        self.key = key
        self.db_path = db_path
        self.allow = set(allow or [])       # 비어 있으면 누구에게나
        self.log = log
        self.ws = None
        self.phones = 0
        self.seen = collections.OrderedDict()    # 명령 id → 보냈던 답(같은 id 가 또 오면 그대로 답)
        self.conn = None
        self.last_key = self.last_real = 0
        self.unread = None                      # 마지막으로 본 안 읽은 목록(_unread) — 바뀔 때만 폰에 준다
        self.stop = asyncio.Event()
        self._send_lock = asyncio.Lock()       # 쿨메신저 창을 다루는 일은 한 번에 하나
        self._mgr_close = None                  # 수신 처리로 연 관리함을 잠시 뒤 닫는 태스크
        self._own_mgr = False                   # 지금 열린 관리함을 수신 처리가 열었는가
        self.org_memo = {}                      # 조직도 뼈대의 표 → 뼈대(폰에 바뀐 데만 주려고 기억해 둔다)
        self.files = {}                         # (box, key, i) → (경로, 이름, 크기, sha256)
        self.agent = None                       # agent.Agent — 설정에 에이전트 열쇠·작업 폴더가 있을 때만
        self.tt_dir = tt_dir or ""              # 컴시간알리미 시간표 폴더(설정 tt_dir). 비면 자동으로 찾는다
        self.rag = None                         # rag.Rag — 뜻으로 찾기(설정 rag 가 false 면 끈다). run 에서 색인을 시작한다
        self._pw_waits = {}                     # 인증서 암호 물음 번호(rq) → 답을 기다리는 future. 암호는 여기 잠깐만 지나간다
        self._srv_task = None                   # 나이스 복무 받기(한 번에 하나)
        self._srv_slot = None                   # 마지막으로 자동 받기를 한 회차("YYYYMMDD HH:MM")
        self.zip_ok = False                     # 폰이 압축 봉투를 알아듣는다고 밝혔는가(명령의 "zip":1)

    # ── 연결 ────────────────────────────────────────────────────────
    def _ws_url(self):
        base = re.sub(r"^http", "ws", self.url)
        return f"{base}/ws?room={wire.room_of(self.key)}&role=pc"

    async def run(self):
        self.conn = db.connect(self.db_path)
        self.last_key = self.last_real = db.max_key(self.conn)
        if self.rag is not None:
            self.rag.start()
        watcher = asyncio.create_task(self._watch())
        sched = asyncio.create_task(self._srv_sched_loop())
        awake = None
        delay = 2
        try:
            async with aiohttp.ClientSession() as session:
                awake = asyncio.create_task(self._keep_awake(session))
                while not self.stop.is_set():
                    try:
                        async with session.ws_connect(self._ws_url(), heartbeat=25,
                                                      max_msg_size=600_000) as ws:
                            self.ws, delay = ws, 2
                            self.log("중계 서버에 연결됨")
                            async for msg in ws:
                                if msg.type == aiohttp.WSMsgType.TEXT:
                                    asyncio.create_task(self._on_frame(msg.data))
                    except (aiohttp.ClientError, asyncio.TimeoutError, OSError) as e:
                        self.log(f"중계 서버 연결 실패: {type(e).__name__}")
                    self.ws = None
                    if self.stop.is_set():
                        break
                    try:
                        await asyncio.wait_for(self.stop.wait(), delay)
                    except asyncio.TimeoutError:
                        pass
                    delay = min(delay * 2, 60)
        finally:
            watcher.cancel()
            sched.cancel()
            if awake:
                awake.cancel()
            self.conn.close()

    async def _keep_awake(self, session):
        """중계 서버가 잠들지 않게 /health 를 주기적으로 두드린다(PC 가 켜져 있는 동안만 깨어 있으면 된다).
        실패는 조용히 — 다시 붙는 것은 run 의 몫이다."""
        while True:
            try:
                async with session.get(self.url + "/health", timeout=aiohttp.ClientTimeout(total=60)):
                    pass
            except (aiohttp.ClientError, asyncio.TimeoutError, OSError):
                pass
            await asyncio.sleep(AWAKE)

    async def shutdown(self):
        self.stop.set()
        if self.rag is not None:
            self.rag.stop()
        if self.agent is not None:
            await self.agent.close()
        ws = self.ws
        if ws is not None and not ws.closed:
            await ws.close()

    async def _say(self, obj):
        ws = self.ws
        if ws is not None and not ws.closed:
            await ws.send_str(wire.seal(self.key, wire.PC, obj, z=self.zip_ok))

    # ── 새 쪽지 지켜보기 ────────────────────────────────────────────
    async def _watch(self):
        while True:
            await asyncio.sleep(POLL)
            try:
                new = await asyncio.to_thread(db.fetch_after, self.conn, self.last_key)
            except Exception as e:                      # DB 잠김 등 — 다음 바퀴에 다시
                self.log(f"쪽지 DB 읽기 실패: {e}")
                continue
            for m in new:
                self.last_key = max(self.last_key, m.key)
                if m.is_empty:
                    continue
                prev, self.last_real = self.last_real, m.key
                if self.phones:                         # prev: 바로 앞 쪽지 번호 — 폰이 빠진 것을 알아챈다
                    await self._say({"t": "msg", "m": msg_dict(m), "prev": prev})
            # 쿨메신저에서 읽은 것 — 안 읽은 목록이 바뀌면 폰에 준다(폰은 거기 없는 것을 읽음으로 하고 알림을 치운다)
            try:
                unread = await asyncio.to_thread(self._unread)
            except Exception as e:
                self.log(f"안 읽은 쪽지 읽기 실패: {e}")
                continue
            if unread != self.unread:
                self.unread = unread
                if self.phones:
                    await self._say({"t": "unread", **unread})

    def _unread(self):
        """{"keys": 안 읽은 번호들, "from": 이 번호부터 아는 것(목록이 잘렸으면 가장 옛 번호, 아니면 0)}"""
        keys = db.unread_keys(self.conn, UNREAD_MAX)
        return {"keys": keys, "from": keys[-1] if len(keys) >= UNREAD_MAX else 0}

    # ── 폰이 보낸 것 ────────────────────────────────────────────────
    async def _on_frame(self, data):
        if data.startswith('{"sys"'):                   # 중계 서버가 하는 말 (붙어 있는 폰 수)
            try:
                self.phones = int(json.loads(data)["sys"].get("phones", self.phones))
            except (ValueError, KeyError, TypeError, AttributeError):
                pass
            return
        try:
            req = wire.open_(self.key, wire.PHONE, data)
            rid, kind = str(req["id"]), req["t"]
            ts = int(req["ts"])
        except (ValueError, KeyError, TypeError):
            return                                      # 우리 열쇠로 싼 것이 아니다 — 조용히 버린다
        if req.get("zip") == 1:                         # 새 폰: 압축 봉투를 알아듣는다(그 뒤로는 큰 것을 줄여 보낸다)
            self.zip_ok = True
        if rid in self.seen:                           # 같은 명령이 또 옴 → 다시 하지 않고 전의 답
            if self.seen[rid] is not None:
                await self._say(self.seen[rid])
            return
        if abs(time.time() * 1000 - ts) > TS_WINDOW_MS:
            await self._say({"t": "err", "re": rid, "why": "시각이 맞지 않습니다 (폰과 PC의 시계 확인)."})
            return
        self.seen[rid] = None
        while len(self.seen) > SEEN_MAX:
            self.seen.popitem(last=False)
        handler = getattr(self, "_do_" + str(kind), None)
        try:
            if handler is None:
                raise ValueError(f"모르는 요청: {kind}")
            ans = await handler(req)
        except (compose.SendError, attach.AttachError, org.OrgError, ValueError) as e:
            self.log(f"거절({kind}): {e}")               # 왜 안 됐는지 나중에 볼 수 있게
            ans = {"t": "err", "why": str(e)}
        except Exception as e:                          # 예상 못 한 것 — 폰에는 종류만, 자세한 것은 로그에
            self.log(f"요청 처리 중 오류({kind}): {e!r}")
            ans = {"t": "err", "why": f"PC 쪽 오류 ({type(e).__name__})"}
        if ans is not None:
            ans["re"] = rid
            if kind != "file_get":                    # 조각은 기억해 두지 않는다(메모리)
                self.seen[rid] = ans
            await self._say(ans)

    async def _do_ag(self, req):
        """에이전트 명령. 속봉투는 agent 가 푼다 — 여기서는 받았다고만 답한다(일은 따로 태스크에서)."""
        if self.agent is None:
            raise ValueError("이 PC 에서는 에이전트가 꺼져 있습니다 (설정의 에이전트 연동·작업 폴더 확인).")
        await self.agent.take(str(req.get("box") or ""))
        return {"t": "ag"}

    async def _batches(self, rid, box, msgs):
        """쪽지 목록을 크기에 맞춰 여러 봉투로 나눠 보낸다. 마지막 것은 돌려준다(more=False)."""
        dicts = [msg_dict(m) for m in msgs if not m.is_empty]
        chunks, cur, size = [], [], 0
        for d in dicts:
            n = len(json.dumps(d, ensure_ascii=False).encode("utf-8"))
            if cur and (len(cur) >= BATCH or size + n > BATCH_BYTES):
                chunks.append(cur)
                cur, size = [], 0
            cur.append(d)
            size += n
        chunks.append(cur)
        for c in chunks[:-1]:
            await self._say({"t": "msgs", "re": rid, "box": box, "msgs": c, "more": True})
        return {"t": "msgs", "box": box, "msgs": chunks[-1], "more": False}

    async def _do_hello(self, req):
        since = int(req.get("since") or 0)
        if since > 0:
            msgs = await asyncio.to_thread(db.fetch_after, self.conn, since, 2000)
        else:
            msgs = await asyncio.to_thread(db.fetch_latest, self.conn, FIRST_SYNC)
        ans = await self._batches(str(req["id"]), "recv", msgs)
        ans["max"] = await asyncio.to_thread(db.max_key, self.conn)
        ans["unread"] = await asyncio.to_thread(self._unread)   # 쿨메신저에서 안 읽은 것 — 폰이 그사이 PC 에서 읽은 것을 맞춘다
        return ans

    async def _do_history(self, req):
        box = req.get("box", "recv")
        before = int(req.get("before") or 0)
        n = max(1, min(int(req.get("n") or 50), 100))
        if box == "sent":
            msgs = await asyncio.to_thread(db.fetch_sent, self.conn, before, n)
        else:
            if before <= 0:
                raise ValueError("before 가 있어야 합니다.")
            msgs = await asyncio.to_thread(db.fetch_before, self.conn, before, n)
        return await self._batches(str(req["id"]), box, msgs)

    async def _do_org(self, req):
        return wire.org_reply(await asyncio.to_thread(org_groups_whole), req.get("ver"), self.org_memo, bool(req.get("patch")))

    async def _do_tt(self, req):
        return await asyncio.to_thread(timetable.reply, req.get("names") or req.get("name") or "", req.get("week"), None, self.tt_dir)

    async def _do_tt_all(self, req):
        return await asyncio.to_thread(timetable.all_reply, str(req.get("hb") or ""), req.get("hw"), self.tt_dir)

    def _check_allowed(self, name):
        if self.allow and name not in self.allow:
            raise ValueError(f"발송 잠금: 지금은 {', '.join(sorted(self.allow))}에게만 보낼 수 있습니다.")

    @staticmethod
    def _sent(row):
        return {"t": "sent", "key": row[0], "to": row[1], "title": row[2], "at": row[4]}

    def _targets(self, req):
        """요청의 받는 사람·참조 → ([(이름, 부서)], [이름]). 한 명은 to·dept, 여럿·참조는 tos·ccs."""
        tos = req.get("tos") or [{"to": req["to"], "dept": req.get("dept")}]
        tos = [(str(x["to"]).strip(), x.get("dept") or None) for x in tos]
        ccs = [str(x["to"]).strip() for x in (req.get("ccs") or [])]
        if not tos or not all(n for n, _ in tos) or not all(ccs):
            raise ValueError("받는 사람이 없습니다.")
        for n in [n for n, _ in tos] + ccs:
            self._check_allowed(n)
        return tos, ccs

    def _files(self, req):
        """요청의 첨부 표(att) → (파일 경로들, 보낸함 기록을 기다릴 초). 표는 에이전트 속봉투(ag_att)로만 만들어진다 —
        연동 열쇠(K)만으로는 PC 파일을 붙일 수 없다. 쿨메신저가 보내면서 파일을 올리므로 크기만큼 더 기다린다."""
        att = req.get("att")
        if not att:
            return [], 15
        if self.agent is None:
            raise ValueError("이 PC 에서는 에이전트가 꺼져 있어 파일을 붙일 수 없습니다.")
        try:
            paths = self.agent.take_att(att)
        except agent.AgentError as e:
            raise ValueError(str(e))
        mb = sum(os.path.getsize(p) for p in paths if os.path.isfile(p)) / (1024 * 1024)
        return paths, int(min(SEND_FILE_WAIT, 30 + 4 * mb))

    async def _do_send(self, req):
        """새 쪽지. 첫 사람만 조직도에서 부서로 가려 고를 수 있고, 나머지와 참조는 이름을 쳐서 넣는다
        → 동명이인이 한 명 끼어 있으면 그 사람을 첫 자리로 돌린다."""
        tos, ccs = self._targets(req)
        files, wait = self._files(req)
        if len(tos) > 1:
            counts = await asyncio.to_thread(compose._persons, [n for n, _ in tos])
            tos.sort(key=lambda t: counts.get(t[0], 1) <= 1)        # 여럿인 이름이 앞으로 (순서는 그대로)
        (name, dept), more = tos[0], [n for n, _ in tos[1:]]
        async with self._send_lock:
            row = await asyncio.to_thread(compose.send, name, str(req.get("title") or ""), str(req["body"]),
                                          self.db_path, dept, wait, more, ccs, files)
        self.log(f"발송: {len(tos)}명{f' + 참조 {len(ccs)}명' if ccs else ''}{f' · 첨부 {len(files)}개' if files else ''} ← 폰 요청")
        return self._sent(row)

    async def _original(self, req):
        m = await asyncio.to_thread(db.fetch_key, self.conn, int(req["key"]))
        if m is None:
            raise ValueError("그 쪽지를 찾지 못했습니다.")
        return m

    async def _do_reply(self, req):
        m = await self._original(req)
        self._check_allowed((m.sender or "").split(":")[0].split("(")[0].strip())
        files, wait = self._files(req)
        async with self._send_lock:
            row = await asyncio.to_thread(compose.reply, m, str(req["body"]), self.db_path,
                                          req.get("title") or None, wait, files)
        self.log(f"답장{f' · 첨부 {len(files)}개' if files else ''}: 폰 요청")
        return self._sent(row)

    async def _do_forward(self, req):
        """전달. 쿨메신저의 「전달」을 써서 원문·첨부가 그대로 따라간다.
        같은 이름이 여럿이거나 본인이라 그 길이 막히면(이름으로만 넣을 수 있다), 첨부가 없는 쪽지에 한해
        원문을 인용으로 붙인 새 쪽지로 보낸다(부서로 사람을 가릴 수 있다).
        쿨메신저 전달 창에는 파일을 더 붙일 수 없어, 폰이 파일을 붙였으면 처음부터 새 쪽지로 보낸다 —
        원문은 인용으로, 원래 첨부는 PC 로 받아(없으면 쿨메신저가 내려받는다) 새 파일과 함께 붙인다."""
        m = await self._original(req)
        tos, ccs = self._targets(req)
        (name, dept), more = tos[0], [n for n, _ in tos[1:]]
        body, title = str(req.get("body") or ""), (req.get("title") or None)
        files, wait = self._files(req)
        if files:
            olds = [(await self._file({"box": "recv", "key": m.key, "i": i}))[0] for i in range(len(m.files))]
            files = olds + files
            if len(files) > agent.ATT_N:
                raise ValueError(f"원래 첨부와 합쳐 {agent.ATT_N}개가 넘습니다.")
            total = sum(os.path.getsize(p) for p in files)
            if total > agent.ATT_MAX:
                raise ValueError(f"원래 첨부와 합쳐 {agent.ATT_MAX // (1024 * 1024)}MB가 넘습니다.")
            wait = int(min(SEND_FILE_WAIT, 30 + 4 * total / (1024 * 1024)))
            async with self._send_lock:
                row = await asyncio.to_thread(compose.send, name, title or ("FW: " + (m.title or "").strip()),
                                              self._quoted(m, body), self.db_path, dept, wait, more, ccs, files)
            self.log(f"전달(새 쪽지): {len(tos)}명 · 첨부 {len(files)}개(원래 {len(olds)}) ← 폰 요청")
            return self._sent(row)
        async with self._send_lock:
            try:
                row = await asyncio.to_thread(compose.forward, m, name, body, self.db_path, title, wait, more, ccs)
            except compose.SendError as e:
                # 본인 이름도 이름으로는 들어가지 않는다 → 같은 길로 돌린다
                if ("명이라" not in str(e) and "들어가지 않았습니다" not in str(e)) or m.files or more or ccs:
                    raise
                row = await asyncio.to_thread(compose.send, name, title or ("FW: " + (m.title or "").strip()),
                                              self._quoted(m, body), self.db_path, dept, wait)
        self.log(f"전달: {len(tos)}명 ← 폰 요청")
        return self._sent(row)

    async def _do_rag(self, req):
        """뜻으로 찾기. 가까운 쪽지들을 msgs 로 주고(폰에 없는 옛 쪽지도 보이게), 마지막 것에 차례(keys)와 남은 색인 수(left)."""
        if self.rag is None:
            raise ValueError("이 PC에서는 뜻 검색(RAG)이 꺼져 있습니다.")
        box = "sent" if req.get("box") == "sent" else "recv"
        n = max(1, min(int(req.get("n") or 20), 50))
        keys = await asyncio.to_thread(self.rag.search, box, str(req.get("q") or ""), n)
        if self.rag.left < 0 and not keys:
            raise ValueError("PC가 뜻 검색을 준비하는 중입니다 — " + self.rag.state)
        if box == "sent":
            got = await asyncio.to_thread(lambda: [m for k in keys for m in db.fetch_sent(self.conn, k + 1, 1) if m.key == k])
        else:
            got = await asyncio.to_thread(lambda: [m for m in (db.fetch_key(self.conn, k) for k in keys) if m])
        ans = await self._batches(str(req["id"]), box, got)
        ans["keys"], ans["left"] = keys, max(self.rag.left, 0)
        return ans

    async def _do_read(self, req):
        """받은 쪽지 수신 처리 — 쿨메신저에서 읽음으로 해 상대에게 수신 확인이 가게 한다. 폰은 한 통씩 차례로 보낸다.
        관리함은 통마다 여닫지 않고, 마지막 요청 뒤 MGR_IDLE 초 동안 다음 것이 없으면 그때 닫는다(이번에 연 것만)."""
        m = await self._original(req)
        if self._mgr_close:
            self._mgr_close.cancel()
        async with self._send_lock:
            done, opened = await asyncio.to_thread(compose.mark_read, m, self.db_path)
        self._own_mgr = self._own_mgr or opened
        if self._own_mgr:
            self._mgr_close = asyncio.create_task(self._close_mgr_later())
        return {"t": "read", "key": m.key, "done": done}

    async def _close_mgr_later(self):
        await asyncio.sleep(MGR_IDLE)
        async with self._send_lock:
            await asyncio.to_thread(compose.close_manager)
        self._own_mgr = False

    async def _do_acks(self, req):
        """보낸 쪽지의 수신 확인 — 받는 사람·참조마다 연 시각('' 은 아직 안 엶)과 회수할 수 있는지."""
        key = int(req["key"])
        got = await asyncio.to_thread(db.acks, self.conn, key)
        if got is None:
            raise ValueError("그 보낸 쪽지를 찾지 못했습니다(PC에서 지웠거나 회수했을 수 있습니다).")
        return {"t": "acks", "key": key, **got}

    async def _do_unread_sent(self, req):
        """보낸 쪽지 목록의 「미확인」 표시 — 준 번호들 가운데 아직 안 연 사람이 있는 것."""
        keys = [k for k in (req.get("keys") or []) if isinstance(k, int)]
        got = await asyncio.to_thread(db.unread_sent, self.conn, keys)
        return {"t": "unread_sent", "keys": got}

    async def _do_recall(self, req):
        """보낸 쪽지 회수. 쿨메신저가 보낸함에서 지우면 성공."""
        key = int(req["key"])
        row = await asyncio.to_thread(
            lambda: self.conn.execute("SELECT SendDate, Title FROM tbl_send WHERE MessageKey = ?", (key,)).fetchone())
        if row is None:
            raise ValueError("그 보낸 쪽지를 찾지 못했습니다(이미 회수했거나 지웠을 수 있습니다).")
        async with self._send_lock:
            note = await asyncio.to_thread(compose.recall, self.db_path, key, row[0], row[1] or "")
        self.log(f"회수: #{key} ← 폰 요청")
        return {"t": "recalled", "key": key, "note": note}

    # ── 설문 ────────────────────────────────────────────────────────
    async def _survey(self, req, what, *more):
        """설문 요청 셋의 몸통. 폰은 설문 알림 쪽지의 번호(key)만 말한다 — 설문 번호는 그 쪽지 서식 원문의 꼬리표에서 찾는다.
        문항·답은 로그에 남기지 않는다(무엇을 했는지만)."""
        key = int(req["key"])
        sid = survey.survey_id(await asyncio.to_thread(db.fetch_html, self.conn, "recv", key))
        if not sid:
            raise ValueError("설문 알림 메시지가 아닙니다.")
        async with self._send_lock:
            got = await asyncio.to_thread(what, sid, *more)
        return {"t": "survey", "key": key, **got}

    async def _do_survey(self, req):
        """받은 설문 읽기 — 쿨메신저에서 그 설문 창을 열어 문항·보기·내 답을 읽고 닫는다."""
        return await self._survey(req, survey.read)

    async def _do_survey_answer(self, req):
        """설문에 답 내기 — picks(보기 번호들)를 고르고 「설문완료」. 쿨메신저가 안 받아 주면 그 안내 글로 err."""
        picks = [int(x) for x in (req.get("picks") or [])]
        ans = await self._survey(req, survey.answer, picks)
        self.log(f"설문 응답: 설문 #{ans['id']} ← 폰 요청")
        return ans

    async def _do_survey_cancel(self, req):
        """낸 답 물리기 — 쿨메신저의 「설문 취소」. 다시 답할 수 있는 상태로 돌아간다."""
        ans = await self._survey(req, survey.cancel)
        self.log(f"설문 응답 취소: 설문 #{ans['id']} ← 폰 요청")
        return ans

    @staticmethod
    def _quoted(m, body):
        quote = (m.text or "").strip()
        if len(quote) > QUOTE_MAX:
            quote = quote[:QUOTE_MAX] + "\n…(이하 줄임)"
        who = (m.sender or "").split(":")[0].split("(")[0].strip()
        return (body.rstrip() + f"\n\n{who}님이 보낸글 >> {m.received}\n{quote}").lstrip("\n")

    # ── 첨부 파일 ───────────────────────────────────────────────────
    async def _file(self, req):
        """요청이 가리키는 첨부 → (경로, 이름, 크기, sha256). 폰은 쪽지 번호와 순번만 말한다.
        받은 파일 폴더에 없으면 쿨메신저에게 내려받게 한다(그 쪽지는 '읽음'이 된다)."""
        box = "sent" if req.get("box") == "sent" else "recv"
        key, i = int(req["key"]), int(req["i"])
        hit = self.files.get((box, key, i))
        if hit and os.path.isfile(hit[0]) and os.path.getsize(hit[0]) == hit[2]:
            return hit
        folders = [attach.down_path()]
        if box == "sent":
            got = await asyncio.to_thread(db.fetch_sent, self.conn, key + 1, 1)
            m = got[0] if got and got[0].key == key else None
            row = self.conn.execute("SELECT FilePath FROM tbl_send WHERE MessageKey = ?", (key,)).fetchone()
            tokens = ((row[0] if row else "") or "").strip("|").split("|")
            folders += tokens[2:][0::3]                 # 보낼 때 파일이 있던 폴더(내 PC 에서 보낸 것이면 남아 있다)
        else:
            m = await asyncio.to_thread(db.fetch_key, self.conn, key)
        if m is None or not 0 <= i < len(m.files):
            raise ValueError("그 첨부 파일을 찾지 못했습니다.")
        name, size = m.files[i], (m.sizes[i] if i < len(m.sizes) else None)
        if size is not None and size > FILE_MAX:
            raise ValueError("50MB가 넘는 파일은 보낼 수 없습니다.")
        path = await asyncio.to_thread(find_file, folders, name, size)
        if path is None and box == "recv":
            async with self._send_lock:
                path = await asyncio.to_thread(find_file, folders, name, size)
                if path is None:
                    self.log(f"첨부 내려받기: #{key} ← 폰 요청")
                    await asyncio.to_thread(attach.download, m, None, FILE_FETCH_WAIT)
                    path = await asyncio.to_thread(find_file, folders, name, size)
        if path is None:
            raise ValueError("PC에 그 파일이 없습니다." if box == "sent" else "쿨메신저에서 그 파일을 받지 못했습니다.")
        real = os.path.getsize(path)
        if real > FILE_MAX:
            raise ValueError("50MB가 넘는 파일은 보낼 수 없습니다.")
        hit = (path, name, real, await asyncio.to_thread(_sha256, path))
        self.files[(box, key, i)] = hit
        return hit

    async def _do_body(self, req):
        """서식 원문(HTML). 길면 HTML_PART 글자씩 — 폰이 off 를 올려 가며 다시 청한다"""
        html = await asyncio.to_thread(db.fetch_html, self.conn, req.get("box", "recv"), int(req["key"]))
        off = max(0, int(req.get("off") or 0))
        return {"t": "body", "off": off, "html": html[off:off + HTML_PART], "end": off + HTML_PART >= len(html)}

    async def _do_file_info(self, req):
        _path, name, size, sha = await self._file(req)
        return {"t": "file_info", "name": name, "size": size, "sha256": sha}

    async def _do_file_get(self, req):
        path, _name, size, _sha = await self._file(req)
        off = int(req["off"])
        if not 0 <= off < size:
            raise ValueError("파일 위치가 맞지 않습니다.")
        part = await asyncio.to_thread(_read_part, path, off)
        return {"t": "file_part", "off": off, "data": base64.b64encode(part).decode("ascii"),
                "end": off + len(part) >= size}

    # ── 나이스 복무 · 인증서 암호 ───────────────────────────────────
    # 암호는 폰(안드로이드 키스토어)에만 있다. PC 는 인증서 로그인이 필요할 때만 묻고(certpw_ask),
    # 폰이 봉투에 싸서 준 것(certpw)을 받아 입력에 쓰고 버린다 — 파일·로그·설정 어디에도 두지 않는다.
    async def ask_cert_pw(self, why="나이스 복무 받기"):
        """폰에 인증서 암호를 묻는다. 못 받으면 neis_srv.NoPassword(폰에 보여 줄 문장)."""
        if self.ws is None or self.ws.closed or not self.phones:
            raise neis_srv.NoPassword("폰이 연결되어 있지 않아 인증서 암호를 받지 못했습니다(폰 앱의 연결 유지를 켜 두면 됩니다).")
        rq = secrets.token_hex(16)
        fut = asyncio.get_running_loop().create_future()
        self._pw_waits[rq] = fut
        try:
            await self._say({"t": "certpw_ask", "rq": rq, "why": why})
            self.log(f"인증서 암호를 폰에 물음({why})")
            return await asyncio.wait_for(fut, CERT_PW_WAIT)
        except asyncio.TimeoutError:
            raise neis_srv.NoPassword(f"폰이 {CERT_PW_WAIT}초 안에 인증서 암호를 주지 않았습니다.")
        finally:
            self._pw_waits.pop(rq, None)

    async def _do_certpw(self, req):
        """폰의 답: {"rq": 물음 번호, "pw": 암호 | 없음, "no": 못 주는 까닭}. PC 가 물은 적 없는 rq 는 받지 않는다."""
        pw = req.pop("pw", None)            # 요청 dict 에 남겨 두지 않는다
        fut = self._pw_waits.get(str(req.get("rq") or ""))
        if fut is None or fut.done():
            raise ValueError("PC 가 묻지 않은(또는 이미 끝난) 암호 요청입니다.")
        if isinstance(pw, str) and pw:
            fut.set_result(pw)
            self.log("인증서 암호를 폰에서 받음")
        else:
            why = str(req.get("no") or "폰이 인증서 암호를 주지 않았습니다.")[:200]
            fut.set_exception(neis_srv.NoPassword(why))
            self.log(f"폰이 인증서 암호를 주지 않음: {why}")
        pw = None
        return {"t": "ok"}

    async def _do_srv(self, req):
        """나이스 복무 새로 받기. 오래 걸리므로(로그인하면 30초 넘게) 받았다고만 답하고,
        끝나면 {"t":"srv",…} 를 요청 없이 민다. 이미 받는 중이면 그것이 끝날 때 함께 받는다."""
        today = datetime.date.today()
        ymd = str(req.get("date") or today.strftime("%Y%m%d"))
        if not re.fullmatch(r"\d{8}", ymd):
            raise ValueError("날짜는 YYYYMMDD 꼴이어야 합니다.")
        # 오늘을 받으면 그 주 금요일까지 함께(시간표에 남은 평일 복무가 보이게)
        ymds = [d.strftime("%Y%m%d") for d in week_rest(today)] if ymd == today.strftime("%Y%m%d") else [ymd]
        busy = not self._srv_start(ymds)
        return {"t": "srv_run", "busy": busy}

    def _srv_start(self, ymds, why="폰이 요청"):
        """받기를 시작한다. 이미 받는 중이면 False(그것이 끝날 때 함께 받은 것으로 친다)."""
        if self._srv_task is not None and not self._srv_task.done():
            return False
        self._srv_task = asyncio.create_task(self._srv_run(ymds, why))
        return True

    async def _srv_run(self, ymds, why):
        """ymds 를 한 번 들어가서 다 받고 날짜마다 민다. 마지막 것이 아니면 more=true(폰은 그동안 「받는 중」)."""
        ymd = ymds[0]
        self.log(f"나이스 복무 받기 시작({ymd}{f'~{ymds[-1]}' if len(ymds) > 1 else ''}, {why})")
        try:
            got = await neis_srv.fetch_days(ymds, self.ask_cert_pw, log=self.log, shot_dir=SRV_SHOTS)
        except neis_srv.Fail as e:
            self.log(f"나이스 복무 받기 실패[{type(e).__name__}]: {e}")
            await self._say({"t": "srv", "ok": False, "date": ymd, "why": str(e), "at": time.strftime("%Y-%m-%dT%H:%M:%S"),
                             "pwBad": isinstance(e, neis_srv.PasswordFail)})
            return
        except Exception as e:                          # 예상 못 한 것 — 폰에는 종류만
            self.log(f"나이스 복무 받기 중 오류: {e!r}")
            await self._say({"t": "srv", "ok": False, "date": ymd, "why": f"PC 쪽 오류 ({type(e).__name__})",
                             "at": time.strftime("%Y-%m-%dT%H:%M:%S")})
            return
        for i, res in enumerate(got):
            self._srv_keep(res)
            await self._say({"t": "srv", "ok": True, **res, "more": i < len(got) - 1})

    @staticmethod
    def _srv_days():
        """받아 둔 복무 {YYYYMMDD: 결과}. 옛 꼴(하루치 하나)도 읽는다."""
        try:
            with open(SRV_FILE, encoding="utf-8") as f:
                data = json.load(f)
        except (OSError, ValueError):
            return {}
        if isinstance(data, dict) and isinstance(data.get("days"), dict):
            return data["days"]
        if isinstance(data, dict) and data.get("date"):
            return {data["date"]: data}
        return {}

    def _srv_keep(self, res):
        """한 날짜를 넣고, 어제보다 옛 날짜는 버린다."""
        days = self._srv_days()
        days[res["date"]] = res
        old = (datetime.date.today() - datetime.timedelta(days=1)).strftime("%Y%m%d")
        days = {k: v for k, v in sorted(days.items()) if k >= old}
        try:
            os.makedirs(config.APP_DIR, exist_ok=True)
            with open(SRV_FILE + ".tmp", "w", encoding="utf-8") as f:
                json.dump({"days": days}, f, ensure_ascii=False)
            os.replace(SRV_FILE + ".tmp", SRV_FILE)
        except OSError as e:
            self.log(f"나이스 복무 저장 실패: {e}")

    async def _do_srv_get(self, req):
        """받아 둔 복무. 새 폰은 days(날짜마다)를 본다. 옛 폰을 위해 오늘 것(없으면 오늘 이전 가장 늦은 것)을 겉에도 싣는다."""
        days = self._srv_days()
        today = time.strftime("%Y%m%d")
        past = [k for k in sorted(days) if k <= today]
        res = dict(days[past[-1]]) if past else {"date": "", "items": []}
        res["days"] = list(days.values())
        res["running"] = self._srv_task is not None and not self._srv_task.done()
        res["sched"] = self._sched()
        return {"t": "srv_last", **res}

    # ── 복무 자동 받기 ──────────────────────────────────────────────
    @staticmethod
    def _sched():
        try:
            with open(SCHED_FILE, encoding="utf-8") as f:
                return check_sched(json.load(f))
        except (OSError, ValueError, TypeError, AttributeError):
            return dict(SCHED_DEFAULT)

    async def _do_srv_sched(self, req):
        """폰 설정의 자동 받기 시간표 {"on","from","to","every"} 를 둔다. 폰은 바꿀 때와 붙을 때마다 보낸다."""
        s = check_sched(req)
        if s != self._sched():
            os.makedirs(config.APP_DIR, exist_ok=True)
            with open(SCHED_FILE + ".tmp", "w", encoding="utf-8") as f:
                json.dump(s, f, ensure_ascii=False)
            os.replace(SCHED_FILE + ".tmp", SCHED_FILE)
            self.log(f"복무 자동 받기: {'켬' if s['on'] else '끔'} {s['from']}~{s['to']} {s['every']}분마다")
        return {"t": "srv_sched", **s}

    async def _srv_sched_loop(self):
        """시간표의 회차마다 오늘 복무를 받는다. 그날 마지막 회차면 이어지는 토·일 것도 미리 받아 둔다."""
        while True:
            await asyncio.sleep(SCHED_TICK)
            try:
                due = due_slot(datetime.datetime.now(), self._sched())
                if due is None or due[0] == self._srv_slot:
                    continue
                slot, last = due
                today = datetime.date.today()
                days = week_rest(today) + (skip_days(today) if last else [])
                ymds = [d.strftime("%Y%m%d") for d in days]
                if self._srv_start(ymds, f"자동 {slot[-5:]}" + (" · 주말치 미리" if last and skip_days(today) else "")):
                    self._srv_slot = slot       # 받는 중이라 못 했으면 다음 틱에 다시
            except Exception as e:              # 시간표가 깨졌어도 루프는 산다
                self.log(f"복무 자동 받기 확인 중 오류: {e!r}")


def make_rag(cfg, db_path, log):
    """뜻으로 찾기. 설정 rag 가 false 거나 모듈(onnxruntime·tokenizers)이 없으면 None — 나머지는 그대로 돈다."""
    if cfg.get("rag") is False:
        return None
    try:
        import numpy  # noqa: F401
        import onnxruntime  # noqa: F401
        import tokenizers  # noqa: F401
        from . import rag
    except ImportError as e:
        # e.name 은 모듈을 못 찾았을 때만 있다 — 열다 실패한 것(exe 에 속 모듈이 빠졌다 등)은 글을 남긴다
        text = str(e).strip()
        why = e.name or (text.splitlines()[-1][:200] if text else repr(e))
        log(f"뜻 검색을 켜지 못했습니다(모듈을 열지 못함: {why})")
        return None
    return rag.Rag(db_path, os.path.join(config.APP_DIR, "rag"), log=log)


def pair_link(url, key_text):
    """폰 앱이 여는 연동 링크. 열쇠가 들어 있다 — 로그에 찍거나 파일로 남기지 않는다."""
    return "cooler://pair?u=" + urllib.parse.quote(url.rstrip("/"), safe="") + "&k=" + key_text


def ensure_key(cfg):
    """설정에 열쇠가 없으면 만들어 저장한다. 열쇠 글자를 돌려준다."""
    if not cfg.get("cooler_key"):
        cfg["cooler_key"] = wire.key_to_text(wire.new_key())
        saved = config._read(config.CONFIG_FILE, {})
        saved["cooler_key"] = cfg["cooler_key"]
        config.save_config(saved)
    return cfg["cooler_key"]


class Runner:
    """Bridge 를 따로 스레드에서 돌린다(트레이용). start 를 다시 부르면 새 설정으로 갈아탄다."""

    def __init__(self, log=print):
        self.log = log
        self.thread = self.loop = self.bridge = None

    def start(self, cfg):
        self.stop()
        url, key_text = (cfg.get("cooler_url") or "").strip(), cfg.get("cooler_key")
        db_path = config.resolve_db_path(cfg)
        if not (url and key_text and db_path):
            return False
        try:
            key = wire.key_from_text(key_text)
        except ValueError:
            self.log("[폰] 설정의 열쇠가 잘못됐습니다 — 설정에서 다시 연동해 주세요")
            return False
        ready = threading.Event()

        def work():
            loop = asyncio.new_event_loop()
            asyncio.set_event_loop(loop)
            b = Bridge(url, key, db_path, allow=cfg.get("cooler_allow"), log=lambda s: self.log("[폰] " + s),
                       tt_dir=cfg.get("tt_dir"))
            b.agent = agent.from_config(cfg, b._say, os.path.join(config.APP_DIR, "agent"),
                                        log=lambda s: self.log("[에이전트] " + s))
            b.rag = make_rag(cfg, db_path, lambda s: self.log("[RAG] " + s))
            self.loop, self.bridge = loop, b
            ready.set()
            try:
                loop.run_until_complete(b.run())
            except Exception as e:
                self.log(f"[폰] 연결부가 멈췄습니다: {e!r}")
            finally:
                loop.close()

        self.thread = threading.Thread(target=work, daemon=True)
        self.thread.start()
        ready.wait(5)
        return True

    def stop(self):
        t, self.thread = self.thread, None
        if t is not None and t.is_alive():
            try:
                asyncio.run_coroutine_threadsafe(self.bridge.shutdown(), self.loop)
            except RuntimeError:
                pass
            t.join(5)
        self.bridge = None

    def status(self):
        b = self.bridge
        if b is None or self.thread is None or not self.thread.is_alive():
            return "꺼져 있음"
        if b.ws is None or b.ws.closed:
            return "중계 서버에 붙는 중…"
        return f"중계 서버에 연결됨 · 붙어 있는 폰 {b.phones}대"


def _main():
    import sys
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except AttributeError:
        pass
    cfg = config.load_config()
    if "--pair" in sys.argv and not cfg.get("cooler_key"):
        ensure_key(cfg)
        print("새 열쇠를 만들어 설정에 저장했습니다.")
    url, key_text = cfg.get("cooler_url"), cfg.get("cooler_key")
    if not url or not key_text:
        print("설정에 cooler_url(중계 서버 주소)과 cooler_key(열쇠)가 있어야 합니다. 열쇠는 --pair 로 만듭니다.")
        raise SystemExit(2)
    if "--pair" in sys.argv:
        print("연동 링크·QR 은 꿀메신저PC 설정 창의 「폰과 연동」에서 봅니다.")
    db_path = config.resolve_db_path(cfg)
    log = lambda s: print(time.strftime("%H:%M:%S"), s, flush=True)       # noqa: E731
    b = Bridge(url, wire.key_from_text(key_text), db_path, allow=cfg.get("cooler_allow"), log=log, tt_dir=cfg.get("tt_dir"))
    b.agent = agent.from_config(cfg, b._say, os.path.join(config.APP_DIR, "agent"), log=log)
    b.rag = make_rag(cfg, db_path, log)
    try:
        asyncio.run(b.run())
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    _main()
