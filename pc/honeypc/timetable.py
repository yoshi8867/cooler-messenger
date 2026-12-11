# -*- coding: utf-8 -*-
"""교사 시간표 — 이 PC 의 「컴시간알리미」가 받아 둔 파일을 읽는다(읽기만. 프로그램도 서버도 건드리지 않는다).

  <설치 폴더>\\dat\\<연도>_<학기>_<학교>.Gwa — zip. 시간표 담당자가 고칠 때마다 알리미가 새로 받아 덮어쓴다.
    교사명.kim          "^이름^이름…" (cp949). 번호는 1부터
    과목명.kim          "$정식이름^줄인이름$…". 번호는 1부터
    주간일자.kim        주마다 1452바이트. 2바이트 뒤에 그 주 월요일(OLE 날짜, double). 쉬는 주는 아예 없다
    기본교사시간표.kim  int32. 교사마다 63칸 = [요일 0~6] + 7 × [교시 0~8]. 월요일이 1
    dayhour_t.kim       int32. 실제(교체·보강이 반영된) 시간표. 주마다 200명 자리 × 126칸(앞 63칸이 시간표)
  칸의 값 = 과목 번호 × 1000 + 학년 × 100 + 반. 0 은 빈 칸.
"""
import datetime
import glob
import hashlib
import io
import json
import os
import struct
import zipfile

SLOT, TEACHERS, WEEK_REC = 126, 200, 1452
DIRS = [os.path.join(os.environ.get(k, ""), "알림이", "dat") for k in ("ProgramFiles(x86)", "ProgramFiles")]


def newest(folders):
    found = [f for d in folders if d for f in glob.glob(os.path.join(d, "*.Gwa"))]
    return max(found, key=os.path.getmtime) if found else ""


def find_file(folder=""):
    """읽을 .Gwa — 가장 최근에 쓰인 것. folder 는 설정(tt_dir)에 적은 폴더(.Gwa 파일을 적었으면 그것이 든 폴더).
    비었거나 거기에 파일이 없으면 알리미가 보통 깔리는 자리(DIRS)에서 찾는다. 없으면 ''."""
    if folder and not os.path.isdir(folder):
        folder = os.path.dirname(folder)
    return (newest([folder]) if folder else "") or newest(DIRS)


def _ints(b):
    return struct.unpack(f"<{len(b) // 4}i", b[:len(b) // 4 * 4])


class Timetable:
    def __init__(self, path):
        with open(path, "rb") as f:                       # 알리미가 덮어쓰는 중이면 zip 이 깨져 있다 → 부르는 쪽이 다시 읽는다
            z = zipfile.ZipFile(io.BytesIO(f.read()))
        part = {i.filename.encode("cp437").decode("cp949", "replace") if not i.flag_bits & 0x800 else i.filename: i for i in z.infolist()}
        read = lambda name: z.read(part[name])
        self.names = read("교사명.kim").decode("cp949", "replace").split("^")            # [0] 은 빈 글자
        self.subjects = [s.split("^") for s in read("과목명.kim").decode("cp949", "replace").split("$")]
        self.base = _ints(read("기본교사시간표.kim"))
        self.real = _ints(read("dayhour_t.kim"))
        days = read("주간일자.kim")
        self.weeks = []
        for i in range(0, len(days) - 9, WEEK_REC):
            d = struct.unpack_from("<d", days, i + 2)[0]
            if not 30000 < d < 80000:
                break
            self.weeks.append(datetime.date(1899, 12, 30) + datetime.timedelta(days=int(d)))

    def week_of(self, day):
        """그 날이 든 주의 번호. 쉬는 주거나 범위 밖이면 가장 가까운 다음 주(없으면 마지막 주)."""
        monday = day - datetime.timedelta(days=day.weekday())
        for i, w in enumerate(self.weeks):
            if w >= monday:
                return i
        return len(self.weeks) - 1

    def who(self, name):
        """그 이름의 교사 번호들. 글자가 똑같은 사람이 있으면 그 사람만, 없으면 「홍길동(수학)」처럼 괄호를 뗀 이름이 같은 사람 모두."""
        exact = [i for i, n in enumerate(self.names) if i and n == name]
        return exact or [i for i, n in enumerate(self.names) if i and n.split("(")[0] == name]

    def _cell(self, v):
        s = self.subjects[v // 1000] if 0 < v // 1000 < len(self.subjects) else [""]
        return [v // 100 % 10, v % 100, s[-1] or s[0]]

    def grid(self, t, w):
        """교사 t 의 w 번째 주. cells = [요일(1=월), 교시, 학년, 반, 과목, 기본과 다른가(0/1)], gone = 기본에는 있는데 이 주에는 없는 칸."""
        at = (w * TEACHERS + t - 1) * SLOT
        base = self.base[(t - 1) * 63:t * 63]
        cells, gone = [], []
        for p in range(1, 9):
            for d in range(1, 6):
                i = d + 7 * p
                v = self.real[at + i] if at + i < len(self.real) else 0
                b = base[i] if i < len(base) else 0
                if v:
                    cells.append([d, p] + self._cell(v) + [int(v != b)])
                elif b:
                    gone.append([d, p] + self._cell(b))
        return {"name": self.names[t], "cells": cells, "gone": gone}


_cache = (None, 0, None)      # (경로, 고친 시각, Timetable)


def load(folder=""):
    """지금 파일의 Timetable. 파일이 그대로면 읽어 둔 것을 쓴다. 없거나 못 읽으면 ValueError(사용자에게 보일 글)."""
    global _cache
    path = find_file(folder)
    if not path:
        raise ValueError("이 PC에서 컴시간알리미 시간표 파일을 찾지 못했습니다. 꿀메신저PC 설정에서 시간표 폴더를 골라 주세요.")
    stamp = os.path.getmtime(path)
    if _cache[:2] != (path, stamp):
        try:
            _cache = (path, stamp, Timetable(path))
        except (OSError, KeyError, zipfile.BadZipFile, struct.error) as e:
            raise ValueError("컴시간알리미 시간표 파일을 읽지 못했습니다. 잠시 뒤 다시 해 주세요.") from e
    return _cache[2]


def reply(names, week=None, today=None, folder=""):
    """폰의 `tt` 요청에 줄 답. names 는 물을 이름들(한 번에 40명까지), week 는 주 번호(없으면 오늘이 든 주)."""
    names = [str(n) for n in ([names] if isinstance(names, str) else names or [])][:40]
    tt = load(folder)
    if not tt.weeks:
        raise ValueError("시간표에 주가 하나도 없습니다.")
    now = tt.week_of(today or datetime.date.today())
    w = now if week is None else max(0, min(int(week), len(tt.weeks) - 1))
    return {"t": "tt", "week": w, "now": now, "weeks": [d.isoformat() for d in tt.weeks],
            "saved": datetime.datetime.fromtimestamp(os.path.getmtime(find_file(folder))).strftime("%Y/%m/%d %H:%M"),
            "who": [dict(tt.grid(t, w), ask=n) for n in names for t in tt.who(n)]}


def _hash(x):
    return hashlib.sha256(json.dumps(x, ensure_ascii=False, separators=(",", ":")).encode("utf-8")).hexdigest()[:12]


def book(tt):
    """폰이 통째로 넣어 둘 꼴. 기본 시간표 하나 + 주마다 '기본과 다른 칸'만.
      base  = {"names": 교사 이름들([0] 은 빈 글자), "subjects": 과목 줄인 이름들, "cells": 교사마다 [칸, 값, 칸, 값…]}
      weeks = 주마다 {"full": 0, "c": [교사, 칸, 값, …]}  기본에 덮어쓸 칸(값 0 = 그 주에는 없다)
                 또는 {"full": 1, "c": [교사, 칸, 값, …]}  그 주의 수업 전부(시험 주처럼 거의 다 달라 이쪽이 짧을 때)
      칸 = 요일(1=월) + 7 × 교시, 값 = 과목 번호 × 1000 + 학년 × 100 + 반."""
    spots = [d + 7 * p for p in range(1, 9) for d in range(1, 6)]
    n = min(len(tt.names) - 1, len(tt.base) // 63, TEACHERS)
    at = lambda arr, i: arr[i] if i < len(arr) else 0
    base = {"names": tt.names[:n + 1], "subjects": [(x[-1] or x[0]) for x in tt.subjects],
            "cells": [[]] + [[y for i in spots if at(tt.base, (t - 1) * 63 + i) for y in (i, at(tt.base, (t - 1) * 63 + i))] for t in range(1, n + 1)]}
    weeks = []
    for w in range(len(tt.weeks)):
        diff, full = [], []
        for t in range(1, n + 1):
            for i in spots:
                v, b = at(tt.real, (w * TEACHERS + t - 1) * SLOT + i), at(tt.base, (t - 1) * 63 + i)
                if v:
                    full += [t, i, v]
                if v != b:
                    diff += [t, i, v]
        weeks.append({"full": 1, "c": full} if len(full) < len(diff) else {"full": 0, "c": diff})
    return base, weeks


_book = (None, None)      # (Timetable, (base, weeks, 기본의 지문, 주마다의 지문))


def all_reply(hb="", hw=None, folder=""):
    """폰의 `tt_all` 요청에 줄 답 — 전원·전 주. 폰이 가진 것의 지문(hb = 기본, hw = 주마다)을 받아 다른 것만 보낸다."""
    global _book
    tt = load(folder)
    if not tt.weeks:
        raise ValueError("시간표에 주가 하나도 없습니다.")
    if _book[0] is not tt:
        base, weeks = book(tt)
        _book = (tt, (base, weeks, _hash(base), [_hash(w) for w in weeks]))
    base, weeks, b, ws = _book[1]
    hw = hw if isinstance(hw, list) else []
    out = {"t": "tt_all", "mondays": [d.isoformat() for d in tt.weeks], "hb": b, "hw": ws,
           "saved": datetime.datetime.fromtimestamp(os.path.getmtime(find_file(folder))).strftime("%Y/%m/%d %H:%M"),
           "weeks": {str(i): w for i, w in enumerate(weeks) if i >= len(hw) or hw[i] != ws[i]}}
    if hb != b:
        out["base"] = base
    return out


if __name__ == "__main__":
    import sys
    r = reply(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else None)
    print(r["weeks"][r["week"]], "주 · 파일", r["saved"])
    for g in r["who"]:
        print(g["name"])
        for p in range(1, 9):
            row = {c[0]: f"{c[2]}-{c[3]} {c[4]}" + ("*" if c[5] else "") for c in g["cells"] if c[1] == p}
            print(f"  {p}", " | ".join(f"{row.get(d, ''):<12}" for d in range(1, 6)))
        print("  빠진 칸:", g["gone"])
