@echo off
chcp 65001 >nul
cd /d "%~dp0"
python -m PyInstaller --noconfirm --clean --onefile --windowed ^
  --name "꿀메신저PC" --icon assets/honeypc.ico ^
  --add-data "assets/face.png;assets" --add-data "assets/face_tray.png;assets" ^
  --exclude-module torch --exclude-module torchvision --exclude-module transformers --exclude-module tensorflow ^
  --exclude-module scipy --exclude-module pandas --exclude-module matplotlib --exclude-module sympy --exclude-module onnx ^
  --exclude-module IPython --exclude-module jupyter --exclude-module sklearn --exclude-module cv2 ^
  --exclude-module yt_dlp --exclude-module coloredlogs ^
  run_tray.py || goto :fail
rem exclude: onnxruntime(뜻 검색)이 끌어오는 무거운 꾸러미 — 빼지 않으면 exe 가 350MB 가 된다
echo.
echo dist\꿀메신저PC.exe
goto :eof
:fail
echo BUILD FAILED
exit /b 1
