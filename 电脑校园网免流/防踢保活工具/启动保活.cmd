@echo off
chcp 936 >nul
del "%~dp0keepalive.paused" >nul 2>&1
set "PYW="
for /f "delims=" %%I in ('where pythonw.exe 2^>nul') do if not defined PYW set "PYW=%%I"
if not defined PYW (
  for /f "delims=" %%I in ('where python.exe 2^>nul') do if not defined PYW (
    if exist "%%~dpIpythonw.exe" set "PYW=%%~dpIpythonw.exe"
  )
)
if not defined PYW (
  echo 未找到 pythonw.exe，请先安装 Python 3 并加入 PATH。
  pause
  exit /b 1
)
start "" "%PYW%" "%~dp0campus_keepalive.py"
exit /b 0
