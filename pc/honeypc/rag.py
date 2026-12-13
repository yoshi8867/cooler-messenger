# -*- coding: utf-8 -*-
r"""꿀메신저 — 뜻으로 찾기(RAG). PC 가 쪽지를 뜻 벡터로 바꿔 두고, 폰이 물으면 가까운 쪽지 번호를 준다.

  폰 「RAG」 검색 → rag 요청 → 이 파일(묻는 말도 같은 모델로 벡터로) → 가까운 쪽지 번호 + 그 쪽지들

모델: multilingual-e5-small(Xenova 의 8비트 onnx, 118MB) + tokenizer.json — 예전에 폰에서 돌리던 것과 같다(tools/rag_model.py).
  처음 쓸 때 Hugging Face 에서 내려받아 설정 폴더의 rag\ 에 둔다. 글을 짓는 모델이 아니라 글 → 384차원 벡터만 한다.
벡터: rag\vecs.db(SQLite — box, key, tag, float16 384개). 쪽지 본문에서 나온 것이라 설정 폴더(에이전트가 읽지 못하는 곳)에 둔다.
  tag = 모델 파일 크기 — 모델을 바꾸면 다시 만든다. 지운 쪽지(DeletedDate)는 찾지 않는다.
돌리기: 따로 실(thread) 하나가 새 쪽지를 최신부터 벡터로 바꾼다. 처음에는 쪽지가 많아(1만 통 넘게) 한참 걸린다 — 그동안은 바꾼 것 안에서만 찾는다.
"""
import os
import sqlite3
import threading
import time
import urllib.request

HF = "https://huggingface.co/Xenova/multilingual-e5-small/resolve/main/"
FILES = {"model.onnx": "onnx/model_quantized.onnx", "tokenizer.json": "tokenizer.json"}
MAX_TOKENS = 256        # 한 통에서 읽는 토큰 수(앞에서부터) — 긴 글의 뒷부분은 못 찾는다
BATCH = 16              # 한 번에 벡터로 바꾸는 통 수
IDLE = 20               # 바꿀 것이 없을 때 쉬는 시간(초)
THREADS = 2             # 모델이 쓰는 CPU 코어 수 — PC 를 쓰는 사람이 느끼지 않게 적게
BOXES = {"recv": ("tbl_recv", "Sender"), "sent": ("tbl_send", "Receiver")}


def passage(title, who, file_path, text):
    """벡터로 바꿀 글: 제목·사람·첨부 이름·본문(첨부 내용은 넣지 않는다). e5 는 앞에 'passage: ' 를 붙인다."""
    from .db import parse_files
    name = (who or "").split(";")[0].split(":")[0].split("(")[0].strip()
    return "passage: " + "\n".join([title or "", name, " ".join(parse_files(file_path)), text or ""])


class Rag:
    def __init__(self, db_path, store, model_dir=None, log=print):
        self.db_path = db_path
        self.store = store                              # 벡터 DB 와 (model_dir 가 없으면) 모델을 두는 곳
        self.model_dir = model_dir or store
        self.log = log
        self.left = -1                                  # 아직 벡터로 못 바꾼 통 수(-1 = 아직 모름)
        self.state = "준비 전"
        self._sess = self._tok = None
        self._run = threading.Lock()                    # 모델은 한 번에 하나만 돈다(색인과 검색이 번갈아)
        self._mats = {}                                 # box → (벡터 수, 번호 배열, 행렬) — 검색 때 쓰는 것
        self._stop = threading.Event()
        self._thread = None

    # ── 모델 ────────────────────────────────────────────────────────
    def _model_path(self):
        return os.path.join(self.model_dir, "model.onnx")

    def _fetch(self):
        """모델이 없으면 내려받는다(한 번만)."""
        os.makedirs(self.model_dir, exist_ok=True)
        for name, path in FILES.items():
            dst = os.path.join(self.model_dir, name)
            if os.path.exists(dst):
                continue
            self.state = f"모델 내려받는 중({name})"
            self.log(f"뜻 검색: {name} 내려받는 중")
            urllib.request.urlretrieve(HF + path, dst + ".tmp")
            os.replace(dst + ".tmp", dst)

    def _load(self):
        if self._sess is not None:
            return
        import onnxruntime as ort
        from tokenizers import Tokenizer
        self._fetch()
        opt = ort.SessionOptions()
        opt.intra_op_num_threads = THREADS
        opt.inter_op_num_threads = 1
        self._sess = ort.InferenceSession(self._model_path(), opt, providers=["CPUExecutionProvider"])
        tok = Tokenizer.from_file(os.path.join(self.model_dir, "tokenizer.json"))
        tok.enable_truncation(MAX_TOKENS)
        tok.enable_padding(pad_id=tok.token_to_id("<pad>") or 1, pad_token="<pad>")
        self._tok = tok

    def _ready(self):
        """모델을 (없으면 내려받아) 올린다. tag 가 모델 파일 크기라 색인 전에 먼저 해야 한다."""
        with self._run:
            self._load()

    @property
    def tag(self):
        return os.path.getsize(self._model_path())

    def embed(self, texts):
        """글들 → 길이 1로 맞춘 벡터들(float32, n×384). 토큰마다 나온 줄을 평균 낸다(빈칸 토큰은 빼고)."""
        import numpy as np
        with self._run:
            self._load()
            enc = self._tok.encode_batch(list(texts))
            ids = np.array([e.ids for e in enc], dtype=np.int64)
            mask = np.array([e.attention_mask for e in enc], dtype=np.int64)
            feed = {"input_ids": ids, "attention_mask": mask, "token_type_ids": np.zeros_like(ids)}
            names = [i.name for i in self._sess.get_inputs()]
            h = self._sess.run(None, {k: feed[k] for k in names})[0]
        m = mask[..., None].astype(np.float32)
        v = (h * m).sum(1) / np.maximum(m.sum(1), 1)
        return (v / np.linalg.norm(v, axis=1, keepdims=True)).astype(np.float32)

    # ── 벡터 DB ─────────────────────────────────────────────────────
    def _vdb(self):
        os.makedirs(self.store, exist_ok=True)
        c = sqlite3.connect(os.path.join(self.store, "vecs.db"), timeout=10)
        c.execute("CREATE TABLE IF NOT EXISTS vecs(box TEXT, key INTEGER, tag INTEGER, v BLOB, PRIMARY KEY(box, key))")
        return c

    def _src(self):
        return sqlite3.connect("file:" + self.db_path.replace("\\", "/") + "?mode=ro", uri=True, timeout=5)

    def _todo(self, src, vdb, box, n):
        """이 모델의 벡터가 아직 없는 쪽지, 최신부터 n통 → [(key, 글)]. 남은 수도."""
        table, who = BOXES[box]
        tag = self.tag
        have = {k for (k,) in vdb.execute("SELECT key FROM vecs WHERE box = ? AND tag = ?", (box, tag))}
        rows = src.execute(f"SELECT MessageKey FROM {table} WHERE DeletedDate IS NULL ORDER BY MessageKey DESC").fetchall()
        keys = [k for (k,) in rows if k not in have]
        pick = keys[:n]
        out = []
        if pick:
            q = ",".join("?" * len(pick))
            for k, t, w, f, x in src.execute(f"SELECT MessageKey, Title, {who}, FilePath, MessageText FROM {table} WHERE MessageKey IN ({q})", pick):
                out.append((k, passage(t, w, f, x)))
        return out, len(keys)

    def index_some(self, n=BATCH):
        """밀린 것 n통씩 받은 함·보낸 함에서 벡터로 바꾼다. 바꾼 통 수."""
        import numpy as np
        self._ready()
        src, vdb = self._src(), self._vdb()
        try:
            done, left = 0, 0
            for box in BOXES:
                todo, rest = self._todo(src, vdb, box, n)
                left += rest
                if not todo:
                    continue
                vs = self.embed([t for _, t in todo])
                tag = self.tag
                vdb.executemany("INSERT OR REPLACE INTO vecs VALUES (?,?,?,?)",
                                [(box, k, tag, v.astype(np.float16).tobytes()) for (k, _), v in zip(todo, vs)])
                vdb.commit()
                done += len(todo)
                left -= len(todo)
            self.left = left
            return done
        finally:
            src.close()
            vdb.close()

    # ── 색인 실 ─────────────────────────────────────────────────────
    def start(self):
        if self._thread is None:
            self._thread = threading.Thread(target=self._loop, name="rag", daemon=True)
            self._thread.start()

    def stop(self):
        self._stop.set()

    def _loop(self):
        wait = IDLE
        while not self._stop.is_set():
            try:
                done = self.index_some()
                self.state = "준비됨" if self.left == 0 else f"쪽지를 읽어 두는 중 — {self.left}통 남음"
                wait = 0.05 if done else IDLE
            except Exception as e:                      # 내려받기 실패·DB 잠김 따위 — 조금 있다 다시
                self.state = f"준비 못 함({type(e).__name__})"
                self.log(f"뜻 검색 색인 실패: {e!r}")
                wait = 600
            self._stop.wait(wait)

    # ── 찾기 ────────────────────────────────────────────────────────
    def _matrix(self, box):
        import numpy as np
        vdb = self._vdb()
        try:
            n = vdb.execute("SELECT COUNT(*) FROM vecs WHERE box = ? AND tag = ?", (box, self.tag)).fetchone()[0]
            got = self._mats.get(box)
            if got and got[0] == n:
                return got[1], got[2]
            rows = vdb.execute("SELECT key, v FROM vecs WHERE box = ? AND tag = ?", (box, self.tag)).fetchall()
        finally:
            vdb.close()
        keys = np.array([k for k, _ in rows], dtype=np.int64)
        mat = np.frombuffer(b"".join(v for _, v in rows), dtype=np.float16).reshape(len(rows), -1).astype(np.float32) \
            if rows else np.zeros((0, 384), np.float32)
        self._mats[box] = (n, keys, mat)
        return keys, mat

    def search(self, box, q, n=20):
        """묻는 말과 뜻이 가까운 쪽지 번호, 가까운 것부터 n개(지운 쪽지는 뺀다)."""
        if box not in BOXES:
            raise ValueError("box 는 recv·sent 입니다.")
        q = " ".join((q or "").split())
        if not q or not os.path.exists(self._model_path()):   # 모델이 아직 없으면 — 색인 실이 내려받는 중
            return []
        keys, mat = self._matrix(box)
        if not len(keys):
            return []
        score = mat @ self.embed(["query: " + q])[0]
        order = score.argsort()[::-1][: n * 2]          # 지운 것을 빼고도 n개가 남게 넉넉히
        cand = [int(keys[i]) for i in order]
        table = BOXES[box][0]
        src = self._src()
        try:
            alive = {k for (k,) in src.execute(
                f"SELECT MessageKey FROM {table} WHERE DeletedDate IS NULL AND MessageKey IN ({','.join('?' * len(cand))})", cand)}
        finally:
            src.close()
        return [k for k in cand if k in alive][:n]
