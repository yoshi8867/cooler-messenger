@echo off
chcp 65001 >nul
cd /d "%~dp0"
python -m PyInstaller --noconfirm --clean --onefile --windowed ^
  --name "꿀메신저PC" --icon assets/coolpass.ico ^
  --add-data "assets/face.png;assets" --add-data "assets/face_tray.png;assets" run_tray.py || goto :fail
echo.
echo dist\꿀메신저PC.exe
goto :eof
:fail
echo BUILD FAILED
exit /b 1
