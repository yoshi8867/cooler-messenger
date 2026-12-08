# -*- coding: utf-8 -*-
"""쿨러메신저 — PC 연결부. 중계 서버에 붙어, 폰이 보낸 요청을 쿨패스 부품에 넘긴다.

  폰 ⇄ (중계 서버: 암호문만 건넴) ⇄ 이 파일 ⇄ db(쪽지 읽기) · org(조직도) · compose(발송)

지키는 것
  · 봉투는 wire 규약으로만 풀고 싼다. 못 푸는 것은 버린다(답도 하지 않는다).
  · 폰의 명령은 id(한 번만)와 ts(2분 이내)를 본다 — 같은 발송 명령이 두 번 와도 한 번만 보낸다.
  · 설정의 cooler_allow 에 이름이 적혀 있으면 그 사람들에게만 발송한다(개발 중 잠금).
  · udb 는 읽기 전용. 쿨메신저 창을 건드리는 것은 compose 뿐이다.

실행: python -X utf8 -m coolpass.bridge            (설정의 cooler_url·cooler_key 사용)
      python -X utf8 -m coolpass.bridge --pair     (열쇠가 없으면 만들고, 짝짓기 글자를 보여 준다)
"""
import asyncio
import collections
import json
import re
import time

import aiohttp

from . import compose, config, db, org, wire

TS_WINDOW_MS = 120_000          # 이보다 오래된(또는 앞선) 명령은 버린다
SEEN_MAX = 500                  # 기억해 둘 명령 id 수
BATCH = 30                      # 한 봉투에 담는 쪽지 수
BATCH_BYTES = 200_000           # 한 봉투 알맹이 크기 한도(중계 서버 프레임 한도 512KB 아래로)
TEXT_MAX = 60_000               # 쪽지 한 통 본문 한도(넘으면 자르고 표시)
FIRST_SYNC = 200                # 처음 연결한 폰에 주는 최근 쪽지 수
POLL = 2.0                      # 새 쪽지 확인 간격(초)
AWAKE = 300                     # 중계 서버 /health 를 두드리는 간격(초). Render 무료는 15분 조용하면 잠든다
QUOTE_MAX = 3000                # 전달할 때 붙이는 원문 길이 한도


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


def org_groups():
    """조직도 → [{"dept": 바로 위 폴더, "path": 뿌리부터의 길, "people": [...]}] (쿨메신저 순서)."""
    groups, stack, cur = [], [], None
    for depth, text, img, status in org.read_org():
        if text.startswith("("):
            if cur is None:
                cur = {"dept": stack[-1] if stack else "", "path": " › ".join(stack[1:]), "people": []}
                groups.append(cur)
            name, role, tail, ext = parse_person(text)
            cur["people"].append({"name": name, "role": role, "tail": tail, "ext": ext, "st": status})
        else:
            del stack[depth:]
            stack.append(text)
            cur = None
    return groups


class Bridge:
    def __init__(self, url, key, db_path, allow=None, log=print):
        self.url = url.rstrip("/")
        self.key = key
        self.db_path = db_path
        self.allow = set(allow or [])       # 비어 있으면 누구에게나
        self.log = log
        self.ws = None
        self.phones = 0
        self.seen = collections.OrderedDict()    # 명령 id → 보냈던 답(같은 id 가 또 오면 그대로 답)
        self.conn = None
        self.last_key = 0
        self.stop = asyncio.Event()
        self._send_lock = asyncio.Lock()

    # ── 연결 ────────────────────────────────────────────────────────
    def _ws_url(self):
        base = re.sub(r"^http", "ws", self.url)
        return f"{base}/ws?room={wire.room_of(self.key)}&role=pc"

    async def run(self):
        self.conn = db.connect(self.db_path)
        self.last_key = db.max_key(self.conn)
        watcher = asyncio.create_task(self._watch())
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

    async def _say(self, obj):
        ws = self.ws
        if ws is not None and not ws.closed:
            await ws.send_str(wire.seal(self.key, wire.PC, obj))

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
                if not m.is_empty and self.phones:
                    await self._say({"t": "msg", "m": msg_dict(m)})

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
        if rid in self.seen:                            # 같은 명령이 또 옴 → 다시 하지 않고 전의 답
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
        except (compose.SendError, org.OrgError, ValueError) as e:
            ans = {"t": "err", "why": str(e)}
        except Exception as e:                          # 예상 못 한 것 — 폰에는 종류만, 자세한 것은 로그에
            self.log(f"요청 처리 중 오류({kind}): {e!r}")
            ans = {"t": "err", "why": f"PC 쪽 오류 ({type(e).__name__})"}
        if ans is not None:
            ans["re"] = rid
            self.seen[rid] = ans
            await self._say(ans)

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

    async def _do_org(self, _req):
        return {"t": "org", "groups": await asyncio.to_thread(org_groups)}

    def _check_allowed(self, name):
        if self.allow and name not in self.allow:
            raise ValueError(f"발송 잠금: 지금은 {', '.join(sorted(self.allow))}에게만 보낼 수 있습니다.")

    @staticmethod
    def _sent(row):
        return {"t": "sent", "key": row[0], "to": row[1], "title": row[2], "at": row[4]}

    async def _do_send(self, req):
        name, dept = str(req["to"]).strip(), (req.get("dept") or None)
        self._check_allowed(name)
        async with self._send_lock:
            row = await asyncio.to_thread(compose.send, name, str(req["title"]), str(req["body"]),
                                          self.db_path, dept)
        self.log(f"발송: {name} ← 폰 요청")
        return self._sent(row)

    async def _original(self, req):
        m = await asyncio.to_thread(db.fetch_key, self.conn, int(req["key"]))
        if m is None:
            raise ValueError("그 쪽지를 찾지 못했습니다.")
        return m

    async def _do_reply(self, req):
        m = await self._original(req)
        self._check_allowed((m.sender or "").split(":")[0].split("(")[0].strip())
        async with self._send_lock:
            row = await asyncio.to_thread(compose.reply, m, str(req["body"]), self.db_path,
                                          req.get("title") or None)
        self.log("답장: 폰 요청")
        return self._sent(row)

    async def _do_forward(self, req):
        """전달. 쿨메신저의 「전달」을 써서 원문·첨부가 그대로 따라간다.
        같은 이름이 여럿이라 그 길이 막히면(이름으로만 넣을 수 있다), 첨부가 없는 쪽지에 한해
        원문을 인용으로 붙인 새 쪽지로 보낸다(부서로 사람을 가릴 수 있다)."""
        m = await self._original(req)
        name, dept = str(req["to"]).strip(), (req.get("dept") or None)
        self._check_allowed(name)
        body, title = str(req.get("body") or ""), (req.get("title") or None)
        async with self._send_lock:
            try:
                row = await asyncio.to_thread(compose.forward, m, name, body, self.db_path, title)
            except compose.SendError as e:
                if "명이라" not in str(e) or m.files:
                    raise
                row = await asyncio.to_thread(compose.send, name, title or ("FW: " + (m.title or "").strip()),
                                              self._quoted(m, body), self.db_path, dept)
        self.log(f"전달: {name} ← 폰 요청")
        return self._sent(row)

    @staticmethod
    def _quoted(m, body):
        quote = (m.text or "").strip()
        if len(quote) > QUOTE_MAX:
            quote = quote[:QUOTE_MAX] + "\n…(이하 줄임)"
        who = (m.sender or "").split(":")[0].split("(")[0].strip()
        return (body.rstrip() + f"\n\n{who}님이 보낸글 >> {m.received}\n{quote}").lstrip("\n")

    async def _do_mailfile(self, _req):
        raise ValueError("첨부를 메일로 보내기는 아직 준비되지 않았습니다.")


def _main():
    import sys
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except AttributeError:
        pass
    cfg = config.load_config()
    if "--pair" in sys.argv and not cfg.get("cooler_key"):
        saved = config._read(config.CONFIG_FILE, {})
        saved["cooler_key"] = wire.key_to_text(wire.new_key())
        config.save_config(saved)
        cfg = config.load_config()
        print("새 열쇠를 만들어 설정에 저장했습니다.")
    url, key_text = cfg.get("cooler_url"), cfg.get("cooler_key")
    if not url or not key_text:
        print("설정에 cooler_url(중계 서버 주소)과 cooler_key(열쇠)가 있어야 합니다. 열쇠는 --pair 로 만듭니다.")
        raise SystemExit(2)
    if "--pair" in sys.argv:
        print(f"짝짓기: {url}  열쇠: {key_text}")
    b = Bridge(url, wire.key_from_text(key_text), config.resolve_db_path(cfg),
               allow=cfg.get("cooler_allow"), log=lambda s: print(time.strftime("%H:%M:%S"), s, flush=True))
    try:
        asyncio.run(b.run())
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    _main()
