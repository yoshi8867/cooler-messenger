# -*- coding: utf-8 -*-
"""봉투 규약 기준값. 폰 앱(코틀린 WireTest)과 같은 값을 쓴다 — 한쪽만 바꾸면 서로 못 읽는다."""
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

