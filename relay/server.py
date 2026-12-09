# -*- coding: utf-8 -*-
"""쿨러메신저 중계 서버 (Render 에 올리는 것).

하는 일은 하나뿐이다: 같은 방(room)에 붙은 PC 와 폰 사이에서 암호문을 그대로 건네준다.

쪽지 내용은 PC 와 폰만 아는 열쇠로 암호화돼 지나가므로 이 서버는 읽지 못한다.
아무것도 저장하지 않고(메모리에도 남기지 않음), 내용을 로그에 찍지 않는다.
방 번호는 열쇠에서 한 방향으로 뽑은 값이라, 방 번호를 알아도 열쇠는 알 수 없다.
"""
import asyncio
import json
import os
import re

from aiohttp import WSMsgType, web


MAX_FRAME = 512 * 1024      # 한 프레임 최대 크기
MAX_PHONES = 4              # 한 방에 붙을 수 있는 폰(탭) 수
ROOM_RE = re.compile(r"^[0-9a-f]{32}$")
DEV_RE = re.compile(r"^[0-9A-Za-z-]{8,64}$")
SEND_WAIT = 15              # 한 프레임을 건네는 데 기다리는 한도(초). 넘으면 죽은 연결로 보고 끊는다

rooms = {}                  # room -> {"pc": ws | None, "phones": {ws: 기기 표(없으면 "")}} — 먼저 붙은 폰이 앞


async def _send(ws, text):
    """한 프레임을 건넨다. 받는 쪽이 죽어 있어(끊긴 줄 모르는 연결) 오래 걸리면 그 연결을 끊는다 —
    죽은 연결 하나가 다른 사람의 프레임까지 붙잡지 않게."""
    try:
        await asyncio.wait_for(ws.send_str(text), SEND_WAIT)
    except Exception:
        _drop(ws)


def _drop(ws):
    """연결을 끊는다(기다리지 않는다 — 죽은 연결은 닫는 것도 오래 걸릴 수 있다)."""
    async def close():
        try:
            await asyncio.wait_for(ws.close(), 5)
        except Exception:
            pass
    asyncio.ensure_future(close())


async def _tell(ws, **obj):
    """서버가 직접 하는 말(암호문이 아님). 붙어 있는 상대가 있는지 정도만 알린다."""
    await _send(ws, json.dumps({"sys": obj}))


async def _presence(room):
    r = rooms.get(room)
    if not r:
        return
    if r["pc"] is not None:
        await _tell(r["pc"], phones=len(r["phones"]))
    for p in list(r["phones"]):
        await _tell(p, pc=r["pc"] is not None)


async def ws_handler(request):
    room = request.query.get("room", "")
    role = request.query.get("role", "")
    if not ROOM_RE.match(room) or role not in ("pc", "phone"):
        return web.Response(status=400, text="bad request")
    dev = request.query.get("dev", "")
    if not DEV_RE.match(dev):
        dev = ""
    r = rooms.setdefault(room, {"pc": None, "phones": {}})

    ws = web.WebSocketResponse(heartbeat=25, max_msg_size=MAX_FRAME)
    await ws.prepare(request)
    if role == "pc":
        old, r["pc"] = r["pc"], ws
        if old is not None:                 # PC 는 방마다 하나 — 새로 붙은 쪽이 이긴다
            _drop(old)
    else:
        # 같은 폰이 다시 붙었으면 옛 연결을 내보낸다(통신망이 바뀌면 옛 연결이 끊긴 줄 모르고 남는다).
        # 그래도 자리가 없으면 가장 먼저 붙은 것을 내보낸다 — 거절하면 죽은 연결들 때문에 아무도 못 붙는다.
        for old in [p for p, d in r["phones"].items() if dev and d == dev]:
            r["phones"].pop(old, None)
            _drop(old)
        while len(r["phones"]) >= MAX_PHONES:
            old = next(iter(r["phones"]))
            r["phones"].pop(old, None)
            _drop(old)
        r["phones"][ws] = dev
    await _presence(room)

    try:
        async for msg in ws:
            if msg.type != WSMsgType.TEXT:
                continue
            if not msg.data.startswith('{"n"'):     # 암호문 봉투만 건넨다 ("sys" 흉내 차단)
                continue
            if role == "pc":
                await asyncio.gather(*[_send(p, msg.data) for p in list(r["phones"])])
            elif r["pc"] is not None and ws in r["phones"]:      # 내보낸 폰의 말은 건네지 않는다
                await _send(r["pc"], msg.data)
    finally:
        if role == "pc":
            if r["pc"] is ws:
                r["pc"] = None
        else:
            r["phones"].pop(ws, None)
        if r["pc"] is None and not r["phones"]:
            rooms.pop(room, None)
        else:
            await _presence(room)
    return ws


async def health(_request):
    return web.Response(text="ok")


def make_app():
    app = web.Application()
    app.router.add_get("/ws", ws_handler)
    app.router.add_get("/health", health)
    return app


if __name__ == "__main__":
    web.run_app(make_app(), host="0.0.0.0", port=int(os.environ.get("PORT", "8787")),
                access_log=None)       # 접속 로그도 남기지 않는다
