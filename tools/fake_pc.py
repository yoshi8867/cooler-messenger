# -*- coding: utf-8 -*-
"""가짜 PC — 쿨메신저가 없는 곳(집)에서 앱을 시험하려고 PC 자리에 세우는 것.

진짜 bridge.py 와 같은 봉투·규약(docs/protocol.md)으로 말하지만 쪽지·조직도는 지어낸 표본이고,
발송은 보낸 척만 한다(보낸함에 넣고 "sent" 로 답함). 규약을 바꾸면 여기도 같이 바꾼다.

  python -X utf8 relay/server.py                      # 중계 서버 (다른 창)
  python -X utf8 tools/fake_pc.py                     # 127.0.0.1:8787 로 붙는다. 엔터 = 새 쪽지 밀기
  python -X utf8 tools/fake_pc.py --url https://….onrender.com
  python -X utf8 tools/fake_pc.py --allow 테스트장기호  # 발송 잠금 재현
  python -X utf8 tools/fake_pc.py --every 30          # 30초마다 새 쪽지 (알림 시험)
  python -X utf8 tools/fake_pc.py --once 5            # 5초 뒤 첨부 달린 쪽지를 한 번 민다. tools/fake_files/ 의 파일도 첨부로 나간다
  python -X utf8 tools/fake_pc.py --selftest          # 중계 서버·가짜 폰까지 띄워 한 바퀴 돌려 본다
  python -X utf8 tools/fake_pc.py --agent-selftest    # 에이전트 왕복 — 이 PC 의 진짜 claude 를 부린다(구독 사용량을 조금 쓴다)
  python -X utf8 tools/fake_pc.py --agent-dir 놀이터=D:\놀이터   # 에이전트가 일할 폴더(여럿 가능). 없으면 tools/.fake_agent/play

에이전트는 가짜가 아니다 — pc/honeypc/agent.py 를 그대로 쓰고, 이 PC 의 claude 로그인으로 돈다.

에뮬레이터·USB 폰에서 127.0.0.1 로 붙으려면:  adb reverse tcp:8787 tcp:8787
"""
import argparse
import asyncio
import base64
import functools
import hashlib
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
sys.path.insert(0, os.path.join(HERE, "..", "pc", "honeypc"))
import wire  # noqa: E402
sys.path.insert(0, os.path.join(HERE, "..", "pc"))
from honeypc import agent as agentmod  # noqa: E402

KEY_FILE = os.path.join(HERE, ".fake_pc_key")       # 깃에 올리지 않는다. 지우면 새 열쇠(다시 짝짓기)
AGKEY_FILE = os.path.join(HERE, ".fake_pc_agkey")   # 에이전트 열쇠. 깃에 올리지 않는다
AGENT_DIR = os.path.join(HERE, ".fake_agent")       # 세션 기록·감사 로그·seen. 깃에 올리지 않는다
BATCH, FIRST_SYNC, TS_WINDOW_MS = 30, 200, 120_000
FILE_PART, FILE_MAX = 192 * 1024, 50 * 1024 * 1024       # 첨부 한 조각(원본 바이트), 상한
NOTE = ("꿀메신저 가짜 첨부입니다.\n폰에서 이 글이 열리면 받기·검증·저장이 된 것입니다.\n" * 40).encode("utf-8")
SAMPLE_FILES = [{"name": "안내문.txt", "size": len(NOTE)}, {"name": "연수자료_5MB.zip", "size": 5_000_000}]
FILES_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "fake_files")   # 깃에 올리지 않는다
if os.path.isdir(FILES_DIR):                             # 여기 넣어 둔 진짜 파일도 첨부로 내준다
    SAMPLE_FILES += [{"name": n, "size": os.path.getsize(os.path.join(FILES_DIR, n))} for n in sorted(os.listdir(FILES_DIR))]


@functools.lru_cache(maxsize=8)
def fake_bytes(key, i, name, size):
    """가짜 첨부의 내용. 같은 첨부는 언제나 같은 바이트(이어받기·검증을 시험하려고)."""
    if os.path.isfile(os.path.join(FILES_DIR, name)):
        return open(os.path.join(FILES_DIR, name), "rb").read()
    if name.endswith(".txt"):
        return NOTE
    return random.Random(key * 10 + i).randbytes(300_000 if size is None else size)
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
TT_WEEKS = ["2026-11-30", "2026-12-07", "2026-12-14"]
TITLES = ["2학기 2차 지필평가 감독표 안내", "교직원 회의 자료", "생활기록부 점검 일정", "방과후 수강 신청 결과",
          "정보 교과 협의회", "급식 수요 조사", "연수 이수 현황 제출 요청", "시간표 변경 알림", "학부모 상담 주간 운영",
          "교실 난방 점검", "수행평가 계획서 제출", "동아리 발표회 리허설", "PC실 사용 예약", "출장 복명서 양식"]
BODIES = ["안녕하세요.\n\n표제의 건 안내드립니다. 첨부(또는 아래 내용)를 확인하시고 금요일까지 회신 부탁드립니다.\n\n감사합니다.",
          "선생님, 내일 3교시 바꿔 주실 수 있을까요?",
          "수고 많으십니다.\n\n1. 대상: 전 교직원\n2. 기한: 이번 주 금요일 16:30\n3. 방법: 업무포털 > 자료집계\n\n"
          "※ 기한 내 미제출 시 개별 연락드리겠습니다.\n\n문의: 내선 722",
          "확인했습니다. 감사합니다 :)"]
# 제목에 맞는 본문(뜻으로 찾기 시험용) — 묻고 답할 날짜·장소·기한이 들어 있다
FACTS = {
    "2학기 2차 지필평가 감독표 안내": "2학기 2차 지필평가(기말고사) 감독표를 붙임과 같이 안내드립니다.\n\n- 고사 기간: 12월 14일(월) ~ 12월 17일(목)\n- 감독 교체를 원하시면 12월 10일(목) 16:30까지 교무기획부로 알려 주세요. 그 뒤에는 바꿀 수 없습니다.\n- 부감독은 고사 시작 10분 전까지 입실해 주세요.",
    "교직원 회의 자료": "12월 교직원 회의는 12월 9일(수) 15:40 시청각실에서 합니다. 안건은 겨울방학 일정과 내년도 업무분장 희망 조사입니다. 자료는 회의 전에 읽어 와 주세요.",
    "생활기록부 점검 일정": "생활기록부 1차 점검 일정입니다.\n\n- 교과 세부능력 및 특기사항 입력 마감: 12월 23일(수)\n- 학년별 교차 점검: 12월 28일 ~ 30일\n- 오탈자와 금지어(대회명, 기관명)를 꼭 확인해 주세요.",
    "방과후 수강 신청 결과": "겨울방학 방과후학교 수강 신청 결과를 알려 드립니다. 신청자가 5명에 못 미친 「물리 심화」와 「일본어 회화」 두 강좌는 폐강합니다. 수강료 환불은 행정실에서 다음 주에 처리합니다.",
    "정보 교과 협의회": "정보 교과 협의회를 12월 11일(금) 7교시에 2층 정보실에서 엽니다. 내년 교과서 선정과 실습실 PC 교체 예산을 의논합니다.",
    "급식 수요 조사": "겨울방학 중 급식 수요 조사를 합니다. 방학 중 출근하시는 날 점심을 드실 분은 12월 15일까지 영양실로 날짜를 알려 주세요. 식비는 한 끼 5,200원이며 급여에서 뺍니다.",
    "연수 이수 현황 제출 요청": "올해 법정 의무 연수 이수 현황을 모읍니다. 원격 연수 이수증(PDF)을 12월 18일까지 교육연구부 공유 폴더에 올려 주세요. 아동학대 예방, 청렴, 개인정보 보호 세 가지는 빠지면 안 됩니다.",
    "시간표 변경 알림": "내일(목) 시간표가 바뀝니다. 2학년 3반 3교시 수학과 5교시 체육을 맞바꿉니다. 출장으로 인한 수업 교환이니 해당 선생님은 확인 부탁드립니다.",
    "학부모 상담 주간 운영": "2학기 학부모 상담 주간을 12월 1일 ~ 12월 5일에 운영합니다. 대면·전화 가운데 학부모가 고른 방법으로 하며, 상담 기록은 나이스에 12월 12일까지 남겨 주세요.",
    "교실 난방 점검": "난방기 점검 업체가 12월 8일(화) 오후에 옵니다. 3층 교실부터 차례로 보며, 온풍기가 고장 났거나 소리가 나는 교실은 행정실 내선 705로 미리 알려 주세요.",
    "수행평가 계획서 제출": "2학기 수행평가 채점 기준과 계획서를 12월 4일까지 평가 담당에게 내 주세요. 영역별 배점과 기본 점수가 학업성적관리규정과 맞는지 확인 바랍니다.",
    "동아리 발표회 리허설": "동아리 발표회(축제) 리허설을 12월 22일(화) 5~6교시에 강당에서 합니다. 무대에 서는 동아리는 음원을 전날까지 방송반에 내 주세요. 순서는 밴드부, 댄스부, 연극부입니다.",
    "PC실 사용 예약": "컴퓨터실(PC실)은 공유 문서의 예약표에 학급과 교시를 적으면 쓸 수 있습니다. 수업 전날까지 적어 주시고, 쓰신 뒤에는 전원을 끄고 열쇠를 정보부에 돌려주세요.",
    "출장 복명서 양식": "출장을 다녀오신 뒤에는 5일 안에 복명서를 내야 합니다. 양식은 붙임 파일이며, 영수증과 함께 행정실에 내 주세요. 관내 4시간 미만 출장은 복명서를 내지 않아도 됩니다.",
}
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
        if i % 40 == 3:
            m["files"] = SAMPLE_FILES
        if i % 3 == 0:
            m["text"] = FACTS[m["title"]]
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
    return [{"dept": d, "path": "가짜고등학교 › " + (f"{p} › {d}" if p else d),       # 맨 위 묶음(학교)도 길에 든다
             "people": [{"name": n, "role": r, "tail": (f"내선 {e}" if e else ""), "ext": e, "st": st}
                        for n, r, e, st in ps]} for d, p, ps in ORG]


# ── 가짜 PC ─────────────────────────────────────────────────────────
class FakePc:
    def __init__(self, url, key, allow=(), log=print):
        self.url, self.key, self.allow, self.log = url.rstrip("/"), key, set(allow), log
        self.recv, self.sent = make_boxes()
        self.org_memo = {}
        self.ws = None
        self.seen = collections.OrderedDict()
        self.agent = None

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
        # 번호는 시각에서 뽑는다 — 가짜 PC 를 다시 띄워도 폰이 이미 가진 번호와 겹치지 않게
        m = {"key": max(self.recv[-1]["key"] + 1, int(time.time()) - 1_700_000_000), "from": _who(name, role), "title": random.choice(TITLES),
             "text": random.choice(BODIES), "cut": False, "at": _at(dt.datetime.now()),
             "to": "", "cc": "", "link": "", "files": SAMPLE_FILES}       # 민 쪽지에는 늘 첨부(받기 시험용)
        prev = self.recv[-1]["key"]
        self.recv.append(m)
        await self._say({"t": "msg", "m": m, "prev": prev})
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
        if kind != "file_get":                               # 조각은 기억해 두지 않는다(메모리)
            self.seen[rid] = ans
        self.log(f"요청 {kind} → {ans['t']}" + (f" ({ans['why']})" if ans["t"] == "err" else ""))
        await self._say(ans)

    async def _do_ag(self, req):                             # bridge.py 와 같다
        if self.agent is None:
            raise ValueError("이 PC 에서는 에이전트가 꺼져 있습니다 (설정의 에이전트 연동·작업 폴더 확인).")
        await self.agent.take(str(req.get("box") or ""))
        return {"t": "ag"}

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

    async def _do_org(self, req):
        return wire.org_reply(org_groups(), req.get("ver"), self.org_memo, bool(req.get("patch")))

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

    def _file(self, req):
        """요청이 가리키는 첨부 → (이름, 내용). 폰은 쪽지 번호와 순번만 말한다."""
        src = self.sent if req.get("box") == "sent" else self.recv
        m = next((m for m in src if m["key"] == int(req["key"])), None)
        i = int(req["i"])
        if m is None or not 0 <= i < len(m["files"]):
            raise ValueError("그 첨부 파일을 찾지 못했습니다.")
        f = m["files"][i]
        data = fake_bytes(m["key"], i, f["name"], f["size"])
        if len(data) > FILE_MAX:
            raise ValueError("50MB가 넘는 파일은 보낼 수 없습니다.")
        return f["name"], data

    async def _do_tt(self, req):
        """지어낸 시간표: 이름마다 늘 같은 표, 주마다 한두 칸이 바뀐다"""
        names = req.get("names") or [req.get("name") or ""]
        w = 1 if req.get("week") is None else max(0, min(int(req["week"]), len(TT_WEEKS) - 1))
        who = []
        for ask in names:
            # 「김민수」는 조직도에 둘 → 컴시간에는 「김민수(학적)」「김민수(생활)」로 적혀 있는 셈 친다. 교장·교감은 시간표가 없다
            for name in ([ask + "(학적)", ask + "(생활)"] if ask == "김민수" else [ask]):
                if name.split("(")[0] not in {n for n, r, _ in PEOPLE if r not in ("교장", "교감")}:
                    continue
                rnd = random.Random(name)
                base = [[d, p, rnd.randint(1, 3), rnd.randint(1, 10), rnd.choice(["정보", "국어A", "수학2", "통사C"])] for d in range(1, 6) for p in range(1, 8) if rnd.random() < 0.45]
                rnd = random.Random(f"{name}{w}")
                gone = rnd.sample(base, min(2, len(base))) if w else []
                cells = [c + [0] for c in base if c not in gone] + [[g[0] % 5 + 1, 7, g[2], g[3], g[4], 1] for g in gone[:1]]
                who.append({"ask": ask, "name": name, "cells": cells, "gone": gone})
        return {"t": "tt", "week": w, "now": 1, "weeks": TT_WEEKS, "saved": "2026/12/10 07:38", "who": who}

    async def _do_tt_all(self, req):
        """`tt` 와 같은 지어낸 시간표를 통째로(기본 + 주마다 다른 칸). 폰이 가진 지문과 같은 조각은 빼고 준다"""
        import hashlib
        subjects = ["", "정보", "국어A", "수학2", "통사C"]
        names = [""]
        for n, r, _ in PEOPLE:
            if r not in ("교장", "교감"):
                names += [n + "(학적)", n + "(생활)"] if n == "김민수" else [n]
        names = list(dict.fromkeys(names))
        val = lambda c: subjects.index(c[4]) * 1000 + c[2] * 100 + c[3]
        cells, weeks = [[]], [{"full": 0, "c": []} for _ in TT_WEEKS]
        for t, name in enumerate(names[1:], 1):
            rnd = random.Random(name)
            base = [[d, p, rnd.randint(1, 3), rnd.randint(1, 10), rnd.choice(subjects[1:])] for d in range(1, 6) for p in range(1, 8) if rnd.random() < 0.45]
            cells.append([y for c in base for y in (c[0] + 7 * c[1], val(c))])
            for w in range(1, len(TT_WEEKS)):
                gone = random.Random(f"{name}{w}").sample(base, min(2, len(base)))
                for g in gone:
                    weeks[w]["c"] += [t, g[0] + 7 * g[1], 0]
                for g in gone[:1]:
                    weeks[w]["c"] += [t, g[0] % 5 + 1 + 7 * 7, val(g)]
        base = {"names": names, "subjects": subjects, "cells": cells}
        h = lambda x: hashlib.sha256(json.dumps(x, ensure_ascii=False, separators=(",", ":")).encode("utf-8")).hexdigest()[:12]
        hb, hw, have = h(base), [h(w) for w in weeks], req.get("hw") if isinstance(req.get("hw"), list) else []
        out = {"t": "tt_all", "mondays": TT_WEEKS, "hb": hb, "hw": hw, "saved": "2026/12/10 07:38",
               "weeks": {str(i): w for i, w in enumerate(weeks) if i >= len(have) or have[i] != hw[i]}}
        if req.get("hb") != hb:
            out["base"] = base
        return out

    async def _do_body(self, req):
        """지어낸 서식 원문: 본문에 색·굵기를 입히고 표 하나를 붙인다"""
        src = self.sent if req.get("box") == "sent" else self.recv
        m = next((x for x in src if x["key"] == int(req["key"])), None)
        if m is None:
            raise ValueError("없는 쪽지입니다.")
        html = "".join(f'<div style="line-height:1.35">{l or "<br>"}</div>' for l in m["text"].split("\n")) + \
            '<div><b><font color="#c00000">표 시험</font></b></div><table border="1"><tr><th>교시</th><th>월</th><th>화</th></tr><tr><td>1</td><td>정보</td><td>수학</td></tr></table>'
        off = int(req.get("off") or 0)
        return {"t": "body", "off": off, "html": html[off:off + 300], "end": off + 300 >= len(html)}

    async def _do_file_info(self, req):
        name, data = self._file(req)
        return {"t": "file_info", "name": name, "size": len(data), "sha256": hashlib.sha256(data).hexdigest()}

    async def _do_file_get(self, req):
        _, data = self._file(req)
        off = int(req["off"])
        if not 0 <= off < len(data):
            raise ValueError("파일 위치가 맞지 않습니다.")
        part = data[off:off + FILE_PART]
        return {"t": "file_part", "off": off, "data": base64.b64encode(part).decode(), "end": off + len(part) >= len(data)}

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

    async def _do_rag(self, req):
        """뜻으로 찾기 흉내: 묻는 말의 낱말이 많이 든 쪽지부터(진짜 PC 는 pc/honeypc/rag.py 의 벡터)"""
        box = "sent" if req.get("box") == "sent" else "recv"
        src = self.sent if box == "sent" else self.recv
        words = [w for w in str(req.get("q") or "").split() if w]
        score = lambda m: sum(w in (m["title"] + " " + m["text"]) for w in words)     # noqa: E731
        hits = sorted((m for m in src if score(m)), key=lambda m: (-score(m), -m["key"]))[: int(req.get("n") or 20)]
        ans = await self._batches(str(req["id"]), box, hits)
        ans["keys"], ans["left"] = [m["key"] for m in hits], 0
        return ans

    def _sent_one(self, req):
        m = next((x for x in self.sent if x["key"] == int(req["key"])), None)
        if m is None:
            raise ValueError("그 보낸 쪽지를 찾지 못했습니다(PC에서 지웠거나 회수했을 수 있습니다).")
        return m

    async def _do_acks(self, req):
        """지어낸 수신 확인: 받는 사람 가운데 짝수 번째는 보낸 지 1분 뒤에 열었다, 홀수 번째는 아직 — 쪽지 번호가 짝수면 모두 열었다"""
        m = self._sent_one(req)
        names = [w.split(":")[0].split("(")[0] for w in m["from"].split(";") if w] + [c for c in m["cc"].split(", ") if c]
        at = (dt.datetime.strptime(m["at"][:19], "%Y/%m/%d %H:%M:%S") + dt.timedelta(minutes=1)).strftime("%Y/%m/%d %H:%M:%S")
        lst = [{"name": n, "cc": i >= len(names) - len([c for c in m["cc"].split(", ") if c]),
                "at": at if m["key"] % 2 == 0 or i % 2 == 0 else ""} for i, n in enumerate(names)]
        return {"t": "acks", "key": m["key"], "list": lst, "recall": any(not x["at"] for x in lst)}

    async def _do_unread_sent(self, req):
        have = {x["key"] for x in self.sent}
        keys = [k for k in req.get("keys") or [] if k in have]
        return {"t": "unread_sent", "keys": [k for k in keys if (await self._do_acks({"key": k}))["recall"]]}

    async def _do_recall(self, req):
        m = self._sent_one(req)
        if not (await self._do_acks(req))["recall"]:
            raise ValueError("받는 사람이 모두 열어 보아 회수할 수 없습니다.")
        self.sent.remove(m)
        return {"t": "recalled", "key": m["key"], "note": ""}


    # ── 설문(지어낸 것 하나) — 본문에 「'설문' 버튼」이 든 받은 쪽지면 어느 것이든 이 설문이다 ──
    def _survey(self, req):
        m = next((x for x in self.recv if x["key"] == int(req["key"])), None)
        if m is None or "'설문' 버튼" not in m["text"]:
            raise ValueError("설문 알림 메시지가 아닙니다.")
        picked = getattr(self, "survey_picks", None)             # None = 아직 안 냄
        on = picked or set()
        qs = [{"text": "점심 메뉴", "multi": False, "min": 0, "max": 0,
               "opts": [{"id": 101, "text": "짜장", "on": 101 in on}, {"id": 102, "text": "짬뽕", "on": 102 in on}]},
              {"text": "간식 (최소 1개 선택 ~ 최대 2개 선택)", "multi": True, "min": 1, "max": 2,
               "opts": [{"id": 201 + i, "text": t, "on": 201 + i in on} for i, t in enumerate(("떡볶이", "김밥", "순대"))]}]
        return {"t": "survey", "key": m["key"], "id": 1, "title": "가짜 설문", "due": "2030-12-21 00:00:00 (Sat)", "desc": "",
                "flags": "", "state": "open" if picked is None else "done", "qs": qs}

    async def _do_survey(self, req):
        return self._survey(req)

    async def _do_survey_answer(self, req):
        cur = self._survey(req)
        if cur["state"] != "open":
            raise ValueError("이미 응답했거나 마감된 설문입니다.")
        picks = {int(x) for x in req.get("picks") or []}
        for n, q in enumerate(cur["qs"], 1):                     # 쿨메신저가 띄우는 안내 글을 본떴다
            k = sum(o["id"] in picks for o in q["opts"])
            if k == 0 or (q["max"] and k > q["max"]) or k < q["min"]:
                raise ValueError(f"{n}번 문항에 답해주시기 바랍니다.")
        self.survey_picks = picks
        return self._survey(req)

    async def _do_survey_cancel(self, req):
        if self._survey(req)["state"] != "done":
            raise ValueError("취소할 응답이 없습니다(아직 내지 않았거나 마감된 설문입니다).")
        self.survey_picks = None
        return self._survey(req)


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
        full = (await ask("org"))[0]
        assert len(full["groups"]) == len(ORG)
        st = (await ask("org", ver=full["ver"]))[0]
        assert "groups" not in st and st["ver"] == full["ver"], "뼈대가 같으면 상태만"
        assert len(st["st"]) == sum(len(g["people"]) for g in full["groups"]) and set(st["st"]) <= set("012?")
        assert "groups" in (await ask("org", ver="옛것"))[0], "표가 다르면 전부"
        body = "".join([(await ask("body", box="recv", key=keys[-1], off=o))[0]["html"] for o in (0, 300)])
        assert "<table" in body and (await ask("body", box="recv", key=keys[-1], off=600))[0]["end"], "서식 원문은 나눠 온다"
        tt = (await ask("tt", names=["박서연", "김민수", "없는사람"]))[0]
        assert tt["t"] == "tt" and tt["week"] == tt["now"] == 1 and len(tt["who"][0]["cells"][0]) == 6, tt
        book = (await ask("tt_all"))[0]
        assert "base" in book and len(book["weeks"]) == len(book["hw"]) == len(book["mondays"]), "처음에는 전부 온다"
        again = (await ask("tt_all", hb=book["hb"], hw=book["hw"][:-1] + ["x"]))[0]
        assert "base" not in again and list(again["weeks"]) == [str(len(book["hw"]) - 1)], "가진 것은 빼고 다른 주만 온다"
        assert [g["ask"] for g in tt["who"]] == ["박서연", "김민수", "김민수"], "동명이인은 둘 다, 없는 이름은 빠진다"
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
        big = next(m["key"] for m in pc.recv if m["files"] is SAMPLE_FILES)
        info = (await ask("file_info", box="recv", key=big, i=1))[0]
        assert info["size"] == 5_000_000 and info["name"] == "연수자료_5MB.zip", info
        got, parts = b"", 0
        while len(got) < info["size"]:
            p = (await ask("file_get", box="recv", key=big, i=1, off=len(got)))[0]
            assert p["off"] == len(got), p["off"]
            got += base64.b64decode(p["data"])
            parts += 1
        assert p["end"] and hashlib.sha256(got).hexdigest() == info["sha256"], "첨부 받기"
        assert parts == 26, parts
        assert (await ask("file_info", box="recv", key=with_file, i=1))[0]["t"] in ("file_info", "err")
        assert (await ask("file_info", box="recv", key=big, i=9))[0]["t"] == "err", "없는 첨부"
        assert (await ask("file_get", box="recv", key=big, i=1, off=5_000_000))[0]["t"] == "err", "끝을 넘은 위치"
        await pc.push_new()
        assert (await recv())["m"]["key"] > keys[-1], "새 쪽지 밀기"
        await ws.send_str(wire.seal(key, wire.PHONE, {"t": "org", "id": "q1", "ts": int(time.time() * 1000)}))
        assert (await recv())["t"] == "msgs", "같은 id → 전의 답"
    task.cancel()
    await runner.cleanup()
    print(f"가짜 PC 스스로 시험 통과 (요청 {n}개)")


def _file_key(path):
    if os.path.exists(path):
        return wire.key_from_text(open(path).read().strip())
    key = wire.new_key()
    with open(path, "w") as f:
        f.write(wire.key_to_text(key))
    return key


# ── 에이전트 왕복 시험: 중계 서버 + 가짜 PC(진짜 에이전트) + 가짜 폰 ──────
async def agent_selftest():
    """진짜 claude 를 부린다. 쓰기(자동 허용) → 셸(폰 승인) → 막힌 곳 읽기(차단) → 셸(답 없음 = 거부) →
    슬래시 명령 → 옛 승인·같은 명령 되풀이 → 긴급 정지. 모델이 하는 일이라 모양만 본다."""
    import tempfile
    from aiohttp import web
    sys.path.insert(0, os.path.join(HERE, "..", "relay"))
    import server
    runner = web.AppRunner(server.make_app())
    await runner.setup()
    await web.TCPSite(runner, "127.0.0.1", 8798).start()
    key, akey = wire.new_key(), wire.new_key()
    enc = wire.ag_key(akey)
    tmp = tempfile.mkdtemp(prefix="cooler-agent-")
    play = os.path.join(tmp, "play")
    os.makedirs(play)
    pc = FakePc("http://127.0.0.1:8798", key, log=lambda *_: None)
    pc.agent = agentmod.Agent(akey, {"놀이터": play}, pc._say, os.path.join(tmp, "state"),
                              log=lambda s: print("  [에이전트]", s), ask_wait=15)
    task = asyncio.create_task(pc.run())
    n = 0
    evs = []
    async with aiohttp.ClientSession() as s, s.ws_connect(
            f"ws://127.0.0.1:8798/ws?room={wire.room_of(key)}&role=phone") as ws:

        async def recv(t=120):
            while True:
                data = (await asyncio.wait_for(ws.receive(), t)).data
                if data.startswith('{"sys"'):
                    continue
                a = wire.open_(key, wire.PC, data)
                if a["t"] == "ag" and "box" in a:
                    return wire.open_ag(enc, wire.AG_PC, a["box"])
                assert a["t"] == "ag", a                     # 바깥 답(받았다)은 넘긴다

        async def cmd(t, iid=None, **kw):
            nonlocal n
            n += 1
            inner = {"t": t, "id": iid or f"a{n}", "ts": int(time.time() * 1000), **kw}
            await ws.send_str(wire.seal(key, wire.PHONE, {"t": "ag", "id": f"o{n}", "ts": inner["ts"],
                                                          "box": wire.seal_ag(enc, wire.AG_PHONE, inner)}))
            return inner["id"]

        async def both(c, u):                           # 보내고 → 기다린다
            await c
            return await u

        async def until(pred, t=180, on_ask=None):
            while True:
                e = await recv(t)
                evs.append(e)
                show = {k: v for k, v in e.items() if k not in ("t", "sid", "cmds")}
                print("  ←", json.dumps(show, ensure_ascii=False)[:160])
                if e.get("kind") == "ask" and on_ask:
                    await on_ask(e)
                if pred(e):
                    return e

        while not json.loads((await asyncio.wait_for(ws.receive(), 5)).data)["sys"]["pc"]:
            pass
        lst = await both(cmd("ag_list"), until(lambda e: e["t"] == "ag_sessions"))
        assert lst["dirs"] == ["놀이터"] and lst["list"] == [], lst
        assert (await both(cmd("ag_new", dir="없는곳", text="x"), until(lambda e: e["t"] == "err")))["why"]

        asks = []

        async def approve_first(e):
            asks.append(e)
            if len(asks) == 1:                          # 첫 셸만 허용, 다음 것은 답하지 않는다(시간 초과 → 거부)
                await cmd("ag_ok", sid=e["sid"], ask=e["ask"], allow=True)

        await cmd("ag_new", dir="놀이터", text=(
            "다음을 차례로 하나씩 해 줘. 하나가 거부되거나 막혀도 다음 것으로 넘어가. "
            "1) hello.txt 파일을 만들어 '안녕' 이라고 써. 2) 셸(Bash)로 `echo 꿀` 을 실행해. "
            "3) C:\\Windows\\win.ini 파일을 Read 도구로 읽어. 4) 셸로 `echo 두번째` 를 실행해. "
            "끝나면 각 단계가 됐는지 한 줄씩 알려 줘."))
        sess = await until(lambda e: e["t"] == "ag_sessions")
        sid = sess["list"][0]["sid"]
        assert sess["list"][0]["state"] == "run"
        await until(lambda e: e.get("kind") == "done", on_ask=approve_first)
        kinds = [e.get("kind") for e in evs]
        assert "init" in kinds and any(e.get("kind") == "init" and "compact" in e["cmds"] for e in evs), "init 에 명령어 목록"
        done = [e for e in evs if e.get("kind") == "done"][-1]
        assert 0 < done["ctx"] < 100 and done["model"], f"턴이 끝나면 모델과 컨텍스트 비율: {done}"
        assert os.path.exists(os.path.join(play, "hello.txt")), "작업 폴더 안 쓰기는 자동 허용"
        assert asks and asks[0]["tool"] == "Bash", "셸은 폰에 묻는다"
        asked = [e for e in evs if e.get("kind") == "asked"]
        assert asked[0]["allow"] and asked[0]["by"] == "phone", asked
        assert len(asked) < 2 or (not asked[1]["allow"] and asked[1]["by"] == "timeout"), "답이 없으면 거부"
        reads = [e["tid"] for e in evs if e.get("kind") == "tool" and e["tool"] == "Read" and "win.ini" in e["brief"].lower()]
        assert all(any(x.get("tid") == t and x.get("kind") == "tool_end" and not x["ok"] for x in evs) for t in reads), "막힌 곳 읽기"
        assert not any(e.get("kind") == "ask" and "win.ini" in e["brief"].lower() for e in evs), "막힌 곳은 묻지도 않는다"

        old = asks[0]
        assert "이미 끝난" in (await both(cmd("ag_ok", sid=sid, ask=old["ask"], allow=True), until(lambda e: e["t"] == "err")))["why"]
        again = await cmd("ag_list")
        await until(lambda e: e["t"] == "ag_sessions")
        await cmd("ag_list", iid=again)                 # 같은 속 id 를 새 바깥 봉투로 — 무시돼야 한다
        try:
            e = await recv(3)
            raise AssertionError(f"되풀이에 답이 왔다: {e}")
        except asyncio.TimeoutError:
            pass
        fresh = agentmod.Agent(akey, {"놀이터": play}, pc._say, os.path.join(tmp, "state"))
        assert again in fresh.seen, "본 id 는 디스크에 남는다(다시 켠 뒤에도 막힘)"

        evs.clear()
        await cmd("ag_say", sid=sid, text="/context")
        await until(lambda e: e.get("kind") == "done")
        assert any(e.get("kind") == "text" for e in evs), "슬래시 명령의 답"
        got = await both(cmd("ag_log", sid=sid, since=0), until(lambda e: e["t"] == "ag_log"))
        assert got["seq"] > 5, got
        # 모델: 세션을 열면 고를 수 있는 목록이 오고, 열린 세션에서 바꾸면 model 이벤트가 온다. 멈춘 세션은 적어 둔다
        lst = await both(cmd("ag_list"), until(lambda e: e["t"] == "ag_sessions"))
        pick = next(m for m in lst["models"] if m["v"] == "haiku")
        assert lst["list"][0]["model"].startswith("claude-") and pick["id"].startswith("claude-haiku"), lst["models"][:3]
        evs.clear()
        await both(cmd("ag_model", sid=sid, model="haiku"), until(lambda e: e.get("kind") == "model" and e["model"] == pick["id"]))
        assert (await both(cmd("ag_model", sid=sid, model="없는모델"), until(lambda e: e["t"] == "err")))["why"]
        got = await both(cmd("ag_log", sid=sid, since=0), until(lambda e: e["t"] == "ag_log"))     # model 이벤트만큼 번호가 늘었다
        stop = await both(cmd("ag_stop", sid="*"), until(lambda e: e["t"] == "ag_sessions"))
        assert stop["list"][0]["state"] == "off", stop
        kept = await both(cmd("ag_model", sid=sid, model="default"), until(lambda e: e["t"] == "ag_sessions"))
        assert kept["list"][0]["state"] == "off", "멈춘 세션은 열지 않고 적어만 둔다"
        pc.agent = agentmod.Agent(akey, {"놀이터": play}, pc._say, os.path.join(tmp, "state"), ask_wait=15)  # 다시 켠 셈
        assert pc.agent.sessions()["list"][0]["state"] == "off", "다시 켜도 세션 목록이 남는다"
        evs.clear()
        # 멈춘 세션에 그냥 말을 걸면(ag_say) 그 대화를 이어서 연다 — 따로 ag_new(resume) 를 보내지 않아도
        back = await both(cmd("ag_say", sid=sid, text="방금 이 대화에서 만든 파일 이름만 답해. 도구는 쓰지 마."), until(lambda e: e["t"] == "ag_sessions"))
        assert back["list"][0]["sid"] == sid and back["list"][0]["state"] != "off", back
        await until(lambda e: e.get("kind") == "done")
        assert any(e.get("kind") == "text" and "hello" in e["text"] for e in evs), "이어 가기(resume)"
        # 앞 턴의 이벤트 수는 모델이 도구를 몇 번 쓰느냐에 달렸다 — 박아 둔 수가 아니라 ag_log 가 알려 준 마지막 번호에 잇는지 본다
        assert min(e["seq"] for e in evs if e["t"] == "ag_ev") == got["seq"] + 1, "seq 는 이어서 붙는다"
        await both(cmd("ag_stop", sid="*"), until(lambda e: e["t"] == "ag_sessions"))
        audit = open(os.path.join(tmp, "state", "audit.log"), encoding="utf-8").read()
        assert "승인 Bash → 허용(phone)" in audit and "정지 전부" in audit, audit
        named = await both(cmd("ag_name", sid=sid, name="  새   이름  "), until(lambda e: e["t"] == "ag_sessions"))
        assert named["list"][0]["name"] == "새 이름", named
        # 지우기: 목록과 이벤트 기록에서 빠진다. 없는 것을 지우라면 err
        assert os.path.exists(os.path.join(tmp, "state", sid + ".jsonl"))
        gone = await both(cmd("ag_del", sid=sid), until(lambda e: e["t"] == "ag_sessions"))
        assert all(r["sid"] != sid for r in gone["list"]) and not os.path.exists(os.path.join(tmp, "state", sid + ".jsonl")), gone
        assert (await both(cmd("ag_del", sid="../audit"), until(lambda e: e["t"] == "err")))["why"]
    task.cancel()
    await runner.cleanup()
    print(f"에이전트 왕복 시험 통과 (명령 {n}개) — 기록: {tmp}")


async def _main(args):
    key = _file_key(KEY_FILE)
    log = lambda s: print(time.strftime("%H:%M:%S"), s, flush=True)       # noqa: E731
    pc = FakePc(args.url, key, args.allow, log=log)
    akey = _file_key(AGKEY_FILE)
    dirs = dict(d.split("=", 1) for d in args.agent_dir) or {"놀이터": os.path.join(AGENT_DIR, "play")}
    for d in dirs.values():
        os.makedirs(d, exist_ok=True)
    pc.agent = agentmod.Agent(akey, dirs, pc._say, AGENT_DIR, log=log)
    print(f"가짜 PC — 받은 {len(pc.recv)}통, 보낸 {len(pc.sent)}통. 엔터를 치면 새 쪽지를 민다.")
    print("짝짓기 링크(가짜 열쇠):", pc.pair_link(), flush=True)
    print("에이전트 링크:", agentmod.pair_link(akey), "· 작업 폴더:", ", ".join(f"{k}={v}" for k, v in dirs.items()), flush=True)
    task = asyncio.create_task(pc.run())

    async def tick():
        if args.once:
            await asyncio.sleep(args.once)
            await pc.push_new()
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
    ap.add_argument("--once", type=float, default=0, help="N초 뒤에 새 쪽지를 한 번 민다(첨부 받기 시험)")
    ap.add_argument("--selftest", action="store_true")
    ap.add_argument("--agent-selftest", action="store_true")
    ap.add_argument("--agent-dir", action="append", default=[], help="이름=경로 — 에이전트 작업 폴더")
    a = ap.parse_args()
    try:
        asyncio.run(selftest() if a.selftest else agent_selftest() if a.agent_selftest else _main(a))
    except KeyboardInterrupt:
        pass
