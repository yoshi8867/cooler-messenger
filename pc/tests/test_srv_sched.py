# -*- coding: utf-8 -*-
"""압축 봉투 · 복무 자동 받기 시간표 · 날짜마다 받아 두기. 이름은 지어낸 것이다."""
import asyncio
import datetime as dt
import json
import os
import sys
import tempfile
import time

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
from honeypc import bridge, wire

K = bytes(range(32))
NONCE = bytes(range(100, 112))

# ── 압축 봉투 ──
BIG = {"t": "srv", "ok": True, "date": "20261218",
       "items": [{"name": "가나다", "rank": "교사", "kind": "육아시간", "period": "2026-12-18 15:00 ~ 2026-12-18 16:00",
                  "status": "승인완료"}] * 20}
f = wire.seal(K, wire.PC, BIG, NONCE, z=True)
assert f.endswith(',"z":1}') and wire.open_(K, wire.PC, f) == BIG
assert len(f) < len(wire.seal(K, wire.PC, BIG, NONCE)) // 3, "많이 줄어야 한다"
small = {"t": "ok", "re": "a1"}
assert wire.seal(K, wire.PC, small, NONCE, z=True) == wire.seal(K, wire.PC, small, NONCE), "작은 것은 줄이지 않는다"
assert '"z"' not in wire.seal(K, wire.PC, BIG, NONCE), "z 를 안 주면(옛 폰) 그대로"
# 폰(코틀린 WireTest.zipped)이 같은 봉투를 푼다 — 그쪽 기준값
ZPLAIN = {"t": "srv", "date": "20261218", "pad": "가나다라마바" * 300}
ZFRAME = wire.seal(K, wire.PC, ZPLAIN, NONCE, z=True)
print("ZFRAME", ZFRAME)

# ── 시간표 ──
S = dict(bridge.SCHED_DEFAULT)
assert S == {"on": True, "from": "07:00", "to": "16:00", "every": 30}
fri = lambda h, m: dt.datetime(2026, 12, 18, h, m)          # 2026-12-18 은 금요일
assert fri(0, 0).weekday() == 4
assert bridge.due_slot(fri(6, 59), S) is None, "시작 전"
assert bridge.due_slot(fri(7, 0), S) == ("20261218 07:00", False)
assert bridge.due_slot(fri(7, 29), S) == ("20261218 07:00", False)
assert bridge.due_slot(fri(12, 45), S) == ("20261218 12:30", False)
assert bridge.due_slot(fri(16, 0), S) == ("20261218 16:00", True), "마지막 회차"
assert bridge.due_slot(fri(16, 20), S) == ("20261218 16:00", True), "마지막 회차는 조금 늦어도 따라잡는다"
assert bridge.due_slot(fri(16, 30), S) is None, "한참 지나면 받지 않는다"
assert bridge.due_slot(fri(22, 0), S) is None
assert bridge.due_slot(dt.datetime(2026, 12, 19, 10, 0), S) is None, "토요일"
assert bridge.due_slot(dt.datetime(2026, 12, 20, 10, 0), S) is None, "일요일"
assert bridge.due_slot(fri(10, 0), {**S, "on": False}) is None, "끔"
S2 = {"on": True, "from": "07:00", "to": "15:50", "every": 60}
assert bridge.due_slot(fri(15, 0), S2) == ("20261218 15:00", True), "끝에 딱 맞지 않아도 마지막 회차를 안다"
assert bridge.due_slot(fri(14, 0), S2) == ("20261218 14:00", False)
assert [d.isoformat() for d in bridge.skip_days(dt.date(2026, 12, 18))] == ["2026-12-19", "2026-12-20"]
assert bridge.skip_days(dt.date(2026, 12, 17)) == [], "목요일 다음은 평일"
assert [d.day for d in bridge.week_rest(dt.date(2026, 12, 14))] == [14, 15, 16, 17, 18], "월요일 → 금요일까지"
assert [d.day for d in bridge.week_rest(dt.date(2026, 12, 18))] == [18], "금요일은 그날만"
assert [d.day for d in bridge.week_rest(dt.date(2026, 12, 19))] == [19], "주말은 그날만"
assert bridge.check_sched({"on": 1, "from": "7:00", "to": "16:00", "every": "30"}) == S
for bad in ({"from": "16:00", "to": "07:00", "every": 30}, {"from": "07:00", "to": "16:00", "every": 5},
            {"from": "25:00", "to": "26:00", "every": 30}, {"from": "x", "to": "16:00", "every": 30}):
    try:
        bridge.check_sched(bad)
        raise AssertionError(f"받으면 안 된다: {bad}")
    except ValueError:
        pass


# ── 날짜마다 받아 두기 · 시간표 저장 · 압축 알아듣기 ──
class FakeWs:
    closed = False

    def __init__(self):
        self.raw = []

    async def send_str(self, s):
        self.raw.append(s)


def phone_frame(obj):
    return wire.seal(K, wire.PHONE, {"id": os.urandom(6).hex(), "ts": int(time.time() * 1000), **obj})


async def main(d):
    bridge.SRV_FILE = os.path.join(d, "srv_last.json")
    bridge.SCHED_FILE = os.path.join(d, "srv_sched.json")
    b = bridge.Bridge("https://example.invalid", K, ":memory:", log=lambda *a: None)
    b.ws, b.phones = FakeWs(), 1

    async def ask(obj):
        await b._on_frame(phone_frame(obj))
        return wire.open_(K, wire.PC, b.ws.raw[-1])

    today = time.strftime("%Y%m%d")
    tom = (dt.date.today() + dt.timedelta(days=1)).strftime("%Y%m%d")
    old = (dt.date.today() - dt.timedelta(days=5)).strftime("%Y%m%d")
    # 옛 꼴 파일(하루치)도 읽는다
    with open(bridge.SRV_FILE, "w", encoding="utf-8") as fp:
        json.dump({"date": old, "items": []}, fp)
    assert list(b._srv_days()) == [old]
    b._srv_keep({"date": today, "at": "t", "items": [{"name": "가나다"}]})
    b._srv_keep({"date": tom, "at": "t", "items": [{"name": "라마바"}]})
    assert sorted(b._srv_days()) == [today, tom], "옛 날짜는 버린다"

    r = await ask({"t": "srv_get"})
    assert r["t"] == "srv_last" and r["date"] == today and r["items"] == [{"name": "가나다"}], "옛 폰을 위해 오늘 것을 겉에"
    assert sorted(x["date"] for x in r["days"]) == [today, tom] and r["running"] is False
    assert r["sched"] == bridge.SCHED_DEFAULT, "파일이 없으면 기본값"
    assert '"z"' not in b.ws.raw[-1], "zip 을 밝히기 전에는 줄이지 않는다"

    r = await ask({"t": "srv_sched", "on": True, "from": "07:30", "to": "15:30", "every": 60, "zip": 1})
    assert r == {"t": "srv_sched", "on": True, "from": "07:30", "to": "15:30", "every": 60, "re": r["re"]}
    assert b._sched()["every"] == 60 and b.zip_ok
    b._srv_keep(dict(BIG, date=today))                      # 1KB 넘게
    r = await ask({"t": "srv_get"})
    assert r["sched"]["from"] == "07:30" and len(r["items"]) == 20
    assert b.ws.raw[-1].endswith(',"z":1}'), "알아듣는 폰에게는 큰 것을 줄여 보낸다"
    r = await ask({"t": "srv_sched", "on": True, "from": "16:00", "to": "07:00", "every": 30})
    assert r["t"] == "err" and b._sched()["from"] == "07:30", "틀린 시간표는 두지 않는다"

    # 여러 날짜를 한 번에 받아 날짜마다 민다 — 마지막 것만 more=false
    async def fake_days(ymds, *a, **k):
        return [{"date": y, "at": "t2", "items": []} for y in ymds]
    keep = bridge.neis_srv.fetch_days
    bridge.neis_srv.fetch_days = fake_days
    try:
        n = len(b.ws.raw)
        await b._srv_run([today, tom], "시험")
        pushed = [wire.open_(K, wire.PC, s) for s in b.ws.raw[n:]]
        assert [(p["date"], p["more"]) for p in pushed] == [(today, True), (tom, False)], pushed
        assert b._srv_days()[tom]["at"] == "t2"
    finally:
        bridge.neis_srv.fetch_days = keep


with tempfile.TemporaryDirectory() as _d:
    asyncio.run(main(_d))
print("srv sched ok")
