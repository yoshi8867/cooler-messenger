# -*- coding: utf-8 -*-
"""쪽지 첨부 표(ag_att → 발송 요청의 att) 시험. 쿨메신저 창은 건드리지 않는다.

    python -X utf8 pc/tests/test_send_att.py
"""
import asyncio
import os
import sys
import tempfile
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
from honeypc import agent, bridge  # noqa: E402


def run(c):
    return asyncio.new_event_loop().run_until_complete(c)


def main():
    tmp = tempfile.mkdtemp()
    root, up, base = (os.path.join(tmp, n) for n in ("root", "up", "base"))
    for d in (root, up, os.path.join(root, "학적")):
        os.makedirs(d)
    for p, data in ((os.path.join(root, "가정통신문.hwp"), b"a" * 300), (os.path.join(root, "학적", "명단.xlsx"), b"b" * 200),
                    (os.path.join(up, "사진.jpg"), b"c" * 100), (os.path.join(root, ".숨김.txt"), b"x")):
        with open(p, "wb") as f:
            f.write(data)
    ag = agent.Agent(os.urandom(32), root, lambda o: None, base, log=lambda *a: None)
    ag.updir = up

    # PC 파일 둘 + 폰에서 올린 것 하나 → 표 하나
    r = run(ag._do_ag_att({"files": [{"dir": "", "name": "가정통신문.hwp"}, {"dir": "학적", "name": "명단.xlsx"},
                                     {"up": os.path.join(up, "사진.jpg")}]}))
    assert r["t"] == "ag_att" and r["n"] == 3 and r["size"] == 600 and len(r["att"]) == 32, r
    got = ag.take_att(r["att"])
    assert [os.path.basename(p) for p in got] == ["가정통신문.hwp", "명단.xlsx", "사진.jpg"], got
    try:                                                    # 한 번 쓰면 없어진다
        ag.take_att(r["att"])
        raise AssertionError("두 번 쓰였다")
    except agent.AgentError:
        pass

    def refused(files, why):
        try:
            run(ag._do_ag_att({"files": files}))
        except agent.AgentError:
            return
        raise AssertionError(why)

    refused([{"up": os.path.join(root, "가정통신문.hwp")}], "올린 자리 밖의 up 경로")
    refused([{"dir": "..", "name": "x"}], "기본 폴더 밖")
    refused([{"dir": "", "name": ".숨김.txt"}], "점으로 시작하는 파일")
    refused([{"dir": "", "name": "없는.hwp"}], "없는 파일")
    refused([], "빈 목록")
    refused([{"dir": "", "name": "가정통신문.hwp"}] * (agent.ATT_N + 1), "개수 한도")
    keep = agent.ATT_MAX
    agent.ATT_MAX = 500
    refused([{"dir": "", "name": "가정통신문.hwp"}, {"dir": "학적", "name": "명단.xlsx"}, {"up": os.path.join(up, "사진.jpg")}], "합계 한도")
    agent.ATT_MAX = keep

    # 지난 표
    r = run(ag._do_ag_att({"files": [{"dir": "", "name": "가정통신문.hwp"}]}))
    ag.atts[r["att"]]["at"] -= agent.ATT_TTL + 1
    try:
        ag.take_att(r["att"])
        raise AssertionError("지난 표가 쓰였다")
    except agent.AgentError:
        pass

    # 발송 요청 쪽: att 가 없으면 파일 없음, 있으면 경로와 늘어난 기다림. 에이전트가 없으면 거절
    me = SimpleNamespace(agent=ag)
    assert bridge.Bridge._files(me, {}) == ([], 15)
    r = run(ag._do_ag_att({"files": [{"dir": "", "name": "가정통신문.hwp"}]}))
    paths, wait = bridge.Bridge._files(me, {"att": r["att"]})
    assert len(paths) == 1 and 30 <= wait <= bridge.SEND_FILE_WAIT, (paths, wait)
    for who, req in ((me, {"att": "없는표"}), (SimpleNamespace(agent=None), {"att": "아무거나"})):
        try:
            bridge.Bridge._files(who, req)
            raise AssertionError("거절해야 한다")
        except ValueError:
            pass
    print("send att ok")


if __name__ == "__main__":
    main()
