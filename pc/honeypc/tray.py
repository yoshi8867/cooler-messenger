# -*- coding: utf-8 -*-
"""꿀메신저PC — 폰 앱 「꿀메신저」와 이 PC의 쿨메신저를 잇는 트레이 프로그램.

  실행: 꿀메신저PC.exe (build.bat 으로 만든다) / 개발 중에는 pythonw run_tray.py
  하는 일은 연결부(bridge)를 늘 돌리는 것 하나다. 설정 창에서 중계 서버 주소를 넣고 폰과 연동한다.
"""
import ctypes
import os
import sys
import threading
import tkinter as tk
from collections import deque
from datetime import datetime
from tkinter import filedialog, messagebox, scrolledtext, ttk

import pystray
from PIL import Image, ImageDraw, ImageTk
from pystray import Menu, MenuItem

from . import agent, autostart, bridge, config, timetable

APP = config.APP_NAME
SLOGAN = "쿨메신저를 폰 앱 「꿀메신저」와 잇습니다."
FONT = ("맑은 고딕", 10)
KINDS = ("on", "wait", "off")
NOTICE = (
    "※ 쪽지는 이 PC와 폰만 아는 열쇠로 암호화되어 중계 서버를 지나갑니다.\n"
    "※ 이 PC가 켜져 있고 쿨메신저에 로그인돼 있는 동안에만 폰에서 쓸 수 있습니다."
)


def asset(name):
    """그림 파일 경로. exe 로 묶였을 때는 풀린 임시 폴더(_MEIPASS)에서 찾는다."""
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    return os.path.join(base, "assets", name)


def taskbar_is_light():
    """작업 표시줄이 밝은 테마인가. 못 읽으면 어두운 것으로 본다(윈도우 기본값)."""
    try:
        import winreg
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER,
                            r"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize") as k:
            return winreg.QueryValueEx(k, "SystemUsesLightTheme")[0] == 1
    except OSError:
        return False


def make_icon(kind="on", size=64, tray=False):
    """폰 앱 「꿀메신저」 아이콘과 같은 펭귄 얼굴(칸을 꽉 채운다 — 쿨메신저 트레이 아이콘과 같은 크기). on(연결됨) = 그대로 / wait(붙는 중) = 오른쪽 아래 주황 점 / off(꺼짐) = 흐린 흑백.
    tray=True 이고 작업 표시줄이 밝으면 테두리 없이 칸을 꽉 채운 그림을 쓴다."""
    name = "face_tray.png" if tray and taskbar_is_light() else "face.png"
    try:
        img = Image.open(asset(name)).convert("RGBA")
    except OSError:                           # 그림 파일이 없으면 동그라미로 대신한다
        img = Image.new("RGBA", (256, 256), (0, 0, 0, 0))
        ImageDraw.Draw(img).ellipse((16, 16, 240, 240), fill=(40, 40, 40, 255), outline="white", width=10)
    img = img.resize((256, 256), Image.LANCZOS)
    if kind == "off":
        alpha = img.getchannel("A").point(lambda v: int(v * 0.45))
        img = img.convert("LA").convert("RGBA")
        img.putalpha(alpha)
    elif kind == "wait":
        ImageDraw.Draw(img).ellipse((150, 150, 252, 252), fill=(230, 126, 34, 255), outline="white", width=12)
    return img.resize((size, size), Image.LANCZOS)


class App:
    def __init__(self):
        self.cfg = config.load_config()
        self.buf = deque(maxlen=1000)
        self.lock = threading.Lock()
        self.icons = {k: make_icon(k, tray=True) for k in KINDS}
        self.icon_kind = None
        self.phone = bridge.Runner(log=self.log)

        self.root = tk.Tk()
        self.root.withdraw()
        self.root.option_add("*Font", FONT)
        self._win_icon = ImageTk.PhotoImage(make_icon("on", 64))
        self.root.iconphoto(True, self._win_icon)
        self.settings_win = None
        self.log_win = None
        self.log_text = None

        menu = Menu(
            MenuItem(lambda item: self.phone.status(), None, enabled=False),
            Menu.SEPARATOR,
            MenuItem("설정…", self.m_settings, default=True),
            MenuItem("로그 보기", self.m_log),
            Menu.SEPARATOR,
            MenuItem("종료", self.m_quit),
        )
        self.icon = pystray.Icon("honeypc", self.icons["wait"], APP, menu)

    # ── 로그 ────────────────────────────────────────────────────────
    def log(self, msg):
        line = f"[{datetime.now():%m-%d %H:%M:%S}] {msg}"
        with self.lock:
            self.buf.append(line)
        try:
            os.makedirs(config.APP_DIR, exist_ok=True)
            with open(config.LOG_FILE, "a", encoding="utf-8") as f:
                f.write(line + "\n")
        except OSError:
            pass

    # ── 트레이 메뉴 (pystray 스레드에서 불린다 → tk 는 after 로) ────
    def m_settings(self, icon, item):
        self.root.after(0, self.show_settings)

    def m_log(self, icon, item):
        self.root.after(0, self.show_log)

    def m_quit(self, icon, item):
        self.log("== 종료 ==")
        self.phone.stop()
        self.icon.stop()
        self.root.after(0, self.root.quit)

    def refresh_icon(self):
        b = self.phone.bridge
        kind = "off" if b is None else ("on" if b.ws is not None and not b.ws.closed else "wait")
        if kind != self.icon_kind:
            self.icon_kind = kind
            self.icon.icon = self.icons[kind]
        self.icon.title = f"{APP} — {self.phone.status()}"
        self.root.after(2000, self.refresh_icon)

    # ── 설정 창 ─────────────────────────────────────────────────────
    def show_settings(self):
        if self.settings_win is not None and self.settings_win.winfo_exists():
            self.settings_win.deiconify()
            self.settings_win.lift()
            self.settings_win.focus_force()
            return
        w = self.settings_win = tk.Toplevel(self.root)
        w.title(f"{APP} 설정")
        w.resizable(False, False)
        pad = {"padx": 14, "pady": 4}

        tk.Label(w, text=APP, font=("맑은 고딕", 18, "bold")).pack(anchor="w", padx=14, pady=(14, 0))
        tk.Label(w, text=SLOGAN, fg="#555").pack(anchor="w", padx=14)

        tk.Label(w, text="중계 서버 주소").pack(anchor="w", padx=14, pady=(12, 0))
        row = tk.Frame(w)
        row.pack(fill="x", **pad)
        relay_var = tk.StringVar(value=self.cfg.get("cooler_url", ""))
        relay_entry = tk.Entry(row, textvariable=relay_var, width=46)
        relay_entry.pack(side="left", fill="x", expand=True)
        tk.Button(row, text="폰과 연동…",
                  command=lambda: self.show_pair(w, relay_var.get().strip())).pack(side="left", padx=(6, 0))
        tk.Button(row, text="에이전트 연동…", command=lambda: self.show_agent_pair(w)).pack(side="left", padx=(6, 0))
        tk.Button(row, text="에이전트 폴더…", command=lambda: self.show_agent_dirs(w)).pack(side="left", padx=(6, 0))
        state = tk.Label(w, text="", fg="#555")
        state.pack(anchor="w", padx=14)

        def tick():
            if w.winfo_exists():
                state.config(text="지금: " + self.phone.status())
                w.after(1000, tick)
        tick()

        tk.Label(w, text="쿨메신저 쪽지 DB (보통 자동으로 찾습니다)").pack(anchor="w", padx=14, pady=(10, 0))
        row2 = tk.Frame(w)
        row2.pack(fill="x", **pad)
        candidates = config.find_db_candidates()
        db_var = tk.StringVar(value=config.resolve_db_path(self.cfg))
        ttk.Combobox(row2, textvariable=db_var, values=candidates, width=50).pack(side="left", fill="x", expand=True)

        def browse():
            p = filedialog.askopenfilename(parent=w, title="쿨메신저 DB 고르기",
                                           filetypes=[("쿨메신저 DB", "*.udb"), ("모든 파일", "*.*")])
            if p:
                db_var.set(os.path.normpath(p))
        tk.Button(row2, text="찾아보기…", command=browse).pack(side="left", padx=(6, 0))

        # 컴시간알리미가 시간표 파일(.Gwa)을 받아 두는 폴더. 자동으로 찾은 자리를 보여 주고, 못 찾았거나 다른 데 깔렸으면 고르게 한다
        tk.Label(w, text="컴시간알리미 시간표 폴더 (보통 자동으로 찾습니다)").pack(anchor="w", padx=14, pady=(10, 0))
        row3 = tk.Frame(w)
        row3.pack(fill="x", **pad)
        tt_auto = os.path.dirname(timetable.find_file(""))
        tt_var = tk.StringVar(value=self.cfg.get("tt_dir") or tt_auto)
        tk.Entry(row3, textvariable=tt_var, width=50).pack(side="left", fill="x", expand=True)

        def browse_tt():
            p = filedialog.askopenfilename(parent=w, title="컴시간알리미 시간표 파일 고르기 (설치 폴더의 dat 안)",
                                           initialdir=tt_var.get().strip() or None,
                                           filetypes=[("컴시간알리미 시간표", "*.Gwa"), ("모든 파일", "*.*")])
            if p:
                tt_var.set(os.path.dirname(os.path.normpath(p)))
        tk.Button(row3, text="찾아보기…", command=browse_tt).pack(side="left", padx=(6, 0))
        tt_state = tk.Label(w, text="", fg="#555")
        tt_state.pack(anchor="w", padx=14)

        def tt_show(*_):
            d = tt_var.get().strip()
            f = timetable.newest([d]) if d else ""
            if f:
                tt_state.config(fg="#555", text=f"읽는 파일: {os.path.basename(f)} (그 폴더에서 가장 최근 것, "
                                                f"{datetime.fromtimestamp(os.path.getmtime(f)).strftime('%Y/%m/%d %H:%M')} 받음)")
            else:
                tt_state.config(fg="#b00020", text="시간표 파일(.Gwa)이 없습니다 — 「찾아보기…」로 알리미 설치 폴더의 dat 안 파일을 골라 주세요.")
        tt_var.trace_add("write", tt_show)
        tt_show()

        auto_var = tk.BooleanVar(value=autostart.is_on())
        if autostart.available():
            tk.Checkbutton(w, text=f"윈도우를 켤 때 {APP}도 함께 실행", variable=auto_var).pack(
                anchor="w", padx=10, pady=(8, 0))

        allow = self.cfg.get("cooler_allow") or []
        if allow:
            tk.Label(w, text=f"발송 잠금: 지금은 {', '.join(allow)}에게만 보낼 수 있습니다 (시험 중).",
                     fg="#b00020").pack(anchor="w", padx=14, pady=(8, 0))
        tk.Label(w, text=NOTICE, justify="left", fg="#555").pack(anchor="w", padx=14, pady=(10, 0))

        def save():
            relay = relay_var.get().strip().rstrip("/")
            if relay and not relay.startswith(("http://", "https://")):
                messagebox.showerror(APP, "중계 서버 주소는 https:// 로 시작해야 합니다.", parent=w)
                return
            path = db_var.get().strip()
            if path and not os.path.exists(path):
                messagebox.showerror(APP, "고른 DB 파일이 없습니다.", parent=w)
                return
            tt_dir = tt_var.get().strip()
            if tt_dir and not timetable.newest([tt_dir]):
                messagebox.showerror(APP, "그 폴더에 컴시간알리미 시간표 파일(.Gwa)이 없습니다.", parent=w)
                return
            self.cfg["cooler_url"] = relay
            self.cfg["db_path"] = path
            # 자동으로 찾은 자리 그대로면 적어 두지 않는다 — 알리미를 다른 데 다시 깔아도 계속 자동으로 찾게
            self.cfg["tt_dir"] = "" if os.path.normcase(tt_dir) == os.path.normcase(tt_auto) else tt_dir
            config.save_config(self.cfg)
            if autostart.available():
                autostart.set_on(auto_var.get())
            self.phone.start(self.cfg) if relay else self.phone.stop()
            self.log("[설정] 저장했습니다")
            w.destroy()

        btns = tk.Frame(w)
        btns.pack(fill="x", padx=14, pady=12)
        tk.Button(btns, text="닫기", width=10, command=w.destroy).pack(side="right")
        tk.Button(btns, text="저장", width=10, command=save).pack(side="right", padx=6)

        w.update_idletasks()
        x = (w.winfo_screenwidth() - w.winfo_width()) // 2
        y = (w.winfo_screenheight() - w.winfo_height()) // 3
        w.geometry(f"+{x}+{y}")
        w.lift()
        w.focus_force()
        relay_entry.focus_set()

    # ── 폰과 연동 ───────────────────────────────────────────────────
    def show_pair(self, parent, relay):
        """연동 QR. 열쇠가 든 그림이라 화면에만 띄우고 파일로 남기지 않는다."""
        if not relay.startswith(("http://", "https://")):
            messagebox.showerror(APP, "먼저 중계 서버 주소(https://…)를 넣어 주세요.", parent=parent)
            return
        import qrcode
        made = not self.cfg.get("cooler_key")
        link = bridge.pair_link(relay, bridge.ensure_key(self.cfg))
        if made or relay.rstrip("/") != (self.cfg.get("cooler_url") or ""):
            self.cfg["cooler_url"] = relay.rstrip("/")       # 연동할 주소로 곧바로 붙는다
            config.save_config(self.cfg)
            self.phone.start(self.cfg)
        top = tk.Toplevel(parent)
        top.title("폰과 연동")
        top.resizable(False, False)
        qr = qrcode.QRCode(box_size=6, border=3)
        qr.add_data(link)
        qr.make(fit=True)
        top._qr = ImageTk.PhotoImage(qr.make_image().convert("RGB"))
        tk.Label(top, image=top._qr).pack(padx=16, pady=(14, 6))
        tk.Label(top, justify="left", text="폰 카메라로 찍으면 꿀메신저가 열리며 연동됩니다.\n"
                                           "이 그림에는 열쇠가 들어 있습니다 — 사진으로 남기거나 남에게 보이지 마세요.").pack(padx=16)
        note = tk.Label(top, text="", fg="#1B7F3B")
        note.pack()
        btns = tk.Frame(top)
        btns.pack(pady=(4, 12))

        def copy():
            top.clipboard_clear()
            top.clipboard_append(link)
            note.config(text="링크를 복사했습니다")

        def renew():
            if not messagebox.askyesno(APP, "열쇠를 새로 만들면 지금 연동된 폰은 더 이상 붙지 못합니다.\n"
                                            "(폰을 잃어버렸을 때 쓰는 기능입니다) 새로 만들까요?", parent=top):
                return
            self.cfg["cooler_key"] = ""
            bridge.ensure_key(self.cfg)
            self.phone.start(self.cfg)
            self.log("[폰] 열쇠를 새로 만들었습니다")
            top.destroy()
            self.show_pair(parent, relay)

        tk.Button(btns, text="링크 복사", width=10, command=copy).pack(side="left", padx=4)
        tk.Button(btns, text="열쇠 새로 만들기", command=renew).pack(side="left", padx=4)
        tk.Button(btns, text="닫기", width=10, command=top.destroy).pack(side="left", padx=4)
        top.transient(parent)
        top.lift()

    # ── 에이전트 연동 ───────────────────────────────────────────────
    def show_agent_pair(self, parent):
        """에이전트 열쇠 QR. 폰은 이 열쇠를 생체인증에 묶어 둔다. 기본 폴더·막을 폴더는 「에이전트 폴더…」에서 정한다."""
        if not self.cfg.get("cooler_key"):
            messagebox.showerror(APP, "먼저 「폰과 연동」을 해 주세요.", parent=parent)
            return
        import qrcode
        made = not self.cfg.get("agent_key")
        link = agent.pair_link(agent.ensure_key(self.cfg))
        if made:
            config.save_config(self.cfg)
            self.phone.start(self.cfg)
        top = tk.Toplevel(parent)
        top.title("에이전트 연동")
        top.resizable(False, False)
        qr = qrcode.QRCode(box_size=6, border=3)
        qr.add_data(link)
        qr.make(fit=True)
        top._qr = ImageTk.PhotoImage(qr.make_image().convert("RGB"))
        tk.Label(top, image=top._qr).pack(padx=16, pady=(14, 6))
        tk.Label(top, justify="left", text="폰의 에이전트 탭에서 찍습니다. 이 열쇠가 있으면 이 PC 에서 명령을 돌릴 수 있습니다 —\n"
                                           "사진으로 남기거나 남에게 보이지 마세요. 폰을 잃어버리면 「열쇠 새로 만들기」.").pack(padx=16)
        btns = tk.Frame(top)
        btns.pack(pady=(4, 12))

        def renew():
            if not messagebox.askyesno(APP, "에이전트 열쇠를 새로 만들면 지금 연동된 폰은 에이전트를 더 이상 쓰지 못합니다. 새로 만들까요?",
                                       parent=top):
                return
            self.cfg["agent_key"] = ""
            agent.ensure_key(self.cfg)
            config.save_config(self.cfg)
            self.phone.start(self.cfg)
            self.log("[에이전트] 열쇠를 새로 만들었습니다")
            top.destroy()
            self.show_agent_pair(parent)

        tk.Button(btns, text="열쇠 새로 만들기", command=renew).pack(side="left", padx=4)
        tk.Button(btns, text="닫기", width=10, command=top.destroy).pack(side="left", padx=4)
        top.transient(parent)
        top.lift()

    # ── 에이전트 폴더 ───────────────────────────────────────────────
    def show_agent_dirs(self, parent):
        """기본 폴더(폰은 이 폴더와 그 아래만 고른다)와 막을 폴더. 저장하면 연결부를 다시 켜 곧바로 먹는다."""
        top = tk.Toplevel(parent)
        top.title("에이전트 폴더")
        top.resizable(False, False)
        tk.Label(top, text="기본 폴더 — 폰에서 새 세션을 열면 여기서 시작하고, 그 아래 폴더를 골라 열 수도 있습니다.",
                 justify="left").pack(anchor="w", padx=14, pady=(14, 0))
        row = tk.Frame(top)
        row.pack(fill="x", padx=14, pady=4)
        root_var = tk.StringVar(value=self.cfg.get("agent_root") or agent.default_root())
        tk.Entry(row, textvariable=root_var, width=56).pack(side="left", fill="x", expand=True)

        def pick_root():
            p = filedialog.askdirectory(parent=top, title="에이전트 기본 폴더", initialdir=root_var.get() or None)
            if p:
                root_var.set(os.path.normpath(p))
        tk.Button(row, text="찾아보기…", command=pick_root).pack(side="left", padx=(6, 0))

        tk.Label(top, text="막을 폴더 — 에이전트가 읽지도 고치지도 못하고, 폰의 폴더 목록에도 보이지 않습니다.\n"
                           "(꿀메신저PC 설정 폴더와 로그인 자격증명은 따로 적지 않아도 늘 막습니다)",
                 justify="left").pack(anchor="w", padx=14, pady=(12, 0))
        row2 = tk.Frame(top)
        row2.pack(fill="x", padx=14, pady=4)
        box = tk.Listbox(row2, width=60, height=8)
        box.pack(side="left", fill="both", expand=True)
        for b in self.cfg.get("agent_blocked") or []:
            box.insert("end", b)
        side = tk.Frame(row2)
        side.pack(side="left", fill="y", padx=(6, 0))

        def add():
            p = filedialog.askdirectory(parent=top, title="막을 폴더", initialdir=root_var.get() or None)
            if p and os.path.normpath(p) not in box.get(0, "end"):
                box.insert("end", os.path.normpath(p))

        def remove():
            for i in reversed(box.curselection()):
                box.delete(i)
        tk.Button(side, text="추가…", width=8, command=add).pack(pady=(0, 4))
        tk.Button(side, text="빼기", width=8, command=remove).pack()

        def save():
            r = root_var.get().strip()
            if not os.path.isdir(r):
                messagebox.showerror(APP, "기본 폴더가 없습니다.", parent=top)
                return
            # 바탕화면 그대로면 적어 두지 않는다 — 비워 두면 늘 바탕화면을 쓴다
            self.cfg["agent_root"] = "" if os.path.normcase(os.path.normpath(r)) == os.path.normcase(agent.default_root()) else r
            self.cfg["agent_blocked"] = list(box.get(0, "end"))
            config.save_config(self.cfg)
            if self.cfg.get("cooler_url") and self.cfg.get("cooler_key"):
                self.phone.start(self.cfg)
            self.log("[에이전트] 폴더 설정을 저장했습니다")
            top.destroy()

        btns = tk.Frame(top)
        btns.pack(fill="x", padx=14, pady=12)
        tk.Button(btns, text="닫기", width=10, command=top.destroy).pack(side="right")
        tk.Button(btns, text="저장", width=10, command=save).pack(side="right", padx=6)
        top.transient(parent)
        top.lift()

    # ── 로그 창 ─────────────────────────────────────────────────────
    def show_log(self):
        if self.log_win is not None and self.log_win.winfo_exists():
            self.log_win.lift()
            return
        w = self.log_win = tk.Toplevel(self.root)
        w.title(f"{APP} 로그")
        self.log_text = scrolledtext.ScrolledText(w, width=90, height=24, state="disabled")
        self.log_text.pack(fill="both", expand=True)
        self._shown = 0
        self.refresh_log()

    def refresh_log(self):
        if self.log_win is None or not self.log_win.winfo_exists():
            return
        with self.lock:
            lines = list(self.buf)
        if len(lines) != self._shown:
            self._shown = len(lines)
            self.log_text.config(state="normal")
            self.log_text.delete("1.0", "end")
            self.log_text.insert("end", "\n".join(lines))
            self.log_text.config(state="disabled")
            self.log_text.see("end")
        self.log_win.after(1000, self.refresh_log)

    def run(self):
        self.log(f"{APP} 시작")
        if getattr(sys, "frozen", False):
            # exe 는 Tk 가 제 꾸러미를 찾게 TCL_LIBRARY·TK_LIBRARY 를 임시 폴더로 잡아 둔다. 창을 만든 뒤에는
            # 필요 없고, 남겨 두면 에이전트가 돌리는 빌드가 물려받아 Tk 데이터 빠진 exe 를 만든다(2026-12-11).
            os.environ.pop("TCL_LIBRARY", None)
            os.environ.pop("TK_LIBRARY", None)
        started = self.phone.start(self.cfg)
        self.icon.run_detached()
        self.root.after(500, self.refresh_icon)
        if not started:
            self.root.after(300, self.show_settings)   # 처음 켰으면 설정부터
        try:
            self.root.mainloop()
        finally:
            self.phone.stop()
            try:
                self.icon.stop()
            except Exception:
                pass
        self.log(f"{APP} 종료")


def already_running():
    """두 개가 같이 돌면 중계 서버의 PC 자리를 서로 빼앗는다 → 하나만 돌게 한다."""
    global _mutex
    _mutex = ctypes.windll.kernel32.CreateMutexW(None, False, "HoneyMessengerPC_SingleInstance")
    return ctypes.windll.kernel32.GetLastError() == 183   # ERROR_ALREADY_EXISTS


def main():
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(1)    # 글자가 흐리지 않게 (쿨메신저 창을 다루는 스레드는 org._plain_dpi 가 되돌린다)
    except Exception:
        pass
    if already_running():
        r = tk.Tk()
        r.withdraw()
        messagebox.showinfo(APP, f"{APP}가 이미 실행 중입니다.\n화면 오른쪽 아래 트레이 아이콘을 확인해 주세요.")
        r.destroy()
        return
    App().run()


if __name__ == "__main__":
    main()
