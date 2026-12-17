# -*- coding: utf-8 -*-
"""쿨메신저로 쪽지 보내기 — 켜져 있는 쿨메신저 창을 창 메시지로만 다룬다.

진짜 마우스·키보드 입력(SendInput)도, 초점 이동도 쓰지 않는다. 그래서 사용자가 다른 일을
하는 중이어도, 쿨메신저 메인 창이 숨어 있어도 보낼 수 있다(2026-12-08 확인).

흐름:
  조직도 트리에서 이름으로 사람을 찾아 선택 → 그 자리에 우클릭 메시지 → 뜬 메뉴(CMenuEx)의
  「메시지 보내기(M)」 클릭 → 「메시지 전송 (크롬에디터)」 창
  → 제목칸(Edit 4362)에 WM_CHAR → 본문(CEF)은 Chrome_WidgetWin_0 에 클릭 메시지로 안쪽 초점을
  준 뒤 WM_CHAR → 받는 사람 칩 대조 → 「보내기」(3249) 를 WM_COMMAND 로 → tbl_send 로 검증.

알아 둘 것:
  · 이 모듈을 쓰는 프로세스에서 `uiautomation` 을 올리면 우클릭 메뉴가 뜨지 않는다. 쓰지 말 것.
  · 본문에 글자를 넣기 전에 반드시 클릭 메시지를 먼저 보낸다(안 그러면 글자가 버려진다).
  · 제목칸에는 안내 문구(「제목을 입력하세요.」)가 진짜 글자로 들어 있다 → 전체 선택 후 덮어쓴다.
  · 본문 Enter 는 사람이 친 Enter 와 같은 문단 나눔이 된다(받은 쪽지 MessageText 에 CRLF 3개).
  · 제목은 30자까지만 들어간다(제목칸 제한). 넘치면 잘라서 넣는다.
  · 보낸함의 MessageText 는 HTML 을 글자로 편 것이라 일부 기호가 빠져 보인다(`%^&*` 의 & 등).
    실제 보낸 내용은 MessageBody({COMP}+base64+zlib, UTF-16)에 온전하다 → `sent_text()` 로 본다.
  · 내용이 든 쓰기 창을 닫으면 「이 창을 닫으시겠습니까?」 확인 창이 뜬다([확인] 5025).
  · 첨부: 「파일첨부」(1449) → 윈도 「열기」 창의 파일 이름 칸(1148)에 전체 경로를 WM_SETTEXT → [열기](1).
    붙은 파일은 쓰기 창 바로 아래 #32770 상자(이름 입력칸이 없는 것)에 「이름 (1 KB)」 칩으로 보인다.
"""
import ctypes
import os
import sqlite3
import threading
import time
from ctypes import wintypes

from . import org
from .org import OrgError, kernel32, user32

ID_TITLE = 4362            # 쓰기 창 제목칸 (Edit)
ID_SEND = 3249             # 쓰기 창 「보내기」
ID_CC = 1657              # 쓰기 창 「참조」 — 참조 칸을 연다
ID_ATTACH = 1449           # 쓰기 창 「파일첨부」 — 윈도 「열기」 창이 뜬다 (2026-12-18 확인)
ID_FILE_NAME = 1148        # 「열기」 창의 파일 이름 칸(Edit)
OPEN_TITLE = "열기"
ID_CLOSE_OK = 5025         # 닫기 확인 창 [확인]
MENU_TITLE = "CMenuEx"
MENU_SEND = "메시지 보내기"
COMPOSE_TITLE = "메시지 전송"
FORWARD_TITLE = "메시지 전달"          # 「전달」로 뜨는 쓰기 창의 제목
FORWARD_NOTICE = "첨부 파일 포함한"    # 첨부 있는 쪽지를 전달할 때 뜨는 안내 창(「확인」 5025)
CLOSE_ASK = "이 창을 닫으시겠습니까?"
CEF_HOST = "Chrome_WidgetWin_0"
TITLE_MAX = 30             # 제목칸이 받는 글자 수

WM_CLOSE, WM_COMMAND, WM_KEYDOWN, WM_KEYUP, WM_CHAR = 0x0010, 0x0111, 0x0100, 0x0101, 0x0102
WM_LBUTTONDOWN, WM_LBUTTONUP, WM_RBUTTONDOWN, WM_RBUTTONUP = 0x0201, 0x0202, 0x0204, 0x0205
EM_SETSEL = 0x00B1
TVM_GETITEMRECT, TVM_SELECTITEM, TVM_ENSUREVISIBLE = 0x1104, 0x110B, 0x1114
TVGN_CARET = 9

_PROC = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
# 글자를 넘기는 SendMessageW — user32.SendMessageW 의 argtypes 를 건드리지 않으려고 따로 묶는다(WM_SETTEXT 는 다른 프로세스로도 옮겨 준다)
_send_text = ctypes.WINFUNCTYPE(wintypes.LPARAM, wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPCWSTR)(
    ("SendMessageW", ctypes.windll.user32))
WM_SETTEXT = 0x000C
user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
user32.GetParent.restype = wintypes.HWND
user32.GetParent.argtypes = [wintypes.HWND]

_lock = org.ui_lock            # 쓰기 창은 한 번에 하나만 다룬다 (첨부 받기와도 겹치지 않게)


class SendError(Exception):
    pass


# ── 창 다루기 ────────────────────────────────────────────────────────────────
def _text(h):
    b = ctypes.create_unicode_buffer(256)
    user32.GetWindowTextW(h, b, 256)
    return b.value


def _cls(h):
    b = ctypes.create_unicode_buffer(128)
    user32.GetClassNameW(h, b, 128)
    return b.value


def _kids(w):
    out = []
    user32.EnumChildWindows(w, _PROC(lambda c, _: out.append(c) or True), 0)
    return out


def _tops(pid):
    """그 프로세스의 보이는 최상위 창들."""
    out = []

    def f(h, _):
        p = wintypes.DWORD()
        user32.GetWindowThreadProcessId(h, ctypes.byref(p))
        if p.value == pid and user32.IsWindowVisible(h):
            out.append(h)
        return True

    user32.EnumWindows(_PROC(f), 0)
    return out


def _ctl(w, cid):
    for c in _kids(w):
        if user32.GetDlgCtrlID(c) == cid:
            return c
    return None


def _wait(cond, timeout, step=0.1):
    end = time.time() + timeout
    while time.time() < end:
        v = cond()
        if v:
            return v
        time.sleep(step)
    return None


def _click(h, x=5, y=5):
    lp = (y << 16) | (x & 0xFFFF)
    user32.PostMessageW(h, WM_LBUTTONDOWN, 1, lp)
    user32.PostMessageW(h, WM_LBUTTONUP, 0, lp)


def _press(btn):
    user32.PostMessageW(user32.GetParent(btn), WM_COMMAND, user32.GetDlgCtrlID(btn), btn)


def _type(h, s, gap=0.004):
    """글자를 WM_CHAR 로 넣는다. 줄바꿈은 Enter 글쇠 메시지."""
    for ch in s.replace("\r\n", "\n").replace("\t", "    "):
        if ch != "\n" and ord(ch) < 32:
            continue                                   # 제어 문자는 글쇠로 먹힌다(백스페이스 등)
        if ch == "\n":
            user32.PostMessageW(h, WM_KEYDOWN, 0x0D, 0x001C0001)
            user32.PostMessageW(h, WM_KEYUP, 0x0D, 0xC01C0001)
            time.sleep(0.03)        # Enter 는 글자와 다른 길로 처리돼, 바로 뒤 글자와 순서가 바뀔 수 있다
        else:
            for unit in _units(ch):
                user32.PostMessageW(h, WM_CHAR, unit, 1)
        time.sleep(gap)


def _units(ch):
    """글자 하나의 UTF-16 단위들(이모지 등은 둘)."""
    raw = ch.encode("utf-16-le", "surrogatepass")
    return [int.from_bytes(raw[i:i + 2], "little") for i in range(0, len(raw), 2)]


# ── 받는 사람 찾기 ───────────────────────────────────────────────────────────
def _find_person(reader, tree, name, dept=None):
    """조직도에서 이름(과 부서)이 맞는 사람들의 트리 항목. [(hitem, 글자, 부서)]"""
    found = []

    def rec(h, cur):
        while h:
            t, _img = reader.item(tree, h)
            if "(" in t:
                if org.person_name(t) == name and (dept is None or dept == cur):
                    found.append((h, t, cur))
            child = reader._next(tree, org.TVGN_CHILD, h)
            if child:
                rec(child, cur if "(" in t else t)
            h = reader._next(tree, org.TVGN_NEXT, h)

    rec(reader._next(tree, org.TVGN_ROOT, 0), None)
    return found


def composes(pid=None):
    """떠 있는 쪽지 쓰기 창들."""
    if pid is None:
        pid = org._find_coolmessenger()[1]
    return [w for w in _tops(pid) if _text(w).startswith(COMPOSE_TITLE) or _text(w) == FORWARD_TITLE]


def _boxes(w):
    """쓰기 창의 이름 상자들 [받는사람, 참조]. 이름 입력칸(RichEdit)이 든 상자만(첨부 상자에는 없다)."""
    return [b for b in _kids(w) if user32.GetParent(b) == w and _cls(b) == "#32770"
            and any(_cls(k) == "RichEdit20W" for k in _kids(b))]


def _chips(box):
    return [_text(c) for c in _kids(box) if _cls(c).startswith("Afx:") and _text(c)]


def chips(w):
    """(받는 사람 칩들, 참조 칩들). 예: (['홍길동(홍길동)'], [])"""
    bs = _boxes(w)
    return (_chips(bs[0]) if bs else []), (_chips(bs[1]) if len(bs) > 1 else [])


def recipients(w):
    """쓰기 창의 받는 사람·참조 칩 글자들."""
    to, cc = chips(w)
    return to + cc


def add_recipient(w, name, cc=False):
    """쓰기 창의 받는 사람(또는 참조) 칸에 name 을 넣는다
    (이름을 치고 Enter → 쿨메신저가 조직도에서 찾아 넣는다). 참조 칸은 「참조」 버튼을 눌러야 열린다."""
    bs = _boxes(w)
    if len(bs) <= int(cc):
        raise SendError("받는 사람 입력칸을 찾지 못했습니다.")
    box = bs[int(cc)]
    if not user32.IsWindowVisible(box):
        btn = _ctl(w, ID_CC)
        if btn:
            _press(btn)
        if not _wait(lambda: user32.IsWindowVisible(box), 3):
            raise SendError("참조 칸이 열리지 않았습니다.")
    ed = next((c for c in _kids(box) if _cls(c) == "RichEdit20W"), None)
    if not ed:
        raise SendError("받는 사람 입력칸을 찾지 못했습니다.")
    before = _chips(box)
    _type(ed, name)
    time.sleep(0.6)
    user32.PostMessageW(ed, WM_KEYDOWN, 0x0D, 0x001C0001)
    user32.PostMessageW(ed, WM_KEYUP, 0x0D, 0xC01C0001)
    if not _wait(lambda: len(_chips(box)) == len(before) + 1
                 and any(r.startswith(name + "(") for r in _chips(box)), 4):
        raise SendError(f"{'참조' if cc else '받는 사람'}에 '{name}' 이(가) 들어가지 않았습니다.")


def _add_all(w, pid, more, ccs):
    """나머지 받는 사람과 참조를 이름으로 넣는다. 하나라도 안 들어가면 창을 닫고 그만둔다."""
    try:
        for n in more:
            add_recipient(w, n)
        for n in ccs:
            add_recipient(w, n, cc=True)
    except SendError:
        close_compose(w, pid)
        raise


def _persons(names):
    """조직도에서 이름마다 몇 사람인가 {이름: 수}. (같은 사람이 부서·교과 묶음에 겹쳐 나오는 것은 하나로 센다)"""
    main, pid = org._find_coolmessenger()
    reader = org._Reader(pid)
    try:
        tree = org._org_tree_hwnd(main)
        return {n: len({t for _, t, _ in _find_person(reader, tree, n)}) for n in names}
    finally:
        reader.close()


def _by_name_only(names):
    """이름을 쳐서 넣을 사람들 — 조직도에 꼭 한 명씩이어야 한다."""
    for n, k in _persons(names).items():
        if k == 0:
            raise SendError(f"조직도에 '{n}' 이(가) 없습니다.")
        if k > 1:
            raise SendError(f"'{n}' 이(가) {k}명이라 넣을 수 없습니다 (이름으로만 넣을 수 있음).")


def close_compose(w, pid=None):
    """쓰기 창을 보내지 않고 닫는다."""
    if pid is None:
        pid = org._find_coolmessenger()[1]
    user32.PostMessageW(w, WM_CLOSE, 0, 0)

    def done():
        for d in _tops(pid):
            if _text(d).startswith(CLOSE_ASK):
                ok = _ctl(d, ID_CLOSE_OK)
                if ok:
                    _press(ok)
        return not user32.IsWindowVisible(w)

    return bool(_wait(done, 4, 0.2))


def _att_box(w):
    """쓰기 창의 첨부 상자 — 이름 입력칸(RichEdit)이 없는 #32770. 파일을 붙이기 전에는 숨어 있다."""
    return next((b for b in _kids(w) if user32.GetParent(b) == w and _cls(b) == "#32770"
                 and not any(_cls(k) == "RichEdit20W" for k in _kids(b))), None)


def attached(w):
    """쓰기 창에 붙은 파일 칩 글자들. 예: ['감독표.hwp (48 KB)']"""
    box = _att_box(w)
    return _chips(box) if box else []


def _say_boxes(pid, skip):
    """skip 에 없는 새 안내 창들의 글을 읽고 닫는다(쿨메신저·윈도가 띄운 경고). 읽은 글을 돌려준다."""
    said = []
    for t in _tops(pid):
        if t in skip or _cls(t) != "#32770":
            continue
        words = " ".join(_text(c) for c in _kids(t) if _cls(c) == "Static" and _text(c).strip())
        said.append(" ".join((words or _text(t)).split()))
        ok = _ctl(t, ID_CLOSE_OK) or _ctl(t, 1) or _ctl(t, 2)
        if ok:
            _press(ok)
        else:
            user32.PostMessageW(t, WM_CLOSE, 0, 0)
    return [s for s in said if s]


def attach_files(w, pid, paths):
    """쓰기 창 w 에 파일들을 하나씩 붙인다(「파일첨부」 → 「열기」 창에 경로). 칩이 늘어난 것으로 확인한다."""
    for p in paths:
        name = os.path.basename(p)
        if not os.path.isfile(p):
            raise SendError(f"PC 에 '{name}' 파일이 없습니다.")
        n = len(attached(w))
        btn = _ctl(w, ID_ATTACH)
        if not btn:
            raise SendError("쓰기 창의 「파일첨부」 버튼을 찾지 못했습니다.")
        tops0 = set(_tops(pid))
        _press(btn)
        dlg = _wait(lambda: [t for t in _tops(pid) if t not in tops0 and _cls(t) == "#32770" and _text(t) == OPEN_TITLE], 6)
        if not dlg:
            raise SendError("「파일첨부」의 「열기」 창이 뜨지 않았습니다.")
        dlg = dlg[0]
        ed = _wait(lambda: next((c for c in _kids(dlg) if _cls(c) == "Edit" and user32.GetDlgCtrlID(c) == ID_FILE_NAME), None), 3)
        if not ed:
            user32.PostMessageW(dlg, WM_CLOSE, 0, 0)
            raise SendError("「열기」 창의 파일 이름 칸을 찾지 못했습니다.")
        _send_text(ed, WM_SETTEXT, 0, p)
        time.sleep(0.2)
        user32.PostMessageW(dlg, WM_COMMAND, 1, _ctl(dlg, 1) or 0)       # [열기]

        def done():
            chips = attached(w)
            return len(chips) > n and any(c.startswith(name[:8]) for c in chips[n:])
        if not _wait(done, 10, 0.2):
            said = _say_boxes(pid, tops0 | {dlg})
            if user32.IsWindow(dlg) and user32.IsWindowVisible(dlg):
                user32.PostMessageW(dlg, WM_COMMAND, 2, _ctl(dlg, 2) or 0)  # [취소]
                _wait(lambda: not user32.IsWindowVisible(dlg), 3)
            raise SendError(f"'{name}' 을(를) 붙이지 못했습니다" + (f": {' / '.join(said)}" if said else "."))
        _wait(lambda: not (user32.IsWindow(dlg) and user32.IsWindowVisible(dlg)), 3)


def _attach_or_close(w, pid, files):
    """파일을 붙인다. 하나라도 안 붙으면 창을 닫고 그만둔다(보내지 않는다)."""
    if not files:
        return
    try:
        attach_files(w, pid, files)
    except SendError:
        close_compose(w, pid)
        raise


def open_compose(name, dept=None):
    """name 에게 보내는 쪽지 쓰기 창을 띄우고 hwnd 를 돌려준다. 동명이인이면 dept 로 가린다."""
    main, pid = org._find_coolmessenger()
    tree = org._org_tree_hwnd(main)
    reader = org._Reader(pid)
    try:
        found = _find_person(reader, tree, name, dept)
        if not found:
            raise SendError(f"조직도에 '{name}' 이(가) 없습니다.")
        if len(found) > 1:
            where = ", ".join(str(d) for _, _, d in found)
            raise SendError(f"'{name}' 이(가) {len(found)}명입니다({where}). 부서를 함께 주세요.")
        hitem = found[0][0]
        user32.SendMessageW(tree, TVM_ENSUREVISIBLE, 0, hitem)
        user32.SendMessageW(tree, TVM_SELECTITEM, TVGN_CARET, hitem)
        n = ctypes.c_size_t()
        rc = (ctypes.c_int32 * 4)(hitem, 0, 0, 0)
        kernel32.WriteProcessMemory(reader.h, reader.buf, ctypes.byref(rc), 16, ctypes.byref(n))
        if not user32.SendMessageW(tree, TVM_GETITEMRECT, 1, reader.buf):
            raise SendError("조직도에서 그 사람의 위치를 얻지 못했습니다.")
        kernel32.ReadProcessMemory(reader.h, reader.buf, ctypes.byref(rc), 16, ctypes.byref(n))
    finally:
        reader.close()

    before = set(_tops(pid))
    x, y = (rc[0] + rc[2]) // 2, (rc[1] + rc[3]) // 2
    lp = (y << 16) | (x & 0xFFFF)
    user32.PostMessageW(tree, WM_RBUTTONDOWN, 2, lp)
    user32.PostMessageW(tree, WM_RBUTTONUP, 0, lp)
    menu = _wait(lambda: [w for w in _tops(pid) if _text(w) == MENU_TITLE], 3)
    if not menu:
        raise SendError("우클릭 메뉴가 뜨지 않았습니다.")
    item = [c for c in _kids(menu[0]) if _text(c).startswith(MENU_SEND)]
    if not item:
        user32.PostMessageW(menu[0], WM_CLOSE, 0, 0)
        raise SendError("메뉴에 「메시지 보내기」가 없습니다.")
    _click(item[0])
    win = _wait(lambda: [w for w in composes(pid) if w not in before], 6)
    if not win:
        raise SendError("쪽지 쓰기 창이 뜨지 않았습니다.")
    _wait(lambda: any(_cls(c) == CEF_HOST for c in _kids(win[0])), 5)
    time.sleep(0.8)                      # 본문 편집기(CEF)가 다 뜰 때까지
    return win[0]


def fill(w, title, body):
    """쓰기 창에 제목과 본문을 넣는다."""
    ed = _ctl(w, ID_TITLE)
    host = [c for c in _kids(w) if _cls(c) == CEF_HOST]
    if not ed or not host:
        raise SendError("쓰기 창의 제목칸·본문을 찾지 못했습니다.")
    user32.SendMessageW(ed, EM_SETSEL, 0, -1)          # 안내 문구째 전체 선택 → 덮어쓴다
    _type(ed, " ".join(title.split())[:TITLE_MAX])
    _click(host[0], 300, 14)                           # 본문 첫 줄에 안쪽 초점 (진짜 초점은 안 옮긴다)
                                                       # 답장 창은 그 아래에 원문 인용이 달려 있다
    time.sleep(0.4)
    _type(host[0], body, gap=0.001)
    time.sleep(0.3 + len(body) / 4000)


# ── 보낸함(udb)으로 검증 ─────────────────────────────────────────────────────
def _last_sent(db_path):
    conn = sqlite3.connect("file:" + db_path.replace("\\", "/") + "?mode=ro", uri=True, timeout=5)
    try:
        return conn.execute("SELECT MessageKey, Receiver, Title, MessageText, SendDate "
                            "FROM tbl_send ORDER BY MessageKey DESC LIMIT 1").fetchone()
    finally:
        conn.close()


def sent_text(db_path, key):
    """보낸 쪽지의 실제 본문(HTML 을 글자로). MessageText 보다 정확하다."""
    import base64
    import html
    import re
    import zlib
    conn = sqlite3.connect("file:" + db_path.replace("\\", "/") + "?mode=ro", uri=True, timeout=5)
    try:
        row = conn.execute("SELECT MessageBody FROM tbl_send WHERE MessageKey = ?", (key,)).fetchone()
    finally:
        conn.close()
    raw = (row[0] if row else "") or ""
    if raw.startswith("{COMP}"):
        raw = zlib.decompress(base64.b64decode(raw[6:])).decode("utf-16-le", "replace")
    if "<body" in raw:
        raw = raw[raw.find("<body"):]
    raw = re.sub(r"(?i)<br\s*/?>\s*</font>\s*</div>", "</div>", raw)     # 빈 줄
    raw = re.sub(r"(?i)</div>|<br\s*/?>", "\n", raw)
    return html.unescape(re.sub(r"<[^>]+>", "", raw)).strip("\n")


def _bare(h):
    """받는 사람 표시에서 별칭을 뗀다: '이름:별칭(소속)(이름)' → '이름(소속)(이름)'."""
    h = h or ""
    c, p = h.find(":"), h.find("(")
    if c <= 0 or 0 <= p < c:
        return h
    return h[:c] + (h[p:] if p > 0 else "")


def _submit(w, pid, name, title, body, db_path, timeout, more=(), ccs=()):
    """떠 있는 쓰기 창 w 에 내용을 넣고 보낸다. 받는 사람이 name(과 more), 참조가 ccs 그대로인지 대조한다."""
    def same(have, want):
        have = [_bare(h) for h in have]
        return len(have) == len(want) and all(any(h.startswith(n) for h in have) for n in want)

    try:
        fill(w, title, body)
        to, cc = chips(w)
        if not same(to, [name] + [n + "(" for n in more]) or not same(cc, [n + "(" for n in ccs]):
            raise SendError(f"받는 사람이 다릅니다: {to} / 참조 {cc}")
        prev = _last_sent(db_path)
        prev_key = prev[0] if prev else 0
        btn = _ctl(w, ID_SEND)
        if not btn:
            raise SendError("「보내기」 버튼을 찾지 못했습니다.")
        _press(btn)
        row = _wait(lambda: (lambda r: r if r and r[0] > prev_key else None)(_last_sent(db_path)),
                    timeout, 0.25)
        if not row:
            raise SendError("보낸함에 기록되지 않았습니다 (발송 여부 불명 — 쿨메신저에서 확인 필요).")
        if not _bare(row[1]).startswith(name):
            raise SendError(f"보낸함의 받는 사람이 다릅니다: {row[1]}")
        return row
    finally:
        if user32.IsWindowVisible(w):
            close_compose(w, pid)


def send(name, title, body, db_path, dept=None, timeout=15, more=(), ccs=(), files=()):
    """name 에게 쪽지를 보낸다. 보낸함에 기록된 (MessageKey, Receiver, Title, MessageText, SendDate).

    more 는 함께 받는 사람들, ccs 는 참조(둘 다 이름 목록 — 이름을 쳐서 넣으므로 동명이인은 넣지 못한다).
    files 는 붙일 파일의 전체 경로들 — 하나라도 안 붙으면 보내지 않고 닫는다.
    보내기 직전에 쓰기 창의 받는 사람·참조가 그대로인지 대조하고, 어긋나면 보내지 않고 닫는다.
    제목은 없어도 된다.
    """
    if not (body or "").strip():
        raise SendError("본문이 있어야 합니다.")
    more, ccs = list(more), list(ccs)
    with _lock:
        try:
            pid = org._find_coolmessenger()[1]
            if more or ccs:
                _by_name_only(more + ccs)
        except OrgError as e:
            raise SendError(str(e))
        w = open_compose(name, dept)
        _add_all(w, pid, more, ccs)
        _attach_or_close(w, pid, files)
        return _submit(w, pid, name + "(", title or "", body, db_path, timeout, more, ccs)


# ── 답장 ─────────────────────────────────────────────────────────────────────
ID_REPLY = 3314            # 관리함 「메시지 회신 (Ctrl+R)」. 「전체 회신」 1655
ID_FORWARD = 3261          # 관리함 「전달」
ID_MGR_OPEN_TEXT = "메시지관리함"


def _open_manager(main, pid):
    from . import attach
    btn = [c for c in _kids(main) if ID_MGR_OPEN_TEXT in _text(c)]
    if not btn:
        raise SendError("「메시지관리함 열기」 버튼을 찾지 못했습니다.")
    _press(btn[0])
    mgr = _wait(lambda: attach._find_manager(pid), 10)
    if not mgr:
        raise SendError("메시지 관리함이 열리지 않았습니다.")
    return mgr


def _select_message(main, pid, msg):
    """관리함에서 받은 쪽지 msg 의 행을 클릭해 고른다. (관리함 hwnd, 내가 열었는가)

    열려 있던 관리함이 빈 목록이거나(최소화해 둔 창이 그렇다) 다른 보기면 닫고 새로 연다.
    """
    from . import attach
    mgr = attach._find_manager(pid)
    opened = mgr is None
    if opened:
        mgr = _open_manager(main, pid)
    remote = attach._Remote(pid)
    try:
        def locate():
            lst = user32.GetDlgItem(mgr, attach.ID_MSG_LIST)
            found = attach._wait_row(remote, lst, msg, 2)
            if found is None:
                attach._show_all(pid, mgr)
                found = attach._wait_row(remote, lst, msg, 4)
            return lst, found

        lv, row = locate()
        if row is None and not opened:
            user32.PostMessageW(mgr, WM_CLOSE, 0, 0)
            _wait(lambda: not user32.IsWindow(mgr), 5)
            mgr = _open_manager(main, pid)
            opened = True
            lv, row = locate()
        if row is None:
            if opened:
                user32.PostMessageW(mgr, WM_CLOSE, 0, 0)
            raise SendError("메시지 관리함 목록에서 그 쪽지를 찾지 못했습니다.")
        user32.SendMessageW(lv, attach.LVM_ENSUREVISIBLE, row, 0)
        left, top, _right, bottom = remote.rect(lv, row)
        _click(lv, left + 40, (top + bottom) // 2)
        reply = user32.GetDlgItem(mgr, ID_REPLY)

        def ready():
            sel = user32.SendMessageW(lv, attach.LVM_GETNEXTITEM, 0xFFFFFFFF, attach.LVNI_SELECTED)
            return sel == row and reply and user32.IsWindowVisible(reply)

        if not _wait(ready, 6):
            if opened:
                user32.PostMessageW(mgr, WM_CLOSE, 0, 0)
            raise SendError("그 쪽지에서 「메시지 회신」 버튼이 나타나지 않았습니다.")
        time.sleep(0.5)
        return mgr, opened
    finally:
        remote.close()


def reply(msg, body, db_path, title=None, timeout=15, files=()):
    """받은 쪽지 msg(db.Message)에 답장한다. 받는 사람은 쿨메신저가 채운다(보낸 사람 한 명).

    제목을 안 주면 'RE: 원래 제목'. 본문은 쿨메신저가 달아 주는 원문 인용 위에 들어간다.
    그 쪽지는 쿨메신저에서 읽음이 된다.
    """
    if not (body or "").strip():
        raise SendError("본문이 있어야 합니다.")
    name = (msg.sender or "").split(":")[0].split("(")[0].strip()
    if not name:
        raise SendError("보낸 사람을 알 수 없는 쪽지입니다.")
    if title is None:
        title = "RE: " + (msg.title or "").strip()
    with _lock:
        try:
            main, pid = org._find_coolmessenger()
        except OrgError as e:
            raise SendError(str(e))
        mgr, opened = _select_message(main, pid, msg)
        try:
            before = set(composes(pid))
            _press(user32.GetDlgItem(mgr, ID_REPLY))
            win = _wait(lambda: [w for w in composes(pid) if w not in before], 6)
            if not win:
                raise SendError("답장 창이 뜨지 않았습니다.")
            _wait(lambda: any(_cls(c) == CEF_HOST for c in _kids(win[0])), 5)
            time.sleep(1.0)
            _attach_or_close(win[0], pid, files)
            return _submit(win[0], pid, name, title, body, db_path, timeout)
        finally:
            if opened and user32.IsWindow(mgr):
                user32.PostMessageW(mgr, WM_CLOSE, 0, 0)
                _wait(lambda: not user32.IsWindow(mgr), 5)     # 다 닫힌 뒤에 돌아간다 — 곧바로
                                                               # 다음 답장이 닫히는 중인 창을 잡지 않게


def forward(msg, name, body, db_path, title=None, timeout=15, more=(), ccs=(), files=()):
    """받은 쪽지 msg 를 name 에게 전달한다. 원문과 첨부는 쿨메신저가 붙인다(원래 첨부는 뺄 수 없다).
    files 는 거기에 더 붙일 파일들.

    받는 사람은 이름으로만 넣을 수 있어, 조직도에 같은 이름이 둘 이상이면 보내지 않는다.
    제목을 안 주면 'FW: 원래 제목'. body 는 원문 위에 덧붙이는 말(없어도 된다).
    """
    name = (name or "").strip()
    if not name:
        raise SendError("받는 사람이 있어야 합니다.")
    if title is None:
        title = "FW: " + (msg.title or "").strip()
    with _lock:
        more, ccs = list(more), list(ccs)
        try:
            main, pid = org._find_coolmessenger()
            _by_name_only([name] + more + ccs)
        except OrgError as e:
            raise SendError(str(e))
        mgr, opened = _select_message(main, pid, msg)
        try:
            before = set(composes(pid))
            _press(user32.GetDlgItem(mgr, ID_FORWARD))
            win = _wait(lambda: [w for w in composes(pid) if w not in before], 6)
            if not win:
                raise SendError("전달 창이 뜨지 않았습니다.")
            w = win[0]
            notice = _wait(lambda: [t for t in _tops(pid) if _text(t).startswith(FORWARD_NOTICE)], 1.5)
            if notice:
                _press(_ctl(notice[0], ID_CLOSE_OK))
            _wait(lambda: any(_cls(c) == CEF_HOST for c in _kids(w)), 5)
            time.sleep(1.0)
            _add_all(w, pid, [name] + more, ccs)
            _attach_or_close(w, pid, files)
            return _submit(w, pid, name + "(", title, body or "", db_path, timeout, more, ccs)
        finally:
            if opened and user32.IsWindow(mgr):
                user32.PostMessageW(mgr, WM_CLOSE, 0, 0)
                _wait(lambda: not user32.IsWindow(mgr), 5)     # 다 닫힌 뒤에 돌아간다 — 곧바로
                                                               # 다음 답장이 닫히는 중인 창을 잡지 않게


# ── 수신 처리(읽음) ──────────────────────────────────────────────────────────
def is_unread(db_path, key):
    """받은 쪽지가 쿨메신저에서 아직 안 읽음인가. 없는 번호면 None."""
    conn = sqlite3.connect("file:" + db_path.replace("\\", "/") + "?mode=ro", uri=True, timeout=5)
    try:
        row = conn.execute("SELECT IsUnRead FROM tbl_recv WHERE MessageKey = ?", (key,)).fetchone()
    finally:
        conn.close()
    return None if row is None else bool(row[0])


def mark_read(msg, db_path):
    """받은 쪽지 msg 를 쿨메신저에서 읽음으로 한다 — 관리함에서 그 행을 누른다(상대에게 수신 확인이 간다).
    이미 읽음이면 아무것도 하지 않는다. (읽음이 됐는가, 관리함을 이번에 열었는가)

    관리함은 닫지 않는다 — 여러 통을 잇달아 할 때 통마다 여닫지 않게. 다 끝나면 부르는 쪽이 close_manager 로 닫는다."""
    if not is_unread(db_path, msg.key):
        return False, False
    with _lock:
        try:
            main, pid = org._find_coolmessenger()
        except OrgError as e:
            raise SendError(str(e))
        _mgr, opened = _select_message(main, pid, msg)
        if not _wait(lambda: not is_unread(db_path, msg.key), 4, 0.2):
            raise SendError("그 쪽지가 쿨메신저에서 읽음으로 바뀌지 않았습니다.")
        return True, opened


def close_manager():
    """열려 있는 메시지 관리함을 닫는다(없으면 그만)."""
    from . import attach
    with _lock:
        try:
            pid = org._find_coolmessenger()[1]
        except OrgError:
            return
        mgr = attach._find_manager(pid)
        if mgr:
            user32.PostMessageW(mgr, WM_CLOSE, 0, 0)
            _wait(lambda: not user32.IsWindow(mgr), 5)


# ── 회수 ─────────────────────────────────────────────────────────────────────
ID_BOX_RECV, ID_BOX_SENT = 4337, 4338     # 관리함 「받은메시지」·「보낸메시지」
ID_RECALL = 2927                          # 관리함 「회수」 — 보낸 쪽지를 안 연 사람이 있을 때만 보인다
RECALL_ASK = "발송한 메시지를 회수"       # 확인 창 제목의 앞머리. [확인] 5025 · [취소] 5026 (2026-12-11 확인)


def _sent_gone(db_path, key):
    """회수되면 쿨메신저가 보낸함에서 지운다 — 행이 없어졌거나 DeletedDate 가 찼으면 참."""
    conn = sqlite3.connect("file:" + db_path.replace("\\", "/") + "?mode=ro", uri=True, timeout=5)
    try:
        row = conn.execute("SELECT DeletedDate FROM tbl_send WHERE MessageKey = ?", (key,)).fetchone()
    finally:
        conn.close()
    return row is None or row[0] is not None


def _find_sent_row(remote, lv, stamp, title):
    """보낸메시지 목록에서 보낸 시각(초까지)과 제목 앞머리가 같은 행. 열: 받는이 / 제목 / 날짜"""
    from . import attach
    want = attach._norm(title)[:12]
    for row in range(user32.SendMessageW(lv, attach.LVM_GETITEMCOUNT, 0, 0)):
        if remote.cell(lv, row, 2).startswith(stamp) and attach._norm(remote.cell(lv, row, 1)).startswith(want):
            return row
    return None


def recall(db_path, key, stamp, title, timeout=10):
    """보낸 쪽지(tbl_send 의 key)를 회수한다. 관리함 → 보낸메시지 → 그 행 → 「회수」 → 확인 창 [확인].

    stamp 는 보낸 시각 '2026/12/09 11:32:04', title 은 제목(행을 찾는 데 쓴다).
    받는 사람이 모두 열었으면 쿨메신저가 「회수」를 내주지 않는다 → SendError.
    끝나면 쿨메신저가 띄운 안내 글(있으면)을 돌려준다. 보낸함에서 지워졌는지로 성공을 가린다.
    """
    from . import attach
    stamp = (stamp or "")[:19]
    if len(stamp) < 19:
        raise SendError("보낸 시각을 알 수 없는 쪽지입니다.")
    with _lock:
        try:
            main, pid = org._find_coolmessenger()
        except OrgError as e:
            raise SendError(str(e))
        mgr = attach._find_manager(pid)
        opened = mgr is None
        if opened:
            mgr = _open_manager(main, pid)
        remote = attach._Remote(pid)
        try:
            _press(user32.GetDlgItem(mgr, ID_BOX_SENT))
            time.sleep(1.0)
            attach._show_all(pid, mgr)
            lv = user32.GetDlgItem(mgr, attach.ID_MSG_LIST)
            row = _wait(lambda: (lambda r: r + 1 if r is not None else None)(_find_sent_row(remote, lv, stamp, title)), 6, 0.5)
            if not row:
                raise SendError("메시지 관리함의 보낸메시지에서 그 쪽지를 찾지 못했습니다.")
            row -= 1
            user32.SendMessageW(lv, attach.LVM_ENSUREVISIBLE, row, 0)
            left, top, _right, bottom = remote.rect(lv, row)
            _click(lv, left + 40, (top + bottom) // 2)
            btn = user32.GetDlgItem(mgr, ID_RECALL)
            if not _wait(lambda: user32.SendMessageW(lv, attach.LVM_GETNEXTITEM, 0xFFFFFFFF, attach.LVNI_SELECTED) == row
                         and btn and user32.IsWindowVisible(btn), 4):
                raise SendError("받는 사람이 모두 열어 보아 회수할 수 없습니다.")
            before = set(_tops(pid))
            _press(btn)
            ask = _wait(lambda: [w for w in _tops(pid) if w not in before and _text(w).startswith(RECALL_ASK)], 4)
            if not ask:
                raise SendError("회수 확인 창이 뜨지 않았습니다.")
            before = set(_tops(pid))
            _press(_ctl(ask[0], ID_CLOSE_OK))
            # 회수 뒤 안내 창이 뜨면 글을 읽고 닫는다(무엇이 뜨는지는 아직 못 봤다 — 뜨지 않을 수도 있다)
            said, seen = [], set()

            def settle():
                for w in _tops(pid):
                    if w not in before and w not in seen and _cls(w) == "#32770" and _text(w).strip():
                        seen.add(w)
                        said.append(" ".join(_text(w).split()))
                        ok = _ctl(w, ID_CLOSE_OK) or _ctl(w, 1)
                        if ok:
                            _press(ok)
                return _sent_gone(db_path, key)

            gone = _wait(settle, timeout, 0.3)
            note = " ".join(said)
            if not gone:
                raise SendError(note or "회수되었는지 확인하지 못했습니다 — PC 쿨메신저에서 확인해 주세요.")
            return note
        finally:
            remote.close()
            if user32.IsWindow(mgr):
                if opened:
                    user32.PostMessageW(mgr, WM_CLOSE, 0, 0)
                    _wait(lambda: not user32.IsWindow(mgr), 5)
                else:
                    _press(user32.GetDlgItem(mgr, ID_BOX_RECV))      # 열려 있던 관리함은 받은메시지 보기로 돌려 둔다


if __name__ == "__main__":
    import sys

    from . import config
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except AttributeError:
        pass
    if len(sys.argv) < 4:
        print("사용: python -X utf8 -m honeypc.compose <이름> <제목> <본문>")
        raise SystemExit(2)
    db = config.resolve_db_path(config.load_config())
    t0 = time.time()
    print(send(sys.argv[1], sys.argv[2], sys.argv[3], db), f"{time.time() - t0:.1f}초")
