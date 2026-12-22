# 前后端契约静态核对：JS 调用 vs Java @JavascriptInterface / action switch / state 字段 / 图标 symbol
# 用法：python newapp/tools/verify-contract.py   （退出码 0 = 全部一致）
import re, sys, pathlib

ROOT = pathlib.Path(__file__).resolve().parents[1]
js = (ROOT / 'assets/www/app.js').read_text(encoding='utf-8')
html = (ROOT / 'assets/www/index.html').read_text(encoding='utf-8')
java = (ROOT / 'java/cn/campusfree/newui/MainActivity.java').read_text(encoding='utf-8')
watch = (ROOT / 'java/cn/campusfree/newui/WatchService.java').read_text(encoding='utf-8')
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
jc = int(re.search(r'setConnectTimeout\((\d+)\)', java).group(1))
jr = int(re.search(r'setReadTimeout\((\d+)\)', java).group(1))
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

print('\n' + ('ALL CONTRACT CHECKS PASS' if ok else 'CONTRACT CHECKS FAILED'))
sys.exit(0 if ok else 1)
