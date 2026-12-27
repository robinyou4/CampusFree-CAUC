#Requires -RunAsAdministrator
$ErrorActionPreference = 'Stop'
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
$logFile = Join-Path $dir 'setup_nowindow.log'
$pyw = (Get-Command pythonw.exe -ErrorAction SilentlyContinue).Source
if (-not $pyw) {
    $py = (Get-Command python.exe -ErrorAction SilentlyContinue).Source
    if ($py) {
        $cand = Join-Path (Split-Path -Parent $py) 'pythonw.exe'
        if (Test-Path -LiteralPath $cand) { $pyw = $cand }
    }
}
if (-not $pyw) { throw '未找到 pythonw.exe，请先安装 Python 3 并加入 PATH' }
$agentPy = Join-Path $dir 'watchdog_agent.py'

function Log([string]$m) {
    $line = "[{0}] {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $m
    Write-Host $line
    [IO.File]::AppendAllText($logFile, $line + "`r`n", (New-Object Text.UTF8Encoding($false)))
}

[IO.File]::WriteAllText($logFile, '', (New-Object Text.UTF8Encoding($false)))
try {
    # 1. 彻底删除旧的两个会弹窗/交互任务
    foreach ($tn in @('CAUC_KeepAlive_Watchdog', 'CAUC_KeepAlive_FwSync')) {
        Unregister-ScheduledTask -TaskName $tn -Confirm:$false -ErrorAction SilentlyContinue
        Log "已移除旧计划任务 $tn"
    }

    # 2. 移除旧的开机启动文件夹入口，避免用户态重复拉起（统一由 SYSTEM 无窗口计划任务托管）
    $startupCmd = Join-Path ([Environment]::GetFolderPath('Startup')) 'CAUC_KeepAlive.cmd'
    if (Test-Path -LiteralPath $startupCmd) {
        Remove-Item -LiteralPath $startupCmd -Force -ErrorAction SilentlyContinue
        Log "已移除旧开机启动脚本 CAUC_KeepAlive.cmd（由新的系统计划任务接管开机自启）"
    }

    # 3. 立即跑一次防火墙放行同步，确保当前已放行
    & powershell.exe -NoProfile -ExecutionPolicy Bypass -File (Join-Path $dir 'sync_keepalive_fw.ps1')
    Log "已立即同步一次防火墙放行"

    # 4. 注册唯一的新计划任务：SYSTEM + pythonw.exe 直接执行 watchdog_agent.py（绝对零窗口）
    $taskName = 'CAUC_KeepAlive_Watchdog'
    $action = New-ScheduledTaskAction -Execute $pyw -Argument ('"' + $agentPy + '"') -WorkingDirectory $dir
    $tBoot = New-ScheduledTaskTrigger -AtStartup
    $tLogon = New-ScheduledTaskTrigger -AtLogOn
    $tRepeat = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 1) -RepetitionDuration (New-TimeSpan -Days 3650)
    $principal = New-ScheduledTaskPrincipal -UserId 'SYSTEM' -LogonType ServiceAccount -RunLevel Highest
    $settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable -ExecutionTimeLimit (New-TimeSpan -Minutes 5) -MultipleInstances IgnoreNew
    Register-ScheduledTask -TaskName $taskName -Action $action -Trigger @($tBoot, $tLogon, $tRepeat) -Principal $principal -Settings $settings -Force | Out-Null
    Log "已注册无窗口计划任务 $taskName（SYSTEM 后台会话 + pythonw.exe，每分钟巡检 + 开机启动）"

    # 5. 停掉旧守护进程，立即通过新计划任务拉起全新无窗口守护（使其运行在与看门狗一致的 SYSTEM 环境）
    Get-CimInstance Win32_Process -Filter "Name='pythonw.exe'" -ErrorAction SilentlyContinue |
        Where-Object { $_.CommandLine -and $_.CommandLine.Contains('campus_keepalive.py') } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    Start-Sleep -Seconds 1
    Start-ScheduledTask -TaskName $taskName
    Start-Sleep -Seconds 22

    # 6. 验证
    $rules = @(Get-NetFirewallRule -Name 'IPv4Guard-Physical-IPv4-*')
    foreach ($r in $rules) {
        $cnt = @((Get-NetFirewallAddressFilter -AssociatedNetFirewallRule $r).RemoteAddress).Count
        Log "规则 $($r.Name) 当前段数=$cnt"
    }
    $procs = @(Get-CimInstance Win32_Process -Filter "Name='pythonw.exe'" -ErrorAction SilentlyContinue | Where-Object { $_.CommandLine -and $_.CommandLine.Contains('campus_keepalive.py') })
    foreach ($p in $procs) { Log "当前保活守护进程 pid=$($p.ProcessId)" }
    Log "===== 无窗口自启守护配置完成！以后不会再有任何弹窗 ====="
    exit 0
} catch {
    Log ("配置失败：" + $_.Exception.Message)
    exit 1
}
