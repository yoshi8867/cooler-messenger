# -*- coding: utf-8 -*-
"""가짜 PC — 쿨메신저가 없는 곳(집)에서 앱을 시험하려고 PC 자리에 세우는 것.

진짜 bridge.py 와 같은 봉투·규약(docs/protocol.md)으로 말하지만 쪽지·조직도는 지어낸 표본이고,
발송은 보낸 척만 한다(보낸함에 넣고 "sent" 로 답함). 규약을 바꾸면 여기도 같이 바꾼다.

  python -X utf8 relay/server.py                      # 중계 서버 (다른 창)
  python -X utf8 tools/fake_pc.py                     # 127.0.0.1:8787 로 붙는다. 엔터 = 새 쪽지 밀기
  python -X utf8 tools/fake_pc.py --url https://….onrender.com
  python -X utf8 tools/fake_pc.py --allow 테스트장기호  # 발송 잠금 재현
  python -X utf8 tools/fake_pc.py --every 30          # 30초마다 새 쪽지 (알림 시험)
  python -X utf8 tools/fake_pc.py --selftest          # 중계 서버·가짜 폰까지 띄워 한 바퀴 돌려 본다

에뮬레이터·USB 폰에서 127.0.0.1 로 붙으려면:  adb reverse tcp:8787 tcp:8787
"""
import argparse
import asyncio
import collections
import datetime as dt
import json
import os
import random
import re
import sys
import time
import urllib.parse

import aiohttp

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "pc-reference"))
import wire  # noqa: E402

KEY_FILE = os.path.join(HERE, ".fake_pc_key")       # 깃에 올리지 않는다. 지우면 새 열쇠(다시 짝짓기)
BATCH, FIRST_SYNC, TS_WINDOW_MS = 30, 200, 120_000
DAYS = "월화수목금토일"

# ── 표본 자료 ───────────────────────────────────────────────────────
ORG = [  # (dept, 윗폴더들, [(이름, 담당, 내선, 상태)])
    ("교장실", "", [("한정희", "교장", "701", "온라인"), ("오세훈", "교감", "702", "부재중")]),
    ("교무기획부", "부서별", [("박서연", "부장(교무)", "711", "온라인"), ("김민수", "기획1(학적)", "712", "온라인"),
                         ("이도윤", "기획2(고사)", "713", "로그오프"), ("테스트장기호", "기획3(정보)", "815", "온라인")]),
    ("교육연구부", "부서별", [("최지우", "부장(연구)", "721", "온라인"), ("정하은", "기획(연수/장학)", "722", "부재중"),
                         ("강현우", "기획(평가, 수행)", "723", "온라인")]),
    ("학생생활안전부", "부서별", [("윤서준", "부장", "731", "온라인"), ("김민수", "기획(생활지도)", "732", "로그오프"),
                           ("임수아", "기획(학폭/상담)", "733", "?")]),
    ("1학년부", "학년별", [("조은우", "부장", "741", "온라인")]),
    ("1반", "학년별 › 1학년부 › 담임 › 인문반", [("신예린", "1-1 담임", "742", "온라인"), ("하윤재", "1-1 부담임", "", "?")]),
    ("2반", "학년별 › 1학년부 › 담임 › 인문반", [("배준호", "1-2 담임", "743", "부재중")]),
    ("3반", "학년별 › 1학년부 › 담임 › 자연반", [("홍지민", "1-3 담임", "744", "로그오프")]),
    ("정보", "교과별", [("테스트장기호", "기획3(정보)", "815", "온라인"), ("문가은", "정보", "816/817", "온라인")]),
    ("행정실", "", [("서동현", "실장", "751", "온라인"), ("권나연", "주무관(급여)", "752", "온라인"),
                  ("남기범", "주무관(시설)", "", "로그오프")]),
]
PEOPLE = [(n, r, d) for d, _, ps in ORG for n, r, _, _ in ps]
TITLES = ["2학기 2차 지필평가 감독표 안내", "교직원 회의 자료", "생활기록부 점검 일정", "방과후 수강 신청 결과",
          "정보 교과 협의회", "급식 수요 조사", "연수 이수 현황 제출 요청", "시간표 변경 알림", "학부모 상담 주간 운영",
          "교실 난방 점검", "수행평가 계획서 제출", "동아리 발표회 리허설", "PC실 사용 예약", "출장 복명서 양식"]
BODIES = ["안녕하세요.\n\n표제의 건 안내드립니다. 첨부(또는 아래 내용)를 확인하시고 금요일까지 회신 부탁드립니다.\n\n감사합니다.",
          "선생님, 내일 3교시 바꿔 주실 수 있을까요?",
          "수고 많으십니다.\n\n1. 대상: 전 교직원\n2. 기한: 이번 주 금요일 16:30\n3. 방법: 업무포털 > 자료집계\n\n"
          "※ 기한 내 미제출 시 개별 연락드리겠습니다.\n\n문의: 내선 722",
          "확인했습니다. 감사합니다 :)"]
LONG = "\n\n".join(f"{i}. " + "회의 내용을 길게 적은 문단입니다. 스크롤과 줄바꿈을 확인하기 위한 글입니다. " * 4 for i in range(1, 25))


def _at(t):
    return t.strftime("%Y/%m/%d %H:%M:%S ") + f"({DAYS[t.weekday()]})"


def _who(name, role):
    return f"{name}:{role}({'user' + str(abs(hash(name)) % 90 + 10)})"


def make_boxes(now=None):
    rnd = random.Random(1)
    t = (now or dt.datetime.now()) - dt.timedelta(days=60)
    recv, sent = [], []
    for i in range(350):
        t += dt.timedelta(minutes=rnd.randint(5, 480))
        name, role, _ = rnd.choice(PEOPLE)
        m = {"key": 12000 + i, "from": _who(name, role), "title": rnd.choice(TITLES), "text": rnd.choice(BODIES),
             "cut": False, "at": _at(t), "to": "", "cc": "", "link": "", "files": []}
        k = rnd.random()
        if k < 0.25:
            m["to"] = "나 외 3명 — 박서연, 최지우, 윤서준"
        if k < 0.08:
            m["cc"] = "오세훈"
        if rnd.random() < 0.2:
            m["files"] = [{"name": "감독표.hwp", "size": 48211}, {"name": "붙임2_명단.xlsx", "size": None}][:rnd.randint(1, 2)]
        if i % 50 == 7:
            m["title"], m["text"] = "회의록 (긴 글)", LONG
        if i % 60 == 11:
            m["to"], m["cc"], m["link"] = None, None, None       # 진짜 PC 도 null 을 준다
        if i % 70 == 13:
            m["title"] = "제목이 아주 길어서 한 줄에 다 들어가지 않는 쪽지 제목 서른 자"
        recv.append(m)
    for i in range(40):
        name, role, _ = rnd.choice(PEOPLE)
        sent.append({"key": 500 + i, "from": _who(name, role) + ";", "title": "RE: " + rnd.choice(TITLES),
                     "text": rnd.choice(BODIES), "cut": False,
                     "at": _at(t - dt.timedelta(days=40 - i, minutes=rnd.randint(0, 300))),
                     "to": "", "cc": "", "link": "", "files": []})
    return recv, sent


def org_groups():
    return [{"dept": d, "path": (f"{p} › {d}" if p else d),
             "people": [{"name": n, "role": r, "tail": (f"내선 {e}" if e else ""), "ext": e, "st": st}
                        for n, r, e, st in ps]} for d, p, ps in ORG]


# ── 가짜 PC ─────────────────────────────────────────────────────────
class FakePc:
    def __init__(self, url, key, allow=(), log=print):
        self.url, self.key, self.allow, self.log = url.rstrip("/"), key, set(allow), log
        self.recv, self.sent = make_boxes()
        self.ws = None
        self.seen = collections.OrderedDict()

    def pair_link(self):
        return f"cooler://pair?u={urllib.parse.quote(self.url, safe='')}&k={wire.key_to_text(self.key)}"

    async def run(self):
        base = re.sub(r"^http", "ws", self.url)
        async with aiohttp.ClientSession() as session:
            asyncio.create_task(self._keep_awake(session))
            while True:
                try:
                    async with session.ws_connect(f"{base}/ws?room={wire.room_of(self.key)}&role=pc",
                                                  heartbeat=25, max_msg_size=600_000) as ws:
                        self.ws = ws
                        self.log("중계 서버에 연결됨")
                        async for msg in ws:
                            if msg.type == aiohttp.WSMsgType.TEXT:
                                await self._on_frame(msg.data)
                except (aiohttp.ClientError, asyncio.TimeoutError, OSError) as e:
                    self.log(f"중계 서버 연결 실패: {type(e).__name__} — 3초 뒤 다시")
                self.ws = None
                await asyncio.sleep(3)

    async def _keep_awake(self, session):
        """bridge.py 와 같다: 5분마다 /health 를 두드려 Render 가 잠들지 않게 한다."""
        while True:
            try:
                async with session.get(self.url + "/health", timeout=aiohttp.ClientTimeout(total=60)):
                    pass
            except (aiohttp.ClientError, asyncio.TimeoutError, OSError):
                pass
            await asyncio.sleep(300)

    async def _say(self, obj):
        if self.ws is not None and not self.ws.closed:
            await self.ws.send_str(wire.seal(self.key, wire.PC, obj))

    async def push_new(self):
        """새 쪽지가 온 척."""
        name, role, _ = random.choice(PEOPLE)
        m = {"key": self.recv[-1]["key"] + 1, "from": _who(name, role), "title": random.choice(TITLES),
             "text": random.choice(BODIES), "cut": False, "at": _at(dt.datetime.now()),
             "to": "", "cc": "", "link": "", "files": []}
        self.recv.append(m)
        await self._say({"t": "msg", "m": m})
        self.log(f"새 쪽지 밀기: {m['key']} {name} — {m['title']}")

    async def _on_frame(self, data):
        if data.startswith('{"sys"'):
            self.log(f"중계 서버: {data}")
            return
        try:
            req = wire.open_(self.key, wire.PHONE, data)
            rid, kind, ts = str(req["id"]), str(req["t"]), int(req["ts"])
        except (ValueError, KeyError, TypeError):
            return
        if rid in self.seen:                                 # 같은 명령 → 다시 하지 않고 전의 답
            if self.seen[rid] is not None:
                await self._say(self.seen[rid])
            return
        if abs(time.time() * 1000 - ts) > TS_WINDOW_MS:
            await self._say({"t": "err", "re": rid, "why": "시각이 맞지 않습니다 (폰과 PC의 시계 확인)."})
            return
        self.seen[rid] = None
        try:
            handler = getattr(self, "_do_" + kind, None)
            if handler is None:
                raise ValueError(f"모르는 요청: {kind}")
            ans = await handler(req)
        except (ValueError, KeyError) as e:
            ans = {"t": "err", "why": str(e)}
        ans["re"] = rid
        self.seen[rid] = ans
        self.log(f"요청 {kind} → {ans['t']}" + (f" ({ans['why']})" if ans["t"] == "err" else ""))
        await self._say(ans)

    async def _batches(self, rid, box, msgs):
        chunks = [msgs[i:i + BATCH] for i in range(0, len(msgs), BATCH)] or [[]]
        for c in chunks[:-1]:
            await self._say({"t": "msgs", "re": rid, "box": box, "msgs": c, "more": True})
        return {"t": "msgs", "box": box, "msgs": chunks[-1], "more": False}

    async def _do_hello(self, req):
        since = int(req.get("since") or 0)
        msgs = [m for m in self.recv if m["key"] > since] if since > 0 else self.recv[-FIRST_SYNC:]
        ans = await self._batches(str(req["id"]), "recv", msgs)
        ans["max"] = self.recv[-1]["key"]
        return ans

    async def _do_history(self, req):
        box, before = req.get("box", "recv"), int(req.get("before") or 0)
        n = max(1, min(int(req.get("n") or 50), 100))
        if box != "sent" and before <= 0:
            raise ValueError("before 가 있어야 합니다.")
        src = self.sent if box == "sent" else self.recv
        return await self._batches(str(req["id"]), box, [m for m in src if before <= 0 or m["key"] < before][-n:])

    async def _do_org(self, _req):
        return {"t": "org", "groups": org_groups()}

    def _pick(self, name, dept, by_name_only=False):
        """받는 사람 가리기 — 진짜 PC 가 내는 실패(잠금·없는 사람·동명이인)를 흉내 낸다."""
        if self.allow and name not in self.allow:
            raise ValueError(f"발송 잠금: 지금은 {', '.join(sorted(self.allow))}에게만 보낼 수 있습니다.")
        hits = {(r, d) for n, r, d in PEOPLE if n == name}
        roles = {r for r, _ in hits}
        if not hits:
            raise ValueError(f"받는 사람을 찾지 못했습니다: {name}")
        if len(roles) > 1 and (by_name_only or not dept):
            raise ValueError(f"'{name}'이(가) {len(roles)}명이라 누구인지 가릴 수 없습니다.")
        return next((r for r, d in hits if d == dept), next(iter(roles)))

    def _targets(self, req, by_name_only=False):
        """요청의 받는사람·참조 → ([(이름, 담당)], [(이름, 담당)]). 한 명은 to·dept, 여럿·참조는 tos·ccs."""
        tos = req.get("tos") or [{"to": req["to"], "dept": req.get("dept")}]
        pick = lambda xs: [(str(x["to"]).strip(), self._pick(str(x["to"]).strip(), x.get("dept"), by_name_only)) for x in xs]
        if not tos:
            raise ValueError("받는 사람이 없습니다.")
        return pick(tos), pick(req.get("ccs") or [])

    def _record(self, tos, ccs, title, body):
        m = {"key": self.sent[-1]["key"] + 1, "from": "".join(_who(n, r) + ";" for n, r in tos), "title": title[:30],
             "text": body, "cut": False, "at": _at(dt.datetime.now()), "to": "",
             "cc": ", ".join(n for n, _ in ccs), "link": "", "files": []}
        self.sent.append(m)
        return {"t": "sent", "key": m["key"], "to": ", ".join(n for n, _ in tos), "title": m["title"], "at": m["at"]}

    def _original(self, req):
        m = next((m for m in self.recv if m["key"] == int(req["key"])), None)
        if m is None:
            raise ValueError("그 쪽지를 찾지 못했습니다.")
        return m

    async def _do_send(self, req):
        tos, ccs = self._targets(req)
        return self._record(tos, ccs, str(req.get("title") or ""), str(req["body"]))

    async def _do_reply(self, req):
        m = self._original(req)
        name, _, rest = m["from"].partition(":")
        if self.allow and name not in self.allow:
            self._pick(name, None)
        return self._record([(name, rest.rsplit("(", 1)[0])], [], req.get("title") or "RE: " + m["title"], str(req["body"]))

    async def _do_forward(self, req):
        m = self._original(req)
        tos, ccs = self._targets(req, by_name_only=bool(m["files"]))      # 첨부가 있으면 이름으로만
        return self._record(tos, ccs, req.get("title") or "FW: " + m["title"], str(req.get("body") or ""))


# ── 스스로 시험: 중계 서버 + 가짜 PC + 가짜 폰 ───────────────────────
async def selftest():
    from aiohttp import web
    sys.path.insert(0, os.path.join(HERE, "..", "relay"))
    import server
    runner = web.AppRunner(server.make_app())
    await runner.setup()
    await web.TCPSite(runner, "127.0.0.1", 8799).start()
    key = wire.new_key()
    pc = FakePc("http://127.0.0.1:8799", key, allow=["테스트장기호", "김민수"], log=lambda *_: None)
    task = asyncio.create_task(pc.run())
    n = 0
    async with aiohttp.ClientSession() as s, s.ws_connect(
            f"ws://127.0.0.1:8799/ws?room={wire.room_of(key)}&role=phone") as ws:

        async def recv():
            while True:
                data = (await asyncio.wait_for(ws.receive(), 5)).data
                if not data.startswith('{"sys"'):
                    return wire.open_(key, wire.PC, data)

        async def ask(t, **kw):
            nonlocal n
            n += 1
            await ws.send_str(wire.seal(key, wire.PHONE, {"t": t, "id": f"q{n}", "ts": int(time.time() * 1000), **kw}))
            got = []
            while True:
                a = await recv()
                assert a["re"] == f"q{n}", a
                got.append(a)
                if not a.get("more"):
                    return got

        while not json.loads((await asyncio.wait_for(ws.receive(), 5)).data)["sys"]["pc"]:
            pass
        first = await ask("hello", since=0)
        keys = [m["key"] for a in first for m in a["msgs"]]
        assert len(keys) == 200 and keys == sorted(keys) and first[-1]["max"] == keys[-1], "hello 처음"
        assert (await ask("hello", since=keys[-1]))[-1]["msgs"] == [], "hello 이어받기"
        old = (await ask("history", box="recv", before=keys[0], n=100))[-1]["msgs"]
        assert old and old[-1]["key"] == keys[0] - 1, "history recv"
        assert len([m for a in await ask("history", box="sent", before=0, n=100) for m in a["msgs"]]) == 40
        assert (await ask("history", box="recv"))[0]["t"] == "err", "before 없음"
        assert len((await ask("org"))[0]["groups"]) == len(ORG)
        ok = (await ask("send", to="테스트장기호", dept="정보", title="가" * 40, body="본문"))[0]
        assert ok["t"] == "sent" and len(ok["title"]) == 30, ok
        assert "발송 잠금" in (await ask("send", to="박서연", title="t", body="b"))[0]["why"]
        assert "명이라" in (await ask("send", to="김민수", title="t", body="b"))[0]["why"], "동명이인"
        assert (await ask("send", to="김민수", dept="교무기획부", title="t", body="b"))[0]["t"] == "sent"
        with_file = next(m["key"] for m in pc.recv if m["files"])
        assert "명이라" in (await ask("forward", key=with_file, to="김민수", dept="교무기획부"))[0]["why"]
        assert (await ask("forward", key=with_file, to="테스트장기호"))[0]["title"].startswith("FW: ")
        assert (await ask("reply", key=99, body="x"))[0]["t"] == "err"
        assert (await ask("history", box="sent", before=0, n=1))[0]["msgs"][0]["title"].startswith("FW: ")
        many = (await ask("send", tos=[{"to": "테스트장기호", "dept": "정보"}, {"to": "김민수", "dept": "교무기획부"}],
                          ccs=[{"to": "테스트장기호", "dept": "정보"}], title="", body="b"))[0]
        assert many["to"] == "테스트장기호, 김민수", many
        last = (await ask("history", box="sent", before=0, n=1))[0]["msgs"][0]
        assert last["from"].count(";") == 2 and last["cc"] == "테스트장기호", last
        assert "발송 잠금" in (await ask("send", tos=[{"to": "테스트장기호"}], ccs=[{"to": "박서연"}], body="b"))[0]["why"]
        await pc.push_new()
        assert (await recv())["m"]["key"] == keys[-1] + 1, "새 쪽지 밀기"
        await ws.send_str(wire.seal(key, wire.PHONE, {"t": "org", "id": "q1", "ts": int(time.time() * 1000)}))
        assert (await recv())["t"] == "msgs", "같은 id → 전의 답"
    task.cancel()
    await runner.cleanup()
    print(f"가짜 PC 스스로 시험 통과 (요청 {n}개)")


async def _main(args):
    if os.path.exists(KEY_FILE):
        key = wire.key_from_text(open(KEY_FILE).read().strip())
    else:
        key = wire.new_key()
        with open(KEY_FILE, "w") as f:
            f.write(wire.key_to_text(key))
    pc = FakePc(args.url, key, args.allow, log=lambda s: print(time.strftime("%H:%M:%S"), s, flush=True))
    print(f"가짜 PC — 받은 {len(pc.recv)}통, 보낸 {len(pc.sent)}통. 엔터를 치면 새 쪽지를 민다.")
    print("짝짓기 링크(가짜 열쇠):", pc.pair_link(), flush=True)
    task = asyncio.create_task(pc.run())

    async def tick():
        while args.every:
            await asyncio.sleep(args.every)
            await pc.push_new()
    ticker = asyncio.create_task(tick())                         # noqa: F841 — 붙들고 있어야 돈다
    while await asyncio.to_thread(sys.stdin.readline):
        await pc.push_new()
    await task                                                   # 입력이 닫혀도(백그라운드 실행) 계속 돈다


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default="http://127.0.0.1:8787")
    ap.add_argument("--allow", nargs="*", default=[])
    ap.add_argument("--every", type=float, default=0, help="N초마다 새 쪽지를 민다(엔터를 칠 수 없을 때)")
    ap.add_argument("--selftest", action="store_true")
    a = ap.parse_args()
    try:
        asyncio.run(selftest() if a.selftest else _main(a))
    except KeyboardInterrupt:
        pass
