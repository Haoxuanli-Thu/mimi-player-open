@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
set "MIMI_RUNTIME=node.exe"
if exist "runtime\node.exe" set "MIMI_RUNTIME=%CD%\runtime\node.exe"
if /i "%~1"=="--enable-remote" (
    powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0windows-setup.ps1" -Program "%MIMI_RUNTIME%" -EnableRemote
    "%MIMI_RUNTIME%" "server.cjs"
) else (
    powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0windows-setup.ps1" -Program "%MIMI_RUNTIME%"
    "%MIMI_RUNTIME%" "server.cjs" %*
)
pause
