"""뜻으로 찾기(RAG)의 임베딩 모델을 준비한다 — multilingual-e5-small.

2026-12-11 부터 뜻 검색은 PC(pc/honeypc/rag.py)가 한다 — 꿀메신저PC 가 모델을 스스로 내려받는다.
이 도구는 모델을 받아 품질을 견주어 볼 때(eval)만 쓴다. push(폰에 넣기)는 앱이 더는 읽지 않는다.

  python -X utf8 tools/rag_model.py get          모델·토크나이저를 tools/rag_model/ 에 내려받고 vocab.txt 를 만든다
  python -X utf8 tools/rag_model.py get --full   원본(470MB)도 받는다(견주어 볼 때)
  python -X utf8 tools/rag_model.py eval         가짜 PC 메시지로 검색 품질을 본다(받아 둔 모델마다)
  python -X utf8 tools/rag_model.py push [full]  폰의 앱 폴더에 넣는다(adb). APK 에는 묶지 않는다

eval 은 `pip install onnxruntime tokenizers` 가 있어야 한다. 모델 파일은 저장소에 올리지 않는다(.gitignore).
"""
import json
import os
import subprocess
import sys
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
DIR = os.path.join(HERE, "rag_model")
HF = "https://huggingface.co/Xenova/multilingual-e5-small/resolve/main/"
FILES = {"tokenizer.json": "tokenizer.json", "model_quantized.onnx": "onnx/model_quantized.onnx", "model.onnx": "onnx/model.onnx"}
PKG = "com.yoshi0311.cooler"
TMP = "/data/local/tmp/"
MAX_TOKENS = 256        # 앱의 Rag.MAX_TOKENS 와 같아야 한다

# (묻는 말, 답이 든 메시지 제목) — 제목의 낱말을 일부러 피해서 묻는다
QUERIES = [
    ("기말고사 감독 배정 언제까지 바꿀 수 있지?", "2학기 2차 지필평가 감독표 안내"),
    ("시험 감독 교체 신청", "2학기 2차 지필평가 감독표 안내"),
    ("세특 입력 마감이 언제야", "생활기록부 점검 일정"),
    ("점심 먹는 인원 조사", "급식 수요 조사"),
    ("히터 고치는 날", "교실 난방 점검"),
    ("컴퓨터실 빌리려면 어떻게 하지", "PC실 사용 예약"),
    ("학부모 면담 기간", "학부모 상담 주간 운영"),
    ("원격 연수 이수증 내는 곳", "연수 이수 현황 제출 요청"),
    ("축제 무대 연습 시간", "동아리 발표회 리허설"),
    ("출장 다녀와서 내는 서류", "출장 복명서 양식"),
    ("수업 교환 3교시", "시간표 변경 알림"),
    ("방과후학교 폐강된 강좌", "방과후 수강 신청 결과"),
]


def get(full):
    os.makedirs(DIR, exist_ok=True)
    for name, path in FILES.items():
        dst = os.path.join(DIR, name)
        if name == "model.onnx" and not full or os.path.exists(dst):
            continue
        print("받는 중:", name)
        urllib.request.urlretrieve(HF + path, dst + ".tmp")
        os.replace(dst + ".tmp", dst)
    # 앱의 토크나이저가 읽는 꼴: n 번째 줄 = 번호 n 인 토큰, "토큰<탭>점수"
    vocab = json.load(open(os.path.join(DIR, "tokenizer.json"), encoding="utf-8"))["model"]["vocab"]
    with open(os.path.join(DIR, "vocab.txt"), "w", encoding="utf-8", newline="\n") as f:
        for tok, score in vocab:
            assert "\n" not in tok and "\t" not in tok
            f.write(f"{tok}\t{score}\n")
    print("vocab.txt:", len(vocab), "줄")
    check()


def check():
    """앱의 토크나이저 시험(RagTest)이 맞춰 볼 정답. tokenizers 가 없으면 건너뛴다"""
    try:
        from tokenizers import Tokenizer
    except ImportError:
        return
    tok = Tokenizer.from_file(os.path.join(DIR, "tokenizer.json"))
    # 알려진 차이: 반각 가타카나 탁점(ｶﾞ)은 앱(NFKC)이 한 글자로 합쳐 번호가 다르다 — 우리 글에는 안 나와서 그대로 둔다
    texts = ["query: 기말고사 감독 배정 언제까지였지?", "passage: 2학기 2차 지필평가 감독표 안내  김민수 감독표.hwp",
             "안녕하세요.  표제의 건 안내드립니다 :)", "①번 ㈜한글 ＡＢＣ 1.5배 e-mail@x.kr", "수행평가 계획서를 16:30까지 업무포털 > 자료집계에 올려 주세요.",
             "", "😀 이모지와 한자 學校 섞임", "abcdefghijklmnopqrstuvwxyz" * 3]
    # 한 줄에 "번호들<탭>글" (글에는 줄바꿈·탭을 쓰지 않는다)
    with open(os.path.join(DIR, "tok_check.tsv"), "w", encoding="utf-8", newline=chr(10)) as f:
        for t in texts:
            f.write(" ".join(map(str, tok.encode(t).ids)) + chr(9) + t + chr(10))
    print("tok_check.tsv:", len(texts), "문장")


def passage(m):
    """앱의 Rag.passage 와 같은 꼴: 제목·사람·첨부 이름·본문(첨부 내용은 넣지 않는다)"""
    name = m["from"].split(";")[0].split("(")[0].strip()
    return "passage: " + "\n".join([m["title"], name, " ".join(f["name"] for f in m["files"]), m["text"]])


def evaluate():
    import numpy as np
    import onnxruntime as ort
    from tokenizers import Tokenizer
    sys.path.insert(0, HERE)
    import fake_pc
    tok = Tokenizer.from_file(os.path.join(DIR, "tokenizer.json"))
    tok.enable_truncation(MAX_TOKENS)
    recv, _ = fake_pc.make_boxes()
    seen, msgs = set(), []
    for m in recv:                       # 같은 글은 한 번만
        k = (m["title"], m["text"])
        if k not in seen:
            seen.add(k)
            msgs.append(m)
    print("메시지", len(msgs), "통(겹치는 글 뺌)")
    for name in ("model_quantized.onnx", "model.onnx"):
        path = os.path.join(DIR, name)
        if not os.path.exists(path):
            continue
        s = ort.InferenceSession(path)
        names = [i.name for i in s.get_inputs()]

        def emb(text):
            ids = np.array([tok.encode(text).ids], dtype=np.int64)
            feed = {"input_ids": ids, "attention_mask": np.ones_like(ids), "token_type_ids": np.zeros_like(ids)}
            v = s.run(None, {k: feed[k] for k in names})[0][0].mean(0)
            return v / np.linalg.norm(v)

        vs = np.stack([emb(passage(m)) for m in msgs])
        top1 = top5 = 0
        print(f"\n== {name} ({os.path.getsize(path) >> 20}MB)")
        for q, want in QUERIES:
            order = np.argsort(-(vs @ emb("query: " + q)))
            rank = next(i for i, j in enumerate(order) if msgs[j]["title"] == want) + 1
            top1 += rank == 1
            top5 += rank <= 5
            print(f"  {rank:3d}위  {q}  →  맨 위: {msgs[order[0]]['title']}")
        print(f"  1위 {top1}/{len(QUERIES)}, 5위 안 {top5}/{len(QUERIES)}")


def push(full):
    """앱의 files/rag/ 에 넣는다. 앱 폴더에는 adb 가 바로 못 써서 임시 자리에 올린 뒤 run-as 로 옮긴다(디버그 판만 된다)"""
    adb = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
    adb = adb if os.path.exists(adb) else "adb"
    env = dict(os.environ, MSYS_NO_PATHCONV="1")
    sh = lambda *a: subprocess.run([adb, "shell", *a], check=True, env=env)
    sh("run-as", PKG, "mkdir", "-p", "files/rag")
    for src, dst in (("model.onnx" if full else "model_quantized.onnx", "model.onnx"), ("vocab.txt", "vocab.txt")):
        subprocess.run([adb, "push", os.path.join(DIR, src), TMP + dst], check=True, env=env)
        sh("run-as", PKG, "cp", TMP + dst, "files/rag/" + dst)
        sh("rm", TMP + dst)


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else ""
    if cmd == "get":
        get("--full" in sys.argv)
    elif cmd == "eval":
        evaluate()
    elif cmd == "push":
        push("full" in sys.argv)
    else:
        print(__doc__)
