"""꿀메신저 실물 시험: 로컬 중계 + PC 연결부 + 가짜 폰을 한 프로세스에서 돌린다.

쿨메신저가 켜져 있어야 한다. 인자 없이 돌리면 테스트장기호에게 쪽지 3통(발송·전달·답장)이 실제로 나간다.
  python -X utf8 tests/live_bridge.py nosend   ← 발송 없이 읽기·보안 항목만
"""
import asyncio, json, sys, time, os
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, ROOT); sys.path.insert(0, os.path.join(os.path.dirname(ROOT), "relay"))
import aiohttp
from aiohttp import web
import server
from honeypc import bridge, wire, config, db
sys.stdout.reconfigure(encoding="utf-8")
KEY = wire.new_key(); PORT = 18787; URL = f"http://127.0.0.1:{PORT}"
DB = config.resolve_db_path(config.load_config())
TEST = "테스트장기호"
ok = []
def check(name, cond, extra=""):
    ok.append(bool(cond)); print(("  통과 " if cond else "  실패 ") + name, extra)

class Phone:
    def __init__(self, ws): self.ws, self.n, self.sys = ws, 0, []
    async def ask(self, t, wait=40, rid=None, ts=None, wkey=KEY, **kw):
        self.n += 1
        rid = rid or f"t{os.getpid()}-{self.n}"
        obj = dict(t=t, id=rid, ts=ts or int(time.time() * 1000), **kw)
        await self.ws.send_str(wire.seal(wkey, wire.PHONE, obj))
        return await self.answers(rid, wait)
    async def answers(self, rid, wait):
        got, end = [], time.time() + wait
        while time.time() < end:
            try: m = await self.ws.receive(timeout=max(0.1, end - time.time()))
            except asyncio.TimeoutError: break
            if m.type != aiohttp.WSMsgType.TEXT: break
            if m.data.startswith('{"sys"'): self.sys.append(json.loads(m.data)["sys"]); continue
            a = wire.open_(KEY, wire.PC, m.data)
            if a.get("re") == rid:
                got.append(a)
                if not a.get("more"): break
        return got

async def main():
    runner = web.AppRunner(server.make_app(), access_log=None); await runner.setup()
    await web.TCPSite(runner, "127.0.0.1", PORT).start()
    b = bridge.Bridge(URL, KEY, DB, allow=[TEST], log=lambda s: print("   [PC]", s))
    bt = asyncio.create_task(b.run()); await asyncio.sleep(1.5)
    conn = db.connect(DB); mx = db.max_key(conn)
    async with aiohttp.ClientSession() as s:
        r = await s.get(URL + "/health"); check("서버 health", await r.text() == "ok")
        r = await s.get(URL + f"/ws?room=zz&role=phone"); check("잘못된 방 번호 거절", r.status == 400)
        async with s.ws_connect(f"ws://127.0.0.1:{PORT}/ws?room={wire.room_of(KEY)}&role=phone") as ws:
            p = Phone(ws)
            a = await p.ask("hello", since=mx - 3)
            check("hello: 최근 3통", a and len(a[-1]["msgs"]) <= 3 and a[-1]["max"] == mx, f"{[m['key'] for m in a[-1]['msgs']]}")
            check("서버가 PC 붙어 있음을 알림", {"pc": True} in p.sys)
            t0 = time.time(); a = await p.ask("hello", since=0)
            n = sum(len(x["msgs"]) for x in a)
            check("처음 연결: 최근 200통을 여러 봉투로", n > 150 and not a[-1]["more"], f"{n}통 / 봉투 {len(a)}개 / {time.time()-t0:.1f}초")
            first = a[0]["msgs"][0]["key"]
            a = await p.ask("history", box="recv", before=first, n=50)
            check("옛 쪽지 50통 더", sum(len(x["msgs"]) for x in a) >= 40 and a[-1]["msgs"][-1]["key"] < first)
            a = await p.ask("history", box="sent", before=0, n=5)
            check("보낸 쪽지 5통", len(a[-1]["msgs"]) == 5 and a[-1]["box"] == "sent")
            t0 = time.time(); a = await p.ask("org")
            g = a[-1]["groups"]; who = [(x["dept"], q) for x in g for q in x["people"] if q["name"] == TEST]
            check("조직도", len(g) > 30 and len(who) == 1, f"부서 {len(g)}개 / {sum(len(x['people']) for x in g)}명 / {time.time()-t0:.1f}초 / 테스트계정 상태 {who[0][1]['st'] if who else '?'}")
            dept = who[0][0]
            # 잘못된 것들
            a = await p.ask("send", to="아무개", title="x", body="x", wait=5)
            check("발송 잠금(허용 명단 밖)", a and a[0]["t"] == "err" and "잠금" in a[0]["why"], a[0]["why"] if a else "")
            a = await p.ask("send", to=TEST, title="x", body="x", ts=int(time.time()*1000) - 300000, wait=5)
            check("옛 시각 명령 거절", a and a[0]["t"] == "err" and "시각" in a[0]["why"])
            a = await p.ask("org", wkey=wire.new_key(), wait=3)
            check("다른 열쇠로 싼 것은 무시(답 없음)", a == [])
            await ws.send_str(wire.seal(KEY, wire.PC, {"t": "org", "id": "refl", "ts": int(time.time()*1000)}))
            check("PC 이름으로 싼 것(되돌리기)은 무시", await p.answers("refl", 3) == [])
            # 첨부 받기 (이미 받은 파일 폴더에 있는 것)
            import hashlib, base64
            frow = conn.execute("select MessageKey from tbl_recv where Sender like ? and FilePath like '|1|%' order by MessageKey desc limit 1", (TEST + "%",)).fetchone()
            if frow:
                a = await p.ask("file_info", box="recv", key=frow[0], i=0, wait=60)
                check("첨부 정보", a and a[0]["t"] == "file_info", f"{a[0] if a else ''}")
                if a and a[0]["t"] == "file_info":
                    info, got = a[0], b""
                    while True:
                        q = (await p.ask("file_get", box="recv", key=frow[0], i=0, off=len(got)))[0]
                        if q["t"] != "file_part": break
                        got += base64.b64decode(q["data"])
                        if q["end"]: break
                    check("첨부 조각 받기 + SHA-256", len(got) == info["size"] and hashlib.sha256(got).hexdigest() == info["sha256"], f"{len(got)}바이트")
                    a = await p.ask("file_get", box="recv", key=frow[0], i=0, off=info["size"], wait=5)
                    check("끝을 넘은 위치 거절", a and a[0]["t"] == "err")
                a = await p.ask("file_info", box="recv", key=frow[0], i=9, wait=5)
                check("없는 첨부 거절", a and a[0]["t"] == "err")
            a = await p.ask("send", tos=[{"to": TEST}], ccs=[{"to": "아무개"}], body="x", wait=5)
            check("참조도 발송 잠금", a and a[0]["t"] == "err" and "잠금" in a[0]["why"])
            if "nosend" not in sys.argv and "replyonly" not in sys.argv:
                from honeypc import compose
                stamp = time.strftime("%H:%M:%S")
                a = await p.ask("send", tos=[{"to": TEST, "dept": dept}], body=f"제목 없는 쪽지 {stamp}")
                check("제목 없이 발송(tos 꼴)", a and a[0]["t"] == "sent", f"{a[0] if a else ''}")
                a = await p.ask("send", tos=[{"to": TEST, "dept": dept}], ccs=[{"to": TEST}], title="x", body="x")
                check("참조가 안 들어가면 보내지 않고 닫음", a and a[0]["t"] == "err" and not compose.composes(), f"{a[0].get('why') if a else ''}")
                stamp = time.strftime("%H:%M:%S")
                t0 = time.time()
                a = await p.ask("send", rid="send-" + stamp, to=TEST, dept=dept, title=f"[연결부시험] {stamp}", body=f"폰 요청으로 보낸 쪽지입니다.\n둘째 줄 {stamp}")
                check("발송", a and a[0]["t"] == "sent" and a[0]["to"].startswith(TEST), f"{a[0] if a else ''} {time.time()-t0:.1f}초")
                k1 = a[0].get("key") if a else None
                a = await p.ask("send", rid="send-" + stamp, to=TEST, dept=dept, title=f"[연결부시험] {stamp}", body="같은 id 재전송")
                last = conn.execute("select max(MessageKey) from tbl_send").fetchone()[0]
                check("같은 id 재전송 → 다시 보내지 않고 같은 답", a and a[0].get("key") == k1 and last == k1, f"보낸함 마지막 #{last}")
                src = conn.execute("select MessageKey from tbl_recv where Sender like ? order by MessageKey desc limit 1", (TEST + "%",)).fetchone()
                if src:
                    a = await p.ask("forward", key=src[0], to=TEST, dept=dept, body="전달 시험입니다.")
                    check("전달(첨부 포함)", a and a[0]["t"] == "sent", f"{a[0] if a else ''}")
                    if a and a[0]["t"] == "sent":
                        from honeypc import compose
                        print("   전달 본문 →", repr(compose.sent_text(DB, a[0]["key"])[:120]))
                    a = await p.ask("reply", key=src[0], body=f"답장 시험 {stamp}")
                    check("답장", a and a[0]["t"] == "sent", f"{a[0] if a else ''}")
    b.stop.set(); await asyncio.sleep(0.2); bt.cancel(); await runner.cleanup()
    print(f"\n결과: {sum(ok)}/{len(ok)} 통과")
asyncio.run(main())
