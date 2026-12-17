# -*- coding: utf-8 -*-
"""인증서 암호 묻고 받기(certpw_ask ⇄ certpw) — 가짜 웹소켓으로 Bridge 만 돌려 본다.
암호 값은 시험용 가짜 글자다. 실제 암호를 여기 쓰지 않는다."""
import asyncio
import json
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from honeypc import bridge, neis_srv, wire

K = bytes(range(32))
FAKE_PW = "fake-pw-for-test"


class FakeWs:
    closed = False

    def __init__(self):
        self.sent = []

    async def send_str(self, s):
        self.sent.append(wire.open_(K, wire.PC, s))


def phone_frame(obj):
    obj = {"id": os.urandom(6).hex(), "ts": int(time.time() * 1000), **obj}
    return wire.seal(K, wire.PHONE, obj)


async def answer_when_asked(b, ws, reply):
    """PC 가 certpw_ask 를 밀면 폰처럼 답한다."""
    for _ in range(100):
        asks = [f for f in ws.sent if f.get("t") == "certpw_ask"]
        if asks:
            await b._on_frame(phone_frame({"t": "certpw", "rq": asks[-1]["rq"], **reply}))
            return asks[-1]
        await asyncio.sleep(0.01)
    raise AssertionError("PC 가 묻지 않았다")


def new_bridge():
    logs = []
    b = bridge.Bridge("https://example.invalid", K, ":memory:", log=logs.append)
    b.ws, b.phones = FakeWs(), 1
    return b, logs


async def main():
    # 1) 폰이 준다 → PC 가 받는다. 로그에는 암호가 없다
    b, logs = new_bridge()
    task = asyncio.create_task(b.ask_cert_pw("시험"))
    ask = await answer_when_asked(b, b.ws, {"pw": FAKE_PW})
    assert await task == FAKE_PW
    assert ask["why"] == "시험" and len(ask["rq"]) == 32
    assert not b._pw_waits, "끝난 물음은 지운다"
    assert {"t": "ok"} == {k: v for k, v in b.ws.sent[-1].items() if k != "re"}
    assert all(FAKE_PW not in json.dumps(x, ensure_ascii=False) for x in logs + list(b.seen.values())), "암호가 로그·기억에 남으면 안 된다"

    # 2) 폰이 거절 → NoPassword(폰이 준 까닭)
    b, logs = new_bridge()
    task = asyncio.create_task(b.ask_cert_pw())
    await answer_when_asked(b, b.ws, {"pw": None, "no": "폰에 암호가 저장되어 있지 않습니다."})
    try:
        await task
        raise AssertionError("거절인데 받았다")
    except neis_srv.NoPassword as e:
        assert "저장되어 있지 않" in str(e)

    # 3) PC 가 묻지 않은 rq 로 온 암호는 받지 않는다(err)
    b, logs = new_bridge()
    await b._on_frame(phone_frame({"t": "certpw", "rq": "0" * 32, "pw": FAKE_PW}))
    assert b.ws.sent[-1]["t"] == "err"
    assert all(FAKE_PW not in x for x in logs)

    # 4) 폰이 없으면 묻지도 않고 NoPassword
    b, logs = new_bridge()
    b.phones = 0
    try:
        await b.ask_cert_pw()
        raise AssertionError("폰이 없는데 받았다")
    except neis_srv.NoPassword:
        pass
    assert not b.ws.sent

    # 5) 시간 초과
    b, logs = new_bridge()
    bridge.CERT_PW_WAIT = 0.2
    try:
        await b.ask_cert_pw()
        raise AssertionError("답이 없는데 받았다")
    except neis_srv.NoPassword as e:
        assert "초 안에" in str(e)
    assert not b._pw_waits


asyncio.run(main())
print("certpw ok")
