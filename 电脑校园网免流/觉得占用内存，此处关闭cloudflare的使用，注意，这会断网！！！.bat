@echo off
chcp 65001 >nul
title 强制关闭Cloudflare WARP工具

:: 检测管理员权限（终止服务必须管理员权限）
>nul 2>&1 "%SYSTEMROOT%\system32\cacls.exe" "%SYSTEMROOT%\system32\config\system"
if %errorlevel% neq 0 (
    echo 正在请求管理员权限...
    echo Set UAC = CreateObject^("Shell.Application"^) > "%temp%\getadmin.vbs"
    echo UAC.ShellExecute "%~s0", "", "", "runas", 1 >> "%temp%\getadmin.vbs"
    "%temp%\getadmin.vbs"
    del "%temp%\getadmin.vbs"
    exit /B
)

echo ==============================================
echo          强制关闭Cloudflare WARP
echo ==============================================
echo.

:: 第一步：终止WARP相关进程
echo [1/3] 正在终止WARP进程...
:: 终止主服务进程
taskkill /f /im warp-svc.exe >nul 2>&1
:: 终止客户端界面进程
taskkill /f /im "Cloudflare WARP.exe" >nul 2>&1
echo - 已尝试终止 warp-svc.exe / Cloudflare WARP.exe 进程

:: 第二步：停止并禁用WARP系统服务
echo.
echo [2/3] 正在停止WARP系统服务...
:: 停止服务
sc stop "Cloudflare WARP Service" >nul 2>&1
:: 禁用服务（防止开机自启/自动重启）
sc config "Cloudflare WARP Service" start= disabled >nul 2>&1
echo - 已停止并禁用 Cloudflare WARP Service 服务

:: 第三步：验证关闭结果
echo.
echo [3/3] 验证关闭结果...
set "warp_running=0"
:: 检查进程是否仍在运行
tasklist | findstr /i "warp-svc.exe" >nul 2>&1
if %errorlevel% equ 0 (
    set "warp_running=1"
)
tasklist | findstr /i "Cloudflare WARP.exe" >nul 2>&1
if %errorlevel% equ 0 (
    set "warp_running=1"
)
:: 检查服务状态
sc query "Cloudflare WARP Service" | findstr /i "RUNNING" >nul 2>&1
if %errorlevel% equ 0 (
    set "warp_running=1"
)

:: 输出最终结果
if %warp_running% equ 0 (
    echo [✓] Cloudflare WARP 已彻底关闭！
) else (
    echo [⚠] 警告：部分WARP进程/服务仍在运行，建议手动检查！
    echo 剩余进程/服务：
    tasklist | findstr /i "warp"
    sc query "Cloudflare WARP Service" | findstr /i "STATE"
)

echo.
echo ==============================================
echo 提示：若需恢复WARP，需手动在服务中启用并启动
echo 服务名称：Cloudflare WARP Service
pause >nul