# -*- coding: utf-8 -*-
"""
无窗口巡检代理：由计划任务 CAUC_KeepAlive_Watchdog 以 SYSTEM 身份直接调用 pythonw.exe 每分钟执行一次。
pythonw.exe 本身无控制台子系统，且 SYSTEM 在 Session 0 运行，100% 不会弹出任何 PowerShell/命令行窗口。
职责：
1. 确保 IPv4Guard 防火墙规则放行校内保活 IP（重置后自动改回放行态）。
2. 确保保活守护 campus_keepalive.py 正在运行且心跳正常（不在/超时自动拉起或重启）。
"""
import ctypes
import os
import shutil
import subprocess
import sys
import time

BASE_DIR = os.path.dirname(os.path.abspath(__file__))


def find_pyw():
    """定位无窗口解释器：优先当前解释器同目录的 pythonw.exe，其次 PATH。"""
    if sys.executable:
        cand = os.path.join(os.path.dirname(os.path.abspath(sys.executable)), "pythonw.exe")
        if os.path.exists(cand):
            return cand
    found = shutil.which("pythonw.exe")
    if found:
        return found
    return "pythonw.exe"


PYW = find_pyw()
SCRIPT = os.path.join(BASE_DIR, "campus_keepalive.py")
SYNC_PS1 = os.path.join(BASE_DIR, "sync_keepalive_fw.ps1")
PID_PATH = os.path.join(BASE_DIR, "keepalive.pid")
HB_PATH = os.path.join(BASE_DIR, "keepalive.heartbeat")
LOG_PATH = os.path.join(BASE_DIR, "watchdog_agent.log")
CFG_PATH = os.path.join(BASE_DIR, "keepalive_config.json")
SIG_PATH = os.path.join(BASE_DIR, "keepalive.launch.sig")

CREATE_NO_WINDOW = 0x08000000


def find_daemon_pids():
    """跨会话查找所有 campus_keepalive.py 进程。

    返回 list 表示查询结果确定（空列表代表确实没有运行）；返回 None 表示查询失败/超时（状态未知），
    调用方在状态未知时绝不可当成「未运行」去重复拉起，否则会造成双开互杀。
    """
    ps = (
        "Get-CimInstance Win32_Process -Filter \"Name='pythonw.exe' OR Name='python.exe'\" "
        "| Where-Object { $_.CommandLine -and $_.CommandLine.Contains('campus_keepalive.py') } "
        "| Select-Object -ExpandProperty ProcessId"
    )
    try:
        p = subprocess.run(
            ["powershell.exe", "-NoProfile", "-Command", ps],
            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            stdin=subprocess.DEVNULL, timeout=30,
            creationflags=CREATE_NO_WINDOW,
        )
        out = p.stdout.decode("utf-8", errors="ignore").strip()
        pids = [int(x) for x in out.split() if x.isdigit()]
        if p.returncode != 0 and not out:
            log("查询保活进程列表返回非零 exit=%s" % p.returncode)
            return None
        return sorted(set(pids))
    except Exception as e:
        log("查询保活进程列表异常（状态未知，本轮不按未运行处理）：%r" % (e,))
        return None


def read_pid_file():
    try:
        with open(PID_PATH, "r") as f:
            return int(f.read().strip())
    except Exception:
        return -1


def heartbeat_age():
    try:
        return time.time() - os.path.getmtime(HB_PATH)
    except Exception:
        return 0


def current_sig():
    mt = 0.0
    for p in (SCRIPT, CFG_PATH):
        try:
            mt = max(mt, os.path.getmtime(p))
        except Exception:
            pass
    return "%.6f" % mt


def kill_pids(pids):
    for p in pids:
        try:
            subprocess.run(
                ["taskkill.exe", "/F", "/T", "/PID", str(p)],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                stdin=subprocess.DEVNULL, timeout=10,
                creationflags=CREATE_NO_WINDOW,
            )
        except Exception:
            pass


def log(msg):
    try:
        line = "[%s] %s\n" % (time.strftime("%Y-%m-%d %H:%M:%S"), msg)
        with open(LOG_PATH, "a", encoding="utf-8") as f:
            f.write(line)
    except Exception:
        pass


def detect_user_profile():
    """SYSTEM 会话下定位真实登录用户目录。"""
    env = dict(os.environ)
    prof = env.get("USERPROFILE", "")
    if prof and "systemprofile" not in prof.lower() and os.path.isdir(os.path.join(prof, "AppData", "Roaming")):
        return prof
    users_root = r"C:\Users"
    skip = {"public", "default", "default user", "all users", "administrator", "wdagutilityaccount"}
    if os.path.isdir(users_root):
        for name in sorted(os.listdir(users_root)):
            if name.lower() in skip:
                continue
            cand = os.path.join(users_root, name)
            if os.path.isdir(os.path.join(cand, "AppData", "Roaming")):
                return cand
    return ""


def user_env():
    env = dict(os.environ)
    prof = detect_user_profile()
    if prof and os.path.isdir(os.path.join(prof, "AppData")):
        env["USERPROFILE"] = prof
        env["APPDATA"] = os.path.join(prof, "AppData", "Roaming")
        env["LOCALAPPDATA"] = os.path.join(prof, "AppData", "Local")
    return env


def pid_alive(pid):
    if pid <= 0:
        return False
    h = ctypes.windll.kernel32.OpenProcess(0x1000, False, int(pid))
    if h:
        ctypes.windll.kernel32.CloseHandle(h)
        return True
    return False


def main():
    # 若用户手动执行了「停止保活」，存在暂停标志文件则完全静默退出，不自动拉起
    if os.path.exists(os.path.join(BASE_DIR, "keepalive.paused")):
        return

    # 1. 同步防火墙放行（SYSTEM 权限直接生效；CREATE_NO_WINDOW + pythonw 父进程确保零窗口）
    try:
        if os.path.exists(SYNC_PS1):
            subprocess.run(
                ["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass",
                 "-WindowStyle", "Hidden", "-File", SYNC_PS1],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                stdin=subprocess.DEVNULL,
                timeout=45,
                creationflags=CREATE_NO_WINDOW,
            )
    except Exception as e:
        log("防火墙同步异常：%r" % (e,))

    # 2. 检查保活守护存活、唯一实例与心跳（心跳阈值随 interval_sec 自适应）
    try:
        interval_sec = 120
        try:
            import json
            with open(CFG_PATH, "r", encoding="utf-8-sig") as f:
                interval_sec = int(json.load(f).get("interval_sec", 120))
        except Exception:
            pass
        hb_limit = max(600, interval_sec * 2 + 120)

        pids = find_daemon_pids()
        need_start = False
        sig_now = current_sig()
        sig_old = ""
        try:
            with open(SIG_PATH, "r") as f:
                sig_old = f.read().strip()
        except Exception:
            pass

        if pids is None:
            # 查询超时/异常：仅依据 PID 文件 + OpenProcess + 心跳新鲜度判断，绝不盲目拉起新进程
            pf_pid = read_pid_file()
            age = heartbeat_age()
            if sig_old != sig_now and pf_pid > 0 and pid_alive(pf_pid):
                kill_pids([pf_pid])
                log("脚本/配置已更新（进程查询未知态），按 PID 文件重启守护进程 pid=%s" % pf_pid)
                need_start = True
            elif pf_pid > 0 and pid_alive(pf_pid) and age <= hb_limit:
                pass  # 守护健康存活，静默跳过
            elif pf_pid > 0 and pid_alive(pf_pid) and age > hb_limit:
                kill_pids([pf_pid])
                log("守护心跳超时（%.0fs > %.0fs，进程查询未知态），已杀掉 pid=%s 并准备重启" % (age, hb_limit, pf_pid))
                need_start = True
            else:
                # PID 文件无效且进程查询失败：依靠守护自身的全局互斥锁防双开，仅在确实无活进程时拉起
                log("进程查询未知态且 PID 文件指向进程不可用（pid=%s），交由互斥锁保护拉起守护" % pf_pid)
                need_start = True
        elif len(pids) > 1:
            kill_pids(pids)
            log("检测到重复保活守护进程 %s，已全部清理以消除双发" % pids)
            need_start = True
        elif len(pids) == 1:
            pid = pids[0]
            # 配置或脚本更新后，下一轮看门狗巡检自动重启一次以加载新逻辑
            if sig_old != sig_now:
                kill_pids([pid])
                log("脚本/配置已更新，重启守护进程 pid=%s 以加载新版本" % pid)
                need_start = True
            elif not pid_alive(pid):
                need_start = True
                log("守护进程不存在（pid=%s），准备拉起" % pid)
            else:
                age = heartbeat_age()
                if age > hb_limit:
                    kill_pids([pid])
                    need_start = True
                    log("守护心跳超时（%.0fs > %.0fs），已杀掉 pid=%s 并准备重启" % (age, hb_limit, pid))
                else:
                    # PID 文件缺失或指向其他 PID 时直接纠正，绝不重复拉起
                    pid_file_val = read_pid_file()
                    if pid_file_val != pid:
                        try:
                            with open(PID_PATH, "w") as f:
                                f.write(str(pid))
                        except Exception:
                            pass
        else:
            # 查询确定无守护运行，但 PID 文件指向的 python 进程仍活着时（刚启动尚未出现在 CIM 结果中）保护性跳过
            pf_pid = read_pid_file()
            if pf_pid > 0 and pid_alive(pf_pid) and heartbeat_age() < 30:
                pass
            else:
                need_start = True
                log("守护未运行，准备拉起")

        if need_start:
            # 兜底清一遍残留，防止旧进程 taskkill 延迟未退出（仅处理查询确定的列表，未知态不误杀）
            remain = find_daemon_pids()
            if remain:
                kill_pids(remain)
                time.sleep(1)
            try:
                os.remove(PID_PATH)
            except Exception:
                pass
            subprocess.Popen(
                [PYW, SCRIPT],
                cwd=BASE_DIR,
                env=user_env(),
                stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                creationflags=CREATE_NO_WINDOW,
                close_fds=True,
            )
            try:
                with open(SIG_PATH, "w") as f:
                    f.write(current_sig())
            except Exception:
                pass
            log("已拉起新的保活守护进程（唯一实例）")
    except Exception as e:
        log("守护巡检异常：%r" % (e,))


if __name__ == "__main__":
    main()
