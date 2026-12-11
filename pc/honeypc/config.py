# -*- coding: utf-8 -*-
"""설정 파일. 사용자마다 다른 것은 전부 여기로 모은다.

  %APPDATA%\\HoneyMessengerPC\\config.json — 중계 서버 주소(cooler_url)·열쇠(cooler_key)·발송 잠금(cooler_allow)·DB 경로(db_path)·시간표 폴더(tt_dir)
  %APPDATA%\\HoneyMessengerPC\\honeypc.log — 로그 (쪽지 내용·열쇠는 찍지 않는다)
"""
import glob
import json
import os

APP_NAME = "꿀메신저PC"
APP_DIR = os.path.join(os.environ.get("APPDATA") or os.path.expanduser("~"), "HoneyMessengerPC")
CONFIG_FILE = os.path.join(APP_DIR, "config.json")
LOG_FILE = os.path.join(APP_DIR, "honeypc.log")

DEFAULTS = {
    "cooler_url": "",        # 중계 서버 주소 (https://…)
    "cooler_key": "",        # 폰과 나눠 가진 열쇠. 설정 창의 「폰과 연동」이 만든다
    "cooler_allow": [],      # 이름이 적혀 있으면 그 사람들에게만 발송한다(비어 있으면 누구에게나)
    "db_path": "",           # 쿨메신저 쪽지 DB. 비워 두면 자동으로 찾는다
    "tt_dir": "",            # 컴시간알리미가 시간표(.Gwa)를 받아 두는 폴더. 비워 두면 자동으로 찾는다
    "agent_key": "",         # 에이전트 열쇠(두 번째). 설정 창의 「에이전트 연동」이 만든다
    "agent_root": "",        # 에이전트 기본 폴더. 폰은 이 폴더와 그 아래만 고른다. 비워 두면 바탕화면
    "agent_blocked": [],     # 에이전트가 들어가지 못하는 폴더(설정 창에서 고른다). 꿀메신저PC 설정 폴더·로그인 자격증명은 늘 막는다
    "agent_cli": "",         # claude 실행 파일. 비워 두면 PATH 에서 찾는다
}


def _read(path, fallback):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return fallback


def _write(path, data):
    os.makedirs(APP_DIR, exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    os.replace(tmp, path)   # 쓰다가 꺼져도 파일이 반쪽이 되지 않게


def load_config():
    cfg = dict(DEFAULTS)
    cfg.update(_read(CONFIG_FILE, {}))
    return cfg


def save_config(cfg):
    _write(CONFIG_FILE, cfg)


def find_db_candidates():
    """이 PC에 있는 쿨메신저 쪽지 DB 목록. 최근에 쓰인 것이 앞."""
    base = os.path.join(os.environ.get("LOCALAPPDATA", ""), "CoolMessenger", "Memo")
    found = glob.glob(os.path.join(base, "*.udb"))
    return sorted(found, key=os.path.getmtime, reverse=True)


def resolve_db_path(cfg):
    """설정에 적힌 경로가 있으면 그것, 없으면 자동 탐지한 첫 번째. 없으면 ''."""
    if cfg.get("db_path") and os.path.exists(cfg["db_path"]):
        return cfg["db_path"]
    found = find_db_candidates()
    return found[0] if found else ""
