#!/bin/sh
# usage: tools/icon.sh <material_symbol_name>...  — Material Symbols Rounded SVG를 받아 res/drawable/ic_<name>.xml 생성
cd "$(dirname "$0")/.." || exit 1
for n in "$@"; do
  curl -sSfL "https://raw.githubusercontent.com/google/material-design-icons/master/symbols/web/$n/materialsymbolsrounded/${n}_24px.svg" > "/tmp/$n.svg" \
  && node tools/svg2vd.js "/tmp/$n.svg" "app/src/main/res/drawable/ic_$n.xml" && echo "ok ic_$n.xml" || echo "FAIL $n"
done
