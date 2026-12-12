#!/bin/sh
# usage: tools/stickers.sh — 쿨메신저 이모티콘·스티커 그림을 받아 app/src/main/assets/stickers/ 에 넣는다(새 묶음이 생겼을 때 다시 돌린다).
# 받은 PNG 는 끝에 WebP(품질 90)로 바꿔 둔다 — 용량이 절반이다. 앱은 확장자만 .webp 로 바꿔 찾는다(MessageScreen.kt 의 localStickers). 파이썬과 Pillow 가 있어야 한다.
# 쪽지 원문에는 <img src="https://sticker.coolmessenger.com/<묶음>/image_pack/<묶음>_NNN.png"> 로 들어 있다. 앱은 파일 이름으로 찾는다.
cd "$(dirname "$0")/.." || exit 1
out=app/src/main/assets/stickers; mkdir -p "$out"
for pre in emoticon sticker; do for L in A B C D E F G H I J K L M N O P Q R S T U V W X Y Z; do
  p=$pre$L; miss=0; n=0
  for i in $(seq 1 200); do
    f=$(printf "%s_%03d.png" "$p" "$i")
    if curl -s -f -A "Mozilla/5.0" -o "$out/$f" "https://sticker.coolmessenger.com/$p/image_pack/$f"; then n=$((n+1)); miss=0
    else rm -f "$out/$f"; miss=$((miss+1)); [ $miss -ge 3 ] && break; fi
  done
  [ $n -gt 0 ] && echo "$p $n"
done; done
python - "$out" <<'PY'
import glob, os, sys
from PIL import Image
for f in glob.glob(os.path.join(sys.argv[1], "*.png")):
    Image.open(f).convert("RGBA").save(f[:-4] + ".webp", format="WEBP", quality=90, method=6)
    os.remove(f)
PY
