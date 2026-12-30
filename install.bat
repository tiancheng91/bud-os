@echo off
setlocal
if not exist "%~dp0install.ps1" (
  echo Please put install.ps1 and install.bat in the same folder.
  pause
  exit /b 1
)
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0install.ps1" "%~1"
set "rc=%errorlevel%"
pause
exit /b %rc%
