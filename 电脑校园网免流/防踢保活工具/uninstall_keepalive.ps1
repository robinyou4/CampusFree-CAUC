#Requires -RunAsAdministrator
$ErrorActionPreference = 'Continue'
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path
$logFile = Join-Path $dir '卸载还原.log'

function Write-Log([string]$msg) {
    $line = "[{0}] {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $msg
    [IO.File]::AppendAllText($logFile, $line + "`r`n", (New-Object Text.UTF8Encoding($false)))
    Write-Host $line
}

$taskName = 'CAUC-Campus-KeepAlive'
try { Stop-ScheduledTask -TaskName $taskName -ErrorAction SilentlyContinue } catch {}
try { Unregister-ScheduledTask -TaskName $taskName -Confirm:$false -ErrorAction SilentlyContinue } catch {}
schtasks.exe /Delete /TN 'CAUC_KeepAlive_FwSync' /F 2>&1 | Out-Null
schtasks.exe /Delete /TN 'CAUC_KeepAlive_Watchdog' /F 2>&1 | Out-Null
Write-Log "已移除计划任务 $taskName 及 CAUC_KeepAlive_FwSync"
$startupCmd = Join-Path ([Environment]::GetFolderPath('Startup')) 'CAUC_KeepAlive.cmd'
if (Test-Path -LiteralPath $startupCmd) { Remove-Item -LiteralPath $startupCmd -Force -ErrorAction SilentlyContinue; Write-Log '已移除开机启动项 CAUC_KeepAlive.cmd' }

$pidFile = Join-Path $dir 'keepalive.pid'
if (Test-Path -LiteralPath $pidFile) {
    $pidText = (Get-Content -LiteralPath $pidFile -Raw).Trim()
    if ($pidText -match '^\d+$') {
        $p = Get-Process -Id ([int]$pidText) -ErrorAction SilentlyContinue
        if ($p -and $p.ProcessName -match 'python') {
            Stop-Process -Id ([int]$pidText) -Force -ErrorAction SilentlyContinue
            Write-Log "已停止保活进程 pid=$pidText"
        }
    }
}

foreach ($ip in @('202.113.32.6', '202.113.32.50')) {
    Get-NetRoute -AddressFamily IPv4 -DestinationPrefix "$ip/32" -ErrorAction SilentlyContinue |
        Remove-NetRoute -Confirm:$false -ErrorAction SilentlyContinue
}
Write-Log "已移除保活 /32 直连路由"

# 精确还原 IPv4Guard 防火墙规则 RemoteAddress 备份
$fwBackup = Join-Path $dir 'firewall_backup.json'
if (Test-Path -LiteralPath $fwBackup) {
    $bak = Get-Content -LiteralPath $fwBackup -Raw | ConvertFrom-Json
    foreach ($prop in $bak.PSObject.Properties) {
        $r = Get-NetFirewallRule -Name $prop.Name -ErrorAction SilentlyContinue
        if ($r) {
            Set-NetFirewallRule -Name $prop.Name -RemoteAddress @($prop.Value) -ErrorAction SilentlyContinue
        }
    }
    Write-Log "已按安装前备份完整还原防火墙阻断地址段"
}

# 从 CampusPrefixes 移除保活 /32
foreach ($p in @('C:\ProgramData\IPv4Guard\state.json', (Join-Path $env:APPDATA 'IPv4Guard\config.json'))) {
    if (Test-Path -LiteralPath $p) {
        try {
            $j = Get-Content -LiteralPath $p -Raw | ConvertFrom-Json
            $j.CampusPrefixes = @($j.CampusPrefixes | Where-Object { $_ -notin @('202.113.32.6/32', '202.113.32.50/32') })
            $j | ConvertTo-Json -Depth 10 | Set-Content -LiteralPath $p -Encoding UTF8
        } catch {}
    }
}
# 移除 WARP 拆分隧道排除项
$warpCli = 'C:\Program Files\Cloudflare\Cloudflare WARP\warp-cli.exe'
if (Test-Path -LiteralPath $warpCli) {
    foreach ($ip in @('202.113.32.6', '202.113.32.50')) {
        & $warpCli tunnel ip remove $ip 2>&1 | Out-Null
    }
    Write-Log "已从 WARP 拆分隧道排除中移除保活 IP"
}
if (Test-Path -LiteralPath $pidFile) { Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue }
$pauseFile = Join-Path $dir 'keepalive.paused'
if (Test-Path -LiteralPath $pauseFile) { Remove-Item -LiteralPath $pauseFile -Force -ErrorAction SilentlyContinue }

Write-Log "卸载与还原完成。"
exit 0
