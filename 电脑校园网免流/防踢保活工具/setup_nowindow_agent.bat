@echo off
chcp 936 >nul
setlocal EnableExtensions
cd /d "%~dp0"
echo [%date% %time%] bat started >> "%~dp0nowindow_bat_trace.log"
net session >nul 2>&1
if errorlevel 1 goto ELEVATE
echo [%date% %time%] admin ok, running ps1 >> "%~dp0nowindow_bat_trace.log"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0setup_nowindow_admin.ps1"
set "RC=%errorlevel%"
echo [%date% %time%] ps1 exitcode=%RC% >> "%~dp0nowindow_bat_trace.log"
echo.
echo Exit code: %RC%
pause
exit /b %RC%

:ELEVATE
echo Requesting administrator permission, please click YES...
powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
set "ERC=%errorlevel%"
echo [%date% %time%] elevate returned %ERC% >> "%~dp0nowindow_bat_trace.log"
if "%ERC%"=="0" exit /b 0
echo Elevation failed or cancelled (code %ERC%).
pause
exit /b %ERC%
