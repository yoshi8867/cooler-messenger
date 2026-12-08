# -*- coding: utf-8 -*-
"""봉투 규약 기준값. 폰 앱(코틀린 WireTest)과 같은 값을 쓴다 — 한쪽만 바꾸면 서로 못 읽는다."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from coolpass import bridge, wire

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
