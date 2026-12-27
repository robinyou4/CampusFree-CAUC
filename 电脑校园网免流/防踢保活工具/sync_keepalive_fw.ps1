# 轻量同步脚本：确保 IPv4Guard 物理 IPv4 拦截规则放行两个校内保活 IP
# 由 SYSTEM 计划任务每分钟静默执行；已放行时不调用 Set-NetFirewallRule，零写入开销。
$keepIps = @('202.113.32.6', '202.113.32.50')
$logFile = Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) 'fw_sync.log'

function Write-Log([string]$msg) {
    try {
        $line = "[{0}] {1}`r`n" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $msg
        [IO.File]::AppendAllText($logFile, $line, (New-Object Text.UTF8Encoding($false)))
    } catch {}
}

function Convert-IpToU64([string]$ip) {
    $b = [Net.IPAddress]::Parse($ip).GetAddressBytes()
    [uint64]$u = 0
    foreach ($x in $b) { $u = ($u -shl 8) + [uint64]$x }
    return $u
}
function Convert-U64ToIp([uint64]$u) {
    return ("{0}.{1}.{2}.{3}" -f (($u -shr 24) -band 255), (($u -shr 16) -band 255), (($u -shr 8) -band 255), ($u -band 255))
}
function Parse-Range([string]$item) {
    $parts = $item.Split('/')
    $ipU = Convert-IpToU64 $parts[0].Trim()
    if ($parts.Count -eq 1) { return @($ipU, $ipU) }
    $m = $parts[1].Trim()
    if ($m -match '^\d+$') {
        $len = [int]$m
        $mask = if ($len -eq 0) { [uint64]0 } else { ([uint64]4294967295) -shl (32 - $len) -band [uint64]4294967295 }
    } else {
        $mask = Convert-IpToU64 $m
    }
    $net = $ipU -band $mask
    $bcast = ($net -bor ((-bnot $mask) -band [uint64]4294967295))
    return @($net, $bcast)
}
function Get-RangeCidrs([uint64]$lo, [uint64]$hi) {
    $out = New-Object System.Collections.Generic.List[string]
    while ($lo -le $hi) {
        if ($lo -eq 0) { [uint64]$align = 4294967296 }
        else {
            [uint64]$align = 1
            while ($align -lt 2147483648 -and ($lo % ($align * 2)) -eq 0) { $align *= 2 }
        }
        [uint64]$size = $align
        while ($size -gt ($hi - $lo + 1)) { $size = [uint64]($size / 2) }
        $bits = 32; $t = $size
        while ($t -gt 1) { $bits--; $t = [uint64]($t / 2) }
        $out.Add("$(Convert-U64ToIp $lo)/$bits")
        $lo += $size
    }
    return $out
}
function Remove-IpFromRanges([string[]]$ranges, [string]$removeIp) {
    $u = Convert-IpToU64 $removeIp
    $out = New-Object System.Collections.Generic.List[string]
    foreach ($r in $ranges) {
        if ([string]::IsNullOrWhiteSpace($r)) { continue }
        try {
            $se = Parse-Range $r
            if ($u -lt $se[0] -or $u -gt $se[1]) {
                $out.Add($r)
            } else {
                if ($se[0] -le ($u - 1)) { foreach ($c in (Get-RangeCidrs $se[0] ($u - 1))) { $out.Add($c) } }
                if (($u + 1) -le $se[1]) { foreach ($c in (Get-RangeCidrs ($u + 1) $se[1])) { $out.Add($c) } }
            }
        } catch { $out.Add($r) }
    }
    return $out.ToArray()
}

try {
    $rules = @(Get-NetFirewallRule -Name 'IPv4Guard-Physical-IPv4-*' -ErrorAction SilentlyContinue)
    foreach ($r in $rules) {
        $af = $r | Get-NetFirewallAddressFilter
        $orig = @($af.RemoteAddress | ForEach-Object { [string]$_ })
        $newRanges = $orig
        foreach ($ip in $keepIps) { $newRanges = Remove-IpFromRanges $newRanges $ip }
        $same = ($orig.Count -eq $newRanges.Count)
        if ($same) {
            for ($i = 0; $i -lt $orig.Count; $i++) {
                if ($orig[$i] -ne $newRanges[$i]) { $same = $false; break }
            }
        }
        if (-not $same) {
            Set-NetFirewallRule -Name $r.Name -RemoteAddress $newRanges -ErrorAction Stop
            Write-Log "检测到规则 $($r.Name) 被重置或变动，已重新放行保活 IP（段数 $($orig.Count) -> $($newRanges.Count)）"
        }
    }
} catch {
    Write-Log "同步异常：$($_.Exception.Message)"
}
