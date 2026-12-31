# -*- coding: utf-8 -*-
"""
校园网 (Dr.COM) 防踢保活 + 掉线自动重认证守护脚本
- 仅在连接指定校园 Wi-Fi SSID 时工作，切到手机热点后自动静默休眠。
- 保活流量严格通过 /32 直连路由绑定物理 WLAN 源 IP 发往校内免费目标（202.113.32.6 / .50），不改动默认路由。
- 目标 IP 加入 WARP 拆分隧道排除（防止 WARP WFP 本地拦截公网直连），并放行进 IPv4Guard 防火墙白名单。
- 所有 HTTP 请求使用 HTTP/1.0 + 总超时截止时间读取；子进程输出重定向临时文件 + 超时强杀进程树，杜绝挂死。
- 连续确认掉线后，调用校园网自动登录工具 --silent 静默重登（带冷却时间）。
"""
import argparse
import ctypes
import json
import os
import random
import re
import socket
import struct
import subprocess
import sys
import tempfile
import time
from ctypes import wintypes

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
CFG_PATH = os.path.join(BASE_DIR, "keepalive_config.json")
LOG_PATH = os.path.join(BASE_DIR, "keepalive.log")
PID_PATH = os.path.join(BASE_DIR, "keepalive.pid")
HB_PATH = os.path.join(BASE_DIR, "keepalive.heartbeat")
STATE_PATH = os.path.join(BASE_DIR, "keepalive_state.json")

CREATE_NO_WINDOW = 0x08000000
MUTEX_NAME = "Global\\CAUC_Campus_KeepAlive_SingleInstance_V1"
MUTEX_NAME_FALLBACK = "Local\\CAUC_Campus_KeepAlive_SingleInstance_V1"

DEFAULT_CFG = {
    "target_ips": ["202.113.32.6", "202.113.32.50"],
    "http_ips": ["202.113.32.50"],
    "interval_sec": 120,
    "wifi_ssid": "CAUC-DORM",
    "auto_reconnect_wifi": True,
    "wifi_reconnect_cooldown_sec": 60,
    "wifi_interface": "",
    "portal_host": "192.168.100.200",
    "auto_relogin": True,
    "relogin_cooldown_sec": 240,
    "autologin_exe": os.path.abspath(os.path.join(BASE_DIR, "..", "校园网自动登录工具.exe")),
}

WARP_CLI = r"C:\Program Files\Cloudflare\Cloudflare WARP\warp-cli.exe"


def log(msg):
    line = "[%s] %s\n" % (time.strftime("%Y-%m-%d %H:%M:%S"), msg)
    for attempt in range(4):
        try:
            if os.path.exists(LOG_PATH) and os.path.getsize(LOG_PATH) > 3 * 1024 * 1024:
                try:
                    os.replace(LOG_PATH, LOG_PATH + ".old")
                except Exception:
                    pass
            with open(LOG_PATH, "a", encoding="utf-8") as f:
                f.write(line)
            return
        except Exception:
            time.sleep(0.4)
    try:
        with open(LOG_PATH + ".fallback", "a", encoding="utf-8") as f:
            f.write(line)
    except Exception:
        pass


def heartbeat(step):
    try:
        with open(HB_PATH, "w", encoding="utf-8") as f:
            f.write("%d %s pid=%d step=%s\n" % (int(time.time()), time.strftime("%H:%M:%S"), os.getpid(), step))
    except Exception:
        pass


def load_cfg():
    cfg = dict(DEFAULT_CFG)
    try:
        with open(CFG_PATH, "r", encoding="utf-8-sig") as f:
            cfg.update(json.load(f))
    except Exception as e:
        log("读取配置文件失败，使用默认配置：%r" % (e,))
    exe = cfg.get("autologin_exe", "")
    if exe and not os.path.isabs(exe):
        cfg["autologin_exe"] = os.path.abspath(os.path.join(BASE_DIR, exe))
    return cfg


def detect_user_profile():
    """定位真实登录用户目录（SYSTEM 会话下 USERPROFILE 指向 systemprofile）。"""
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


def user_profile_env():
    """即使守护由 SYSTEM 启动，也能让自动登录工具读到真实用户的配置（%APPDATA%\\CAUCAutoLoginLite）。"""
    env = dict(os.environ)
    prof = detect_user_profile()
    if prof and os.path.isdir(prof):
        env["USERPROFILE"] = prof
        env["APPDATA"] = os.path.join(prof, "AppData", "Roaming")
        env["LOCALAPPDATA"] = os.path.join(prof, "AppData", "Local")
    return env


def run_cmd(args, timeout=20, env=None):
    """执行外部命令：输出写入临时文件，超时强杀整棵进程树，绝不阻塞在管道 EOF 上。"""
    out_fd, out_path = tempfile.mkstemp(suffix=".cmdout")
    try:
        with os.fdopen(out_fd, "wb") as out_f:
            p = subprocess.Popen(
                args,
                stdout=out_f,
                stderr=subprocess.STDOUT,
                stdin=subprocess.DEVNULL,
                creationflags=CREATE_NO_WINDOW,
                env=env,
            )
            try:
                rc = p.wait(timeout=timeout)
            except subprocess.TimeoutExpired:
                # /T 杀整棵进程树，/F 强制
                try:
                    subprocess.run(
                        ["taskkill.exe", "/F", "/T", "/PID", str(p.pid)],
                        stdout=subprocess.DEVNULL,
                        stderr=subprocess.DEVNULL,
                        timeout=10,
                        creationflags=CREATE_NO_WINDOW,
                    )
                except Exception:
                    try:
                        p.kill()
                    except Exception:
                        pass
                rc = -9
        with open(out_path, "rb") as f:
            data = f.read(1024 * 512)

        class _R:
            pass
        r = _R()
        r.returncode = rc
        r.stdout = data
        return r
    finally:
        try:
            os.remove(out_path)
        except Exception:
            pass


def http_get_raw(host, port, path, source_ip, timeout_total=8.0):
    """HTTP/1.0 请求 + 总截止时间读取，彻底避免服务器长连接不关导致 read() 永久阻塞。"""
    deadline = time.time() + timeout_total
    sock = socket.create_connection((host, port), timeout=min(4.0, timeout_total), source_address=(source_ip, 0))
    try:
        req = (
            "GET %s HTTP/1.0\r\nHost: %s\r\nUser-Agent: Mozilla/5.0\r\nConnection: close\r\n\r\n"
            % (path, host)
        ).encode("ascii")
        sock.sendall(req)
        chunks = []
        total = 0
        while True:
            rem = deadline - time.time()
            if rem <= 0:
                raise TimeoutError("http total deadline exceeded (%s:%d%s)" % (host, port, path))
            sock.settimeout(min(2.5, rem))
            try:
                chunk = sock.recv(min(8192, max(1024, 65536 - total)))
            except socket.timeout:
                raise TimeoutError("http recv timeout (%s:%d%s)" % (host, port, path))
            if not chunk:
                break
            chunks.append(chunk)
            total += len(chunk)
            # 若已拿到 Content-Length 且 body 收齐则提前结束
            if total >= 65536:
                break
            if total > 512:
                head, sep, _ = b"".join(chunks).partition(b"\r\n\r\n")
                if sep and b"content-length:" in head.lower():
                    m = re.search(br"content-length:\s*(\d+)", head, re.I)
                    if m and (total - (b"".join(chunks).index(b"\r\n\r\n") + 4)) >= int(m.group(1)):
                        break
        return b"".join(chunks)
    finally:
        try:
            sock.close()
        except Exception:
            pass


class _DOT11_SSID(ctypes.Structure):
    _fields_ = [("dwSSIDLength", wintypes.DWORD), ("ucSSID", ctypes.c_ubyte * 32)]


class _WLAN_CONN_PARAMS(ctypes.Structure):
    _fields_ = [
        ("wlanConnectionMode", ctypes.c_int),
        ("strProfileName", wintypes.WCHAR * 256),
        ("dot11Ssid", _DOT11_SSID),
        ("dot11BssType", ctypes.c_int),
        ("dot11AuthenticationAlgorithm", ctypes.c_int),
        ("dot11CipherAlgorithm", ctypes.c_int),
        ("dwFlags", wintypes.DWORD),
    ]


class _WLAN_CONN_ATTRS(ctypes.Structure):
    _fields_ = [
        ("isState", ctypes.c_int),
        ("isCredentialCleared", wintypes.BOOL),
        ("connectionAttributes", _WLAN_CONN_PARAMS),
    ]


def get_ssid_wlanapi():
    """通过 wlanapi.dll 原生查询当前已连接 SSID：纯内存调用，不起子进程、无编码/超时问题。"""
    wlanapi = ctypes.WinDLL("wlanapi.dll")
    wlanapi.WlanOpenHandle.argtypes = [wintypes.DWORD, ctypes.c_void_p, ctypes.POINTER(wintypes.DWORD), ctypes.POINTER(wintypes.HANDLE)]
    wlanapi.WlanOpenHandle.restype = wintypes.DWORD
    wlanapi.WlanEnumInterfaces.argtypes = [wintypes.HANDLE, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p)]
    wlanapi.WlanEnumInterfaces.restype = wintypes.DWORD
    wlanapi.WlanQueryInterface.argtypes = [wintypes.HANDLE, ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p, ctypes.POINTER(wintypes.DWORD), ctypes.POINTER(ctypes.c_void_p), ctypes.POINTER(ctypes.c_int)]
    wlanapi.WlanQueryInterface.restype = wintypes.DWORD
    wlanapi.WlanFreeMemory.argtypes = [ctypes.c_void_p]
    wlanapi.WlanFreeMemory.restype = None
    wlanapi.WlanCloseHandle.argtypes = [wintypes.HANDLE, ctypes.c_void_p]
    wlanapi.WlanCloseHandle.restype = wintypes.DWORD
    handle = wintypes.HANDLE()
    negotiated = wintypes.DWORD()
    if wlanapi.WlanOpenHandle(2, None, ctypes.byref(negotiated), ctypes.byref(handle)) != 0:
        return ""
    try:
        p_list = ctypes.c_void_p()
        if wlanapi.WlanEnumInterfaces(handle, None, ctypes.byref(p_list)) != 0 or not p_list:
            return ""
        try:
            # WLAN_INTERFACE_INFO_LIST: dwNumberOfItems(4) + dwIndex(4) + 数组首项 GUID(16B) 位于偏移 8
            addr = p_list.value
            count = ctypes.cast(addr, ctypes.POINTER(wintypes.DWORD)).contents.value
            if count == 0:
                return ""
            guid_cls = ctypes.c_byte * 16
            for i in range(count):
                guid_buf = guid_cls.from_buffer_copy(ctypes.string_at(addr + 8 + 536 * i, 16))
                data_size = wintypes.DWORD(0)
                p_data = ctypes.c_void_p()
                val_type = ctypes.c_int(0)
                ret = wlanapi.WlanQueryInterface(
                    handle, guid_buf, 7, None,
                    ctypes.byref(data_size), ctypes.byref(p_data), ctypes.byref(val_type)
                )
                if ret == 0 and p_data.value and data_size.value >= 560:
                    try:
                        raw_all = ctypes.string_at(p_data.value, min(int(data_size.value), 2048))
                        # 找到 strProfileName（UTF-16LE 非空字符串）位置，其后紧跟 512 字节 WCHAR[256] 即 dot11Ssid
                        # isState 位于偏移 0（1 = connected）
                        if len(raw_all) >= 4 and int.from_bytes(raw_all[0:4], "little") == 1:
                            # 遍历可能偏移：SSID 的 dwSSIDLength 在 1..32 且后续字节为可打印 SSID
                            for pos in range(4, len(raw_all) - 36, 4):
                                slen = int.from_bytes(raw_all[pos:pos + 4], "little")
                                if 1 <= slen <= 32 and pos + 4 + slen <= len(raw_all):
                                    sbytes = raw_all[pos + 4: pos + 4 + slen]
                                    try:
                                        cand = sbytes.decode("utf-8")
                                    except Exception:
                                        continue
                                    if cand and all(32 <= ord(ch) < 127 or ord(ch) > 127 for ch in cand):
                                        # 进一步验证前方 512 字节是合法 UTF-16LE 字符串区域
                                        pre = raw_all[max(0, pos - 512):pos]
                                        if pre:
                                            try:
                                                pre.decode("utf-16-le")
                                                return cand.strip()
                                            except Exception:
                                                continue
                    finally:
                        wlanapi.WlanFreeMemory(p_data)
            return ""
        finally:
            wlanapi.WlanFreeMemory(p_list)
    finally:
        wlanapi.WlanCloseHandle(handle, None)


def get_ssid():
    try:
        s = get_ssid_wlanapi()
        if s:
            return s
    except Exception:
        pass
    try:
        p = run_cmd(["netsh.exe", "wlan", "show", "interfaces"], timeout=8)
        txt = p.stdout.decode("utf-8", errors="ignore")
        if "SSID" not in txt:
            txt = p.stdout.decode("gbk", errors="ignore")
        if "已连接" not in txt and "connected" not in txt.lower():
            return ""
        m = re.search(r"^\s*SSID\s*:\s*(.+?)\s*$", txt, re.M)
        return m.group(1) if m else ""
    except Exception:
        return ""


def try_reconnect_wifi(expected_ssid, cfg, state):
    """无线网卡未关联任何 Wi-Fi（ssid 探测为空）时，节流发起一次 netsh wlan connect 拉回校园网。

    典型场景：WLAN AutoConfig 的“受限连接自动恢复”（事件 4003）把网卡禁用再启用后，
    Windows 不会自动连回 CAUC-DORM，网卡空挂直到手动连接。
    """
    if not cfg.get("auto_reconnect_wifi", True):
        return False
    cooldown = int(cfg.get("wifi_reconnect_cooldown_sec", 60))
    if time.time() - float(state.get("last_wifi_reconnect_ts", 0)) < cooldown:
        return False
    args = [
        "netsh.exe", "wlan", "connect",
        "name=%s" % expected_ssid,
        "ssid=%s" % expected_ssid,
    ]
    iface = str(cfg.get("wifi_interface") or "").strip()
    if iface:
        args.append("interface=%s" % iface)
    state["last_wifi_reconnect_ts"] = time.time()
    save_state(state)
    try:
        p = run_cmd(args, timeout=12)
        raw = p.stdout or b""
        out = raw.decode("gbk", errors="ignore").strip()
        if not out:
            out = raw.decode("utf-8", errors="ignore").strip()
        tail = " ".join(out.split())
        log("检测到未连接任何 Wi-Fi，已尝试自动回连 %s（exit=%s %s）" % (expected_ssid, p.returncode, tail[:120]))
        return True
    except Exception as e:
        log("自动回连 %s 异常：%r" % (expected_ssid, e))
        return False


def get_wlan_source_ip(portal_host):
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect((portal_host, 80))
        ip = s.getsockname()[0]
        return ip if ip and ip != "0.0.0.0" else ""
    except Exception:
        return ""
    finally:
        s.close()


def is_route_on_wlan(ip):
    ps = (
        "(Get-NetRoute -AddressFamily IPv4 -DestinationPrefix '%s/32' "
        "-ErrorAction SilentlyContinue | Where-Object { $_.InterfaceAlias -match 'WLAN' } "
        "| Measure-Object).Count" % ip
    )
    try:
        p = run_cmd(["powershell.exe", "-NoProfile", "-Command", ps], timeout=15)
        txt = p.stdout.decode("gbk", errors="ignore").strip()
        nums = re.findall(r"\d+", txt)
        if nums:
            return int(nums[-1]) >= 1
        # 查询异常时按有路由处理，避免整轮漏发（发包最多超时几百 ms，无副作用）
        return p.returncode == 0 or not txt
    except Exception:
        return True


def ensure_warp_split_tunnel(target_ips):
    """确保保活目标 IP 在 WARP split tunnel 排除列表中，否则 WARP 的 WFP 会本地拦截直连。"""
    if not os.path.exists(WARP_CLI):
        return
    try:
        p = run_cmd([WARP_CLI, "tunnel", "ip", "list"], timeout=12)
        out = p.stdout.decode("utf-8", errors="ignore")
        for ip in target_ips:
            if re.search(r"^\s*" + re.escape(ip) + r"(/32)?(\s*\(CLI exclude\))?\s*$", out, re.M):
                continue
            r = run_cmd([WARP_CLI, "tunnel", "ip", "add", ip], timeout=12)
            log("已将保活目标 %s 加入 WARP 拆分隧道排除：rc=%s" % (ip, r.returncode))
    except Exception as e:
        log("检查 WARP 拆分隧道排除异常：%r" % (e,))


def build_dns_query(domain):
    tid = random.randint(1, 65535)
    header = struct.pack("!HHHHHH", tid, 0x0100, 1, 0, 0, 0)
    qname = b"".join(
        struct.pack("!B", len(part)) + part.encode("ascii")
        for part in domain.split(".")
    ) + b"\x00"
    return header + qname + struct.pack("!HH", 1, 1)


def send_traffic_for_ip(ip, wlan_ip, do_http=False):
    """向指定校内目标发送 ICMP + UDP(DNS) + HTTP 流量，严格绑定物理 WLAN 源 IP。"""
    sent_bytes = 0
    recv_bytes = 0
    errs = []
    # ICMP：1 个探测包（校内服务器禁 ping 不影响保活）
    try:
        p = run_cmd(
            ["ping.exe", "-S", wlan_ip, "-n", "1", "-l", "64", "-w", "1200", ip],
            timeout=5,
        )
        out = p.stdout.decode("gbk", errors="ignore")
        sent_bytes += 92
        m = re.search(r"已接收\s*=\s*(\d+)|Received\s*=\s*(\d+)", out)
        if m:
            cnt = int(m.group(1) or m.group(2) or 0)
            recv_bytes += cnt * 92
    except Exception as e:
        errs.append("ping:%s" % type(e).__name__)

    # UDP DNS：发 3 个查询收真实应答
    dns_got = 0
    for _ in range(3):
        ds = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            ds.settimeout(1.5)
            ds.bind((wlan_ip, 0))
            ds.sendto(build_dns_query("www.cauc.edu.cn"), (ip, 53))
            sent_bytes += 45
            try:
                data, _ = ds.recvfrom(2048)
                recv_bytes += len(data)
                dns_got += 1
            except Exception:
                pass
        except Exception as e:
            errs.append("udp:%s" % str(e)[:40])
        finally:
            ds.close()
    if dns_got == 0:
        errs.append("%s:dns_noreply" % ip[-6:])

    # HTTP：请求首页获取响应头/重定向体（真实双向 TCP 流量）
    if do_http:
        try:
            deadline = time.time() + 6.0
            s = socket.create_connection((ip, 80), timeout=3, source_address=(wlan_ip, 0))
            try:
                s.sendall(b"GET / HTTP/1.0\r\nHost: www.cauc.edu.cn\r\nUser-Agent: Mozilla/5.0\r\n\r\n")
                buf = b""
                while time.time() < deadline and len(buf) < 16384:
                    s.settimeout(2.0)
                    try:
                        c = s.recv(4096)
                    except Exception:
                        break
                    if not c:
                        break
                    buf += c
                recv_bytes += len(buf)
                sent_bytes += 110
            finally:
                s.close()
        except Exception as e:
            errs.append("%s:http=%s" % (ip[-6:], str(e)[:45] or type(e).__name__))

    return {"sent": sent_bytes, "recv": recv_bytes, "errs": errs}


def query_portal_json(cfg, wlan_ip, path, port=80):
    raw_b = http_get_raw(cfg["portal_host"], port, path, wlan_ip, timeout_total=8.0)
    head, _, body = raw_b.partition(b"\r\n\r\n")
    text = body.decode("gbk", errors="ignore")
    m = re.search(r"\((\{.*\})\)", text, re.S)
    js = m.group(1) if m else text
    if not js.strip().startswith("{"):
        m2 = re.search(r"(\{.*\})", text, re.S)
        if m2:
            js = m2.group(1)
    return json.loads(js)


def snapshot_counters(cfg, wlan_ip):
    d = query_portal_json(
        cfg, wlan_ip, "/drcom/chkstatus?callback=cb&_t=%.3f" % time.time(), port=80
    )
    counters = {}
    for k in ("flow", "actdf", "actuf", "d1", "u1", "d2", "u2", "nd1", "nu1", "nd2", "nu2"):
        try:
            counters[k] = int(d.get(k, 0) or 0)
        except Exception:
            counters[k] = 0
    online = (int(d.get("result", 0)) == 1) and bool(str(d.get("uid", "")).strip())
    snap = {
        "online": online,
        "uid": str(d.get("uid", "")),
        "flow": counters["flow"],
        "actdf": counters["actdf"],
        "actuf": counters["actuf"],
        "online_time": str(d.get("stime", "") or ""),
        "time_long": "",
        "counters": counters,
    }
    try:
        od = query_portal_json(cfg, wlan_ip, "/eportal/portal/online_list", port=801)
        if od.get("list"):
            item = od["list"][0]
            snap["uplink_bytes"] = int(item.get("uplink_bytes", 0))
            snap["downlink_bytes"] = int(item.get("downlink_bytes", 0))
            if item.get("online_time"):
                snap["online_time"] = item.get("online_time", "")
            if item.get("time_long"):
                snap["time_long"] = item.get("time_long", "")
    except Exception:
        pass
    return snap


def run_once_test(target_ip, do_http):
    cfg = load_cfg()
    ssid = get_ssid()
    wlan_ip = get_wlan_source_ip(cfg["portal_host"])
    result = {
        "target": target_ip,
        "ssid": ssid,
        "wlan_ip": wlan_ip,
        "route_on_wlan": is_route_on_wlan(target_ip),
        "traffic_sent": 0,
        "traffic_recv": 0,
    }
    if not wlan_ip:
        result["error"] = "no wlan ip"
        print("RESULT_JSON:" + json.dumps(result))
        return
    before = snapshot_counters(cfg, wlan_ip)
    tr = send_traffic_for_ip(target_ip, wlan_ip, do_http=do_http)
    result["traffic_sent"] = tr["sent"]
    result["traffic_recv"] = tr["recv"]
    time.sleep(2)
    after = snapshot_counters(cfg, wlan_ip)
    result["before"] = before
    result["after"] = after
    deltas = {}
    for k in set(before.get("counters", {}).keys()) | set(after.get("counters", {}).keys()):
        deltas[k] = after.get("counters", {}).get(k, 0) - before.get("counters", {}).get(k, 0)
    result["deltas"] = deltas
    print("RESULT_JSON:" + json.dumps(result, ensure_ascii=False))


def load_state():
    try:
        with open(STATE_PATH, "r", encoding="utf-8-sig") as f:
            return json.load(f)
    except Exception:
        return {}


def save_state(st):
    try:
        with open(STATE_PATH, "w", encoding="utf-8") as f:
            json.dump(st, f, ensure_ascii=False)
    except Exception:
        pass


def sleep_with_heartbeat(seconds, step="sleep"):
    """分段睡眠并周期刷新心跳，保证长间隔保活时看门狗不会误判卡死。"""
    end = time.time() + seconds
    while True:
        rem = end - time.time()
        if rem <= 0:
            return
        heartbeat(step)
        time.sleep(min(20.0, rem))


def is_system_context():
    prof = os.environ.get("USERPROFILE", "")
    return "systemprofile" in prof.lower() or os.environ.get("USERNAME", "").upper() == "SYSTEM"


def run_silent_relogin(autologin_exe, timeout=240):
    """以真实登录用户的交互身份运行 --silent 自动重登。

    凭据文件用用户 DPAPI (CryptProtectData) 加密；守护在 SYSTEM 下直接运行 exe 时
    CryptUnprotectData 找不到用户 Protect 目录而报「系统找不到指定的路径」(exit=3)。
    因此 SYSTEM 下通过一次性计划任务 (LogonType Interactive) 在用户会话中拉起，跑完即注销任务。
    """
    if not is_system_context():
        p = run_cmd([autologin_exe, "--silent"], timeout=timeout, env=user_profile_env())
        return p.returncode, p.stdout.decode("utf-8", errors="ignore")[-300:]

    workdir = os.path.dirname(os.path.abspath(autologin_exe))
    # 编码为 UTF-16LE Base64 传给 powershell -EncodedCommand，彻底规避中文路径与引号转义问题
    ps = r"""
$ErrorActionPreference = 'Stop'
$exe = '__EXE__'
$workdir = '__DIR__'
$tn = 'CAUC_KeepAlive_Relogin_Once'
try {
    Unregister-ScheduledTask -TaskName $tn -Confirm:$false -ErrorAction SilentlyContinue
    $user = '__FALLBACK_USER__'
    if (-not $user) { $user = (Get-CimInstance Win32_ComputerSystem -OperationTimeoutSec 10 -ErrorAction SilentlyContinue).UserName }
    $act = New-ScheduledTaskAction -Execute $exe -Argument '--silent' -WorkingDirectory $workdir
    $trg = New-ScheduledTaskTrigger -Once -At (Get-Date).AddDays(1)
    $pri = New-ScheduledTaskPrincipal -UserId $user -LogonType Interactive -RunLevel Limited
    $set = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -ExecutionTimeLimit (New-TimeSpan -Minutes 5)
    Register-ScheduledTask -TaskName $tn -Action $act -Trigger $trg -Principal $pri -Settings $set -Force | Out-Null
    Start-ScheduledTask -TaskName $tn
    $deadline = (Get-Date).AddSeconds(__TIMEOUT__)
    while ((Get-Date) -lt $deadline) {
        Start-Sleep -Seconds 3
        $st = (Get-ScheduledTask -TaskName $tn -ErrorAction SilentlyContinue).State
        if ($st -ne 'Running') { break }
    }
    $info = Get-ScheduledTask -TaskName $tn | Get-ScheduledTaskInfo
    $rc = $info.LastTaskResult
    Write-Output ("LAST_TASK_RESULT=" + $rc)
    Unregister-ScheduledTask -TaskName $tn -Confirm:$false -ErrorAction SilentlyContinue
    exit 0
} catch {
    Write-Output ("RELOGIN_ERR=" + $_.Exception.Message)
    Unregister-ScheduledTask -TaskName $tn -Confirm:$false -ErrorAction SilentlyContinue
    exit 1
}
""".replace("__EXE__", autologin_exe.replace("'", "''")).replace("__DIR__", workdir.replace("'", "''")).replace("__TIMEOUT__", str(int(timeout)))

    import base64
    # 兜底用户名：从 profile 路径推最后一段
    prof = detect_user_profile()
    fallback_user = os.path.basename(prof.rstrip("\\")) if prof else ""
    ps = ps.replace("__FALLBACK_USER__", fallback_user.replace("'", "''"))
    enc = base64.b64encode(ps.encode("utf-16-le")).decode("ascii")
    p = run_cmd(["powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-EncodedCommand", enc], timeout=timeout + 20)
    out = p.stdout.decode("utf-8", errors="ignore")
    m = re.search(r"LAST_TASK_RESULT=(\d+)", out)
    if m:
        return int(m.group(1)), out[-300:]
    return (p.returncode or 1), out[-300:].strip()


def daemon_loop():
    kernel32 = ctypes.windll.kernel32
    kernel32.CreateMutexW.restype = wintypes.HANDLE
    mutex = kernel32.CreateMutexW(None, False, MUTEX_NAME)
    if not mutex:
        mutex = kernel32.CreateMutexW(None, False, MUTEX_NAME_FALLBACK)
    if kernel32.GetLastError() == 183:  # ERROR_ALREADY_EXISTS
        sys.exit(0)

    with open(PID_PATH, "w") as f:
        f.write(str(os.getpid()))

    cfg = load_cfg()
    log(
        "守护启动 pid=%s，目标=%s，间隔=%ss，自动重登=%s"
        % (os.getpid(), ",".join(cfg["target_ips"]), cfg["interval_sec"], cfg["auto_relogin"])
    )
    ensure_warp_split_tunnel(cfg["target_ips"])
    state = load_state()
    route_cache = {}
    route_cache_ts = 0
    warp_check_ts = time.time()

    try:
        while True:
            loop_start = time.time()
            used = []
            try:
                # 每轮重新读取配置，修改 interval_sec 等参数下一轮自动生效
                cfg = load_cfg()
                http_ips = set(cfg.get("http_ips", []))
                heartbeat("ssid")
                ssid = get_ssid()
                expected_ssid = cfg.get("wifi_ssid", "CAUC-DORM")
                if ssid != expected_ssid:
                    # Wi-Fi 闪断重连或 wlanapi 偶发返回空：3 秒后复查一次再判定，避免误休眠
                    time.sleep(3)
                    ssid2 = get_ssid()
                    if ssid2 == expected_ssid:
                        ssid = ssid2
                    else:
                        ssid = ssid2 if ssid2 else ssid
                        if not ssid:
                            # 未关联任何 Wi-Fi（如 WLAN AutoConfig 受限连接自动恢复重置网卡后空挂）：
                            # 节流自动回连校园网，连上则本轮直接继续保活
                            if try_reconnect_wifi(expected_ssid, cfg, state):
                                time.sleep(6)
                                ssid4 = get_ssid()
                                if ssid4 == expected_ssid:
                                    log("自动回连 %s 成功，立即恢复保活" % expected_ssid)
                                    ssid = ssid4
                                elif ssid4:
                                    ssid = ssid4
                        if ssid != expected_ssid:
                            heartbeat("idle_" + (ssid or "none"))
                            if state.get("last_ssid_note") != ssid or (time.time() - float(state.get("last_ssid_note_ts", 0))) > 900:
                                log("当前未连接到 %s（检测 ssid=%r），20 秒后重试（短轮询防漏保活）" % (expected_ssid, ssid))
                                state["last_ssid_note"] = ssid
                                state["last_ssid_note_ts"] = time.time()
                                save_state(state)
                            sleep_with_heartbeat(20, "sleep_idle")
                            continue

                heartbeat("wlan_ip")
                wlan_ip = get_wlan_source_ip(cfg["portal_host"])
                if not wlan_ip:
                    log("校园网 SSID 已连接，但未获取到 WLAN IPv4，30 秒后重试")
                    sleep_with_heartbeat(30, "no_ip")
                    continue

                # 路由缓存仅缓存 True；False 不缓存超过一轮，防止瞬时查不到路由导致整轮不发包
                need_route_check = (time.time() - route_cache_ts > 600) or (not route_cache) or any(
                    not route_cache.get(ip, False) for ip in cfg["target_ips"]
                )
                if need_route_check:
                    heartbeat("route_check")
                    for ip in cfg["target_ips"]:
                        ok = is_route_on_wlan(ip)
                        if ok:
                            route_cache[ip] = True
                        else:
                            route_cache.pop(ip, None)
                    route_cache_ts = time.time()

                if time.time() - warp_check_ts > 1800:
                    heartbeat("warp_split_check")
                    ensure_warp_split_tunnel(cfg["target_ips"])
                    warp_check_ts = time.time()

                total_s, total_r, used, all_errs = 0, 0, [], []
                for ip in cfg["target_ips"]:
                    if not route_cache.get(ip, False):
                        continue
                    heartbeat("traffic_" + ip)
                    r = send_traffic_for_ip(ip, wlan_ip, do_http=(ip in http_ips))
                    total_s += r["sent"]
                    total_r += r["recv"]
                    used.append(ip)
                    all_errs.extend(r.get("errs", []))

                heartbeat("snapshot")
                online = False
                flow = adf = auf = -1
                ol_time = ""
                t_long = ""
                try:
                    snap = snapshot_counters(cfg, wlan_ip)
                    online = snap["online"]
                    flow, adf, auf = snap["flow"], snap["actdf"], snap["actuf"]
                    ol_time = snap.get("online_time", "")
                    t_long = snap.get("time_long", "")
                except Exception as e:
                    log("状态接口请求异常（下轮继续）：%r" % (e,))

                log(
                    "在线=%s flow=%s actdf=%s actuf=%s 本轮直连发包=%dB/收=%dB 目标=%s 上线时间=%s 在线时长=%ss%s"
                    % (online, flow, adf, auf, total_s, total_r, ",".join(used), ol_time, t_long,
                       (" 详情=" + "; ".join(all_errs)) if (total_r == 0 and all_errs) else "")
                )

                if not online:
                    heartbeat("recheck_offline")
                    time.sleep(8)
                    try:
                        online = snapshot_counters(cfg, wlan_ip)["online"]
                    except Exception:
                        # 状态页抽风不立即判死，再间隔 8 秒确认第三次
                        time.sleep(8)
                        try:
                            online = snapshot_counters(cfg, wlan_ip)["online"]
                        except Exception:
                            online = False

                if not online:
                    last_relogin = float(state.get("last_relogin_ts", 0))
                    elapsed = time.time() - last_relogin
                    cooldown = int(cfg.get("relogin_cooldown_sec", 240))
                    if not cfg.get("auto_relogin", True):
                        log("检测到掉线，但自动重登已关闭，等待手动处理")
                    elif elapsed < cooldown:
                        log("检测到掉线，距上次重登 %.0fs（冷却 %ds），暂不重复重登" % (elapsed, cooldown))
                    elif os.path.exists(cfg["autologin_exe"]):
                        log("检测到掉线，启动静默自动重登（用户交互身份）：%s --silent" % cfg["autologin_exe"])
                        state["last_relogin_ts"] = time.time()
                        save_state(state)
                        try:
                            heartbeat("relogin")
                            rc, raw_tail = run_silent_relogin(cfg["autologin_exe"], timeout=240)
                            tail = raw_tail.replace("\r", " ").replace("\n", " ")
                            log("静默重登结束 exit=%s 尾部输出=%s" % (rc, tail))
                            # 重登后立即复查门户状态，拿到最新上线时间
                            try:
                                s2 = snapshot_counters(cfg, wlan_ip)
                                log("重登后复查 在线=%s 上线时间=%s flow=%s" % (s2["online"], s2.get("online_time", ""), s2.get("flow", -1)))
                            except Exception as e:
                                log("重登后复查状态接口异常：%r" % (e,))
                        except Exception as e:
                            log("静默重登执行异常：%r" % (e,))
                heartbeat("sleep")
            except Exception as e:
                log("主循环异常：%r" % (e,))

            # 若本轮一个保活包都没发出去（如路由暂缺），缩短睡眠时间尽快补发
            base_sleep = int(cfg.get("interval_sec", 120))
            if not used:
                base_sleep = min(base_sleep, 60)
            sleep_s = max(10, base_sleep - (time.time() - loop_start))
            sleep_with_heartbeat(sleep_s, "sleep")
    finally:
        try:
            # 只删除属于自己的 PID 文件，避免旧进程退出时误删新进程 PID 文件
            if os.path.exists(PID_PATH):
                with open(PID_PATH, "r") as f:
                    if f.read().strip() == str(os.getpid()):
                        os.remove(PID_PATH)
        except Exception:
            pass
        if mutex:
            kernel32.CloseHandle(mutex)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--once", action="store_true", help="只执行一次测试并输出 RESULT_JSON")
    ap.add_argument("--target", default="202.113.32.6", help="--once 模式下测试的目标 IP")
    ap.add_argument("--http", action="store_true", help="同时测试 HTTP 下载")
    args = ap.parse_args()
    if args.once:
        run_once_test(args.target, args.http)
    else:
        daemon_loop()


if __name__ == "__main__":
    main()
