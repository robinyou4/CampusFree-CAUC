# 前后端契约静态核对：JS 调用 vs Java @JavascriptInterface / action switch / state 字段 / 图标 symbol
# 用法：python newapp/tools/verify-contract.py   （退出码 0 = 全部一致）
import re, sys, pathlib

ROOT = pathlib.Path(__file__).resolve().parents[1]
js = (ROOT / 'assets/www/app.js').read_text(encoding='utf-8')
html = (ROOT / 'assets/www/index.html').read_text(encoding='utf-8')
java = (ROOT / 'java/cn/campusfree/newui/MainActivity.java').read_text(encoding='utf-8')
watch = (ROOT / 'java/cn/campusfree/newui/WatchService.java').read_text(encoding='utf-8')
netstate = (ROOT / 'java/cn/campusfree/newui/NetState.java').read_text(encoding='utf-8')
a11y_java = (ROOT / 'java/cn/campusfree/newui/AutoClickService.java').read_text(encoding='utf-8')
ok = True
def check(name, cond, detail=''):
    global ok
    print(('PASS ' if cond else 'FAIL ') + name + ('' if cond else ' -> ' + str(detail)))
    if not cond: ok = False

# 1) @JavascriptInterface 方法 vs JS CF.<method>(...)
bridge = set(re.findall(r'@JavascriptInterface\s+public\s+\S+\s+(\w+)\s*\(', java))
js_calls = set(re.findall(r'\bCF\.(\w+)\s*\(', js))
check('bridge methods cover JS CF.* calls', js_calls <= bridge, sorted(js_calls - bridge))
print('     bridge=%s\n     js_calls=%s\n     unused_on_js=%s' % (sorted(bridge), sorted(js_calls), sorted(bridge - js_calls)))

# 2) 原生 action 名称：JS 里 CF.action('x') + STEPS act:'x' vs Java switch case "x"
native_actions = set(re.findall(r"CF\.action\('([^']+)'\)", js)) | set(re.findall(r"act:'([^']+)'", js))
java_cases = set(re.findall(r'case\s+"([^"]+)"\s*:', java))
check('Java doAction handles every native action', native_actions <= java_cases, sorted(native_actions - java_cases))
print('     native_actions=%s  extra_cases=%s' % (sorted(native_actions), sorted(java_cases - native_actions)))

# 2b) advice.action 由前端 onAdviceClick 自行分发（不会传给原生）
advice_actions = set(re.findall(r"action:\s*'([^']+)'", js))
advice_dispatch = set(re.findall(r"act === '([^']+)'", js)) | {'retry'}
check('JS onAdviceClick handles every advice action', advice_actions <= advice_dispatch, sorted(advice_actions - advice_dispatch))
print('     advice_actions=%s  handled=%s' % (sorted(advice_actions), sorted(advice_dispatch)))

# 3) state() 输出字段 vs JS applyState 读取字段
state_block = java[java.index('public String state()'):java.index('public String logs()')]
state_keys = set(re.findall(r'o\.put\("(\w+)"', state_block))
js_state_keys = set(re.findall(r'\bst\.(\w+)', js))
check('state() keys cover JS reads', js_state_keys <= state_keys, sorted(js_state_keys - state_keys))
print('     state_keys=%s\n     js_reads=%s' % (sorted(state_keys), sorted(js_state_keys)))

# 4) logs() 字段 vs JS 读取
check('logs() emits t/m as JS expects', 'o.put("t"' in java and 'o.put("m"' in java and "l.t" in js and "l.m" in js)

# 5) 图标 symbol 覆盖 index.html + app.js 的全部引用
symbols = set(re.findall(r'<symbol id="(i-[a-z-]+)"', html))
refs_html = set(re.findall(r'href="#(i-[a-z-]+)"', html))
names = set(re.findall(r"icon\('([a-z-]+)'", js))          # icon('radar') 等直接调用
names |= set(re.findall(r"icon:'([a-z-]+)'", js))          # STEPS[].icon
TONES = {'ok', 'bad', 'warn', 'unknown', 'inactive', 'active', 'tone', 'detect', 'neutral'}

def ternary_icons(start, end_tok=';'):
    i = js.find(start)
    if i < 0: return set()
    seg = js[i:js.find(end_tok, i)]
    k = seg.find('?')
    if k < 0: return set()
    return set(re.findall(r"'([a-z]+(?:-[a-z]+)*)'", seg[k:])) - TONES

names |= ternary_icons('orbit = r.tone')
names |= ternary_icons('var ic = r.status')
names |= ternary_icons('var glyph = c.state')
names |= ternary_icons('var actIcon =')
m = re.search(r'function actionIcon.*?\n  \}', js, re.S)
if m:
    names |= set(re.findall(r"return '([a-z-]+)'", m.group(0)))
refs_js = {'i-' + x for x in names}
check('index.html <use> refs all defined as symbols', refs_html <= symbols, sorted(refs_html - symbols))
check('app.js icon names all defined as symbols', refs_js <= symbols, sorted(refs_js - symbols))
print('     symbols=%d html_refs=%d js_icon_names=%s' % (len(symbols), len(refs_html), sorted(refs_js)))

# 6) 超时对齐：Java connect+read < JS 兜底
_tdef = re.search(r'return fetchTraceJson\((\d+),\s*(\d+)\)', java)
jc = int(_tdef.group(1)) if _tdef else int(re.search(r'setConnectTimeout\((\d+)\)', java).group(1))
jr = int(_tdef.group(2)) if _tdef else int(re.search(r'setReadTimeout\((\d+)\)', java).group(1))
m = re.search(r'\},\s*(\d+)\);\s*// 原生侧', js)
jt = int(m.group(1)) if m else -1
check('JS check timeout > Java connect+read', jt > jc + jr, (jt, jc, jr))
print('     timeouts ms: java_connect=%d java_read=%d js_fallback=%d' % (jc, jr, jt))

# 7) usque 关键参数两端一致
for needle in ['2606:4700:104::2', '162.159.198.2', 'speed.cloudflare.com', '仅 IPv6', '自定义', '443']:
    check('usque param present: ' + needle, (needle in js) or (needle in java))

# 8) 自动连接服务 / 无障碍状态实现核对
check('watch service running flag exposed', 'public static volatile boolean running' in watch and 'WatchService.running' in state_block)
check('a11y state from system settings first', 'ENABLED_ACCESSIBILITY_SERVICES' in java and 'ACCESSIBILITY_ENABLED' in java and 'a11yEnabled()' in state_block)
check('a11y exact ComponentName match', 'ComponentName.unflattenFromString' in java and 'AutoClickService.class' in java)
check('a11y bound flag exposed', 'o.put("a11yBound", AutoClickService.connected)' in state_block and 'a11yBound' in js)

# 9) 多 WiFi 名单：JSON 数组保存 / 规范化去重 / 前后端一致的匹配口径
prefs = (ROOT / 'java/cn/campusfree/newui/Prefs.java').read_text(encoding='utf-8')
netstate = (ROOT / 'java/cn/campusfree/newui/NetState.java').read_text(encoding='utf-8')
check('JS saves ssid list as JSON array', 'CF.saveSsids(JSON.stringify(list))' in js)
check('Prefs normalizes + dedupes ssids', 'normalizeSsids' in prefs and 'equalsIgnoreCase' in prefs and 'parseSsidsText' in prefs and 'JSONArray' in prefs)
check('Prefs.saveSsids persists normalized list', 'public static List<String> saveSsids' in prefs and 'encodeSsids' in prefs)
check('NetState.onCampus matches any listed ssid via Prefs.matches', 'Prefs.matches(list, ssid)' in netstate)
check('JS ssid match is trimmed + case-insensitive', 'sameSsid' in js and '.toLowerCase()' in js and 'var inList = function' in js)
check('JS list editor has add/delete/save', all(x in html for x in ['id="ssidEditList"', 'id="btnAddSsid"', 'id="btnSaveList"']) and all(x in js for x in ['function addSsid', 'function removeSsid', 'function saveList', 'function renderEditList']))
check('Bridge rejects empty ssid list', 'list.isEmpty()' in state_block or 'list.isEmpty()' in java)
check('dash-variant ssid folding on both sides', 'foldSsid' in prefs and 'foldSsid' in js and 'sameSsid' in js)

# 10) usque 修复按钮：UI 按钮 / JS 修复流程 / 原生诊断链路 / 回调协议
check('repair button exists and is bound', 'id="btnRepair"' in html and "$('#btnRepair').addEventListener('click', repairUsque)" in js)
check('JS repair flow + progress callback', 'function repairUsque' in js and 'window.__cfRepair = function' in js and 'state.repairing' in js and 'CF.repairUsque(' in js)
check('advice action repair dispatched', "action:'repair'" in js and "act === 'repair'" in js and "repair:'修复 usque'" in js)
check('bridge exposes repairUsque on pool', '@JavascriptInterface' in java and 'public void repairUsque(final String token)' in java and 'pool.execute(() -> doRepair(token))' in java)
check('native repair callback matches JS hook', 'window.__cfRepair&&window.__cfRepair(' in java and 'emitRepair(' in java and 'doRepair(' in java)
check('repair probes usque IPv6 endpoint over Wi-Fi socket', 'USQUE_V6_ENDPOINT = "2606:4700:104::2"' in java and 'probeUsqueV6' in java and 'bindSocket' in java and 'TRANSPORT_WIFI' in netstate)
check('repair opens campus portal fallback for unauthenticated account', 'PORTAL_URL = "http://192.168.100.200/"' in java and 'openPortal()' in java)
check('repair HTTP requests bound to Wi-Fi Network (openConnection)', 'net.openConnection(' in java and 'wifi.openConnection' not in java or 'net.openConnection(' in java)
check('repair auto passwordless IPv6 linkage binding (1.htm?mv6=)', '/1.htm?mv6=' in java and 'wifiGlobalIpv6Candidates' in java and 'discoverPortalBase' in java and 'v6ip' in java)
repair_block = java[java.index('private void doRepair('):java.index('private JSONObject fetchTraceJson()')]
check('repair no longer early-returns on bare vpnActive (verifies warp=on)', 'warpOn(' in repair_block and 'fetchTraceJson(' in repair_block and '隧道已连接，无需修复；正在重新检测' not in repair_block)
check('repair succeeds tunnel step only after warp=on verification', 'exit ' not in repair_block and 'if (warpVerified)' in repair_block and 'warp=on' in repair_block)
check('repair does not hard-block non-listed campus SSID', '不满足修复条件' not in repair_block and '本次照常修复 IPv6 与 usque' in repair_block)
check('repair a11y absence does not abort IPv6 portal fix', 'ACTION_ACCESSIBILITY_SETTINGS' in repair_block and 'IPv6 出口已修好' in repair_block)
check('repair uses controlled AutoClickService repair window & disconnect', 'AutoClickService.repairUntil' in java and 'AutoClickService.disconnectRequestUntil' in java and 'inRepairWindow()' in a11y_java and 'DISCONNECT_WORDS' in a11y_java)
check('repair frontend renders persistent step card & addSsid action', 'id="repairWrap"' in html and 'function renderRepair' in js and 'repairCardHTML' in js and 'data-repair-act="addSsid"' in js and 'state.repairDone' in js)
check('repair frontend timeout covers full native budget', '75000' in js)
# 2026-12-24 晚二次加固：假 VPN 必须先断再测 IPv6（否则源地址落到 tun0 的 2606:4700:110:*）
check('repair disconnects broken VPN before probing/binding IPv6',
      '残留隧道清理' in repair_block and repair_block.index('残留隧道清理') < repair_block.index('boolean v6ok = probeUsqueV6(wifi, 3500)'))
cand_block = java[java.index('private void collectWlanV6'):java.index('private boolean hasIpv6DefaultRoute')]
check('IPv6 candidates exclude WARP/VPN 2606:4700 and non-wlan interfaces',
      '2606:4700:' in cand_block and 'startsWith("wlan")' in cand_block and 'NetworkInterface.getNetworkInterfaces()' in cand_block)
probe_block = java[java.index('private boolean probeUsqueV6(Network wifi'):java.index('private String httpGetOnNetwork(')]
check('probe direct fallback skipped while VPN still active', 'if (NetState.vpnActive(this))' in probe_block)
check('repair pauses WatchService auto-launch to avoid tunnel race',
      'WatchService.pausedForRepairUntil' in repair_block and 'pausedForRepairUntil' in watch and 'pausedForRepairUntil = 0' in repair_block)
check('a11y disconnect window never clicks connect', '本次不点连接' in a11y_java)

# 11) 防踢保活（对齐电脑端 campus_keepalive.py）
keepalive = (ROOT / 'java/cn/campusfree/newui/KeepAlive.java').read_text(encoding='utf-8')
boot = (ROOT / 'java/cn/campusfree/newui/BootReceiver.java').read_text(encoding='utf-8')
check('keepalive default on in Prefs', '"keepalive", true' in prefs and 'setKeepalive' in prefs)
check('keepalive campus-only free targets + 10min interval', '202.113.32.6' in keepalive and '202.113.32.50' in keepalive and '600_000L' in keepalive and 'INTERVAL_MS' in keepalive)
check('keepalive binds physical Wi-Fi sockets first', 'wifi.bindSocket(' in keepalive and 'sendDnsOnce' in keepalive and 'httpPort80Once' in keepalive)
check('keepalive sleeps outside listed SSID', 'Prefs.matches(Prefs.ssids(c), ssid)' in keepalive and 'activeNow = false' in keepalive)
check('keepalive checks Dr.COM chkstatus + double-check offline + 240s cooldown alert', '/drcom/chkstatus' in keepalive and '240_000L' in keepalive and 'notifyOffline' in keepalive)
check('keepalive independent from auto switch (service kept alive)', 'on || Prefs.keepalive(MainActivity.this)' in java and 'on || Prefs.auto(MainActivity.this)' in java and 'Prefs.keepalive(context)' in boot)
check('keepalive bridge methods exist and state keys emitted', 'public void toggleKeepalive(final boolean on)' in java and 'public void keepaliveNow()' in java and 'o.put("kaOn"' in state_block and 'o.put("kaActive"' in state_block and 'o.put("kaNextInSec"' in state_block)
check('keepalive UI card, switch and run-now button wired', all(x in html for x in ['id="swKeepalive"', 'id="kaSub"', 'id="btnKaNow"']) and all(x in js for x in ['function toggleKeepalive', 'function kaNow', 'function renderKeepalive', 'CF.toggleKeepalive(next)', 'CF.keepaliveNow()']) and 'renderKeepalive()' in js)

print('\n' + ('ALL CONTRACT CHECKS PASS' if ok else 'CONTRACT CHECKS FAILED'))
sys.exit(0 if ok else 1)
