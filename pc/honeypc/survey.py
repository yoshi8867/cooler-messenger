# -*- coding: utf-8 -*-
"""쿨메신저 설문 — 받은 설문을 읽고, 답을 내고, 낸 답을 물린다. compose 처럼 창 메시지로만 다룬다
(진짜 마우스·키보드 입력도, 초점 이동도 쓰지 않는다).

알아낸 것 (2026-12-14, 시험 설문으로 확인):
  · 설문은 쪽지 DB 에 없다. 쪽지는 알림일 뿐이고, 서식 원문에
    `<div id="CoolMessengerSurveyID" style="display:none" class="설문 번호"></div>` 가 붙어 온다.
  · 메인 창 「설문」 칸의 목록(SysListView32 1773, 열: 설문제목 / 마감일)에 받은 설문이 다 있다.
    행의 lParam = 설문 번호, 그림 번호 = 0 아직 안 냄 · 1 냄 · 3 마감. 「수신 설문」(3256)을 누르면
    받은 설문으로 새로 채운다 — 그 칸이 화면에 안 보여도 된다.
  · 행을 두 번 누르면 창이 뜬다: 안 낸 것은 「수신 설문 - 제목」, 낸 것은 「설문결과 - 제목」.
    제목(RichEdit 1791) · 마감일(1793) · 취지와 설명(1792, 있을 때만 보인다) · 문항마다 작은 대화상자
    (문항 글 RichEdit 1763 + 보기 버튼들). 보기 버튼의 컨트롤 번호가 곧 보기 번호이고,
    버튼 글자는 「해제 짜장」/「선택 짜장」 — 앞 낱말이 고른 상태다.
  · 보기는 버튼에 누름 메시지(WM_LBUTTONDOWN/UP)를 부쳐야 바뀐다. 부모에게 WM_COMMAND 를 부치는 것은 안 먹는다.
  · 문항은 고르기뿐이다(하나 / 여럿). 여럿이고 개수를 정했으면 문항 글 끝에
    「(최대 2개 선택)」·「(최소 1개 선택 ~ 최대 2개 선택)」 이 붙는다. 고를 때는 막지 않고 낼 때 따진다.
  · 「설문완료」(3007): 조건에 안 맞으면 안내 창(제목이 안내 글, [확인] 5025)이 뜨고, 맞으면 묻지 않고 낸 뒤
    창을 숨긴다(없애지 않는다 — 「닫기」 명령으로 치운다).
  · 낸 뒤 다시 열면 「설문결과」: 보기는 못 누르고 3007 이 「설문 취소」가 된다. 누르면 묻지 않고 물리고
    목록 그림이 0 으로 돌아간다. 그 창은 그대로 남는다.
  · 「닫기」(2)는 창을 없앤다.

못 본 것: 마감된 설문을 열었을 때의 모양(「설문결과」에 3007 이 없을 것으로 본다), 파일이 붙은 설문,
          개수를 정하지 않은 여럿 고르기 문항의 글(그래서 그런 문항은 두 개를 눌러 보고 가린다).

설문 문항과 답은 로그에 남기지 않는다.
"""
import ctypes
import re
import time
from ctypes import wintypes

from . import attach, org
from .compose import SendError, _cls, _kids, _lock, _text, _tops, _wait
from .org import OrgError, kernel32, user32

ID_LIST = 1773             # 메인 창 「설문」 칸의 목록
ID_RECV = 3256             # 그 칸의 「수신 설문」
ID_REFRESH = 3259          # 그 칸의 「새로고침」
ID_TITLE, ID_DESC, ID_DUE = 1791, 1792, 1793      # 설문 창: 제목 · 취지와 설명 · 마감일
ID_FLAGS = 1000            # 설문 창: 「무기명 투표, 설문 결과 작성자만 보기」 같은 글(안 보이는 Static)
ID_Q = 1763                # 문항 상자 안의 문항 글
ID_DONE = 3007             # 「설문완료」 — 낸 뒤의 창에서는 「설문 취소」
ID_CLOSE = 2               # 「닫기」
ID_OK = 5025               # 안내 창 [확인]
OPEN_TITLE, RESULT_TITLE = "수신 설문", "설문결과"
IMG_OPEN, IMG_DONE = 0, 1  # 목록 그림: 안 냄 · 냄

WM_COMMAND, WM_LBUTTONDOWN, WM_LBUTTONUP, WM_LBUTTONDBLCLK = 0x0111, 0x0201, 0x0202, 0x0203
LVM_GETITEMW = 0x104B

TAG = re.compile(r'<div[^>]*\bid="CoolMessengerSurveyID"[^>]*>', re.I)
LIMIT = re.compile(r"\((?:최소 (\d+)개 선택)?(?: ~ )?(?:최대 (\d+)개 선택)?\)\s*$")


def survey_id(html):
    """쪽지의 서식 원문에서 설문 번호. 설문 알림이 아니면 0."""
    tag = TAG.search(html or "")
    num = re.search(r'\bclass="(\d+)"', tag.group(0)) if tag else None
    return int(num.group(1)) if num else 0


def limits(text):
    """문항 글 끝의 「(최대 2개 선택)」·「(최소 1개 선택 ~ 최대 2개 선택)」 → (최소, 최대). 그런 꼬리가 없으면 None. 0 은 정하지 않음."""
    m = LIMIT.search(text or "")
    if not m or not (m.group(1) or m.group(2)):
        return None
    return int(m.group(1) or 0), int(m.group(2) or 0)


def split_opt(caption):
    """보기 버튼 글자 「선택 짜장」 → (고름, '짜장')."""
    state, _, label = (caption or "").partition(" ")
    if state in ("선택", "해제"):
        return state == "선택", label
    return False, caption or ""


# ── 창 다루기 ────────────────────────────────────────────────────────────────
def _cap(h, n=2048):
    b = ctypes.create_unicode_buffer(n)
    user32.GetWindowTextW(h, b, n)
    return b.value


def _top(h):
    r = wintypes.RECT()
    user32.GetWindowRect(h, ctypes.byref(r))
    return r.top


def _all_tops(pid):
    """그 프로세스의 최상위 창 모두 — 숨은 것까지(「설문완료」 뒤 숨은 채 남는 창이 있다)."""
    out = []

    def f(h, _):
        p = wintypes.DWORD()
        user32.GetWindowThreadProcessId(h, ctypes.byref(p))
        if p.value == pid:
            out.append(h)
        return True

    user32.EnumWindows(attach._ENUM(f), 0)
    return out


def _on(btn):
    return split_opt(_cap(btn))[0]


def _click(h, x=10, y=10):
    lp = (y << 16) | (x & 0xFFFF)
    user32.PostMessageW(h, WM_LBUTTONDOWN, 1, lp)
    user32.PostMessageW(h, WM_LBUTTONUP, 0, lp)


def _command(w, cid):
    user32.PostMessageW(w, WM_COMMAND, cid, user32.GetDlgItem(w, cid))


def _close(w):
    """설문 창을 없앤다 — 떠 있는 것도, 「설문완료」 뒤 숨은 채 남은 것도."""
    if user32.IsWindow(w):
        _command(w, ID_CLOSE)
        _wait(lambda: not user32.IsWindow(w), 3)


# ── 목록 ─────────────────────────────────────────────────────────────────────
def _find():
    try:
        main, pid = org._find_coolmessenger()
    except OrgError as e:
        raise SendError(str(e))
    lv = next((c for c in _kids(main) if user32.GetDlgCtrlID(c) == ID_LIST and _cls(c) == "SysListView32"), None)
    if not lv:
        raise SendError("쿨메신저의 설문 목록을 찾지 못했습니다.")
    return pid, lv


def _rows(remote, lv):
    """목록의 행마다 (설문 번호, 그림 번호)."""
    out = []
    for i in range(user32.SendMessageW(lv, attach.LVM_GETITEMCOUNT, 0, 0)):
        st = (ctypes.c_uint32 * 15)(0x0002 | 0x0004, i, *([0] * 13))      # LVIF_IMAGE|LVIF_PARAM — 32비트 LVITEMW
        kernel32.WriteProcessMemory(remote.h, remote.buf, ctypes.byref(st), 60, ctypes.byref(remote.n))
        user32.SendMessageW(lv, LVM_GETITEMW, 0, remote.buf)
        kernel32.ReadProcessMemory(remote.h, remote.buf, ctypes.byref(st), 60, ctypes.byref(remote.n))
        out.append((st[8], ctypes.c_int32(st[7]).value))
    return out


def _row(remote, lv, sid):
    """그 설문의 (행 번호, 그림 번호). 목록에 없으면 None."""
    for i, (num, img) in enumerate(_rows(remote, lv)):
        if num == sid:
            return i, img
    return None


def _image(remote, lv, sid):
    hit = _row(remote, lv, sid)
    return hit[1] if hit else None


def _fresh_row(remote, lv, sid):
    """받은 설문 목록을 새로 채우게 하고 그 설문의 행을 찾는다."""
    panel = user32.GetParent(lv)
    for cid in (ID_RECV, ID_REFRESH):
        _command(panel, cid)
        time.sleep(0.3)                                   # 목록을 비우고 다시 채운다(0.1초 안쪽이었다)
        hit = _wait(lambda: _row(remote, lv, sid), 3, 0.3)
        if hit:
            return hit
    raise SendError("쿨메신저의 받은 설문 목록에 그 설문이 없습니다(지워졌을 수 있습니다).")


def _open(pid, remote, lv, sid):
    """목록에서 그 설문을 두 번 눌러 연다 → 새로 뜬 설문 창."""
    row, _img = _fresh_row(remote, lv, sid)
    before = set(_all_tops(pid))
    user32.SendMessageW(lv, attach.LVM_ENSUREVISIBLE, row, 0)
    left, top, _right, bottom = remote.rect(lv, row)
    lp = (((top + bottom) // 2) << 16) | ((left + 40) & 0xFFFF)
    for msg, wp in ((WM_LBUTTONDOWN, 1), (WM_LBUTTONUP, 0), (WM_LBUTTONDBLCLK, 1), (WM_LBUTTONUP, 0)):
        user32.PostMessageW(lv, msg, wp, lp)

    def new():
        return next((h for h in _all_tops(pid) if h not in before and _cls(h) == "#32770"
                     and user32.IsWindowVisible(h) and _text(h).startswith((OPEN_TITLE, RESULT_TITLE))), None)

    w = _wait(new, 8)
    if not w:
        raise SendError("쿨메신저에서 설문 창이 열리지 않았습니다.")
    # 문항이 다 그려질 때까지 — 자식 창 수가 세 번 내리 같으면 다 된 것으로 본다
    same, last, end = 0, -1, time.time() + 5
    while same < 3 and time.time() < end:
        time.sleep(0.15)
        n = len(_kids(w))
        same, last = (same + 1, n) if n == last else (0, n)
    return w


# ── 읽기 ─────────────────────────────────────────────────────────────────────
def _questions(w):
    """문항 상자들 — 위에서부터. [(상자, 문항 글 칸, [보기 버튼…])]"""
    out = []
    for d in _kids(w):
        box = user32.GetDlgItem(d, ID_Q) if _cls(d) == "#32770" else None
        if not box:
            continue
        opts = [c for c in _kids(d) if user32.GetParent(c) == d and _cls(c) == "Button"]
        out.append((d, box, sorted(opts, key=_top)))
    return sorted(out, key=lambda q: _top(q[0]))


def _is_multi(btns):
    """꼬리 글이 없는 문항: 보기 둘을 눌러 보아 둘 다 남으면 여럿 고르기다. 내지 않고 닫을 창에서만 쓴다."""
    if len(btns) < 2:
        return False
    for b in btns[:2]:
        _click(b)
        if not _wait(lambda: _on(b), 1.5, 0.05):
            return False
    time.sleep(0.1)
    return _on(btns[0]) and _on(btns[1])


def _read(w, probe):
    """설문 창 → 폰에 줄 dict. probe 면 안 낸 설문에서 하나/여럿을 눌러 보고 가린다(그 창은 내지 않고 닫아야 한다)."""
    bar = _text(w)
    done = user32.GetDlgItem(w, ID_DONE)
    if bar.startswith(OPEN_TITLE):
        state = "open"
    elif done and org._shown(done) and "취소" in _text(done):
        state = "done"
    else:
        state = "closed"
    desc = user32.GetDlgItem(w, ID_DESC)
    qs = []
    for d, box, btns in _questions(w):
        text = attach._get_text(box).strip() or _cap(d).partition(". ")[2].strip()
        opts = [{"id": user32.GetDlgCtrlID(b), "text": split_opt(_cap(b))[1], "on": _on(b)} for b in btns]
        lim = limits(text)
        multi = lim is not None or (probe and state == "open" and _is_multi(btns))
        if lim is None and state != "open":               # 낸 뒤에는 눌러 볼 수 없다 — 둘 넘게 골라 냈으면 여럿
            multi = sum(o["on"] for o in opts) > 1
        qs.append({"text": text, "multi": multi, "min": lim[0] if lim else 0, "max": lim[1] if lim else 0, "opts": opts})
    return {"title": attach._get_text(user32.GetDlgItem(w, ID_TITLE)).strip(),
            "due": attach._get_text(user32.GetDlgItem(w, ID_DUE)).strip(),
            "desc": attach._get_text(desc).strip() if desc and org._shown(desc) else "",
            "flags": _cap(user32.GetDlgItem(w, ID_FLAGS)).strip(),
            "state": state, "qs": qs}


def _load(pid, remote, lv, sid):
    w = _open(pid, remote, lv, sid)
    try:
        out = _read(w, probe=True)
    finally:
        _close(w)
    out["id"] = sid
    return out


def _notices(pid, before, skip):
    """새로 뜬 안내 창들의 글을 읽고 [확인]을 누른다 → 읽은 글들.
    안내 창 = 제목이 곧 안내 글이고 [확인](5025) 말고는 든 것이 거의 없는 작은 대화상자. 그사이 뜬 다른 창(새 쪽지 등)은 건드리지 않는다."""
    said = []
    for t in _tops(pid):
        if t in before or t == skip or _cls(t) != "#32770" or not _text(t).strip():
            continue
        ok = user32.GetDlgItem(t, ID_OK)
        if not ok or len(_kids(t)) > 4:
            continue
        said.append(" ".join(_cap(t).split()))
        user32.PostMessageW(t, WM_COMMAND, ID_OK, ok)
    return said


# ── 밖에서 부르는 것 ─────────────────────────────────────────────────────────
def read(sid):
    """받은 설문 sid 를 쿨메신저에서 열어 읽고 닫는다.

    {"id", "title", "due", "desc", "flags", "state": "open"(아직 안 냄)|"done"(냄 — 물릴 수 있다)|"closed"(마감),
     "qs": [{"text", "multi", "min", "max", "opts": [{"id", "text", "on"}]}]}
    """
    with _lock:
        pid, lv = _find()
        remote = attach._Remote(pid)
        try:
            return _load(pid, remote, lv, sid)
        finally:
            remote.close()


def answer(sid, picks):
    """받은 설문 sid 에 보기 번호 picks 를 골라 낸다. 낸 뒤의 모습(read 와 같은 dict, state "done")을 돌려준다.

    쿨메신저가 받아 주지 않으면(개수 조건 등) 그 안내 글로 SendError — 그때는 낸 것이 없다.
    """
    picks = [int(p) for p in picks]
    with _lock:
        pid, lv = _find()
        remote = attach._Remote(pid)
        try:
            w = _open(pid, remote, lv, sid)
            try:
                if not _text(w).startswith(OPEN_TITLE):
                    raise SendError("이미 응답했거나 마감된 설문입니다.")
                out = _read(w, probe=False)
                btns = {user32.GetDlgCtrlID(b): b for _d, _box, bs in _questions(w) for b in bs}
                if any(p not in btns for p in picks):
                    raise SendError("설문의 보기가 달라졌습니다 — 설문을 다시 열어 주세요.")
                for p in picks:
                    b = btns[p]
                    if not _on(b):
                        _click(b)
                        if not _wait(lambda: _on(b), 2, 0.05):
                            raise SendError("쿨메신저에서 보기를 고르지 못했습니다.")
                time.sleep(0.2)
                if {i for i, b in btns.items() if _on(b)} != set(picks):
                    raise SendError("하나만 고르는 문항에 여럿을 골랐습니다 — 설문을 다시 열어 주세요.")
                before = set(_tops(pid))
                _command(w, ID_DONE)
                said = []

                def settled():
                    said.extend(_notices(pid, before, w))
                    return said or not user32.IsWindow(w) or not user32.IsWindowVisible(w)

                if not _wait(settled, 8):
                    raise SendError("설문을 냈는지 확인하지 못했습니다 — PC 쿨메신저에서 확인해 주세요.")
                if said:
                    raise SendError(said[0])
                if not _wait(lambda: _image(remote, lv, sid) == IMG_DONE, 6, 0.3):
                    raise SendError("설문을 냈는지 확인하지 못했습니다 — PC 쿨메신저에서 확인해 주세요.")
            finally:
                _close(w)
            chosen = set(picks)
            for q in out["qs"]:
                for o in q["opts"]:
                    o["on"] = o["id"] in chosen
            out.update(id=sid, state="done")
            return out
        finally:
            remote.close()


def cancel(sid):
    """받은 설문 sid 에 낸 답을 물린다(쿨메신저의 「설문 취소」). 물린 뒤의 모습(read 와 같은 dict, state "open")을 돌려준다."""
    with _lock:
        pid, lv = _find()
        remote = attach._Remote(pid)
        try:
            w = _open(pid, remote, lv, sid)
            try:
                btn = user32.GetDlgItem(w, ID_DONE)
                if not (_text(w).startswith(RESULT_TITLE) and btn and org._shown(btn) and "취소" in _text(btn)):
                    raise SendError("취소할 응답이 없습니다(아직 내지 않았거나 마감된 설문입니다).")
                before = set(_tops(pid))
                _command(w, ID_DONE)
                said = []

                def settled():
                    said.extend(_notices(pid, before, w))
                    return _image(remote, lv, sid) == IMG_OPEN

                if not _wait(settled, 8, 0.3):
                    raise SendError(said[0] if said else "응답을 취소했는지 확인하지 못했습니다 — PC 쿨메신저에서 확인해 주세요.")
            finally:
                _close(w)
            return _load(pid, remote, lv, sid)
        finally:
            remote.close()


if __name__ == "__main__":
    import json
    import sys

    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except AttributeError:
        pass
    if len(sys.argv) < 2:
        print("사용: python -X utf8 -m honeypc.survey <설문 번호> [answer 보기번호… | cancel]")
        raise SystemExit(2)
    num = int(sys.argv[1])
    t0 = time.time()
    if len(sys.argv) > 2 and sys.argv[2] == "answer":
        got = answer(num, sys.argv[3:])
    elif len(sys.argv) > 2 and sys.argv[2] == "cancel":
        got = cancel(num)
    else:
        got = read(num)
    print(json.dumps(got, ensure_ascii=False, indent=1), f"\n{time.time() - t0:.1f}초")
