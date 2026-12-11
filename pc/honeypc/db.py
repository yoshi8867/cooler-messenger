# -*- coding: utf-8 -*-
"""쿨메신저 받은쪽지 DB(*.udb, SQLite) 읽기. 언제나 읽기 전용으로만 연다."""
import base64
import re
import zlib
import os
import sqlite3
from dataclasses import dataclass, field
from datetime import datetime

# 수신자/참조 표시 규칙: 나를 뺀 사람이 10명 이하면 모두 이름, 그 위는 10명+"외 N명",
# 받는 사람이 통틀어 30명 이상이면 전체 발송으로 보고 머릿수만 보여 준다.
NAME_LIMIT = 10
MASS_LIMIT = 30


@dataclass
class Message:
    key: int
    sender: str
    title: str
    text: str
    received: str                 # '2026/12/04 10:19:00 (금)'
    files: list = field(default_factory=list)
    sizes: list = field(default_factory=list)   # 첨부 크기(바이트), files 와 같은 순서
    link: str = ""
    to_line: str = ""             # 수신자 표시 문구 (이미 가공됨)
    cc_line: str = ""             # 참조 표시 문구

    @property
    def received_at(self):
        """수신 시각. 형식이 낯설면 None."""
        try:
            return datetime.strptime((self.received or "")[:19], "%Y/%m/%d %H:%M:%S")
        except ValueError:
            return None

    @property
    def is_empty(self):
        """발신자 '알 수 없음'·제목·본문 없이 들어오는 시스템 행(MessageType 28)."""
        return not (self.title.strip() or self.text.strip() or self.files or self.link)


def parse_files(file_path):
    """FilePath 칸에서 첨부 파일 이름만 뽑는다.
    형식: |개수|크기;크기|폴더|파일명|코드|폴더|파일명|코드|"""
    tokens = (file_path or "").strip("|").split("|")
    if len(tokens) < 4:
        return []
    return [name for name in tokens[2:][1::3] if name]


def parse_sizes(file_path):
    """FilePath 칸에서 파일별 크기(바이트). '합계;크기;크기' 의 합계는 뗀다."""
    tokens = (file_path or "").strip("|").split("|")
    if len(tokens) < 4:
        return []
    try:
        return [int(x) for x in tokens[1].split(";")][1:]
    except ValueError:
        return []


def parse_people(lst):
    """ReferenceList/CCList 칸에서 사람 번호만 뽑는다. 형식: |개수|번호|번호|…|"""
    parts = [x for x in (lst or "").split("|") if x != ""]
    return parts[1:] if len(parts) >= 2 else []   # 맨 앞은 머릿수


def _people_line(ids, names, owner):
    """사람 번호 목록 → 표시 문구. owner(나)는 이름 대신 '나'로 접고 머릿수에서 뺀다."""
    total = len(ids)
    if total == 0:
        return ""
    me_in = owner is not None and owner in ids
    others = [i for i in ids if i != owner]
    k = len(others)
    if me_in and k == 0:
        return ""                                 # 나 혼자 받은 쪽지 — 따로 적지 않는다
    if total >= MASS_LIMIT:                       # 전체 발송: 이름 생략, 머릿수만
        base = f"{total}명 (전체 발송)"
        return "나 포함 " + base if me_in else base
    shown = [names.get(i, i) for i in others]
    if k > NAME_LIMIT:
        text = ", ".join(shown[:NAME_LIMIT]) + f" 외 {k - NAME_LIMIT}명"
    else:
        text = ", ".join(shown)
    return f"나 외 {k}명 — {text}" if me_in else text


def _load_members(conn, db_path):
    """{번호: 이름} 지도와 나(파일 주인)의 번호. 이름은 ':' 앞(부서 떼고)만 쓴다."""
    names, owner = {}, None
    stem = os.path.splitext(os.path.basename(db_path))[0]
    try:
        rows = conn.execute("SELECT K_MemberID, MemberID, MemberName FROM tbl_member").fetchall()
    except sqlite3.Error:
        return names, owner
    for k, mid, nm in rows:
        base = (nm or "").split(":")[0].strip()
        names[str(k)] = base or (mid or str(k))
        if owner is None and (base == stem or (mid or "") == stem):
            owner = str(k)
    return names, owner


class _Conn(sqlite3.Connection):
    """이름 지도(cp_names)·나의 번호(cp_owner)를 붙여 두려고 둔 서브클래스.
    sqlite3.Connection 자체에는 임의 속성을 못 붙인다."""
    cp_names = {}
    cp_owner = None


def connect(db_path):
    uri = "file:" + db_path.replace("\\", "/") + "?mode=ro"
    conn = sqlite3.connect(uri, uri=True, timeout=5, check_same_thread=False, factory=_Conn)
    conn.cp_names, conn.cp_owner = _load_members(conn, db_path)   # 이름 풀이에 쓴다
    return conn


def max_key(conn):
    return conn.execute("SELECT COALESCE(MAX(MessageKey), 0) FROM tbl_recv").fetchone()[0]


_COLS = ("SELECT MessageKey, Sender, Title, MessageText, ReceiveDate, FilePath, LinkURL, "
         "ReferenceList, CCList, MessageBody FROM tbl_recv")


def fetch_after(conn, since_key, limit=200):
    rows = conn.execute(
        _COLS + " WHERE MessageKey > ? ORDER BY MessageKey ASC LIMIT ?",
        (since_key, limit)).fetchall()
    return [_to_message(conn, r) for r in rows]


def fetch_range(conn, lo, hi):
    """lo < MessageKey <= hi 인 쪽지 전부 (밀린 쪽지 구간)."""
    rows = conn.execute(
        _COLS + " WHERE MessageKey > ? AND MessageKey <= ? ORDER BY MessageKey ASC",
        (lo, hi)).fetchall()
    return [_to_message(conn, r) for r in rows]


def fetch_latest(conn, n):
    rows = conn.execute(
        _COLS + " ORDER BY MessageKey DESC LIMIT ?", (n,)).fetchall()
    return [_to_message(conn, r) for r in reversed(rows)]


def unpack_body(body):
    """MessageBody 칸 → 서식 원문(HTML 조각). 쿨메신저는 "{COMP}" + base64(zlib(UTF-16LE)) 로 둔다. 못 풀면 ''."""
    body = body or ""
    if body.startswith("{COMP}"):
        try:
            return zlib.decompress(base64.b64decode(body[6:] + "===")).decode("utf-16-le", "replace")
        except (ValueError, zlib.error):
            return ""
    return body


# 쓰기 창의 「이모티콘」 그림: <img src="https://sticker.coolmessenger.com/<묶음>/image_pack/<묶음>_001.png">
STICKER = re.compile(r"""https?://sticker\.coolmessenger\.com/[^"'\s>]*?/([A-Za-z]+_\d+)\.png""")


def with_stickers(text, body):
    """일반 글(MessageText)에는 이모티콘 그림이 흔적 없이 빠져 있다 → 원문에 있으면 글 끝에 `(이모티콘)`·`(이모티콘 3개)` 를 적어 준다.
    그림은 폰의 서식 보기에서 보인다. 그림뿐인 쪽지가 '빈 쪽지'로 걸러지지 않게 하는 구실도 한다."""
    text = text or ""
    n = len(STICKER.findall(unpack_body(body))) if (body or "").startswith("{COMP}") or "sticker.coolmessenger.com" in (body or "") else 0
    if not n:
        return text
    mark = "(이모티콘)" if n == 1 else f"(이모티콘 {n}개)"
    return text.rstrip() + chr(10) * 2 + mark if text.strip() else mark


def _to_message(conn, r):
    key, sender, title, text, received, file_path, link, ref, cc, body = r
    names = getattr(conn, "cp_names", {})
    owner = getattr(conn, "cp_owner", None)
    return Message(key=key, sender=sender or "", title=title or "", text=with_stickers(text, body),
                   received=received or "", files=parse_files(file_path),
                   sizes=parse_sizes(file_path), link=link or "",
                   to_line=_people_line(parse_people(ref), names, owner),
                   cc_line=_people_line(parse_people(cc), names, owner))


def unread_keys(conn, n=500):
    """쿨메신저에서 아직 안 읽은 받은 쪽지 번호들, 최신부터 n개까지.
    IsUnRead 는 안 읽었으면 0 이 아닌 수(값 자체는 뜻이 없다), 읽으면 0. 지운 것은 넣지 않는다(다룬 것으로 본다)."""
    rows = conn.execute(
        "SELECT MessageKey FROM tbl_recv WHERE IsUnRead <> 0 AND DeletedDate IS NULL "
        "ORDER BY MessageKey DESC LIMIT ?", (n,)).fetchall()
    return [r[0] for r in rows]


def parse_answers(answer_back):
    """AnswerBack 칸 → {사람 번호: 연 시각}. 형식: |연 사람 수|번호|시각|번호|시각|… (시각은 '2026/12/11 12:42:06 (Fri)')"""
    parts = [x for x in (answer_back or "").split("|") if x != ""][1:]
    return {parts[i]: parts[i + 1][:19] for i in range(0, len(parts) - 1, 2)}


def acks(conn, key):
    """보낸 쪽지를 누가 언제 열었나 → {"list": [{"name","cc","at"}], "recall": 아직 안 연 사람이 있나}. 없는 쪽지면 None.

    받는 사람(ReferenceList)·참조(CCList)의 번호와, 쿨메신저가 수신 확인이 올 때마다 고쳐 적는 AnswerBack 을 맞춰 본다.
    at 이 '' 이면 아직 열지 않았다. 쿨메신저의 「회수」도 안 연 사람이 있을 때만 나온다."""
    row = conn.execute("SELECT ReferenceList, CCList, AnswerBack FROM tbl_send WHERE MessageKey = ?", (key,)).fetchone()
    if row is None:
        return None
    names = getattr(conn, "cp_names", {})
    read = parse_answers(row[2])
    out, seen = [], set()
    for ids, cc in ((parse_people(row[0]), False), (parse_people(row[1]), True)):
        for i in ids:
            if i in seen:
                continue
            seen.add(i)
            out.append({"name": names.get(i, i), "cc": cc, "at": read.get(i, "")})
    return {"list": out, "recall": any(not x["at"] for x in out)}


def unread_sent(conn, keys):
    """보낸 쪽지들 가운데 아직 안 연 사람(받는 사람·참조)이 있는 것의 번호. 없는 쪽지는 빠진다."""
    keys = [int(k) for k in keys][:500]
    if not keys:
        return []
    rows = conn.execute(
        f"SELECT MessageKey, ReferenceList, CCList, AnswerBack FROM tbl_send WHERE MessageKey IN ({','.join('?' * len(keys))})",
        keys).fetchall()
    out = []
    for key, to, cc, ab in rows:
        read = parse_answers(ab)
        if any(i not in read for i in parse_people(to) + parse_people(cc)):
            out.append(key)
    return out


def fetch_html(conn, box, key):
    """쪽지의 서식 원문(HTML 조각). 없으면 ''."""
    table = "tbl_send" if box == "sent" else "tbl_recv"
    row = conn.execute(f"SELECT MessageBody FROM {table} WHERE MessageKey = ?", (key,)).fetchone()
    return unpack_body(row[0] if row else "")


# ── 꿀메신저(폰 앱)용 조회 ─────────────────────────────────────────────────
def fetch_before(conn, before, n):
    """MessageKey < before 인 받은 쪽지 n통 (옛 쪽지 더 보기). 오래된 것이 앞."""
    rows = conn.execute(
        _COLS + " WHERE MessageKey < ? ORDER BY MessageKey DESC LIMIT ?", (before, n)).fetchall()
    return [_to_message(conn, r) for r in reversed(rows)]


def fetch_key(conn, key):
    """받은 쪽지 한 통. 없으면 None."""
    row = conn.execute(_COLS + " WHERE MessageKey = ?", (key,)).fetchone()
    return _to_message(conn, row) if row else None


def fetch_sent(conn, before, n):
    """보낸 쪽지 n통 (MessageKey < before, before 가 0 이면 최신부터). 오래된 것이 앞.
    Message 의 sender 칸에 '받는 사람'을, received 칸에 보낸 시각을 담는다."""
    where = "WHERE MessageKey < ? " if before else ""
    args = (before, n) if before else (n,)
    rows = conn.execute(
        "SELECT MessageKey, Receiver, Title, MessageText, SendDate, FilePath, LinkURL, "
        "ReferenceList, CCList, MessageBody FROM tbl_send " + where + "ORDER BY MessageKey DESC LIMIT ?",
        args).fetchall()
    out = []
    for r in reversed(rows):
        m = _to_message(conn, r)
        m.to_line = ""            # 받는 사람은 sender 칸(Receiver 글자)에 이미 있다
        out.append(m)
    return out
