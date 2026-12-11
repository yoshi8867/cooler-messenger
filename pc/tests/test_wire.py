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
assert j("Read", file_path=r"C:\Windows\win.ini") == "block", "시스템 폴더는 읽기도 막는다"
assert j("Read", file_path="/c/Windows/win.ini") == "block", "git bash 꼴 경로"
assert j("Read", file_path=os.path.join(os.environ.get("APPDATA", ""), "HoneyMessengerPC", "config.json")) == "block"
assert j("Read", file_path=".env") == "block" and j("Read", file_path=".env.local") == "block"
assert j("Read", file_path=".venv/x.py") == "allow", ".venv 는 .env 가 아니다"
assert j("Grep", path=os.path.join(os.path.expanduser("~"), ".ssh")) == "block"
assert j("Bash", command="type %APPDATA%\\HoneyMessengerPC\\config.json") == "block"
assert j("Bash", command="python -m honeypc.compose") == "block", "발송 길"
assert j("Bash", command="cat .env") == "block"
assert j("Bash", command=r'python q.py "C:\Users\x\AppData\Local\CoolMessenger\Memo\a.udb"') == "ask", "쪽지 DB 를 읽는 것은 묻고 한다"
assert j("Bash", command=r'python -c "open(\"C:\\Users\\x\\AppData\\Local\\CoolMessenger\\Memo\\a.udb\")"') == "ask", "역슬래시를 겹쳐 적어도"
assert j("Bash", command='ls "/c/Users/x/Documents/CoolMessenger Files/Received Files/2026"') == "ask", "받은 파일 폴더도"
assert j("Bash", command="sqlite3 'file:C:/Users/x/AppData/Local/CoolMessenger/Memo/a.udb?mode=ro'") == "ask"
assert j("Bash", command="taskkill /im CoolMessenger.exe") == "block", "쿨메신저 프로그램은 못 건드린다"
assert j("Bash", command=r'start "" "C:\CoolMessenger\CoolMessenger.exe"') == "block"
assert j("Bash", command="cat ~/.claude/.credentials.json") == "block"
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
