# -*- coding: utf-8 -*-
"""첨부 파일 미리 받아 두기.

쿨메신저에는 첨부를 저절로 받는 설정이 없다. 그래서 사람이 하는 순서를 창 메시지로 대신한다
(진짜 마우스·키보드는 쓰지 않는다 — 2026-12-08 확인):

  메인 창 「메시지관리함 열기」 → 목록에서 그 쪽지 행 클릭 → 「모든파일 저장 (Ctrl+S)」

파일은 쿨메신저의 받은 파일 폴더(환경설정의 저장 경로)에 떨어진다.

알아 둘 것
  · 행을 클릭하므로 그 쪽지는 쿨메신저에서 **읽음**으로 바뀐다.
  · 쿨메신저 환경설정의 '다운로드 후 실행'이 켜져 있으면 받은 파일이 그때마다 열리고
    받은 파일 폴더도 열린다. 쿨메신저가 켜질 때 읽어 두는 값이라 여기서 잠깐 끌 수 없다
    (레지스트리를 바꿔도 듣지 않음을 확인). 그 설정은 쿨메신저에서 직접 꺼야 한다.
"""
import ctypes
import os
import queue
import threading
import time
import winreg
from ctypes import wintypes

from .org import OrgError, _find_coolmessenger, kernel32, user32

ID_FILTER = 2908              # 보기 고르는 버튼. 글자가 지금 보기다 ('전체 메시지', '안읽은 메시지' …)
FILTER_ALL = "전체 메시지"
MENU_TITLE = "CMenuEx"        # 쿨메신저가 직접 그리는 메뉴 창. 항목 하나하나가 자식 창이다
ID_MSG_LIST = 3195            # 메시지 목록 (SysListView32) — 열: 보낸이 / 제목 / 날짜
ID_SAVE_ALL = 3320            # 「모든파일 저장 (Ctrl+S)」. 첨부 없는 쪽지에서는 숨는다
DONE_TITLE = "파일 다운로드 완료"
BUSY_TITLE = "파일 다운로드 중"
DUP_TITLE = "같은 이름을 가진 파일이 이미 존재합니다"   # 「다시받기 / 넘어가기 / 받기취소 / 다른이름」
ID_DUP_SKIP, ID_DUP_RENAME, ID_DUP_PATH = 11104, 11107, 11108   # 넘어가기, 다른이름, 저장될 경로 칸
SAVEAS_TITLE = "다른 이름으로 저장"
ID_SAVEAS_NAME = 1001         # 파일 이름 칸. [저장] 은 IDOK(1)

WM_COMMAND, WM_CLOSE, WM_LBUTTONDOWN, WM_LBUTTONUP = 0x0111, 0x0010, 0x0201, 0x0202
LVM_GETITEMCOUNT, LVM_GETITEMRECT, LVM_ENSUREVISIBLE, LVM_GETITEMTEXTW = 0x1004, 0x100E, 0x1013, 0x1073
LVM_GETNEXTITEM, LVNI_SELECTED = 0x100C, 0x0002

GETFILE_KEY = r"Software\Jiransoft\CoolMsg50\Option\GetFile"
DEFAULT_DOWN = os.path.join(os.path.expanduser("~"), "Documents", "CoolMessenger Files", "Received Files")

user32.PostMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
user32.GetDlgItem.restype = wintypes.HWND
user32.GetDlgItem.argtypes = [wintypes.HWND, ctypes.c_int]
user32.IsWindow.argtypes = [wintypes.HWND]
user32.GetDlgCtrlID.argtypes = [wintypes.HWND]
user32.GetParent.restype = wintypes.HWND
user32.GetParent.argtypes = [wintypes.HWND]
_ENUM = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)
# 글자 버퍼 주소를 넘기는 SendMessage (org 가 정해 둔 정수형 선언과 따로 쓴다)
_send_ptr = ctypes.WINFUNCTYPE(wintypes.LPARAM, wintypes.HWND, wintypes.UINT, wintypes.WPARAM,
                               ctypes.c_void_p)(("SendMessageW", user32))


class AttachError(Exception):
    pass


def _press(btn):
    """버튼을 누른 것으로 친다. BM_CLICK 은 그 창이 활성일 때만 먹어서(트레이로 내려가 있으면
    무시된다), 버튼이 부모에게 보내는 명령(WM_COMMAND)을 직접 부친다."""
    if btn:
        user32.PostMessageW(user32.GetParent(btn), WM_COMMAND, user32.GetDlgCtrlID(btn), btn)


# ── 창 찾기 ─────────────────────────────────────────────────────────
def _text(hwnd):
    buf = ctypes.create_unicode_buffer(256)
    user32.GetWindowTextW(hwnd, buf, 256)
    return buf.value


def _pid(hwnd):
    pid = wintypes.DWORD()
    user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
    return pid.value


def _top_windows(pid):
    """그 프로세스의 보이는 최상위 창들."""
    out = []

    def on_win(hwnd, _):
        if user32.IsWindowVisible(hwnd) and _pid(hwnd) == pid:
            out.append(hwnd)
        return True

    user32.EnumWindows(_ENUM(on_win), 0)
    return out


def _find_top(pid, title):
    return next((h for h in _top_windows(pid) if _text(h) == title), None)


def _find_manager(pid):
    """메시지 관리함 창. 제목은 그때그때 다르다('메시지 관리함', '3개의 안읽은 메시지' …) →
    메시지 목록 컨트롤을 가진 창으로 알아본다."""
    return next((h for h in _top_windows(pid) if user32.GetDlgItem(h, ID_MSG_LIST)), None)


def _show_all(pid, mgr):
    """보기를 '전체 메시지'로 바꾼다 (안읽은 것만 보는 보기에서는 읽은 쪽지가 목록에 없다)."""
    btn = user32.GetDlgItem(mgr, ID_FILTER)
    if not btn or _text(btn) == FILTER_ALL:
        return
    _press(btn)

    def item():
        menu = _find_top(pid, MENU_TITLE)
        found = []

        def on_child(c, _):
            if _text(c) == FILTER_ALL and user32.IsWindowVisible(c):
                found.append(c)
            return True

        if menu:
            user32.EnumChildWindows(menu, _ENUM(on_child), 0)
        return found[0] if found else None

    it = _wait(item, 3, 0.1)
    if it:
        lp = (10 << 16) | 20
        user32.PostMessageW(it, WM_LBUTTONDOWN, 1, lp)
        user32.PostMessageW(it, WM_LBUTTONUP, 0, lp)
        _wait(lambda: _text(btn) == FILTER_ALL, 4)


def _wait(cond, timeout, step=0.2):
    end = time.time() + timeout
    while time.time() < end:
        v = cond()
        if v:
            return v
        time.sleep(step)
    return cond()


# ── 다른 프로세스의 목록(SysListView32) 읽기 ────────────────────────
class _Remote:
    def __init__(self, pid):
        self.h = kernel32.OpenProcess(0x0438, False, pid)
        if not self.h:
            raise AttachError("쿨메신저 프로세스를 열지 못했습니다 (권한).")
        self.buf = kernel32.VirtualAllocEx(self.h, None, 2048, 0x3000, 0x04)
        if not self.buf:
            kernel32.CloseHandle(self.h)
            raise AttachError("원격 버퍼 할당 실패.")
        self.n = ctypes.c_size_t()

    def close(self):
        kernel32.VirtualFreeEx(self.h, self.buf, 0, 0x8000)
        kernel32.CloseHandle(self.h)

    def cell(self, lv, row, col):
        # 32비트 LVITEMW: mask,iItem,iSubItem,state,stateMask,pszText,cchTextMax,… (각 4바이트)
        txt = self.buf + 128
        st = (ctypes.c_uint32 * 15)(0x0001, row, col, 0, 0, txt & 0xFFFFFFFF, 400, *([0] * 8))
        kernel32.WriteProcessMemory(self.h, self.buf, ctypes.byref(st), 60, ctypes.byref(self.n))
        user32.SendMessageW(lv, LVM_GETITEMTEXTW, row, self.buf)
        tb = ctypes.create_string_buffer(800)
        kernel32.ReadProcessMemory(self.h, txt, tb, 800, ctypes.byref(self.n))
        return tb.raw.decode("utf-16-le", "replace").split("\x00", 1)[0]

    def rect(self, lv, row):
        rc = (ctypes.c_int32 * 4)(0, 0, 0, 0)
        kernel32.WriteProcessMemory(self.h, self.buf, ctypes.byref(rc), 16, ctypes.byref(self.n))
        user32.SendMessageW(lv, LVM_GETITEMRECT, row, self.buf)
        kernel32.ReadProcessMemory(self.h, self.buf, ctypes.byref(rc), 16, ctypes.byref(self.n))
        return list(rc)


def _norm(s):
    return " ".join((s or "").split())


def _find_row(remote, lv, msg):
    """목록에서 그 쪽지의 행 번호. 날짜(초까지)와 보낸이가 같고 제목 앞머리가 같은 행. 없으면 None."""
    stamp = (msg.received or "")[:19]                 # '2026/12/07 15:30:02'
    if len(stamp) < 19:
        return None
    title = _norm(msg.title)[:12]
    count = user32.SendMessageW(lv, LVM_GETITEMCOUNT, 0, 0)
    for row in range(count):
        if not remote.cell(lv, row, 2).startswith(stamp):
            continue
        if _norm(remote.cell(lv, row, 0)) != _norm(msg.sender):
            continue
        if title and not _norm(remote.cell(lv, row, 1)).startswith(title):
            continue
        return row
    return None


def _wait_row(remote, lv, msg, timeout, step=0.5):
    """목록에 그 쪽지의 행이 나타날 때까지 기다린다. 행 번호(맨 위는 0) 또는 None.
    _wait 로 기다리면 안 된다 — 맨 위 행(0)을 '아직 없음'으로 본다."""
    end = time.time() + timeout
    while True:
        row = _find_row(remote, lv, msg)
        if row is not None or time.time() >= end:
            return row
        time.sleep(step)


# ── 쿨메신저 받기 설정 ──────────────────────────────────────────────
def down_path():
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, GETFILE_KEY) as k:
            p = winreg.QueryValueEx(k, "DownPath")[0]
            if p and os.path.isdir(p):
                return p
    except OSError:
        pass
    return DEFAULT_DOWN


def runs_after_download():
    """쿨메신저가 받은 파일을 곧바로 실행하게 돼 있는가 (환경설정의 '다운로드 후 실행').
    이 값은 쿨메신저가 켜질 때 읽어 두는 것이라, 밖에서 레지스트리만 바꿔서는 듣지 않는다."""
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, GETFILE_KEY) as k:
            return str(winreg.QueryValueEx(k, "DownExecution")[0]) not in ("0", "")
    except OSError:
        return False


def _get_text(hwnd):
    """다른 프로세스의 입력칸 글자 (WM_GETTEXT 는 윈도우가 알아서 옮겨 준다)."""
    if not hwnd:
        return ""
    n = _send_ptr(hwnd, 0x000E, 0, None)              # WM_GETTEXTLENGTH
    buf = ctypes.create_unicode_buffer(n + 2)
    _send_ptr(hwnd, 0x000D, n + 1, ctypes.addressof(buf))
    return buf.value


def _set_text(hwnd, text):
    buf = ctypes.create_unicode_buffer(text)
    _send_ptr(hwnd, 0x000C, 0, ctypes.addressof(buf))  # WM_SETTEXT


def _descendant(hwnd, ctrl_id):
    """자손 가운데 그 ID 를 가진 컨트롤 (GetDlgItem 은 바로 아래 자식만 본다)."""
    found = []

    def on_child(c, _):
        if user32.GetDlgCtrlID(c) == ctrl_id:
            found.append(c)
            return False
        return True

    user32.EnumChildWindows(hwnd, _ENUM(on_child), 0)
    return found[0] if found else None


def _free_name(path):
    """'이름.xlsx' 가 있으면 '이름 (2).xlsx', 그것도 있으면 (3)… 비어 있는 경로."""
    stem, ext = os.path.splitext(path)
    i = 2
    while os.path.exists(f"{stem} ({i}){ext}"):
        i += 1
    return f"{stem} ({i}){ext}"


def _snapshot(folder):
    out = {}
    try:
        for e in os.scandir(folder):
            if e.is_file():
                st = e.stat()
                out[e.name] = (st.st_size, st.st_mtime)
    except OSError:
        pass
    return out


# ── 받기 ────────────────────────────────────────────────────────────
def download(msg, stop=None, timeout=1800):
    """쪽지 한 통의 첨부를 모두 받는다. (받은 파일 이름들, 이미 있어 넘어간 것들). 못 받으면 AttachError."""
    from . import org
    with org.ui_lock:
        return _download(msg, stop, timeout)


def _download(msg, stop, timeout):
    """쪽지 한 통의 첨부를 모두 받는다. 받은 파일 이름 목록을 돌려준다. 못 받으면 AttachError."""
    stop = stop or threading.Event()
    try:
        main, pid = _find_coolmessenger()
    except OrgError as e:
        raise AttachError(str(e))

    def open_manager():
        btn = None

        def on_child(hwnd, _):
            nonlocal btn
            if "메시지관리함" in _text(hwnd):
                btn = hwnd
                return False
            return True

        user32.EnumChildWindows(main, _ENUM(on_child), 0)
        if not btn:
            raise AttachError("「메시지관리함 열기」 버튼을 찾지 못했습니다.")
        _press(btn)
        found = _wait(lambda: _find_manager(pid), 10)
        if not found:
            raise AttachError("메시지 관리함이 열리지 않았습니다.")
        return found

    mgr = _find_manager(pid)
    opened = mgr is None                              # 내가 열었으면 끝나고 닫는다
    if opened:
        mgr = open_manager()

    remote = _Remote(pid)
    try:
        def locate():
            """(목록, 행). 안읽은 것만 보는 중이면 전체 보기로 바꿔서까지 찾아본다."""
            lst = user32.GetDlgItem(mgr, ID_MSG_LIST)
            if not lst:
                return None, None
            found = _wait_row(remote, lst, msg, 2)
            if found is None:
                _show_all(pid, mgr)
                found = _wait_row(remote, lst, msg, 4)
            return lst, found

        lv, row = locate()
        if row is None and not opened:
            # 열려 있던 관리함이 다른 보기(보낸메시지·검색 결과 등)였을 수 있다 → 새로 열어 다시 찾는다
            user32.PostMessageW(mgr, WM_CLOSE, 0, 0)
            _wait(lambda: not user32.IsWindow(mgr), 5)
            mgr = open_manager()
            opened = True                             # 이제 내가 연 창이다 → 끝나면 닫는다
            lv, row = locate()
        if row is None:
            raise AttachError("메시지 관리함 목록에서 이 쪽지를 찾지 못했습니다.")

        # 행 클릭 (선택 상태만 바꾸면 쿨메신저가 반응하지 않는다)
        user32.SendMessageW(lv, LVM_ENSUREVISIBLE, row, 0)
        left, top, _right, bottom = remote.rect(lv, row)
        lp = (((top + bottom) // 2) << 16) | ((left + 40) & 0xFFFF)
        user32.PostMessageW(lv, WM_LBUTTONDOWN, 1, lp)
        user32.PostMessageW(lv, WM_LBUTTONUP, 0, lp)

        save = user32.GetDlgItem(mgr, ID_SAVE_ALL)

        def ready():
            sel = user32.SendMessageW(lv, LVM_GETNEXTITEM, 0xFFFFFFFF, LVNI_SELECTED)
            return sel == row and save and user32.IsWindowVisible(save) and "저장" in _text(save)

        if not _wait(ready, 6):
            raise AttachError("이 쪽지에서 「모든파일 저장」 버튼이 나타나지 않았습니다.")

        folder = down_path()
        before = _snapshot(folder)
        want = max(len(msg.files), 1)
        sizes = set(getattr(msg, "sizes", []) or [])
        skipped, handled = [], set()
        _press(save)
        # 다 받을 때까지 지켜본다. 같은 이름 파일이 있으면 쿨메신저가 물어 온다.
        end, last, quiet = time.time() + timeout, None, 0
        new = {}
        while time.time() < end and not stop.is_set():
            time.sleep(0.5)
            tops = {_text(h): h for h in _top_windows(pid)}
            dup = next((h for t, h in tops.items() if t.startswith(DUP_TITLE)), None)
            if SAVEAS_TITLE in tops:
                dlg = tops[SAVEAS_TITLE]
                if dlg not in handled:            # 새 이름을 넣고 [저장]
                    handled.add(dlg)
                    target = _get_text(user32.GetDlgItem(dup, ID_DUP_PATH)) if dup else ""
                    _set_text(_descendant(dlg, ID_SAVEAS_NAME), _free_name(target or folder))
                    _press(user32.GetDlgItem(dlg, 1))
                quiet = 0
                continue
            if dup:
                target = _get_text(user32.GetDlgItem(dup, ID_DUP_PATH))
                if (dup, target) not in handled:  # 같은 창이 다음 파일을 또 물을 수 있다
                    handled.add((dup, target))
                    try:
                        same = os.path.getsize(target) in sizes
                    except OSError:
                        same = False
                    if same:                      # 크기까지 같다 → 이미 받아 둔 파일. 넘어간다
                        skipped.append(os.path.basename(target))
                        _press(user32.GetDlgItem(dup, ID_DUP_SKIP))
                    else:                         # 이름만 같은 다른 파일 → 둘 다 남긴다
                        _press(user32.GetDlgItem(dup, ID_DUP_RENAME))
                quiet = 0
                continue
            now = _snapshot(folder)
            new = {n: v for n, v in now.items() if before.get(n) != v}
            busy = BUSY_TITLE in tops
            quiet = quiet + 1 if (new == last and not busy) else 0
            last = new
            if len(new) + len(skipped) >= want and quiet >= 3:
                break
            if quiet >= 40:                       # 20초 동안 아무 일도 없다
                break
        done = _find_top(pid, DONE_TITLE)             # 완료 창이 남아 있으면 닫는다
        if done:
            user32.PostMessageW(done, WM_CLOSE, 0, 0)
        if len(new) + len(skipped) < want:
            raise AttachError(f"{want}개 중 {len(new) + len(skipped)}개만 받았습니다.")
        return sorted(new), skipped
    finally:
        remote.close()
        if opened and user32.IsWindow(mgr):
            user32.PostMessageW(mgr, WM_CLOSE, 0, 0)


class Fetcher:
    """첨부 받기 일꾼. 받기가 오래 걸려도 쪽지 전달이 밀리지 않게 따로 돈다."""
    RETRIES = 3

    def __init__(self, log, stop):
        self.log = log
        self.stop = stop
        self.q = queue.Queue()
        self.thread = None
        self.warned = False

    def add(self, msg):
        if not self.warned and runs_after_download():
            self.warned = True
            self.log("[첨부] 쿨메신저의 '다운로드 후 실행'이 켜져 있어, 받은 파일이 그때마다 열립니다. "
                     "쿨메신저 환경설정에서 꺼 두세요")
        self.q.put(msg)
        if self.thread is None or not self.thread.is_alive():
            self.thread = threading.Thread(target=self._run, daemon=True)
            self.thread.start()

    def _run(self):
        while not self.stop.is_set():
            try:
                msg = self.q.get(timeout=1)
            except queue.Empty:
                continue
            for attempt in range(1, self.RETRIES + 1):
                try:
                    names, skipped = download(msg, self.stop)
                    note = f", {len(skipped)}개는 이미 있음" if skipped else ""
                    self.log(f"[첨부] #{msg.key} {len(names)}개 받음{note} → {down_path()}")
                    break
                except AttachError as e:
                    self.log(f"[첨부 실패] #{msg.key} {e}" +
                             (" — 다시 해 봅니다" if attempt < self.RETRIES else ""))
                except Exception as e:                # 창 구조가 달라진 경우 등
                    self.log(f"[첨부 오류] #{msg.key} {type(e).__name__}: {e}")
                    break
                if self.stop.wait(5 * attempt):
                    return


if __name__ == "__main__":                            # 시험: python -m honeypc.attach <MessageKey>
    import sys

    from . import config, db

    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except AttributeError:
        pass
    conn = db.connect(config.resolve_db_path(config.load_config()))
    key = int(sys.argv[1])
    m = db.fetch_range(conn, key - 1, key)[0]
    print(f"#{m.key} {m.received} 첨부 {len(m.files)}개")
    t0 = time.time()
    print("받은 파일:", download(m), f"({time.time() - t0:.1f}초)")
