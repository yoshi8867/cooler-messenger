# -*- coding: utf-8 -*-
"""꿀메신저 — 에이전트 연결부. 폰이 보낸 ag_* 명령으로 이 PC 의 Claude Code 를 부린다(docs/protocol.md 「에이전트」).

  폰 ⇄ (K 봉투 안의 A 속봉투) ⇄ bridge._do_ag ⇄ 이 파일 ⇄ claude-agent-sdk ⇄ 이 PC 에 깔린 claude

지키는 것
  · 속봉투는 A 로만 푼다. 속의 id 는 디스크(seen.json)에 남겨, 다시 켠 직후에도 같은 명령이 두 번 돌지 않는다.
  · 도구 판정은 PreToolUse 훅에서 한다(설정 파일의 allow 규칙보다 앞). 셸은 전부 폰에 묻고, 답이 없으면 거부.
  · 묻지도 않고 막는 것은 꿀메신저PC 의 열쇠(설정 폴더)와 로그인 자격증명뿐이다. 열쇠·쪽지 본문은 로그에 찍지 않는다.
  · 인증은 이 PC 의 claude 로그인 그대로 — 여기서 토큰을 다루지 않는다.
"""
import asyncio
import base64
import json
import os
import re
import secrets
import shutil
import time
import uuid

from . import wire

TS_WINDOW_MS = 120_000          # 이보다 오래된(또는 앞선) 명령은 버린다
ASK_WAIT = 120                  # 폰 승인을 기다리는 한도(초). 넘으면 거부
TEXT_PART = 60_000              # 글 한 조각(글자) — 두 겹 봉투에 싸도 프레임 한도 512KB 아래
BRIEF, ASK_BRIEF = 200, 2000    # 도구 입력·결과 요약 길이, 승인 요청에 싣는 입력 길이
DONE_LAST = 600                 # done 에 싣는 마지막 답의 앞부분(글자) — 폰의 「일을 마쳤습니다」 알림에 보인다
KEEP_EV = 2000                  # ag_log 로 한 번에 다시 주는 이벤트 수의 한도(세션마다)
LOG_PART = 180_000              # ag_evs 한 묶음의 크기(바이트) — 두 겹 봉투에 싸도 프레임 한도 512KB 아래
UP_PART = 96 * 1024             # 폰이 올리는 파일 한 조각(원본 바이트) — base64 에 두 겹 봉투를 씌워도 프레임 한도 512KB 아래
UP_MAX = 20 * 1024 * 1024       # 올릴 수 있는 파일 크기 한도
UP_IDLE = 600                   # 이만큼(초) 조각이 안 오면 끊긴 올리기로 보고 반쯤 받은 파일을 지운다
SDK_BUF = 32 * 1024 * 1024       # CLI 가 내놓는 JSON 한 줄 한도 — 기본 1MB 면 브라우저 화면 캡처(이미지) 한 장에 CLIJSONDecodeError 로 세션이 죽는다
FX_PART = 128 * 1024           # 폰이 받는 PC 파일 한 조각(원본 바이트) — base64 에 두 겹 봉투를 씌워도 프레임 한도 512KB 아래
FX_MAX = 50 * 1024 * 1024       # 폰으로 받을 수 있는 PC 파일 크기 한도(첨부 받기와 같다)
FX_BYTES = 170_000              # fx_ls·fx_find 답 하나에 싣는 목록의 크기(바이트) — 두 겹 봉투에 싸도 프레임 한도 아래
FX_FIND, FX_FIND_SEC = 300, 8   # 하위 폴더까지 찾기: 찾은 것 수·걸리는 시간 한도
ATT_MAX = 50 * 1024 * 1024      # 쪽지 한 통에 붙이는 파일 합계 한도
ATT_N = 20                      # 쪽지 한 통에 붙이는 파일 수 한도
ATT_TTL = 600                   # 첨부 표(ag_att)가 살아 있는 시간(초) — 그 안에 발송 요청이 한 번 쓴다
UP_BAD = re.compile(r'[<>:"/\\|?*\x00-\x1f]')
UP_RESERVED = {"CON", "PRN", "AUX", "NUL", *(f"COM{i}" for i in range(1, 10)), *(f"LPT{i}" for i in range(1, 10))}

# 판정 세 등급 — 자동 허용 / 폰 승인 / 차단
AUTO_TOOLS = {"Read", "Glob", "Grep", "LS", "NotebookRead", "TodoWrite", "ToolSearch",
              "Task", "Agent", "Skill"}       # 읽기·계획뿐. 하위 에이전트가 쓰는 도구는 다시 이 훅을 지난다
EDIT_TOOLS = {"Edit", "MultiEdit", "Write", "NotebookEdit"}     # 작업 폴더 안이면 자동, 밖이면 폰 승인
PATH_KEYS = ("file_path", "notebook_path", "path")
# 셸 글자에 이것이 들면 묻지도 않고 막는다 — 아래 default_blocked 의 자리를 가리키는 낱말뿐이다(2026-12-11: 쿨메신저·꿀메신저 같은
# 이름 낱말은 뺐다. 이 저장소에서 일하는 것까지 막았다). ponytail: 글자 어림 — 변수·인코딩으로 돌아갈 수 있다. 진짜로 막는 것은 「셸은 전부 폰 승인」
BAD_WORDS = ("honeymessengerpc", ".credentials", ".ssh")
ENV_FILE = re.compile(r"^\.env(\.[\w.-]+)?$", re.I)      # 비밀 값이 들었을 수 있는 파일 — 막지는 않고, 읽기도 폰에 묻는다


def default_blocked():
    """읽기까지 막는 곳: 꿀메신저PC 설정 폴더(연동 열쇠·에이전트 열쇠·승인 기록)와 로그인 자격증명. 그 밖은 막지 않는다."""
    home = os.path.expanduser("~")
    return [os.path.join(os.environ.get("APPDATA") or home, "HoneyMessengerPC"),
            os.path.join(home, ".ssh"), os.path.join(home, ".claude", ".credentials.json")]


def default_root():
    """에이전트 기본 폴더(설정의 agent_root 가 비었을 때): 바탕화면, 없으면 홈."""
    home = os.path.expanduser("~")
    for d in (os.path.join(home, "Desktop"), os.path.join(home, "OneDrive", "바탕 화면"), os.path.join(home, "OneDrive", "Desktop")):
        if os.path.isdir(d):
            return d
    return home


def upload_dir():
    """폰이 올린 파일을 두는 곳: 이 PC 사용자의 다운로드 폴더 안 「꿀메신저」. 다운로드 폴더를 옮겨 두었으면 옮긴 자리."""
    home = os.path.expanduser("~")
    down = os.path.join(home, "Downloads")
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders") as k:
            v = os.path.expandvars(winreg.QueryValueEx(k, "{374DE290-123F-4565-9164-39C4925E467B}")[0])
            if os.path.isdir(v):
                down = v
    except (OSError, ImportError):
        pass
    return os.path.join(down, "꿀메신저")


def safe_name(x):
    """폰이 보낸 파일 이름 → 윈도에서 쓸 수 있는 이름(경로는 떼고, 못 쓰는 글자는 _ 로)."""
    name = os.path.basename(str(x or "").replace("\\", "/"))
    name = UP_BAD.sub("_", name).strip().rstrip(". ")
    stem, ext = os.path.splitext(name)
    if stem.upper() in UP_RESERVED:
        stem = "_" + stem
    if len(stem) > 100:
        stem = stem[:100]
    return (stem + ext[:20]) if stem else "파일" + ext[:20]


def _rel(x):
    """폰이 보낸 폴더 글자 → 기본 폴더에서 본 상대 경로(/ 로 잇는다, "" = 기본 폴더)."""
    return "/".join(p for p in str(x or "").replace("\\", "/").split("/") if p)


def _norm(p, base):
    m = re.match(r"^/([a-zA-Z])(/|$)", p)                # git bash 꼴 /c/Users → C:/Users
    if m:
        p = m.group(1) + ":/" + p[3:]
    return os.path.normcase(os.path.realpath(os.path.join(base, os.path.expanduser(p))))


def _inside(p, root):
    try:
        return os.path.commonpath([p, root]) == root
    except ValueError:                                  # 드라이브가 다르다
        return False


def judge(tool, inp, folder, blocked):
    """→ ("allow"|"ask"|"block", 까닭). folder·blocked 는 _norm 된 것."""
    paths = [_norm(inp[k], folder) for k in PATH_KEYS if isinstance(inp.get(k), str) and inp[k]]
    for p in paths:
        hit = next((b for b in blocked if _inside(p, b)), None)
        if hit:
            return "block", f"막아 둔 곳입니다: {hit}"
    cmd = inp.get("command")
    if isinstance(cmd, str):                            # Bash·PowerShell 따위
        low = cmd.lower()
        bad = next((w for w in BAD_WORDS if w in low), None) or next(
            (b for b in blocked if b in low or b.replace("\\", "/") in low), None)
        if bad:
            return "block", f"막아 둔 낱말이 든 명령입니다: {bad}"
        return "ask", "셸 명령"
    if any(ENV_FILE.match(os.path.basename(p)) for p in paths):
        return "ask", ENV_WHY
    if tool in AUTO_TOOLS:
        return "allow", ""
    if tool in EDIT_TOOLS:
        if paths and all(_inside(p, folder) for p in paths):
            return "allow", ""
        return "ask", "작업 폴더 밖에 씁니다"
    return "ask", "그 밖의 도구"


ENV_WHY = "비밀 값이 들었을 수 있는 파일(.env)"
# 승인 방식(폰의 에이전트 설정에서 고른다, PC 에 하나 — perm.json). 「막아 둔 곳」은 어느 방식에서든 막는다
#   ask   매번 묻기: 셸 명령·작업 폴더 밖에 쓰기·그 밖의 도구를 폰에 묻는다(처음 꼴)
#   edits 파일 고치기는 묻지 않기: 작업 폴더 밖에 쓰는 것도 묻지 않는다. 셸은 묻는다
#   auto  묻지 않기: 묻던 것을 모두 허용한다. .env 파일만은 그래도 묻는다
PERMS = ("ask", "edits", "auto")
# 「이 세션에서 계속 허용」의 단위 — 명령은 프로그램 이름(+ 하위 명령·스크립트), 그 밖은 도구 이름.
# 명령을 잇거나(; && |) 넘기는(> <) 글자, 명령 치환이 든 명령은 하나로 묶을 수 없어 내주지 않는다(늘 묻는다)
CHAINED = re.compile(r"[;&|`<>\r\n]|\$\(")
TWO_WORD = {"git", "gh", "npm", "npx", "pnpm", "yarn", "pip", "pip3", "uv", "docker", "dotnet", "cargo", "go", "gradle",
            "gradlew", "winget", "choco", "kubectl", "python", "python3", "py", "node", "powershell", "pwsh", "cmd", "bash", "sh"}
INLINE_CODE = {"-c", "-e", "/c", "/k", "-command", "-encodedcommand", "-enc", "--eval"}
VALUE_FLAGS = {"-X", "-W", "-C"}


def auto_ok(mode, tool, why):
    """승인 방식에 따라 묻지 않고 허용할 것인가(judge 가 ask 라고 한 것 가운데)."""
    if mode == "auto":
        return why != ENV_WHY
    if mode == "edits":
        return tool in EDIT_TOOLS
    return False


def keep_rule(tool, inp, why):
    """「이 세션에서 계속 허용」으로 기억할 규칙 이름. 내줄 수 없으면 ''. 이 이름이 그대로 폰에 보인다."""
    if why == ENV_WHY:
        return ""
    cmd = inp.get("command")
    if not isinstance(cmd, str):
        return tool
    if CHAINED.search(cmd):
        return ""
    toks = cmd.split()
    if not toks:
        return ""
    head = re.sub(r"\.(exe|cmd|bat|ps1)$", "", os.path.basename(toks[0].strip("\"'")).lower())
    if any(t.lower() in INLINE_CODE for t in toks[1:]):
        return ""                                       # python -c "…" 따위 — 글이 곧 코드라 묶을 수 없다
    rest, skip = [], False
    for t in toks[1:]:
        if skip:
            skip = False
        elif t in VALUE_FLAGS:
            skip = True                                 # python -X utf8 의 utf8 따위는 하위 명령이 아니다
        elif not t.startswith("-"):
            rest.append(t)
    if head in TWO_WORD and len(toks) > 2 and toks[1] == "-m":         # python -m 모듈
        head += " -m " + toks[2]
    elif head in TWO_WORD and rest:
        head += " " + rest[0]
    return f"{tool}: {head}"


def brief(obj, n):
    if isinstance(obj, dict) and isinstance(obj.get("command"), str):
        s = obj["command"]
    elif isinstance(obj, str):
        s = obj
    else:
        s = json.dumps(obj, ensure_ascii=False)
    return s if len(s) <= n else s[:n] + "…"


def _result_text(content):
    if isinstance(content, list):
        return " ".join(c.get("text", "") for c in content if isinstance(c, dict))
    return content or ""


def visible(evs):
    """되돌리기로 감춰진 것을 뺀 이벤트들. rewind 이벤트(seq R, to T)는 T ≤ seq < R 을 감추고, 자신도 보이지 않는다."""
    cuts = [(e.get("to") or 0, e["seq"]) for e in evs if e.get("kind") == "rewind"]
    return [e for e in evs if e.get("kind") != "rewind" and not any(t <= e["seq"] < r for t, r in cuts)]


def prompt_text(m):
    """claude 대화 기록(SessionMessage)이 사람이 친 말이면 그 글(앞뒤 공백 없이), 아니면 None —
    도구 결과·슬래시 명령(<command-…>)·끼워 넣은 알림(<…>)·「[Request interrupted…]」는 말이 아니다."""
    if m.type != "user":
        return None
    c = (m.message or {}).get("content")
    if isinstance(c, list):
        if any(isinstance(x, dict) and x.get("type") == "tool_result" for x in c):
            return None
        c = "".join(x.get("text", "") for x in c if isinstance(x, dict) and x.get("type") == "text")
    t = str(c or "").strip()
    return None if not t or t.startswith(("<", "[Request interrupted")) else t


def pair_link(akey):
    return f"cooler://agent?k={wire.key_to_text(akey)}"


def ensure_key(cfg):
    """에이전트 열쇠가 없으면 만들어 설정에 넣는다(저장은 부르는 쪽이)."""
    if not cfg.get("agent_key"):
        cfg["agent_key"] = wire.key_to_text(wire.new_key())
    return wire.key_from_text(cfg["agent_key"])


class AgentError(Exception):
    pass


def _sha256_file(p):
    import hashlib
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


class Session:
    def __init__(self, ag, sid, dir_name, name, seq, resume, model=None, cut=None):
        self.ag, self.sid, self.dir, self.name, self.seq, self.resume = ag, sid, dir_name, name, seq, resume
        self.cut = cut                                  # 되돌리기: 이을 때 대화를 이 기록(uuid)까지만 불러온다. 첫 턴이 끝나면 지운다(그 뒤로는 새 갈래가 끝이다)
        self.model = model or None                      # 폰에서 고른 모델(ag.models 의 v). None = claude 의 기본
        self.model_id = ag.model_id(self.model)         # 지금 쓰는 모델의 진짜 이름(claude-…) — init·done 이 알려 주면 그것
        self.path = ag.where(dir_name)
        self.state = "run"
        self.at = int(time.time() * 1000)               # 마지막으로 쓴 때(열기·이벤트) — 목록의 시각·순서. save_book 이 이것을 적는다
        self.client = self.task = None
        self.said = False                               # 이번 턴에 글을 보냈나(슬래시 명령의 답은 result 에만 온다)
        self.last = ""                                  # 이번 턴의 마지막 글 — done 에 앞부분을 실어 폰 알림에 보인다
        self.rules = set()                              # 「이 세션에서 계속 허용」한 규칙(keep_rule) — 세션이 살아 있는 동안만

    # ── 이벤트 ──────────────────────────────────────────────────────
    async def ev(self, kind, **kw):
        self.seq += 1
        self.at = int(time.time() * 1000)
        e = {"t": "ag_ev", "sid": self.sid, "seq": self.seq, "kind": kind, **kw}
        with open(self.ag.file(self.sid + ".jsonl"), "a", encoding="utf-8") as f:
            f.write(json.dumps(e, ensure_ascii=False) + "\n")
        await self.ag.send(e, hint={"ask": "ask", "done": "done"}.get(kind, ""))

    async def text(self, s):
        self.said = True
        self.last = s
        parts = [s[i:i + TEXT_PART] for i in range(0, len(s), TEXT_PART)]
        for i, p in enumerate(parts):
            await self.ev("text", text=p, part=i, end=i == len(parts) - 1)

    # ── 돌리기 ──────────────────────────────────────────────────────
    def start(self, first):
        self.task = asyncio.create_task(self._main(first))

    async def _main(self, first):
        from claude_agent_sdk import ClaudeAgentOptions, ClaudeSDKClient, HookMatcher
        opts = ClaudeAgentOptions(
            cwd=self.path, cli_path=self.ag.cli, permission_mode="default",
            add_dirs=[self.ag.updir],                   # 폰이 올린 파일(다운로드\꿀메신저)을 묻지 않고 읽게
            model=None if self.model in (None, "default") else self.model,
            resume=self.sid if self.resume else None, session_id=None if self.resume else self.sid,
            resume_session_at=self.cut if self.resume and self.cut else None,
            enable_file_checkpointing=True,             # 되돌리기에서 파일도 그 말 앞으로 돌릴 수 있게(편집 도구로 고친 파일만)
            can_use_tool=self._can_use,
            hooks={"PreToolUse": [HookMatcher(matcher=None, hooks=[self._pre], timeout=self.ag.ask_wait + 30)]},
            max_buffer_size=SDK_BUF,
            stderr=lambda s: None)
        try:
            async with ClaudeSDKClient(opts) as c:
                self.client = c
                await self.ag.learn_models(c)
                if first:
                    await self.ev("you", text=first)
                    await c.query(first)
                else:
                    self.state = "idle"
                async for m in c.receive_messages():
                    await self._on_msg(m)
        except asyncio.CancelledError:
            raise
        except Exception as e:
            self.ag.log(f"에이전트 세션 오류({self.sid[:8]}): {e!r}")
            await self.ev("err", why=f"에이전트가 멈췄습니다 ({type(e).__name__})")
        finally:
            self.client, self.state = None, "off"
            self._deny_all("stop", "세션이 끝났습니다")
            self.ag.save_book()

    async def _on_msg(self, m):
        k = type(m).__name__
        if k == "SystemMessage" and m.subtype == "init":
            self.model_id = m.data.get("model") or self.model_id
            await self.ev("init", cmds=m.data.get("slash_commands") or [], model=m.data.get("model") or "")
        elif k == "AssistantMessage":
            for b in m.content:
                bk = type(b).__name__
                if bk == "TextBlock" and b.text.strip():
                    await self.text(b.text)
                elif bk == "ToolUseBlock":
                    await self.ev("tool", tool=b.name, brief=brief(b.input, BRIEF), tid=b.id)
        elif k == "UserMessage" and isinstance(m.content, list):
            for b in m.content:
                if type(b).__name__ == "ToolResultBlock":
                    await self.ev("tool_end", tid=b.tool_use_id, ok=not b.is_error,
                                  brief=brief(_result_text(b.content), BRIEF))
        elif k == "ResultMessage":
            if not self.said and m.result:
                await self.text(m.result)
            last = (m.result or self.last or "").strip()[:DONE_LAST]
            self.said, self.state, self.cut, self.last = False, "idle", None, ""
            await self.ev("done", ok=not m.is_error, turns=m.num_turns, cost=m.total_cost_usd, last=last, **await self._ctx())
            self.ag.audit(f"{self.sid[:8]} 턴 끝 ok={not m.is_error} turns={m.num_turns}")
            self.ag.save_book()

    async def _ctx(self):
        """지금 모델과 컨텍스트 창을 쓴 비율(%) — 턴이 끝날 때 `done` 에 실어 폰의 입력 줄 아래에 보인다.
        `/context` 가 보여 주는 것과 같은 값이다. 못 얻으면 싣지 않는다(턴은 그대로 끝낸다)."""
        try:
            u = await asyncio.wait_for(self.client.get_context_usage(), 5)
            self.model_id = str(u.get("model") or "") or self.model_id
            return {"ctx": round(float(u["percentage"]), 1), "model": self.model_id}
        except Exception:
            return {}

    async def say(self, text):
        if self.client is None:
            raise AgentError("세션을 여는 중입니다 — 잠시 뒤에 다시 보내 주세요.")
        self.state = "run"
        await self.ev("you", text=text)
        await self.client.query(text)

    # ── 승인 ────────────────────────────────────────────────────────
    async def _pre(self, inp, tool_use_id, ctx):
        tool, args = inp.get("tool_name", ""), inp.get("tool_input") or {}
        verdict, why = judge(tool, args, _norm(self.path, self.path), self.ag.blocked)
        if verdict == "ask":
            rule = keep_rule(tool, args, why)
            if auto_ok(self.ag.perm, tool, why) or (rule and rule in self.rules):
                verdict = "allow"
                self.ag.audit(f"{self.sid[:8]} 자동 허용({self.ag.perm if not rule or rule not in self.rules else '세션 규칙 ' + rule}) {tool} {brief(args, 120)!r}")
            else:
                ok, note = await self.ask_phone(tool, args, why)
                verdict, why = ("allow", "") if ok else ("deny", note)
        elif verdict == "block":
            verdict = "deny"
            self.ag.audit(f"{self.sid[:8]} 차단 {tool}: {why}")
        out = {"hookEventName": "PreToolUse", "permissionDecision": verdict}
        if verdict == "deny":
            out["permissionDecisionReason"] = why
        return {"hookSpecificOutput": out}

    async def _can_use(self, tool, args, ctx):
        """훅이 판정하므로 여기까지 오는 것은 드물다 — 오면 폰에 묻는다."""
        from claude_agent_sdk import PermissionResultAllow, PermissionResultDeny
        ok, note = await self.ask_phone(tool, args, "확인 필요")
        return PermissionResultAllow() if ok else PermissionResultDeny(message=note)

    async def ask_phone(self, tool, args, why):
        ask = secrets.token_hex(8)                      # (sid, ask) 로 묶어 한 번만 — 옛 ag_ok 는 통하지 않는다
        fut = asyncio.get_running_loop().create_future()
        self.ag.asks[(self.sid, ask)] = fut
        self.state = "ask"
        until = int(time.time() * 1000) + self.ag.ask_wait * 1000
        keep = keep_rule(tool, args, why)               # 폰이 「이 세션에서 계속 허용」을 내줄 수 있게(비었으면 내주지 않는다)
        self.ag.keeps[(self.sid, ask)] = keep
        await self.ev("ask", ask=ask, tool=tool, brief=brief(args, ASK_BRIEF), why=why, until=until, keep=keep)
        try:
            allow, by, note = await asyncio.wait_for(fut, self.ag.ask_wait)
        except asyncio.TimeoutError:
            allow, by, note = False, "timeout", "시간 안에 답이 없어 거부했습니다"
        finally:
            self.ag.asks.pop((self.sid, ask), None)
            self.ag.keeps.pop((self.sid, ask), None)
        if self.state == "ask" and not any(s == self.sid for s, _ in self.ag.asks):
            self.state = "run"
        kept = allow and bool(keep) and keep in self.rules
        self.ag.audit(f"{self.sid[:8]} 승인 {tool} → {'허용' if allow else '거부'}({by}){' + 세션 규칙 ' + keep if kept else ''} {brief(args, 120)!r}")
        await self.ev("asked", ask=ask, allow=allow, by=by, keep=keep if kept else "")
        return allow, ("사용자가 거부했습니다" + (f": {note}" if note else "")) if not allow else ""

    def _deny_all(self, by, note):
        for (sid, _), f in list(self.ag.asks.items()):
            if sid == self.sid and not f.done():
                f.set_result((False, by, note))

    async def stop(self):
        self._deny_all("stop", "사용자가 세션을 멈췄습니다")
        c = self.client
        if c is not None:
            try:
                await asyncio.wait_for(c.interrupt(), 5)
            except Exception:
                pass
        if self.task is not None and not self.task.done():
            self.task.cancel()
            try:
                await self.task
            except BaseException:
                pass
        self.state = "off"


class Agent:
    """에이전트 세션들. say 는 바깥 봉투에 넣어 보낼 dict 를 받는 async 함수(bridge._say)."""

    def __init__(self, akey, root, say, base, cli_path=None, blocked=(), log=print, ask_wait=ASK_WAIT):
        self.enc = wire.ag_key(akey)
        # 폰은 이 폴더와 그 아래만 고른다 — 폰이 보내는 것은 여기서 본 상대 경로(세션 기록의 dir 도 그것)
        self.root = os.path.realpath(root or default_root())
        self.root_n = os.path.normcase(self.root)
        self._say, self.base, self.log, self.ask_wait = say, base, log, ask_wait
        self.cli = cli_path or shutil.which("claude")
        self.blocked = [_norm(b, "/") for b in list(default_blocked()) + list(blocked) if b]
        os.makedirs(base, exist_ok=True)
        self.live = {}                                  # sid → Session
        self.asks = {}                                  # (sid, ask) → Future
        self.keeps = {}                                 # (sid, ask) → 그 승인 요청의 keep_rule
        saved = self._load("perm.json", {})
        mode = saved.get("mode") if isinstance(saved, dict) else None
        self.perm = mode if mode in PERMS else "ask"    # 승인 방식 — 폰에서 바꾸고 PC 에 남는다
        self.book = self._load("sessions.json", {})     # sid → {"dir","name","seq","at","model"}
        self._fix_at()
        self.models = self._load("models.json", [])     # 고를 수 있는 모델 [{"v","n","id","more"}] — claude 가 알려 준 것
        self.seen = self._load("seen.json", {})         # 속 id → ts
        self.updir = upload_dir()                       # 폰이 올린 파일을 두는 곳
        os.makedirs(self.updir, exist_ok=True)
        self.ups = {}                                   # 올리는 중인 파일: 번호 → {"path","tmp","size","got","at"}
        self.fx_sha = {}                                # 폰이 받는 PC 파일의 SHA-256: (경로, 크기, 고친 때) → 16진수
        self.atts = {}                                  # 쪽지 첨부 표(ag_att): 표 → {"paths","at"} — 발송 요청이 한 번 쓴다

    # ── 파일 ────────────────────────────────────────────────────────
    def file(self, name):
        return os.path.join(self.base, name)

    def _load(self, name, fallback):
        try:
            with open(self.file(name), encoding="utf-8") as f:
                return json.load(f)
        except (OSError, ValueError):
            return fallback

    def _save(self, name, data):
        tmp = self.file(name) + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False)
        os.replace(tmp, self.file(name))

    def last_seq(self, sid):
        """이벤트 기록 파일의 마지막 seq(없으면 0)."""
        last = 0
        try:
            with open(self.file(sid + ".jsonl"), encoding="utf-8") as f:
                for line in f:
                    try:
                        last = max(last, int(json.loads(line).get("seq") or 0))
                    except (ValueError, AttributeError, TypeError):
                        pass
        except OSError:
            pass
        return last

    def _fix_at(self):
        """예전 꿀PC 는 save_book 때마다 열려 있던 세션 모두의 at 을 「지금」으로 적었다(끌 때 모두 같은 시각이 됐다).
        이벤트 기록 파일이 마지막으로 바뀐 때보다 늦게 적힌 at 은 그 때로 되돌린다."""
        for sid, b in self.book.items():
            try:
                t = int(os.path.getmtime(self.file(sid + ".jsonl")) * 1000)
            except OSError:
                continue
            if b.get("at", 0) > t + 60_000:
                b["at"] = t

    def save_book(self):
        for sid, s in self.live.items():
            self.book[sid] = {"dir": s.dir, "name": s.name, "seq": s.seq, "at": s.at, "model": s.model}
            if s.cut:
                self.book[sid]["cut"] = s.cut
        self._save("sessions.json", self.book)

    def audit(self, line):
        with open(self.file("audit.log"), "a", encoding="utf-8") as f:
            f.write(time.strftime("%Y-%m-%d %H:%M:%S ") + line + "\n")

    # ── 보내기 ──────────────────────────────────────────────────────
    async def send(self, obj, hint=""):
        await self._say({"t": "ag", "box": wire.seal_ag(self.enc, wire.AG_PC, obj), "hint": hint})

    # ── 폴더 ────────────────────────────────────────────────────────
    def _blocked(self, p):
        n = os.path.normcase(os.path.realpath(p))
        return any(_inside(n, b) for b in self.blocked)

    def where(self, rel):
        """폰이 보낸 폴더(기본 폴더에서 본 상대 경로, "" = 기본 폴더) → 실제 경로. 링크·정션은 따라간 실제 자리로 본다.
        기본 폴더 밖·막아 둔 곳·없는 폴더는 AgentError."""
        rel = _rel(rel)
        if ":" in rel or any(p in (".", "..") for p in rel.split("/")):
            raise AgentError("기본 폴더 안의 폴더만 고를 수 있습니다.")
        p = os.path.realpath(os.path.join(self.root, *rel.split("/"))) if rel else self.root
        if not _inside(os.path.normcase(p), self.root_n):
            raise AgentError("기본 폴더 안의 폴더만 고를 수 있습니다.")
        if self._blocked(p):
            raise AgentError("막아 둔 폴더입니다.")
        if not os.path.isdir(p):
            raise AgentError(f"PC 에 없는 폴더입니다: {rel or '(기본 폴더)'}")
        return p

    async def _do_ag_ls(self, req):
        """폴더 고르기: 그 폴더 바로 아래의 폴더 이름들. 숨김·시스템 폴더와 막아 둔 곳은 빼고 준다."""
        rel = _rel(req.get("dir"))
        p = self.where(rel)
        subs = []
        try:
            with os.scandir(p) as it:
                for e in it:
                    # 윈도에서는 scandir 가 속성을 함께 주므로 stat(follow_symlinks=False) 는 디스크를 다시 읽지 않는다
                    try:
                        if e.name.startswith((".", "$")) or not e.is_dir():
                            continue
                        attr = getattr(e.stat(follow_symlinks=False), "st_file_attributes", 0)
                    except OSError:
                        continue
                    if attr & 6:                        # 숨김·시스템
                        continue
                    # 링크·정션(0x400)만 실제 자리를 따라가 본다 — 폴더마다 realpath 를 부르면 느리다(OneDrive 바탕화면)
                    if attr & 0x400 or e.is_symlink():
                        if self._blocked(e.path):
                            continue
                    elif any(_inside(os.path.normcase(e.path), b) for b in self.blocked):
                        continue
                    subs.append(e.name)
        except OSError:
            raise AgentError("폴더를 읽지 못했습니다.")
        subs.sort(key=str.lower)
        return {"t": "ag_ls", "dir": rel, "subs": subs[:500]}

    @staticmethod
    def _dir_name(x):
        """폰이 보낸 새 폴더 이름. 못 쓰는 이름이면 고치지 않고 거절한다(폰에서 고쳐 다시 보내게)."""
        name = str(x or "").strip()
        if not name or name in (".", "..") or UP_BAD.search(name) or name.rstrip(". ") != name:
            raise AgentError('폴더 이름에 쓸 수 없는 글자가 있습니다( \\ / : * ? " < > | 와 끝의 점·빈칸).')
        if name.split(".")[0].upper() in UP_RESERVED:
            raise AgentError("윈도에서 쓸 수 없는 이름입니다.")
        if name.startswith((".", "$")):
            raise AgentError("점·$ 로 시작하는 폴더는 목록에 보이지 않아 만들지 않습니다.")
        if len(name) > 100:
            raise AgentError("폴더 이름이 너무 깁니다.")
        return name

    async def _do_ag_mkdir(self, req):
        """새 폴더: dir(기본 폴더에서 본 상대 경로) 바로 아래에 name 을 만들고, 그 폴더의 목록을 다시 준다."""
        rel = _rel(req.get("dir"))
        name = self._dir_name(req.get("name"))
        p = os.path.join(self.where(rel), name)
        if os.path.exists(p):
            raise AgentError("같은 이름이 이미 있습니다.")
        try:
            os.mkdir(p)
        except OSError:
            raise AgentError("폴더를 만들지 못했습니다.")
        out = await self._do_ag_ls({"dir": rel})
        out["made"] = name
        return out

    async def _do_ag_mvdir(self, req):
        """폴더 이름 바꾸기: dir 아래의 from → to. 세션이 쓰는 폴더(그 안쪽 포함)는 바꾸지 않는다 — 이어 열 자리가 없어진다."""
        rel = _rel(req.get("dir"))
        old = self._dir_name(req.get("from"))
        new = self._dir_name(req.get("to"))
        base = self.where(rel)
        src = self.where(f"{rel}/{old}" if rel else old)
        moved = _rel(f"{rel}/{old}" if rel else old).lower()
        used = [_rel(b.get("dir")).lower() for b in self.book.values()] + [_rel(s.dir).lower() for s in self.live.values()]
        if any(d == moved or d.startswith(moved + "/") for d in used):
            raise AgentError("세션이 쓰고 있는 폴더라 이름을 바꿀 수 없습니다. 그 세션을 지운 뒤 바꿔 주세요.")
        dst = os.path.join(base, new)
        if os.path.exists(dst) and os.path.normcase(dst) != os.path.normcase(src):
            raise AgentError("같은 이름이 이미 있습니다.")
        try:
            os.rename(src, dst)
        except OSError:
            raise AgentError("이름을 바꾸지 못했습니다(다른 프로그램이 그 폴더를 쓰고 있을 수 있습니다).")
        out = await self._do_ag_ls({"dir": rel})
        out["made"] = new
        return out

    # ── PC 파일 탐색(폰의 「PC 파일」 화면) ─────────────────────────
    def _entries(self, p):
        """폴더 p 바로 아래의 (폴더들, 파일들) — 각각 (DirEntry, stat). 숨김·시스템·점/$ 로 시작하는 것과 막아 둔 곳은 뺀다."""
        dirs, files = [], []
        with os.scandir(p) as it:
            for e in it:
                try:
                    if e.name.startswith((".", "$")):
                        continue
                    st = e.stat(follow_symlinks=False)
                    attr = getattr(st, "st_file_attributes", 0)
                    if attr & 6:                        # 숨김·시스템
                        continue
                    link = bool(attr & 0x400) or e.is_symlink()
                    if link:
                        if self._blocked(e.path):
                            continue
                    elif any(_inside(os.path.normcase(e.path), b) for b in self.blocked):
                        continue
                    if e.is_dir():
                        dirs.append((e, st))
                    elif e.is_file():
                        files.append((e, e.stat() if link else st))
                except OSError:
                    continue
        return dirs, files

    @staticmethod
    def _fit(rows):
        """목록을 답 하나에 들어갈 만큼만(FX_BYTES). → (실을 것, 잘랐나)"""
        out, size = [], 0
        for r in rows:
            size += len(json.dumps(r, ensure_ascii=False).encode("utf-8")) + 1
            if size > FX_BYTES:
                return out, True
            out.append(r)
        return out, False

    async def _do_fx_ls(self, req):
        """폴더 하나의 폴더들(이름·고친 때)과 파일들(이름·크기·고친 때). 고친 때는 밀리초. 정렬은 폰이 한다."""
        rel = _rel(req.get("dir"))
        p = self.where(rel)
        try:
            dirs, files = await asyncio.to_thread(self._entries, p)
        except OSError:
            raise AgentError("폴더를 읽지 못했습니다.")
        d = [{"n": e.name, "m": int(st.st_mtime * 1000)} for e, st in sorted(dirs, key=lambda x: x[0].name.lower())]
        f = [{"n": e.name, "s": st.st_size, "m": int(st.st_mtime * 1000)} for e, st in sorted(files, key=lambda x: x[0].name.lower())]
        d, cut1 = self._fit(d)
        f, cut2 = self._fit(f)
        return {"t": "fx_ls", "dir": rel, "dirs": d, "files": f, "cut": cut1 or cut2}

    def _find(self, top, rel, q):
        """top(상대 경로 rel) 아래를 넓이 우선으로 돌며 이름에 q 가 든 폴더·파일. 링크·정션 안으로는 들어가지 않는다(돌고 도는 것 막기)."""
        dirs, files, todo = [], [], [(top, rel)]
        until = time.monotonic() + FX_FIND_SEC
        cut = False
        while todo:
            if time.monotonic() > until or len(dirs) + len(files) >= FX_FIND:
                cut = True
                break
            p, r = todo.pop(0)
            try:
                ds, fs = self._entries(p)
            except OSError:
                continue
            for e, st in ds:
                if q in e.name.lower():
                    dirs.append({"p": r, "n": e.name, "m": int(st.st_mtime * 1000)})
                if not getattr(st, "st_file_attributes", 0) & 0x400 and not e.is_symlink():
                    todo.append((e.path, f"{r}/{e.name}" if r else e.name))
            for e, st in fs:
                if q in e.name.lower():
                    files.append({"p": r, "n": e.name, "s": st.st_size, "m": int(st.st_mtime * 1000)})
        return dirs[:FX_FIND], files[:FX_FIND], cut

    async def _do_fx_find(self, req):
        """하위 폴더까지 이름으로 찾기. 찾은 것마다 p = 그것이 든 폴더(기본 폴더에서 본 상대 경로)."""
        rel = _rel(req.get("dir"))
        q = str(req.get("q") or "").strip().lower()
        if not q:
            raise AgentError("찾을 말을 넣어 주세요.")
        p = self.where(rel)
        dirs, files, cut = await asyncio.to_thread(self._find, p, rel, q)
        dirs, c1 = self._fit(dirs)
        files, c2 = self._fit(files)
        return {"t": "fx_find", "dir": rel, "q": q, "dirs": dirs, "files": files, "cut": cut or c1 or c2}

    def _fx_path(self, req):
        """폰이 말한 파일(dir + name) → 실제 경로. 기본 폴더 밖·막아 둔 곳·숨긴 파일·없는 파일은 AgentError."""
        name = str(req.get("name") or "")
        if not name or name in (".", "..") or any(c in name for c in '/\\:') or name.startswith((".", "$")):
            raise AgentError("파일 이름이 맞지 않습니다.")
        p = os.path.join(self.where(req.get("dir")), name)
        real = os.path.normcase(os.path.realpath(p))
        if not _inside(real, self.root_n) or self._blocked(p) or not os.path.isfile(p):
            raise AgentError("PC 에 없는 파일입니다.")
        if getattr(os.stat(p), "st_file_attributes", 0) & 6:
            raise AgentError("숨긴 파일은 받을 수 없습니다.")
        return p

    async def _do_fx_info(self, req):
        """받기 시작: 크기·SHA-256. 50MB 넘으면 거절. 같은 파일(경로·크기·고친 때)의 SHA-256 은 기억해 둔다."""
        p = self._fx_path(req)
        st = os.stat(p)
        if st.st_size > FX_MAX:
            raise AgentError(f"{FX_MAX // (1024 * 1024)}MB 가 넘는 파일은 폰으로 받을 수 없습니다.")
        k = (os.path.normcase(p), st.st_size, st.st_mtime_ns)
        sha = self.fx_sha.get(k)
        if sha is None:
            try:
                sha = await asyncio.to_thread(_sha256_file, p)
            except OSError:
                raise AgentError("파일을 읽지 못했습니다(다른 프로그램이 쓰고 있을 수 있습니다).")
            if len(self.fx_sha) > 200:
                self.fx_sha.clear()
            self.fx_sha[k] = sha
        self.audit(f"파일 내줌 시작 {os.path.basename(p)!r} {st.st_size}B")
        return {"t": "fx_info", "name": os.path.basename(p), "size": st.st_size, "m": int(st.st_mtime * 1000), "sha256": sha, "part": FX_PART}

    async def _do_fx_get(self, req):
        """조각 하나: off 부터 FX_PART 바이트."""
        p = self._fx_path(req)
        try:
            off = int(req.get("off"))
        except (TypeError, ValueError):
            raise AgentError("파일 위치가 맞지 않습니다.")
        size = os.path.getsize(p)
        if not 0 <= off < size or size > FX_MAX:
            raise AgentError("파일 위치가 맞지 않습니다.")

        def read():
            with open(p, "rb") as f:
                f.seek(off)
                return f.read(FX_PART)
        try:
            data = await asyncio.to_thread(read)
        except OSError:
            raise AgentError("파일을 읽지 못했습니다(다른 프로그램이 쓰고 있을 수 있습니다).")
        return {"t": "fx_part", "off": off, "data": base64.b64encode(data).decode("ascii"), "end": off + len(data) >= size}

    # ── 파일 올리기(폰 → 다운로드\꿀메신저) ─────────────────────────
    def _drop_stale(self):
        now = time.time()
        for up, u in list(self.ups.items()):
            if now - u["at"] > UP_IDLE:
                self.ups.pop(up, None)
                try:
                    os.remove(u["tmp"])
                except OSError:
                    pass

    def _free_path(self, name):
        """그 이름이 이미 있으면(올리는 중인 것 포함) 「이름 (2).확장자」 꼴로 비켜 간다."""
        stem, ext = os.path.splitext(name)
        taken = {os.path.normcase(u["path"]) for u in self.ups.values()}
        for i in range(1, 1000):
            p = os.path.join(self.updir, name if i == 1 else f"{stem} ({i}){ext}")
            if os.path.normcase(p) not in taken and not os.path.exists(p) and not os.path.exists(p + ".part"):
                return p
        raise AgentError("같은 이름의 파일이 너무 많습니다.")

    async def _do_ag_up(self, req):
        """올리기 시작: 이름·크기를 받아 놓을 자리를 정하고 번호와 실제 경로를 돌려준다. 0바이트면 바로 만든다."""
        self._drop_stale()
        try:
            size = int(req.get("size"))
        except (TypeError, ValueError):
            raise AgentError("파일 크기를 모릅니다.")
        if size < 0 or size > UP_MAX:
            raise AgentError(f"{UP_MAX // (1024 * 1024)}MB 까지만 보낼 수 있습니다.")
        os.makedirs(self.updir, exist_ok=True)
        path = self._free_path(safe_name(req.get("name")))
        if size == 0:
            open(path, "wb").close()
            self.audit(f"파일 받음 {os.path.basename(path)!r} 0B")
            return {"t": "ag_up", "up": "", "path": path, "end": True}
        up = secrets.token_hex(8)
        open(path + ".part", "wb").close()
        self.ups[up] = {"path": path, "tmp": path + ".part", "size": size, "got": 0, "at": time.time()}
        return {"t": "ag_up", "up": up, "path": path, "part": UP_PART, "end": False}

    async def _do_ag_put(self, req):
        """조각 하나. 받은 데 바로 이어지는 것만 받는다. 마지막 조각이면 .part 를 떼어 제 이름으로 둔다."""
        up = str(req.get("up") or "")
        u = self.ups.get(up)
        if u is None:
            raise AgentError("끊긴 올리기입니다 — 다시 보내 주세요.")
        try:
            off, data = int(req.get("off")), base64.b64decode(str(req.get("data") or ""), validate=True)
        except (TypeError, ValueError):
            raise AgentError("조각이 맞지 않습니다.")
        if off != u["got"] or not data or len(data) > UP_PART or off + len(data) > u["size"]:
            raise AgentError("조각이 맞지 않습니다.")
        with open(u["tmp"], "ab") as f:
            f.write(data)
        u["got"] += len(data)
        u["at"] = time.time()
        end = u["got"] == u["size"]
        if end:
            self.ups.pop(up, None)
            os.replace(u["tmp"], u["path"])
            self.audit(f"파일 받음 {os.path.basename(u['path'])!r} {u['size']}B")
        return {"t": "ag_put", "up": up, "got": u["got"], "end": end}

    async def _do_ag_up_cancel(self, req):
        u = self.ups.pop(str(req.get("up") or ""), None)
        if u:
            try:
                os.remove(u["tmp"])
            except OSError:
                pass
        return None

    # ── 쪽지 첨부(폰의 쓰기 화면) ───────────────────────────────────
    async def _do_ag_att(self, req):
        """쪽지에 붙일 파일들을 표 하나로 묶는다. 파일은 PC 파일({"dir","name"} — 기본 폴더 안)이나
        방금 폰이 올린 것({"up": ag_up 이 준 경로} — 다운로드\\꿀메신저 안)만. 발송 요청(K 봉투)에는 경로 대신 이 표만 실린다
        → 연동 열쇠만 가진 쪽은 PC 파일을 고를 수 없다."""
        rows = req.get("files")
        if not isinstance(rows, list) or not rows:
            raise AgentError("붙일 파일이 없습니다.")
        if len(rows) > ATT_N:
            raise AgentError(f"파일은 {ATT_N}개까지 붙일 수 있습니다.")
        paths, total = [], 0
        for r in rows:
            if not isinstance(r, dict):
                raise AgentError("붙일 파일이 맞지 않습니다.")
            if "up" in r:
                p = os.path.realpath(str(r.get("up") or ""))
                if not _inside(os.path.normcase(p), os.path.normcase(os.path.realpath(self.updir))) or not os.path.isfile(p):
                    raise AgentError("폰에서 올린 파일을 PC 에서 찾지 못했습니다.")
            else:
                p = self._fx_path(r)
            total += os.path.getsize(p)
            paths.append(p)
        if total > ATT_MAX:
            raise AgentError(f"붙이는 파일은 합쳐서 {ATT_MAX // (1024 * 1024)}MB 까지입니다.")
        now = time.time()
        self.atts = {k: v for k, v in self.atts.items() if now - v["at"] < ATT_TTL}
        att = secrets.token_hex(16)
        self.atts[att] = {"paths": paths, "at": now}
        self.audit(f"쪽지 첨부 {len(paths)}개 {total}B: " + ", ".join(repr(os.path.basename(p)) for p in paths)[:300])
        return {"t": "ag_att", "att": att, "n": len(paths), "size": total}

    def take_att(self, att):
        """발송 요청이 실어 온 첨부 표 → 파일 경로들. 한 번 쓰면 없어진다. 없거나 지난 표는 AgentError."""
        a = self.atts.pop(str(att or ""), None)
        if a is None or time.time() - a["at"] > ATT_TTL:
            raise AgentError("첨부 표가 없거나 지났습니다 — 다시 보내 주세요.")
        return list(a["paths"])

    def sessions(self):
        rows = []
        for sid, b in self.book.items():
            s = self.live.get(sid)
            rows.append({"sid": sid, "dir": b["dir"], "name": b["name"], "state": s.state if s else "off",
                         "seq": s.seq if s else b["seq"], "at": b["at"],
                         "model": s.model_id if s else self.model_id(b.get("model"))})
        rows.sort(key=lambda r: -r["at"])
        recent = list(dict.fromkeys(r["dir"] for r in rows))[:8]      # 최근에 쓴 폴더(폰의 새 세션 줄에 먼저 보인다)
        return {"t": "ag_sessions", "root": os.path.basename(self.root) or self.root, "recent": recent,
                "list": rows[:50], "models": self.models, "perm": self.perm}

    # ── 모델 ────────────────────────────────────────────────────────
    def model_id(self, v):
        """고른 값(v) → 진짜 모델 이름. 모르면 그대로, 고르지 않았으면 ''."""
        return next((m["id"] for m in self.models if m["v"] == v and m["id"]), "" if v in (None, "default") else v)

    async def learn_models(self, client):
        """claude 가 알려 주는 「고를 수 있는 모델」을 받아 둔다(세션을 열 때마다). 바뀌었으면 폰에도 알린다."""
        try:
            info = await asyncio.wait_for(client.get_server_info(), 5) or {}
            rows = [{"v": str(m["value"]), "n": str(m.get("displayName") or m["value"]), "id": str(m.get("resolvedModel") or ""),
                     "more": bool(m.get("overflow"))} for m in info.get("models") or [] if m.get("value")]
        except Exception:
            return
        if rows and rows != self.models:
            self.models = rows
            self._save("models.json", rows)
            await self.send(self.sessions())

    # ── 받기 ────────────────────────────────────────────────────────
    async def take(self, box):
        """바깥 봉투의 box(속봉투)를 받는다. 곧바로 돌아간다 — 일은 따로 태스크에서."""
        try:
            req = wire.open_ag(self.enc, wire.AG_PHONE, box)
            rid, kind, ts = str(req["id"]), str(req["t"]), int(req["ts"])
        except (ValueError, KeyError, TypeError):
            raise ValueError("에이전트 열쇠가 맞지 않습니다 — 에이전트 연동을 다시 해 주세요.")
        now = time.time() * 1000
        if rid in self.seen:
            return                                      # 이미 한 명령 — 다시 하지 않는다(답도 없다)
        if abs(now - ts) > TS_WINDOW_MS:
            await self.send({"t": "err", "re": rid, "why": "시각이 맞지 않습니다 (폰과 PC의 시계 확인)."})
            return
        self.seen = {k: v for k, v in self.seen.items() if now - v < 2 * TS_WINDOW_MS}
        self.seen[rid] = ts
        self._save("seen.json", self.seen)              # 디스크 먼저 — 다시 켠 직후에도 막힌다
        asyncio.create_task(self._run(rid, kind, req))

    async def _run(self, rid, kind, req):
        if kind in ("ag_mkdir", "ag_mvdir"):
            self.audit(f"요청 {kind} dir={_rel(req.get('dir'))!r} {brief(str(req.get('name') or req.get('from') or ''), 100)!r}"
                       f"{' → ' + repr(brief(str(req.get('to') or ''), 100)) if kind == 'ag_mvdir' else ''}")
        elif kind in ("fx_ls", "fx_find"):
            self.audit(f"요청 {kind} dir={_rel(req.get('dir'))!r} {brief(str(req.get('q') or ''), 100)!r}")
        elif kind in ("fx_info", "fx_get"):             # 파일 내주기는 _do_fx_info 가 시작만 적는다(조각마다 적으면 넘친다)
            pass
        elif kind != "ag_put":                          # 조각마다 적으면 기록이 넘친다 — 올리기는 시작과 끝만(_do_ag_up·_do_ag_put)
            self.audit(f"요청 {kind} sid={str(req.get('sid', ''))[:8]} {brief(str(req.get('text', '')), 200)!r}"
                       if kind in ("ag_new", "ag_say") else f"요청 {kind} sid={str(req.get('sid', ''))[:8]}")
        try:
            handler = getattr(self, "_do_" + kind, None)
            if handler is None:
                raise AgentError(f"모르는 요청: {kind}")
            ans = await handler(req)
        except AgentError as e:
            ans = {"t": "err", "why": str(e)}
        except Exception as e:
            self.log(f"에이전트 요청 처리 중 오류({kind}): {e!r}")
            ans = {"t": "err", "why": f"PC 쪽 오류 ({type(e).__name__})"}
        if ans is not None:
            ans["re"] = rid
            await self.send(ans)

    async def _do_ag_list(self, req):
        return self.sessions()

    async def _do_ag_new(self, req):
        d, text, old = _rel(req.get("dir")), str(req.get("text") or ""), req.get("resume")
        model = self._model_ok(req.get("model"))
        self.where(d)                                   # 기본 폴더 안인가·막아 둔 곳인가·있는가
        if not self.cli:
            raise AgentError("이 PC 에서 claude 를 찾지 못했습니다(Claude Code 설치 확인).")
        # 같은 폴더(또는 위아래로 겹치는 폴더)에서 세션 여럿이 함께 돌아도 막지 않는다 — Claude Code 도 막지 않는다
        if old and (cur := self.live.get(old)) is not None and cur.state != "off":
            raise AgentError("이미 열려 있는 세션입니다.")
        if old:
            b = self.book.get(old)
            if b is None or _rel(b["dir"]) != d:
                raise AgentError("이어 갈 세션을 찾지 못했습니다.")
            # 꿀메신저PC 가 턴 도중에 꺼지면 sessions.json 의 seq 가 낡는다 — 그대로 이으면 폰이 가진 번호를 다시 써서 폰이 버린다
            s = Session(self, old, d, b["name"], max(b["seq"], self.last_seq(old)), resume=True, model=model or b.get("model"), cut=b.get("cut"))
        else:
            if not text.strip():
                raise AgentError("첫 말을 적어 주세요.")
            s = Session(self, str(uuid.uuid4()), d, text.strip().splitlines()[0][:30], 0, resume=False, model=model)
        self.live[s.sid] = s
        self.save_book()
        s.start(text)
        return {**self.sessions(), "made": s.sid}      # 폰이 방금 연 세션으로 옮겨 간다(한 폴더에 세션이 여럿일 수 있다)

    async def _do_ag_say(self, req):
        sid, text = str(req.get("sid", "")), str(req.get("text") or "")
        s = self.live.get(sid)
        if s is None or s.state == "off":
            # 멈춘 세션(정지를 눌렀거나 꿀메신저PC 를 다시 켰다)에 말을 걸면 그 대화를 이어서 연다 — 폰에서 따로 「이어 가기」를 누르지 않는다
            b = self.book.get(sid)
            if b is None:
                raise AgentError("그 세션을 찾지 못했습니다.")
            return await self._do_ag_new({"dir": b["dir"], "resume": sid, "text": text})
        await s.say(text)
        return None                                     # 답은 ag_ev 로

    def _model_ok(self, v):
        v = str(v or "")
        if v and self.models and v not in [m["v"] for m in self.models]:
            raise AgentError("고를 수 없는 모델입니다.")
        return v or None

    async def _do_ag_model(self, req):
        """모델 바꾸기. 열려 있는 세션은 그 자리에서 바꾸고(다음 턴부터), 멈춘 세션은 적어 두었다가 이어 열 때 쓴다."""
        sid, v = str(req.get("sid", "")), self._model_ok(req.get("model"))
        if v is None:
            raise AgentError("모델을 골라 주세요.")
        s = self.live.get(sid)
        if s is not None and s.state != "off":
            if s.client is None:
                raise AgentError("세션을 여는 중입니다 — 잠시 뒤에 다시 골라 주세요.")
            await s.client.set_model(None if v == "default" else v)
            s.model, s.model_id = v, self.model_id(v) or s.model_id
            await s.ev("model", model=s.model_id)
        else:
            b = self.book.get(sid)
            if b is None:
                raise AgentError("그 세션을 찾지 못했습니다.")
            b["model"] = v
            if s is not None:
                s.model, s.model_id = v, self.model_id(v)
        self.audit(f"{sid[:8]} 모델 → {v}")
        self.save_book()
        return self.sessions()

    async def _do_ag_ok(self, req):
        f = self.asks.get((str(req.get("sid", "")), str(req.get("ask", ""))))
        if f is None or f.done():
            raise AgentError("이미 끝난 권한 요청입니다.")
        sid, ask, allow = str(req.get("sid", "")), str(req.get("ask", "")), bool(req.get("allow"))
        keep = self.keeps.get((sid, ask))
        f.set_result((allow, "phone", str(req.get("why") or "")))
        if allow and req.get("always") and keep and sid in self.live:      # 「이 세션에서 계속 허용」
            self.live[sid].rules.add(keep)
            for (s2, a2), f2 in list(self.asks.items()):                   # 같은 규칙으로 함께 기다리던 것도 허용
                if s2 == sid and self.keeps.get((s2, a2)) == keep and not f2.done():
                    f2.set_result((True, "phone", ""))
        return None                                     # 답은 ag_ev(asked) 로

    async def _do_ag_perm(self, req):
        """승인 방식 바꾸기(PERMS). PC 에 하나 — 모든 세션에 곧바로 먹는다."""
        mode = str(req.get("mode") or "")
        if mode not in PERMS:
            raise AgentError("모르는 권한 모드입니다.")
        self.perm = mode
        self._save("perm.json", {"mode": mode})
        self.audit(f"승인 방식 → {mode}")
        return self.sessions()

    async def _do_ag_stop(self, req):
        sid = str(req.get("sid", ""))
        targets = list(self.live.values()) if sid == "*" else [s for s in [self.live.get(sid)] if s]
        for s in targets:
            await s.stop()
        self.audit(f"정지 {'전부' if sid == '*' else sid[:8]} ({len(targets)}개)")
        self.save_book()
        return self.sessions()

    async def _do_ag_name(self, req):
        """세션 이름 바꾸기(폰의 머리띠·목록에 보이는 이름일 뿐이다)."""
        sid, name = str(req.get("sid", "")), " ".join(str(req.get("name") or "").split())[:60]
        if sid not in self.book:
            raise AgentError("그 세션을 찾지 못했습니다.")
        if not name:
            raise AgentError("이름을 적어 주세요.")
        self.book[sid]["name"] = name
        if sid in self.live:
            self.live[sid].name = name
        self._save("sessions.json", self.book)          # save_book 은 「마지막으로 쓴 때」도 고친다 — 이름만 바꾼 것으로 순서가 바뀌면 안 된다
        return self.sessions()

    async def _do_ag_del(self, req):
        """세션 지우기: 돌고 있으면 멈추고, 목록과 이벤트 기록에서 뺀다. claude 가 제 폴더에 둔 대화 기록은 건드리지 않는다."""
        sid = str(req.get("sid", ""))
        if sid not in self.book:                        # 목록에 있는 것만 — 받은 글자를 파일 이름으로 쓰지 않는다
            raise AgentError("그 세션을 찾지 못했습니다.")
        s = self.live.pop(sid, None)
        if s is not None:
            await s.stop()
        del self.book[sid]
        try:
            os.remove(self.file(sid + ".jsonl"))
        except OSError:
            pass
        self.audit(f"지움 {sid[:8]}")
        self.save_book()
        return self.sessions()

    def _events(self, sid):
        """세션의 이벤트 기록 전부(seq 순). ponytail: 파일은 자르지 않고 통째로 읽는다. 커지면 돌려 쓰기"""
        evs = []
        try:
            with open(self.file(sid + ".jsonl"), encoding="utf-8") as f:
                for line in f:
                    try:
                        e = json.loads(line)
                    except ValueError:
                        continue
                    if isinstance(e, dict) and isinstance(e.get("seq"), int):
                        evs.append(e)
        except (OSError, ValueError):
            pass
        return evs

    async def _do_ag_rewind(self, req):
        """되돌리기: 폰이 고른 내 말(you 이벤트의 seq) 바로 앞까지만 남기고 같은 세션을 잇는다.
        claude 의 대화 기록에서 그 말을 찾아 그 앞 기록의 uuid 를 cut 으로 적어 두면, 다음에 말을 보내 이어 열 때 거기까지만 불러온다
        (resume_session_at — 세션 번호는 그대로다). 이벤트 기록은 지우지 않고 rewind 이벤트(to = 고른 말의 seq)를 붙인다 —
        폰은 to 부터 그 rewind 까지를 감춘다. 고른 말의 글은 답에 실어 폰이 입력 줄에 다시 넣는다.
        what: "chat"(대화만, 기본) · "code"(파일만 — 대화는 그대로) · "both"(둘 다). 파일은 그 말을 보내기 직전 상태로 돌린다
        (claude 의 파일 체크포인트 — 편집 도구로 고친 파일만, 셸 명령으로 바꾼 것은 못 돌린다). 파일을 먼저 돌리고, 실패하면 대화도 건드리지 않는다."""
        sid, seq = str(req.get("sid", "")), int(req.get("seq") or 0)
        what = str(req.get("what") or "chat")
        if what not in ("chat", "code", "both"):
            raise AgentError("되돌릴 것을 알 수 없습니다.")
        b = self.book.get(sid)
        if b is None:
            raise AgentError("그 세션을 찾지 못했습니다.")
        s = self.live.get(sid)
        if s is not None and s.state not in ("idle", "off"):
            raise AgentError("일하는 중에는 되돌릴 수 없습니다 — 끝나거나 정지한 뒤에 해 주세요.")
        evs = self._events(sid)
        you = [e for e in visible(evs) if e.get("kind") == "you"]
        i = next((k for k, e in enumerate(you) if e["seq"] == seq), None)
        if i is None:
            raise AgentError("되돌릴 말을 찾지 못했습니다.")
        text = str(you[i].get("text") or "").strip()
        later = sum(1 for e in you[i + 1:] if str(e.get("text") or "").strip() == text)    # 같은 글을 뒤에 또 보냈으면 그만큼 끝에서 건너뛴다
        from claude_agent_sdk import get_session_messages
        msgs = await asyncio.to_thread(get_session_messages, sid, self.where(b["dir"]))
        hits = [k for k, m in enumerate(msgs) if prompt_text(m) == text]
        if len(hits) <= later:
            raise AgentError("그 시점의 대화를 찾지 못했습니다 (압축하기 전의 말은 되돌릴 수 없습니다).")
        k = hits[-1 - later]
        if k == 0 and what != "code":
            raise AgentError("첫 말로는 되돌릴 수 없습니다 — 새 세션을 열어 주세요.")
        if s is not None:                               # 쉬고 있는 세션은 닫는다 — 다음 말이 (cut 에서) 다시 연다
            await s.stop()
            self.save_book()                            # save_book 은 book 의 줄을 새 dict 로 갈아 끼운다 — 다시 잡는다
            self.live.pop(sid, None)
            b = self.book[sid]
        if what in ("code", "both"):
            await self._rewind_files(sid, b["dir"], msgs[k].uuid)
            if what == "code":
                self.audit(f"{sid[:8]} 파일 되돌림 → seq {seq} 앞 ({brief(text, 80)!r})")
                await self.send(self.sessions())
                return {"t": "ag_rewound", "sid": sid, "text": "", "what": what}
        n = max(b["seq"], self.last_seq(sid)) + 1
        e = {"t": "ag_ev", "sid": sid, "seq": n, "kind": "rewind", "to": seq, "text": text}
        with open(self.file(sid + ".jsonl"), "a", encoding="utf-8") as f:
            f.write(json.dumps(e, ensure_ascii=False) + "\n")
        b.update(seq=n, cut=msgs[k - 1].uuid)
        self._save("sessions.json", self.book)
        self.audit(f"{sid[:8]} 되돌림({'대화·파일' if what == 'both' else '대화'}) → seq {seq} 앞 ({brief(text, 80)!r})")
        await self.send(e)
        await self.send(self.sessions())
        return {"t": "ag_rewound", "sid": sid, "text": text, "what": what}

    async def _rewind_files(self, sid, dir_name, uid):
        """세션을 잠깐 이어 열어(말은 보내지 않는다) 파일을 uid 의 말을 보내기 직전 상태로 돌린다."""
        from claude_agent_sdk import ClaudeAgentOptions, ClaudeSDKClient
        opts = ClaudeAgentOptions(cwd=self.where(dir_name), cli_path=self.cli, resume=sid,
                                  enable_file_checkpointing=True, max_buffer_size=SDK_BUF,
                                  stderr=lambda s: None)
        try:
            async with ClaudeSDKClient(opts) as c:
                await asyncio.wait_for(c.rewind_files(uid), 40)     # 폰은 60초 기다린다 — 그 안에 답한다
        except Exception as e:
            self.log(f"파일 되돌리기 실패({sid[:8]}): {e!r}")
            if "checkpoint" in str(e).lower():
                raise AgentError("그 시점의 파일 기록이 없습니다 (이 기능을 넣기 전의 말이거나, 파일을 고치지 않은 말일 수 있습니다).")
            raise AgentError(f"파일을 되돌리지 못했습니다 ({type(e).__name__}).")

    async def _do_ag_log(self, req):
        """지난 이벤트 다시 주기. `n` 이 있으면 `since` 보다 뒤(그리고 `before` 가 있으면 그 앞)의 것 가운데 **마지막 n개**를
        ag_evs 묶음으로 준다 — 폰은 열 때 끝의 얼마만 받고, 더 옛것은 `before` 로 거슬러 받는다. `n` 이 없으면(옛 폰) 하나씩 ag_ev 로."""
        sid, since = str(req.get("sid", "")), int(req.get("since") or 0)
        n, before = int(req.get("n") or 0), int(req.get("before") or 0)
        evs = self._events(sid) if sid in self.book else []
        if n <= 0:                                      # 옛 폰: 빠진 것을 하나씩
            last = since
            for e in evs[-KEEP_EV:]:
                if e["seq"] > since:
                    await self.send(e)
                    last = e["seq"]
            return {"t": "ag_log", "sid": sid, "seq": last}
        pick = [e for e in evs if e["seq"] > since and (not before or e["seq"] < before)][-min(n, KEEP_EV):]
        part, size = [], 0
        for e in pick:
            b = len(json.dumps(e, ensure_ascii=False).encode("utf-8"))
            if part and size + b > LOG_PART:
                await self.send({"t": "ag_evs", "sid": sid, "evs": part})
                part, size = [], 0
            part.append(e)
            size += b
        if part:
            await self.send({"t": "ag_evs", "sid": sid, "evs": part})
        edge = pick[0]["seq"] if pick else before       # 이보다 옛것이 PC 에 더 있나 — 폰이 「이전 대화 더 보기」를 보일지 정한다
        ans = {"t": "ag_log", "sid": sid, "seq": pick[-1]["seq"] if pick else since, "before": before,
               "more": any(e["seq"] < edge for e in evs)}
        if not before and not any(e.get("kind") == "init" for e in pick):
            # 슬래시 명령어 목록은 init 이벤트에 실려 온다 — 준 것 안에 없으면 마지막 것을 따로 알려 준다
            cmds = next((e.get("cmds") for e in reversed(evs) if e.get("kind") == "init"), None)
            if cmds:
                ans["cmds"] = cmds
        return ans

    async def close(self):
        for s in list(self.live.values()):
            await s.stop()
        self.save_book()


def from_config(cfg, say, base, log=print, blocked=()):
    """설정에 에이전트 열쇠가 있으면 Agent, 없으면 None. 기본 폴더는 agent_root(비면 바탕화면), 막을 폴더는 agent_blocked 를 더한다."""
    if not cfg.get("agent_key"):
        return None
    return Agent(wire.key_from_text(cfg["agent_key"]), cfg.get("agent_root") or None, say, base,
                 cli_path=cfg.get("agent_cli") or None, blocked=list(blocked) + list(cfg.get("agent_blocked") or []), log=log)
