@echo off
chcp 936 >nul
echo paused>"%~dp0keepalive.paused"
if exist "%~dp0keepalive.pid" (
  set /p KEEPPID=<"%~dp0keepalive.pid"
  taskkill /PID %KEEPPID% /F >nul 2>&1
  del "%~dp0keepalive.pid" >nul 2>&1
)
echo 已停止保活（自动巡检也不会再拉起它）。恢复请双击 启动保活.cmd
timeout /t 3 >nul
exit /b 0
