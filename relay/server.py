# -*- coding: utf-8 -*-
"""쿨러메신저 중계 서버 (Render 에 올리는 것).

하는 일은 하나뿐이다: 같은 방(room)에 붙은 PC 와 폰 사이에서 암호문을 그대로 건네준다.

쪽지 내용은 PC 와 폰만 아는 열쇠로 암호화돼 지나가므로 이 서버는 읽지 못한다.
아무것도 저장하지 않고(메모리에도 남기지 않음), 내용을 로그에 찍지 않는다.
방 번호는 열쇠에서 한 방향으로 뽑은 값이라, 방 번호를 알아도 열쇠는 알 수 없다.
"""
import json
import os
import re

from aiohttp import WSMsgType, web


MAX_FRAME = 512 * 1024      # 한 프레임 최대 크기
MAX_PHONES = 4              # 한 방에 붙을 수 있는 폰(탭) 수
ROOM_RE = re.compile(r"^[0-9a-f]{32}$")

rooms = {}                  # room -> {"pc": ws | None, "phones": set(ws)}


async def _tell(ws, **obj):
    """서버가 직접 하는 말(암호문이 아님). 붙어 있는 상대가 있는지 정도만 알린다."""
    try:
        await ws.send_str(json.dumps({"sys": obj}))
    except Exception:
        pass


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
    r = rooms.setdefault(room, {"pc": None, "phones": set()})
    if role == "phone" and len(r["phones"]) >= MAX_PHONES:
        return web.Response(status=429, text="too many")

    ws = web.WebSocketResponse(heartbeat=25, max_msg_size=MAX_FRAME)
    await ws.prepare(request)
    if role == "pc":
        old, r["pc"] = r["pc"], ws
        if old is not None:                 # PC 는 방마다 하나 — 새로 붙은 쪽이 이긴다
            await old.close()
    else:
        r["phones"].add(ws)
    await _presence(room)

    try:
        async for msg in ws:
            if msg.type != WSMsgType.TEXT:
                continue
            if not msg.data.startswith('{"n"'):     # 암호문 봉투만 건넨다 ("sys" 흉내 차단)
                continue
            if role == "pc":
                for p in list(r["phones"]):
                    try:
                        await p.send_str(msg.data)
                    except Exception:
                        pass
            elif r["pc"] is not None:
                try:
                    await r["pc"].send_str(msg.data)
                except Exception:
                    pass
    finally:
        if role == "pc":
            if r["pc"] is ws:
                r["pc"] = None
        else:
            r["phones"].discard(ws)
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
