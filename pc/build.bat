@echo off
chcp 65001 >nul
cd /d "%~dp0"
python -c "from honeypc.tray import make_icon; make_icon(None, 256).save('honeypc.ico', sizes=[(16,16),(32,32),(48,48),(256,256)])" || goto :fail
python -m PyInstaller --noconfirm --clean --onefile --windowed --name "꿀메신저PC" --icon honeypc.ico run_tray.py || goto :fail
echo.
echo dist\꿀메신저PC.exe
goto :eof
:fail
echo BUILD FAILED
exit /b 1
