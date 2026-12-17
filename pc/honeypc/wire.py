# -*- coding: utf-8 -*-
"""꿀메신저 — PC 와 폰이 주고받는 봉투(암호화) 규약. 폰 앱(코틀린)과 똑같이 맞춰야 한다.

  열쇠 K      : 무작위 32바이트. PC 와 폰만 안다.
  암호 열쇠   : SHA-256("cooler-enc-v1" + K)
  방 번호     : SHA-256("cooler-room-v1" + K) 의 16진수 앞 32자 (중계 서버가 아는 유일한 것)
  봉투        : {"n":"<난수 12바이트 base64>","c":"<암호문+인증표 base64>"}   (글자 그대로 이 순서)
  암호        : AES-256-GCM, 덧붙임 인증값(AAD) = 보낸 쪽 이름 b"pc" 또는 b"phone"
                → 폰이 보낸 것을 폰에게 되돌려도, PC 가 보낸 것을 PC 에 되돌려도 풀리지 않는다.
  알맹이      : UTF-8 JSON. 폰→PC 명령에는 "id"(한 번만 쓰는 번호)와 "ts"(밀리초 시각)가 든다.
  압축 봉투   : {"n":…,"c":…,"z":1} — 알맹이를 zlib 으로 줄인 뒤 암호화. 폰이 명령에 "zip":1 을 실어
                알아듣는다고 밝힌 뒤에만 PC 가 쓴다(옛 폰은 못 푼다).
"""
import base64
import difflib
import hashlib
import json
import os
import zlib

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

PC, PHONE = b"pc", b"phone"


def new_key():
    return os.urandom(32)


def key_to_text(key):
    return base64.urlsafe_b64encode(key).decode().rstrip("=")


def key_from_text(text):
    key = base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))
    if len(key) != 32:
        raise ValueError("열쇠 길이가 32바이트가 아닙니다.")
    return key


def room_of(key):
    return hashlib.sha256(b"cooler-room-v1" + key).hexdigest()[:32]


def _enc_key(key):
    return hashlib.sha256(b"cooler-enc-v1" + key).digest()


ZIP_MIN = 1024      # 알맹이가 이보다 크면 줄인다(상대가 알아들을 때만 — seal 의 z)
UNZIP_MAX = 8_000_000   # 풀었을 때 이보다 크면 버린다(압축 폭탄 막이)


def _seal(enc, sender, obj, nonce, z=False):
    nonce = nonce or os.urandom(12)
    plain = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    z = z and len(plain) > ZIP_MIN
    if z:
        plain = zlib.compress(plain, 6)
    ct = AESGCM(enc).encrypt(nonce, plain, sender)
    return '{"n":"%s","c":"%s"%s}' % (base64.b64encode(nonce).decode(), base64.b64encode(ct).decode(), ',"z":1' if z else "")


def _open(enc, sender, frame):
    try:
        env = json.loads(frame)
        plain = AESGCM(enc).decrypt(base64.b64decode(env["n"]), base64.b64decode(env["c"]), sender)
        if env.get("z") == 1:
            d = zlib.decompressobj()
            plain = d.decompress(plain, UNZIP_MAX)
            if d.unconsumed_tail:
                raise ValueError("너무 큼")
        return json.loads(plain.decode("utf-8"))
    except Exception as e:
        raise ValueError("봉투를 풀지 못했습니다.") from e


def seal(key, sender, obj, nonce=None, z=False):
    """obj(dict) → 봉투 글자. sender 는 PC 또는 PHONE. nonce 는 시험용으로만 준다.
    z: 상대가 압축 봉투를 알아들으면 True — 알맹이가 ZIP_MIN 보다 클 때만 zlib 으로 줄이고 봉투에 "z":1 을 붙인다
    (암호화 전에 줄인다. 암호문은 줄지 않으므로)."""
    return _seal(_enc_key(key), sender, obj, nonce, z)


def open_(key, sender, frame):
    """봉투 글자 → dict. sender 는 보낸 쪽(기대하는 쪽). 못 풀면 ValueError."""
    return _open(_enc_key(key), sender, frame)


# ── 에이전트 속봉투 ─────────────────────────────────────────────────
# 에이전트 열쇠 A(무작위 32바이트)로 한 번 더 싼다. 폰은 A 가 아니라 ag_key(A) 만 Keystore 에 넣어 둔다
# (생체인증에 묶임) — 그래서 여기 함수들은 A 가 아니라 ag_key(A) 를 받는다.
AG_PC, AG_PHONE = b"pc-ag", b"phone-ag"


def ag_key(a):
    return hashlib.sha256(b"cooler-agent-v1" + a).digest()


def seal_ag(enc, sender, obj, nonce=None):
    return _seal(enc, sender, obj, nonce)


def open_ag(enc, sender, frame):
    return _open(enc, sender, frame)


ORG_ST = {"로그오프": "0", "온라인": "1", "부재중": "2"}      # 그 밖(모름)은 "?"


def _org_patch(old, bare, groups):
    """옛 뼈대 → 새 뼈대로 가는 고침. 묶음마다 하나: 옛 번호(그대로) · {"i":옛 번호,"ops":[[자리,지울 수,[넣을 사람…]]…]}
    (ops 는 뒤에서부터 — 적힌 차례대로 하면 된다) · 새 묶음 통째. 길이 겹쳐 묶음을 못 가리면 None."""
    where = {g[1]: i for i, g in enumerate(old)}
    if len(where) != len(old) or len({g[1] for g in bare}) != len(bare):
        return None
    out = []
    for g, b in zip(groups, bare):
        i = where.get(b[1])
        if i is None or old[i][0] != b[0]:
            out.append(g)
        elif old[i][2] == b[2]:
            out.append(i)
        else:
            was, now = [tuple(p) for p in old[i][2]], [tuple(p) for p in b[2]]
            ops = [[a1, a2 - a1, g["people"][b1:b2]]
                   for tag, a1, a2, b1, b2 in reversed(difflib.SequenceMatcher(None, was, now, autojunk=False).get_opcodes()) if tag != "equal"]
            out.append({"i": i, "ops": ops})
    return out


def org_reply(groups, ver, memo=None, patch=False):
    """조직도 답. 폰이 가진 뼈대(이름·직책·내선·묶음)의 표 `ver` 가 지금 것과 같으면 상태만 보낸다:
    "st" = 사람마다 한 글자(ORG_ST), groups 를 앞에서부터 훑은 차례.
    다르면, 폰이 고침을 안다고 했고(`patch`) 그 `ver` 의 뼈대를 `memo` 에 갖고 있을 때 바뀐 데만("patch" + "st"). 그 밖에는 전부."""
    bare = [[g["dept"], g["path"], [[p[k] for k in ("name", "role", "tail", "ext")] for p in g["people"]]] for g in groups]
    now = hashlib.sha256(json.dumps(bare, ensure_ascii=False).encode("utf-8")).hexdigest()[:16]
    old = None
    if memo is not None:
        old = memo.get(ver)
        memo[now] = bare
        while len(memo) > 8:                    # 폰은 많아야 넷 — 저마다 다른 옛것을 갖고 있어도 넉넉하다
            del memo[next(k for k in memo if k != now)]
    st = "".join(ORG_ST.get(p["st"], "?") for g in groups for p in g["people"])
    if ver == now:
        return {"t": "org", "ver": now, "st": st}
    fix = _org_patch(old, bare, groups) if patch and old else None
    if fix is not None and len(json.dumps(fix, ensure_ascii=False)) < len(json.dumps(groups, ensure_ascii=False)):
        return {"t": "org", "ver": now, "patch": fix, "st": st}
    return {"t": "org", "ver": now, "groups": groups}
