@echo off
chcp 936 >nul
setlocal EnableExtensions
title Uninstall CAUC KeepAlive
cd /d "%~dp0"
net session >nul 2>&1
if errorlevel 1 goto ELEVATE
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0uninstall_keepalive.ps1"
if "%~1"=="nopause" exit /b 0
pause
exit /b 0
:ELEVATE
echo Requesting administrator permission, please click Yes in UAC prompt...
powershell.exe -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
pause
exit /b 0
