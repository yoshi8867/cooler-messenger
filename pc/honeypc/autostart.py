# -*- coding: utf-8 -*-
"""윈도우 시작 시 자동 실행 (현재 사용자만, 관리자 권한 불필요).
exe 로 만든 판에서만 쓴다 — 파이썬으로 직접 돌릴 때는 등록할 실행 파일이 없다."""
import sys
import winreg

RUN_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"
VALUE = "HoneyMessengerPC"


def available():
    return bool(getattr(sys, "frozen", False))


def _command():
    return f'"{sys.executable}"'


def is_on():
    """지금 이 exe 가 등록돼 있나. (exe 를 옮겼으면 False — 다시 체크하면 새 위치로 등록된다)"""
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY) as k:
            return winreg.QueryValueEx(k, VALUE)[0] == _command()
    except OSError:
        return False


def set_on(on):
    with winreg.OpenKey(winreg.HKEY_CURRENT_USER, RUN_KEY, 0, winreg.KEY_SET_VALUE) as k:
        if on:
            winreg.SetValueEx(k, VALUE, 0, winreg.REG_SZ, _command())
        else:
            try:
                winreg.DeleteValue(k, VALUE)
            except FileNotFoundError:
                pass
