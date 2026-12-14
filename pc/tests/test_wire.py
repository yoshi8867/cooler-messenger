# -*- coding: utf-8 -*-
"""봉투 규약 기준값. 폰 앱(코틀린 WireTest)과 같은 값을 쓴다 — 한쪽만 바꾸면 서로 못 읽는다."""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from honeypc import bridge, wire

K = bytes(range(32))
NONCE = bytes(range(100, 112))
PLAIN = {"t": "hello", "id": "a1", "ts": 1796700000000, "since": 12468, "말": "한글 ✓"}
FRAME = ('{"n":"ZGVmZ2hpamtsbW5v","c":"jhPdKNz9mtJaLemZmJaS4c0iiNymrWToSTHKrA8xpLP8Kwb/3DrUfORsKfbfhmpjiMHmH4Gf'
         '+0IVXVuZnIZ4ckbmUFGy9KZMWhA8agU0g8+NtKMolMQ52W9gJg=="}')


def fails(f):
    try:
        f()
    except ValueError:
        return True
    return False


assert wire.key_to_text(K) == "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
assert wire.key_from_text(wire.key_to_text(K)) == K
assert wire.room_of(K) == "610f0507298065cc3d8d784b6d49a767"
assert wire.seal(K, wire.PHONE, PLAIN, NONCE) == FRAME
assert wire.open_(K, wire.PHONE, FRAME) == PLAIN
assert fails(lambda: wire.open_(K, wire.PC, FRAME)), "보낸 쪽이 다르면 풀리면 안 된다"
assert fails(lambda: wire.open_(K, wire.PHONE, FRAME.replace("jhPd", "jhPe"))), "고친 암호문은 풀리면 안 된다"
assert fails(lambda: wire.open_(bytes(32), wire.PHONE, FRAME)), "다른 열쇠로는 풀리면 안 된다"
assert wire.seal(K, wire.PC, PLAIN) != wire.seal(K, wire.PC, PLAIN), "난수는 매번 달라야 한다"

assert bridge.parse_person("(홍길동:부장(겸))내선 711") == ("홍길동", "부장(겸)", "내선 711", "711")
assert bridge.parse_person("(홍길동:기획2(홍보, 행사))_720") == ("홍길동", "기획2(홍보, 행사)", "720", "720")
assert bridge.parse_person("(테스트)") == ("테스트", "", "", "")
# 에이전트 속봉투: 열쇠는 ag_key(A), 덧붙임 인증값은 b"pc-ag"/b"phone-ag" — 바깥 봉투와 서로 섞이지 않는다
AE = wire.ag_key(K)
AG_PLAIN = {"t": "ag_list", "id": "g1", "ts": 1796700000000}
AG_FRAME = '{"n":"ZGVmZ2hpamtsbW5v","c":"Vldu/31Muqxv9qdjF7ByiDrlceFsBwjEx/vxhtNiEgUKFG4GO/P4dnAfdMdgzkAeJOZfHz1YyAocZAvY"}'
assert AE.hex() == "fda9151b8ce90279f9a7dcee0b877330cd501cf10d2fa7c7abe67e44184866cf"
assert wire.seal_ag(AE, wire.AG_PHONE, AG_PLAIN, NONCE) == AG_FRAME
assert wire.open_ag(AE, wire.AG_PHONE, AG_FRAME) == AG_PLAIN
assert fails(lambda: wire.open_ag(AE, wire.AG_PC, AG_FRAME)), "보낸 쪽이 다르면 풀리면 안 된다"
assert fails(lambda: wire.open_(K, wire.PHONE, AG_FRAME)), "쪽지 열쇠로는 속봉투가 풀리면 안 된다"
assert fails(lambda: wire.open_ag(AE, wire.PHONE, wire.seal_ag(AE, wire.AG_PHONE, AG_PLAIN))), "AAD 가 다르면 안 된다"

# 에이전트 판정: 자동 / 폰 승인 / 차단
from honeypc import agent
W = agent._norm(os.path.join(os.path.expanduser("~"), "놀이터"), "/")
B = [agent._norm(b, "/") for b in agent.default_blocked()]
j = lambda tool, **inp: agent.judge(tool, inp, W, B)[0]          # noqa: E731
assert j("Read", file_path="a.txt") == "allow"
assert j("Write", file_path="sub/b.txt") == "allow", "작업 폴더 안 쓰기는 자동"
assert j("Edit", file_path=os.path.join(os.path.expanduser("~"), "딴곳", "c.txt")) == "ask", "폴더 밖 쓰기는 묻는다"
assert j("Write", file_path="../탈출.txt") == "ask", "../ 로 빠져나가면 밖"
assert j("Bash", command="ls") == "ask", "셸은 전부 묻는다"
assert j("PowerShell", command="Get-ChildItem") == "ask"
assert j("WebFetch", url="https://example.com") == "ask"
assert j("mcp__x__y") == "ask", "모르는 도구는 묻는다"
# 막는 것은 꿀메신저PC 의 열쇠(설정 폴더)와 로그인 자격증명뿐이다
assert j("Read", file_path=r"C:\Windows\win.ini") == "allow", "시스템 폴더도 읽기는 자동"
assert j("Edit", file_path="/c/Windows/win.ini") == "ask", "거기 쓰는 것은 폴더 밖 쓰기 — 묻는다"
APPCFG = os.path.join(os.environ.get("APPDATA", ""), "HoneyMessengerPC", "config.json")
assert j("Read", file_path=APPCFG) == "block"
assert j("Read", file_path=agent._norm(APPCFG, "/").replace("\\", "/").replace("c:/", "/c/")) == "block", "git bash 꼴 경로"
assert j("Read", file_path=".env") == "ask" and j("Edit", file_path=".env.local") == "ask", ".env 는 읽기도 묻는다"
assert j("Read", file_path=".venv/x.py") == "allow", ".venv 는 .env 가 아니다"
assert j("Grep", path=os.path.join(os.path.expanduser("~"), ".ssh")) == "block"
assert j("Bash", command="type %APPDATA%\\HoneyMessengerPC\\config.json") == "block"
assert j("Bash", command="cat " + agent._norm(APPCFG, "/").replace("\\", "/")) == "block", "설정 폴더 경로를 적은 명령"
assert j("Bash", command="python -m honeypc.compose") == "ask", "이름 낱말로는 막지 않는다(폰 승인)"
assert j("Bash", command="cd pc && build.bat && dir dist\\꿀메신저PC.exe") == "ask"
assert j("Bash", command="cat .env") == "ask"
assert j("Bash", command=r'python q.py "C:\Users\x\AppData\Local\CoolMessenger\Memo\a.udb"') == "ask", "쪽지 DB 를 읽는 것은 묻고 한다"
assert j("Bash", command=r'python -c "open(\"C:\\Users\\x\\AppData\\Local\\CoolMessenger\\Memo\\a.udb\")"') == "ask", "역슬래시를 겹쳐 적어도"
assert j("Bash", command='ls "/c/Users/x/Documents/CoolMessenger Files/Received Files/2026"') == "ask", "받은 파일 폴더도"
assert j("Bash", command="sqlite3 'file:C:/Users/x/AppData/Local/CoolMessenger/Memo/a.udb?mode=ro'") == "ask"
assert j("Bash", command="tasklist | findstr CoolMessenger.exe") == "ask"
assert j("Bash", command=r'dir "C:\Program Files\Git"') == "ask"
assert j("Read", file_path=r"C:\Users\x\AppData\Local\CoolMessenger\Memo\a.udb") == "allow"
assert j("Bash", command="cat ~/.claude/.credentials.json") == "block"

# 에이전트 기록 다시 주기(ag_log): 끝의 n개를 묶음으로, before 로 거슬러 올라가며. n 이 없으면(옛 폰) 하나씩
import asyncio, tempfile as _tf


async def _log_test(base):
    out = []

    async def say(obj):
        out.append(wire.open_ag(AE, wire.AG_PC, obj["box"]))

    ag = agent.Agent(K, None, say, base)
    ag.book["s1"] = {"dir": "", "name": "", "seq": 250, "at": 0, "model": ""}     # 장부에 있는 세션의 기록만 준다
    with open(ag.file("s1.jsonl"), "w", encoding="utf-8") as f:
        for i in range(1, 251):
            e = {"t": "ag_ev", "sid": "s1", "seq": i, "kind": "init" if i == 3 else "text", "text": "가" * (60_000 if i == 240 else 10)}
            if i == 3:
                e["cmds"] = ["compact", "clear"]
            f.write(json.dumps(e, ensure_ascii=False) + "\n")
        f.write("깨진 줄\n")

    async def log(**req):
        out.clear()
        ans = await ag._do_ag_log({"sid": "s1", **req})
        seqs = [e["seq"] for o in out if o["t"] == "ag_evs" for e in o["evs"]]
        return ans, seqs, [o["t"] for o in out]

    ans, seqs, kinds = await log(since=0, n=100)                  # 처음 열 때: 끝의 100개
    assert seqs == list(range(151, 251)) and ans["seq"] == 250 and ans["more"] is True, ans
    assert len(kinds) == 3 and set(kinds) == {"ag_evs"}, "큰 것(글 한 조각의 한도)이 끼면 그것만 따로 묶는다"
    assert ans["cmds"] == ["compact", "clear"], "준 것에 init 이 없으면 명령어 목록을 따로 알려 준다"
    ans, seqs, _ = await log(before=151, n=100)                   # 「이전 대화 더 보기」
    assert seqs == list(range(51, 151)) and ans["more"] is True and ans["before"] == 151 and "cmds" not in ans, ans
    ans, seqs, _ = await log(before=51, n=100)
    assert seqs == list(range(1, 51)) and ans["more"] is False, ans
    ans, seqs, _ = await log(before=1, n=100)
    assert seqs == [] and ans["more"] is False, ans
    ans, seqs, kinds = await log(since=245, n=100)                # 빠진 것만
    assert seqs == [246, 247, 248, 249, 250] and ans["more"] is True and len(kinds) == 1, ans
    ans, seqs, _ = await log(since=250, n=100)
    assert seqs == [] and ans["seq"] == 250, ans
    ans, seqs, _ = await log(since=0, n=300)                      # 다 들어가면 더 없다
    assert len(seqs) == 250 and ans["more"] is False and "cmds" not in ans, ans
    ans, seqs, kinds = await log(since=248)                       # 옛 폰: ag_ev 로 하나씩
    assert kinds == ["ag_ev", "ag_ev"] and [o["seq"] for o in out] == [249, 250] and ans == {"t": "ag_log", "sid": "s1", "seq": 250}, ans
    ans, seqs, _ = await log(sid="없는세션", since=0, n=100)
    assert seqs == [] and ans["more"] is False, ans

with _tf.TemporaryDirectory() as _d:
    asyncio.run(_log_test(_d))
print("모두 통과")

# 조직도: 뼈대가 같으면 상태만, 사람이 바뀌면 전부
G = [{"dept": "정보", "path": "학교 › 정보", "people": [{"name": "가", "role": "r", "tail": "", "ext": "1", "st": "온라인"},
                                                      {"name": "나", "role": "r", "tail": "", "ext": "2", "st": "?"}]},
     {"dept": "교무", "path": "학교 › 교무", "people": [{"name": "다", "role": "r", "tail": "", "ext": "3", "st": "부재중"}]}]
a = wire.org_reply(G, None)
assert a["groups"] == G and len(a["ver"]) == 16
G[0]["people"][0]["st"] = "로그오프"                       # 상태만 바뀜 → 표는 그대로
assert wire.org_reply(G, a["ver"]) == {"t": "org", "ver": a["ver"], "st": "0?2"}
G[1]["people"][0]["ext"] = "9"                             # 내선이 바뀜 → 전부
assert "groups" in wire.org_reply(G, a["ver"]) and wire.org_reply(G, a["ver"])["ver"] != a["ver"]


# 조직도: 폰이 고침을 안다고 하면(patch) 바뀐 데만 — 사람 하나 추가·삭제·글자 바뀜, 묶음 추가·삭제·자리 바뀜
import copy


def applied(old, fix):                                  # 폰이 하는 일 그대로
    out = []
    for f in fix:
        if isinstance(f, int):
            out.append(copy.deepcopy(old[f]))
        elif "ops" in f:
            g = copy.deepcopy(old[f["i"]])
            for at, n, people in f["ops"]:
                g["people"][at:at + n] = people
            out.append(g)
        else:
            out.append(f)
    return out


def P(n, st="온라인"):
    return {"name": n, "role": "r", "tail": "", "ext": "", "st": st}


memo = {}
A = [{"dept": d, "path": "학교 › " + d, "people": [P(d + str(i)) for i in range(12)]} for d in "가나다라"]
va = wire.org_reply(A, None, memo, True)
assert "groups" in va
B = copy.deepcopy(A)
B[1]["people"].insert(3, P("새사람", "부재중"))           # 한 명 추가
B[2]["people"][5]["tail"] = "출장"                       # 상태 글 바뀜
del B[3]["people"][0], B[3]["people"][-1]               # 두 명 빠짐
B.insert(1, {"dept": "마", "path": "학교 › 마", "people": [P("마0")]})     # 새 묶음
vb = wire.org_reply(B, va["ver"], memo, True)
assert "groups" not in vb and vb["patch"][0] == 0 and len(vb["st"]) == sum(len(g["people"]) for g in B)
got = applied(A, vb["patch"])
strip = lambda gs: [[g["dept"], g["path"], [[p[k] for k in ("name", "role", "tail", "ext")] for p in g["people"]]] for g in gs]
assert strip(got) == strip(B), "고친 것이 새 뼈대와 같다"
assert len(json.dumps(vb["patch"], ensure_ascii=False)) < len(json.dumps(B, ensure_ascii=False)) // 4
assert "groups" in wire.org_reply(B, va["ver"], memo, False), "고침을 모르는 옛 폰에는 전부"
assert "groups" in wire.org_reply(B, "모르는표", memo, True), "기억에 없는 표면 전부"
assert "groups" in wire.org_reply(B, va["ver"], None, True)
C = [B[4], B[0]]                                        # 묶음이 빠지고 자리가 바뀜
vc = wire.org_reply(C, vb["ver"], memo, True)
assert vc["patch"] == [4, 0]
print("조직도 고침 통과")

# 이모티콘: 일반 글에는 없고 서식 원문에만 있는 그림을 글에 표시로 적는다
import base64, zlib
from honeypc import db
IMG = '<img src="https://sticker.coolmessenger.com/stickerQ/image_pack/stickerQ_001.png">'
comp = lambda h: "{COMP}" + base64.b64encode(zlib.compress(h.encode("utf-16-le"))).decode()
assert db.with_stickers("", comp("<div>" + IMG + IMG.replace("stickerQ", "emoticonA") + "</div>")) == "(이모티콘 2개)"
assert db.with_stickers("안녕하세요 " + chr(13) + chr(10), comp("<div>안녕하세요" + IMG + "</div>")) == "안녕하세요" + chr(10) * 2 + "(이모티콘)"
assert db.with_stickers("글만", comp("<b>글만</b>")) == "글만" and db.with_stickers("글만", None) == "글만" and db.with_stickers(None, "") == ""
assert db.with_stickers("x", "{COMP}깨진것") == "x"
print("이모티콘 표시 통과")

# 시간표 폴더: 설정에 적은 폴더(파일을 적었으면 그것이 든 폴더)의 가장 최근 .Gwa, 거기 없으면 기본 자리
import tempfile
from honeypc import timetable
_d = tempfile.mkdtemp()
_old, _new = os.path.join(_d, "2026_1_x.Gwa"), os.path.join(_d, "2026_2_x.Gwa")
for _i, _p in enumerate((_old, _new)):
    open(_p, "wb").close()
    os.utime(_p, (1_700_000_000 + _i, 1_700_000_000 + _i))
assert timetable.find_file(_d) == _new, "폴더에서 가장 최근 것"
assert timetable.find_file(_old) == _new, "파일을 적어도 그 폴더의 가장 최근 것"
assert timetable.find_file(os.path.join(_d, "없는폴더", "더없는폴더")) == timetable.find_file(""), "없으면 기본 자리"
assert timetable.newest([tempfile.mkdtemp()]) == ""
print("시간표 폴더 통과")

# 설문: 알림 쪽지의 서식 원문에서 설문 번호, 문항 글 끝의 개수 조건, 보기 버튼 글자
from honeypc import survey
_TAG = '<font><b>[설문] 점심</b></font><div id="CoolMessengerSurveyID" style="display:none" class="2013"></div><br>'
assert survey.survey_id(_TAG) == 2013 and survey.survey_id("<div>설문 아님</div>") == 0 and survey.survey_id(None) == 0
assert survey.survey_id('<div class="7" id="CoolMessengerSurveyID"></div>') == 7, "속성 차례가 달라도"
assert survey.limits("점심 (최대 2개 선택)") == (0, 2)
assert survey.limits("저녁 (최소 1개 선택 ~ 최대 2개 선택)") == (1, 2)
assert survey.limits("간식 (최소 3개 선택)") == (3, 0)
assert survey.limits("하나만 고르기") is None and survey.limits("괄호 (참고)") is None and survey.limits("빈 괄호 ()") is None
assert survey.split_opt("선택 짜장") == (True, "짜장") and survey.split_opt("해제 탕수육 큰 것") == (False, "탕수육 큰 것")
assert survey.split_opt("낯선글자") == (False, "낯선글자") and survey.split_opt("") == (False, "")
print("설문 통과")
