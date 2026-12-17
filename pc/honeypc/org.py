# -*- coding: utf-8 -*-
"""실시간 조직도·재실 상태 읽기.

쿨메신저는 조직도를 Win32 트리뷰(SysTreeView32)에 그린다. 접속 상태(자리/부재/로그오프)는
udb 에 없고 서버에서 받은 실시간 값이라, 켜져 있는 쿨메신저 창의 트리 항목을 그대로 읽는다.
트리뷰가 다른(32비트) 프로세스에 있어, 교차 프로세스로 TVM_GETITEM 을 보낸다(읽기 전용).

상태는 트리 항목의 아이콘 번호(iImage)로 구분된다 — 쿨메신저「온라인」탭의
온라인/오프라인 폴더 + 실제 화면 대조로 확정(2026-12-08):
  0      = 로그오프(오프라인)
  7, 8   = 온라인(접속) — 7은 내 세션 표식인 듯하나 남과 같은 '온라인'(김철수T=8로 확인)
  11     = 부재중(자리비움) — 홍길동 부장으로 확인(2026-12-08)
"""
import ctypes
import threading
import time
from ctypes import wintypes

ui_lock = threading.RLock()     # 쿨메신저 창을 다루는 일(쓰기·첨부 받기)은 한 번에 하나만

user32 = ctypes.WinDLL("user32", use_last_error=True)
kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)

# 트리뷰 메시지
TVM_GETNEXTITEM = 0x110A
TVM_GETITEMW = 0x113E
TVM_GETCOUNT = 0x1105
TVGN_ROOT, TVGN_NEXT, TVGN_CHILD = 0x0000, 0x0001, 0x0004
TVIF_TEXT, TVIF_IMAGE, TVIF_STATE = 0x0001, 0x0002, 0x0008

PROCESS_VM = 0x0438            # VM_OPERATION|VM_READ|VM_WRITE|QUERY_INFORMATION
MEM_COMMIT_RESERVE, MEM_RELEASE, PAGE_RW = 0x3000, 0x8000, 0x04

# 아이콘 번호 → 상태.
#  0     = 로그오프 (쿨메신저「온라인」탭의 '오프라인' 폴더로 확정, 2026-12-08)
#  7, 8  = 온라인   (접속. 7은 내 세션 표식인 듯하나 남과 같은 '온라인' — 김철수T=8로 확인)
#  11    = 부재중   (자리비움 — 홍길동 부장으로 확인, 2026-12-08)
ICON_OFFLINE = 0
ONLINE_ICONS = (7, 8)
AWAY_ICONS = (11,)
ICON_LABEL = {0: "로그오프", 7: "온라인", 8: "온라인", 11: "부재중"}


def _decl():
    user32.SendMessageW.restype = wintypes.LPARAM
    user32.SendMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
    user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
    user32.EnumChildWindows.argtypes = [wintypes.HWND, ctypes.c_void_p, wintypes.LPARAM]
    user32.GetClassNameW.argtypes = [wintypes.HWND, wintypes.LPWSTR, ctypes.c_int]
    user32.IsWindowVisible.argtypes = [wintypes.HWND]
    user32.GetWindowThreadProcessId.argtypes = [wintypes.HWND, ctypes.POINTER(wintypes.DWORD)]
    kernel32.OpenProcess.restype = wintypes.HANDLE
    kernel32.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
    kernel32.VirtualAllocEx.restype = wintypes.LPVOID
    kernel32.VirtualAllocEx.argtypes = [wintypes.HANDLE, wintypes.LPVOID, ctypes.c_size_t,
                                        wintypes.DWORD, wintypes.DWORD]
    kernel32.VirtualFreeEx.argtypes = [wintypes.HANDLE, wintypes.LPVOID, ctypes.c_size_t, wintypes.DWORD]
    kernel32.WriteProcessMemory.argtypes = [wintypes.HANDLE, wintypes.LPVOID, wintypes.LPCVOID,
                                            ctypes.c_size_t, ctypes.POINTER(ctypes.c_size_t)]
    kernel32.ReadProcessMemory.argtypes = [wintypes.HANDLE, wintypes.LPCVOID, wintypes.LPVOID,
                                           ctypes.c_size_t, ctypes.POINTER(ctypes.c_size_t)]


_decl()


class OrgError(Exception):
    pass


def _plain_dpi():
    """이 스레드를 'DPI 비인식'으로 돌린다. 쿨메신저 창을 다루는 일은 모두 여기를 거친다.
    트레이판은 글자가 흐리지 않게 프로세스를 DPI 인식으로 켜는데, 그 상태로 쿨메신저 창에
    클릭 메시지를 보내면 좌표가 어긋나 우클릭 메뉴가 뜨지 않는다(2026-12-09 확인).
    tk 창을 그리는 스레드에서는 부르지 말 것(창 다루는 일은 늘 일꾼 스레드에서 한다)."""
    if threading.current_thread() is threading.main_thread():
        return
    try:
        fn = user32.SetThreadDpiAwarenessContext
        fn.restype, fn.argtypes = ctypes.c_void_p, [ctypes.c_void_p]
        fn(ctypes.c_void_p(-1))                  # DPI_AWARENESS_CONTEXT_UNAWARE
    except (AttributeError, OSError):
        pass


def _find_coolmessenger():
    """쿨메신저 메인 창 hwnd 와 pid. 못 찾으면 OrgError.
    창을 닫아 트레이로 내려 둔 상태(숨은 창)여도 찾는다 — 보이는 창이 있으면 그쪽을 먼저."""
    _plain_dpi()
    found = []

    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def on_win(hwnd, _):
        buf = ctypes.create_unicode_buffer(256)
        user32.GetWindowTextW(hwnd, buf, 256)
        if buf.value == "COOLMESSENGER":
            pid = wintypes.DWORD()
            user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
            found.append((not user32.IsWindowVisible(hwnd), hwnd, pid.value))
        return True

    user32.EnumWindows(ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)(on_win), 0)
    if not found:
        raise OrgError("쿨메신저 창을 찾지 못했습니다. 쿨메신저가 켜져 있어야 합니다.")
    return min(found)[1:]


def _shown(hwnd):
    """그 컨트롤 자신이 '보임'으로 돼 있는가. 부모 창이 숨어 있어도(트레이) 참이다."""
    return bool(user32.GetWindowLongW(hwnd, -16) & 0x10000000)      # GWL_STYLE & WS_VISIBLE


def _org_tree_hwnd(main_hwnd):
    """조직도 트리(SysTreeView32) hwnd. 메인 창이 다른 탭(설문·공지·메모 …)에 가 있으면 트리가 모두 숨어 있다 —
    그때는 왼쪽 탭 줄의 「조직도」를 눌러 돌려놓고 찾는다(창 메시지로만. 탭은 돌려놓은 채로 둔다. 2026-12-14)."""
    tree = _shown_tree(main_hwnd)
    if not tree:
        with ui_lock:
            tab = _org_tab(main_hwnd)
            if tab:
                rc = wintypes.RECT()
                user32.GetClientRect(tab, ctypes.byref(rc))
                at = ((rc.bottom // 2) << 16) | (rc.right // 2)
                user32.PostMessageW(tab, 0x0201, 1, at)      # WM_LBUTTONDOWN · WM_LBUTTONUP — 탭 칸은 눌러야만 바뀐다
                user32.PostMessageW(tab, 0x0202, 0, at)
                until = time.monotonic() + 3                # 보통 0.1초 안에 바뀐다
                while not tree and time.monotonic() < until:
                    time.sleep(0.05)
                    tree = _shown_tree(main_hwnd)
    if not tree:
        raise OrgError("조직도 트리를 찾지 못했습니다. PC 쿨메신저 창을 조직도 탭으로 돌려 주세요.")
    return tree


def _org_tab(main_hwnd):
    """메인 창 왼쪽 탭 줄의 「조직도」 칸 hwnd(없으면 0). 탭 칸들은 글자가 탭 이름인 Afx 창이다(조직도·공지·설문·메모 …)."""
    found = [0]

    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def on_child(hwnd, _):
        buf = ctypes.create_unicode_buffer(64)
        user32.GetClassNameW(hwnd, buf, 64)
        if buf.value.startswith("Afx:"):
            user32.GetWindowTextW(hwnd, buf, 64)
            if buf.value == "조직도":
                found[0] = hwnd
                return False
        return True

    user32.EnumChildWindows(main_hwnd, on_child, 0)
    return found[0]


def _shown_tree(main_hwnd):
    """'보임'인 트리 가운데 항목이 가장 많은 것의 hwnd(없으면 0).
    쿨메신저는 같은 자리에 트리 셋을 겹쳐 둔다 — 부서별(이것만 '보임') · 온라인/오프라인으로만 나눈 것 · 빈 것.
    항목 수만 보고 고르면 안 된다: 부서별 트리가 검색으로 걸러져 있으면 온라인/오프라인 트리가 더 커서 그쪽을 집는다(2026-12-10에 겪음)."""
    best = [0, 0]   # [hwnd, count]

    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def on_child(hwnd, _):
        buf = ctypes.create_unicode_buffer(64)
        user32.GetClassNameW(hwnd, buf, 64)
        if buf.value == "SysTreeView32" and _shown(hwnd):
            cnt = user32.SendMessageW(hwnd, TVM_GETCOUNT, 0, 0)
            if cnt > best[1]:
                best[0], best[1] = hwnd, cnt
        return True

    user32.EnumChildWindows(main_hwnd, ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)(on_child), 0)
    return best[0]


class _Reader:
    """교차 프로세스로 트리 항목(글자+아이콘)을 읽는다."""
    def __init__(self, pid):
        self.h = kernel32.OpenProcess(PROCESS_VM, False, pid)
        if not self.h:
            raise OrgError("쿨메신저 프로세스를 열지 못했습니다 (권한).")
        self.buf = kernel32.VirtualAllocEx(self.h, None, 1024, MEM_COMMIT_RESERVE, PAGE_RW)
        if not self.buf:
            raise OrgError("원격 버퍼 할당 실패.")
        self.txt = self.buf + 64          # 구조체 뒤쪽을 글자 버퍼로

    def close(self):
        if self.buf:
            kernel32.VirtualFreeEx(self.h, self.buf, 0, MEM_RELEASE)
            self.buf = None
        if self.h:
            kernel32.CloseHandle(self.h)
            self.h = None

    def item(self, tree, hitem):
        # 32비트 TVITEMW: mask,hItem,state,stateMask,pszText,cchTextMax,iImage,iSel,cChildren,lParam (각 4)
        st = (ctypes.c_uint32 * 10)(TVIF_TEXT | TVIF_IMAGE | TVIF_STATE, hitem & 0xFFFFFFFF,
                                    0, 0xFFFF, self.txt & 0xFFFFFFFF, 260, 0, 0, 0, 0)
        n = ctypes.c_size_t()
        kernel32.WriteProcessMemory(self.h, self.buf, ctypes.byref(st), 40, ctypes.byref(n))
        user32.SendMessageW(tree, TVM_GETITEMW, 0, self.buf)
        back = (ctypes.c_uint32 * 10)()
        kernel32.ReadProcessMemory(self.h, self.buf, ctypes.byref(back), 40, ctypes.byref(n))
        tb = ctypes.create_string_buffer(520)
        kernel32.ReadProcessMemory(self.h, self.txt, tb, 520, ctypes.byref(n))
        text = tb.raw.decode("utf-16-le", "replace").split("\x00", 1)[0]
        return text, int(back[6])   # iImage

    def _next(self, tree, flag, hitem):
        return user32.SendMessageW(tree, TVM_GETNEXTITEM, flag, hitem & 0xFFFFFFFF) & 0xFFFFFFFF

    def walk(self, tree):
        """[(깊이, 글자, 아이콘)] 를 트리 순서대로."""
        out = []

        def rec(hitem, depth):
            while hitem:
                text, img = self.item(tree, hitem)
                out.append((depth, text, img))
                child = self._next(tree, TVGN_CHILD, hitem)
                if child:
                    rec(child, depth + 1)
                hitem = self._next(tree, TVGN_NEXT, hitem)

        rec(self._next(tree, TVGN_ROOT, 0), 0)
        return out


def status_of(img):
    return ICON_LABEL.get(img, "온라인" if img in ONLINE_ICONS else "?")


def is_online(img):
    """로그인 상태(온라인·부재중 포함). 로그오프만 제외."""
    return img != ICON_OFFLINE


def is_present(img):
    """자리에 있음(온라인). 부재중·로그오프는 제외."""
    return img in ONLINE_ICONS


def _search_edit():
    """조직도 위 검색 칸(Edit) hwnd 들 — 트리와 같은 부모 아래의 '보임'인 Edit."""
    main_hwnd, _ = _find_coolmessenger()
    parent = user32.GetParent(_org_tree_hwnd(main_hwnd))
    found = []

    @ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
    def on_child(hwnd, _):
        buf = ctypes.create_unicode_buffer(64)
        user32.GetClassNameW(hwnd, buf, 64)
        if buf.value == "Edit" and _shown(hwnd) and user32.GetParent(hwnd) == parent:
            found.append(hwnd)
        return True

    user32.EnumChildWindows(main_hwnd, on_child, 0)
    return found


# 검색칸이 비어 있을 때 쿨메신저가 칸에 진짜 글자로 넣어 두는 안내 문구. 검색어로 치면 조직도를 늘 「검색 중」으로 보고
# 옛 캐시(그때 상태)만 폰에 준다 — 근무 시간에 거의 다 오프라인으로 보였다(2026-12-17)
SEARCH_HINT = "이름(아이디) 또는 그룹명 검색"


def search_text():
    """조직도 위 검색 칸에 적혀 있는 글자(없으면 ''). 검색 중이면 트리에는 걸러진 사람만 남는다.
    쿨메신저 창이 트레이에 숨어 있어도 마지막 검색어는 남아 있다."""
    for hwnd in _search_edit():
        n = user32.SendMessageW(hwnd, 0x000E, 0, 0)                 # WM_GETTEXTLENGTH
        text = ctypes.create_unicode_buffer(n + 2)
        user32.SendMessageW(hwnd, 0x000D, n + 1, ctypes.addressof(text))              # WM_GETTEXT
        t = text.value.strip()
        if t and t != SEARCH_HINT:
            return t
    return ""


def read_org():
    """조직도를 통째로 읽어 [(깊이, 글자, 아이콘, 상태)] 로. 사람·부서 폴더가 섞여 있다."""
    main_hwnd, pid = _find_coolmessenger()
    tree = _org_tree_hwnd(main_hwnd)
    r = _Reader(pid)
    try:
        rows = r.walk(tree)
    finally:
        r.close()
    return [(d, t, img, status_of(img)) for (d, t, img) in rows]


def person_name(text):
    """트리 글자 '(홍길동:부장)내선 711' → '홍길동'. 부서·꼬리는 뗀다."""
    import re
    m = re.match(r"\(([^:()]+)", text or "")
    return m.group(1) if m else (text or "").strip("() ")


def grouped():
    """[(부서명, [(이름, 상태, 아이콘), …]), …] — 조직도 순서 그대로. 사람 없는 부서는 뺀다."""
    rows = read_org()
    out, dept, members = [], None, []
    for d, t, img, s in rows:
        if "(" not in t and d >= 1:            # 부서 폴더
            if members:
                out.append((dept, members)); members = []
            dept = t
        elif "(" in t:
            members.append((person_name(t), s, img))
    if members:
        out.append((dept, members))
    return out


if __name__ == "__main__":
    import sys
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except AttributeError:
        pass
    g = grouped()
    allp = [m for _, ms in g for m in ms]
    on = sum(1 for _, _, img in allp if is_online(img))
    present = sum(1 for _, _, img in allp if is_present(img))
    print(f"조직도 — 사람 {len(allp)}명 · 온라인 {present} · 부재중 {on - present} · 로그오프 {len(allp) - on}")
    mark = {"온라인": "●", "부재중": "◐", "로그오프": "○"}
    for dept, ms in g:
        print(f"\n[{dept}]")
        for name, s, img in ms:
            print(f"  {mark.get(s, '?')} {name} ({s})")
