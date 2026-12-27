// 新版 WebView 前端回归验证：headless Chrome + CDP，桩替换 CF 原生桥。
// 用法：node newapp/tools/verify-ui.mjs   （需本机 Chrome；退出码 0 = 全部 PASS）
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const APP = path.resolve(HERE, '..');
const FILE = 'file:///' + APP.replace(/\\/g, '/') + '/assets/www/index.html';
const SHOTS = path.join(HERE, 'shots');
const CHROME = process.env.CHROME || 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const PORT = 9371;
const prof = path.join(os.tmpdir(), 'cf_verify_profile_' + Date.now());
fs.mkdirSync(SHOTS, { recursive: true });
fs.mkdirSync(prof, { recursive: true });

const STUB = `
window.__stub = { ssid:'CAUC-DORM', ssidList:['CAUC-DORM'], ipv6:true, v6Cernet:true, vpn:false, auto:true, watching:true, usque:true, locPerm:true, locOn:true, a11y:true, a11yBound:true, overlay:true, setupDone:false, kaOn:true, kaRunning:true, kaActive:true, kaLastTs:0, kaLastOk:false, kaMsg:'', kaPortal:-1, kaNextInSec:-1 };
window.__calls = [];
window.__traceMode = 'auto';
window.__repairMode = 'ok';
window.__logs = [
  {t:'02:47:01', m:'自动连接服务已启动'},
  {t:'02:47:02', m:'检测到校园网：ssid=CAUC-DORM ipv6=有 vpn=false campus=true → 拉起 usque'},
  {t:'02:47:03', m:'usque 连接失败：请求超时'}
];
window.CF = {
  state: function(){ var s = window.__stub; return JSON.stringify({ ssid:s.ssid||'', ssidList:s.ssidList, ipv6:s.ipv6, v6Cernet:s.v6Cernet, vpn:s.vpn, auto:s.auto, watching:s.watching, usque:s.usque, locPerm:s.locPerm, locOn:s.locOn, a11y:s.a11y, a11yBound:s.a11yBound, overlay:s.overlay, setupDone:s.setupDone, kaOn:s.kaOn, kaRunning:s.kaRunning, kaActive:s.kaActive, kaLastTs:s.kaLastTs, kaLastOk:s.kaLastOk, kaMsg:s.kaMsg, kaPortal:s.kaPortal, kaNextInSec:s.kaNextInSec }); },
  logs: function(){ return JSON.stringify(window.__logs); },
  action: function(n){ window.__calls.push(['action', n]); },
  toggleAuto: function(on){ window.__calls.push(['toggleAuto', on]); window.__stub.auto = on; window.__stub.watching = on; },
  toggleKeepalive: function(on){ window.__calls.push(['toggleKeepalive', on]); window.__stub.kaOn = on; window.__stub.kaRunning = on; },
  keepaliveNow: function(){ window.__calls.push(['keepaliveNow']); setTimeout(function(){ window.__stub.kaLastTs = Date.now(); window.__stub.kaLastOk = true; window.__stub.kaPortal = 1; window.__stub.kaNextInSec = 599; }, 300); },
  saveSsids: function(raw){ window.__calls.push(['saveSsids', raw]); try { window.__stub.ssidList = JSON.parse(raw); } catch(e){ window.__stub.ssidList = String(raw).split(/\\s*,\\s*/).filter(Boolean); } },
  copyText: function(text, msg){ window.__calls.push(['copyText', msg, text.length]); },
  wizardCopyParams: function(){ window.__calls.push(['wizardCopyParams']); },
  wizardDone: function(){ window.__calls.push(['wizardDone']); window.__stub.setupDone = true; },
  toastMsg: function(m){ window.__calls.push(['toastMsg', m]); },
  repairUsque: function(token){
    window.__calls.push(['repairUsque', token]);
    setTimeout(function(){
      window.__cfRepair(token, { done:false, ok:false, msg:'探测校园网 IPv6 出口…', steps:[{label:'usque 已安装', state:'ok', text:'已安装 usque'}] });
    }, 100);
    setTimeout(function(){
      if (window.__repairMode === 'fail') {
        window.__cfRepair(token, { done:true, ok:false, msg:'校园网 IPv6 出口不通（usque 报 HTTP/3、HTTP/2 均连接失败通常就是这个原因）：已打开校园网登录页，请完成或重新登录，返回后再点一次修复', steps:[{label:'usque 已安装', state:'ok', text:'已安装 usque'}, {label:'IPv6 出口探测', state:'fail', text:'usque IPv6 端点不可达'}] });
      } else {
        window.__stub.vpn = true;
        window.__cfRepair(token, { done:true, ok:true, msg:'修复完成：隧道已建立，正在检测免流状态', steps:[{label:'usque 已安装', state:'ok', text:'已安装 usque'}, {label:'WARP 隧道', state:'ok', text:'隧道已建立'}] });
      }
    }, 900);
  },
  check: function(token){ window.__calls.push(['check', token]); var s = window.__stub, mode = window.__traceMode; var res;
    if (mode === 'fail') res = {ok:false, error:'连接超时（5s）'};
    else if (s.vpn) res = {ok:true, warp:'on', ip:'104.28.240.136', colo:'HKG'};
    else if (mode === 'warp_on_no_vpn') res = {ok:true, warp:'on', ip:'104.28.240.136', colo:'HKG'};
    else res = {ok:true, warp:'off', ip:'1.2.3.4', colo:'HKG'};
    setTimeout(function(){ window.__cfCheck(token, res); }, 180); }
};
`;

const chrome = spawn(CHROME, ['--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check',
  '--remote-debugging-port=' + PORT, '--user-data-dir=' + prof, '--window-size=412,915', 'about:blank'], { stdio: 'ignore' });
const sleep = ms => new Promise(r => setTimeout(r, ms));
const results = {};
const fails = [];
const assert = (name, cond, extra) => {
  results[name] = cond ? 'PASS' : ('FAIL: ' + JSON.stringify(extra));
  if (!cond) fails.push(name);
};

let ws;
try {
  for (let i = 0; i < 80; i++) { try { if ((await fetch(`http://127.0.0.1:${PORT}/json/version`)).ok) break; } catch {} await sleep(200); }
  const tab = await (await fetch(`http://127.0.0.1:${PORT}/json/new?about:blank`, { method: 'PUT' })).json();
  ws = new WebSocket(tab.webSocketDebuggerUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = rej; });
  let seq = 0; const pend = new Map(); const errors = [];
  ws.onmessage = e => {
    const m = JSON.parse(e.data);
    if (m.id && pend.has(m.id)) { const p = pend.get(m.id); pend.delete(m.id); m.error ? p.rej(new Error(JSON.stringify(m.error))) : p.res(m.result); }
    else if (m.method === 'Runtime.exceptionThrown') errors.push(m.params.exceptionDetails.text + ' ' + (m.params.exceptionDetails.exception?.description || ''));
    else if (m.method === 'Log.entryAdded' && m.params.entry.level === 'error') errors.push('LOG ' + m.params.entry.text);
  };
  const send = (method, params = {}) => new Promise((res, rej) => { const id = ++seq; pend.set(id, { res, rej }); ws.send(JSON.stringify({ id, method, params })); });
  const ev = async x => {
    const r = await send('Runtime.evaluate', { expression: x, returnByValue: true, awaitPromise: true });
    if (r.exceptionDetails) throw new Error('EVAL ' + x.slice(0, 90) + ' => ' + JSON.stringify(r.exceptionDetails.exception?.description || r.exceptionDetails.text));
    return r.result.value;
  };
  const shot = async name => {
    const r = await send('Page.captureScreenshot', { format: 'png' });
    fs.writeFileSync(path.join(SHOTS, name + '.png'), Buffer.from(r.data, 'base64'));
  };
  const iconAudit = `(() => {
    const symbols = [...document.querySelectorAll('symbol[id]')].map(s => s.id);
    const uses = [...document.querySelectorAll('use')];
    const unresolved = uses.map(u => (u.getAttribute('href') || u.getAttribute('xlink:href') || '')).filter(h => !h.startsWith('#') || !symbols.includes(h.slice(1)));
    const visible = uses.filter(u => { const r = u.closest('svg').getBoundingClientRect(); return r.width > 0 && r.height > 0; });
    let drawn = 0;
    for (const u of visible) { try { const b = u.getBBox(); if (b.width > 0 && b.height > 0) drawn++; } catch(e){} }
    return { symbols: symbols.length, uses: uses.length, unresolved, visible: visible.length, drawn };
  })()`;

  await send('Runtime.enable'); await send('Page.enable'); await send('Log.enable');
  await send('Page.addScriptToEvaluateOnNewDocument', { source: STUB });
  await send('Emulation.setDeviceMetricsOverride', { width: 412, height: 915, deviceScaleFactor: 2, mobile: true });
  await send('Page.navigate', { url: FILE }); await sleep(900);

  // 1) 图标精灵 + 初始状态
  let ico = await ev(iconAudit);
  results.icons = ico;
  const icoOk = a => a.symbols === 24 && a.uses > 0 && a.unresolved.length === 0 && a.visible > 0 && a.drawn === a.visible;
  assert('01.iconsResolved', icoOk(ico), ico);
  let s = await ev(`(() => { const q = s => document.querySelector(s); return {
    prepNum: q('#prepNum').textContent, prepSub: q('#prepSub').textContent, guideCount: q('#guideCount').textContent,
    stepper: q('#stepper').children.length, autoSub: q('#autoSub').textContent, mSsid: q('#mSsid').textContent, mVpn: q('#mVpn').textContent,
    heroTitle: q('#heroTitle').textContent, heroDesc: q('#heroDesc').textContent, resultEmpty: q('#resultWrap').innerHTML.trim() === '', emptyCard: !!q('.empty-result'), logRows: document.querySelectorAll('.log-row').length,
    ssidHint: q('.list-head span').textContent,
    logLv: [...document.querySelectorAll('.log-row .log-lv')].map(n => n.textContent),
    btnCheck: q('#btnCheckText').textContent, guideSub: q('#guideSub').textContent, total: q('#guideTotal').textContent,
    logMeta: q('#logMetaText').textContent, logDotOff: q('#logMetaDot').classList.contains('off'),
    overflowX: document.documentElement.scrollWidth - window.innerWidth
  }; })()`);
  results.init = s;
  assert('02.initState', s.prepNum === '5' && s.prepSub === '5 / 7 已完成 · 下一步：首次使用设置向导' && s.guideCount === '5' && s.guideSub === '按 7 步完成一次配置，之后全程自动' && s.total === '/ 7 已完成' && s.stepper === 7 && s.autoSub === '已开启 · 自动连接服务运行中' && s.mSsid === 'CAUC-DORM' && s.mVpn === '未连接' && s.heroTitle === '等待检测' && s.heroDesc === '验证流量是否经校园 IPv6 隧道发出。' && s.resultEmpty === true && s.emptyCard === false && s.ssidHint === '仅名单内且 IPv6 可用的校园网会触发自动连接' && s.logRows === 3 && s.logLv.join('|') === '完成|信息|错误' && s.btnCheck === '检测免流状态' && s.logMeta === '服务运行中' && s.logDotOff === false && s.overflowX === 0, s);
  await shot('01_home');

  // 2) 引导第 4 步提示（不含 adb 命令）+ 第 5 步向导
  await ev(`document.querySelector('.tab[data-tab="guide"]').click()`); await sleep(250);
  const stepCopy = {};
  for (const n of [2, 3, 4]) {
    await ev(`document.querySelector('#stepper [data-step="${n}"]').click()`); await sleep(200);
    stepCopy[n] = await ev(`(() => { const q = s => document.querySelector(s); return { why: q('.step-why') ? q('.step-why').textContent.trim() : '', tip: q('.step-tip') ? q('.step-tip').textContent.trim() : '' }; })()`);
  }
  results.stepCopy = stepCopy;
  assert('02b.stepCopyOptimized', stepCopy[2].why === '用于读取当前 Wi-Fi 名称，判断是否在校园网名单内。' && stepCopy[2].tip === '已授权仍读不到 Wi-Fi 名称时，请检查系统“位置信息”开关。' && stepCopy[3].why === '用于自动点击 usque 的「连接」、MIUI 授权确认页和系统 VPN 弹窗。' && stepCopy[3].tip === '小米机型：勿对本应用点「强行停止」，也勿在最近任务里上滑划掉本应用（都会清空无障碍）；失效时到 系统设置 → 无障碍 重新开启。' && stepCopy[4].why === '两项都允许后，应用在后台才能直接拉起 usque，不再弹「启动应用」确认页或被系统拦截。' && stepCopy[4].tip === '① 点下方按钮允许「显示在其他应用上层」；② 小米机型还需在「应用信息 → 权限 → 后台弹出界面」中允许。' && !/adb|appops/i.test(await ev('document.body.innerText')), stepCopy);
  // 2c) 无障碍开关已开但服务尚未绑定 → 步骤 3 显示「等待系统绑定」，绑定后回到「自动点击就绪」
  await ev(`document.querySelector('#stepper [data-step="3"]').click(); window.__stub.a11yBound = false;`); await sleep(1300);
  const a11yWait = await ev(`document.querySelector('.step-status span:last-child').textContent`);
  await ev(`window.__stub.a11yBound = true;`); await sleep(1300);
  const a11yReady = await ev(`document.querySelector('.step-status span:last-child').textContent`);
  results.a11yBoundState = { a11yWait, a11yReady };
  assert('02c.a11yBoundState', a11yWait === '无障碍服务：已开启 · 等待系统绑定' && a11yReady === '无障碍服务：已开启 · 自动点击就绪', results.a11yBoundState);
  await ev(`document.querySelector('#stepper [data-step="5"]').click()`); await sleep(300);
  ico = await ev(iconAudit);
  assert('03.guideStep5Icons', icoOk(ico), ico);
  s = await ev(`(() => { const q = s => document.querySelector(s); return { step: q('.step-eyebrow').textContent, state: q('.step-state').textContent, hasWizard: !!q('#wizardCard'), rows: document.querySelectorAll('.wz-row').length, rowKeys: [...document.querySelectorAll('.wz-row span')].map(x => x.textContent), defaults: q('.wz-defaults') ? q('.wz-defaults').textContent : '', btns: [...document.querySelectorAll('.wz-btn')].map(b => b.textContent.trim()), nextText: q('#btnNextText').textContent, wzBg: getComputedStyle(q('#wizardCard')).backgroundColor }; })()`);
  results.step5 = s;
  assert('04.wizardStep', s.step === 'STEP 05 / 07' && s.state === '待完成' && s.hasWizard && s.rows === 3 && s.rowKeys.join('|') === '端点选择|端点 IPv6|端点 IP 偏好' && ['162.159.198.2', '443', 'speed.cloudflare.com', '自动'].every(t => s.defaults.includes(t)) && s.defaults.startsWith('其余保持默认') && s.btns.join('|') === '复制 usque 参数|打开 usque|我已按上表设好 usque' && s.nextText === '已设好，继续' && s.wzBg === 'rgb(255, 247, 230)', s);
  await shot('02_guide_wizard');

  await ev(`document.querySelector('#wzCopy').click()`); await sleep(120);
  await ev(`document.querySelector('#wzOpen').click()`); await sleep(200);
  let calls = await ev(`window.__calls`);
  assert('05.wizardButtons', calls.some(c => c[0] === 'wizardCopyParams') && calls.some(c => c[0] === 'action' && c[1] === 'wizardOpenUsque'), calls);
  await ev(`document.querySelector('#wzDone').click()`); await sleep(500);
  s = await ev(`(() => { const q = s => document.querySelector(s); return { state: q('.step-state').textContent, strip: q('.wz-done') ? q('.wz-done').textContent.trim() : null, hasWizard: !!q('#wizardCard'), count: q('#guideCount').textContent, nodeDone: q('#stepper [data-step="5"]').classList.contains('done'), toast: q('#toast').textContent, calls: window.__calls.filter(c => c[0] === 'wizardDone').length }; })()`);
  results.wizardDone = s;
  assert('06.wizardDone', s.state === '已完成' && s.strip === '已按上表设好 usque' && s.hasWizard === false && s.count === '6' && s.nodeDone === true && s.toast === '已记录。之后连上校园网会自动开启隧道' && s.calls === 1, s);
  await shot('03_guide_wizard_done');

  // 3) 总览：检测（未连接 → 未生效），拉起 usque，隧道建立自动复检 → 已生效
  await ev(`document.querySelector('.tab[data-tab="home"]').click()`); await sleep(250);
  await ev(`document.querySelector('#btnCheck').click()`); await sleep(1300);
  s = await ev(`(() => { const q = s => document.querySelector(s); return { title: q('.result-title h3') ? q('.result-title h3').textContent : null, pill: q('.result .pill') ? q('.result .pill').textContent : null, advice: q('.advice p') ? q('.advice p').textContent : null, advBtn: q('.adv-btn') ? q('.adv-btn').textContent.trim() : null, prepNum: q('#prepNum').textContent, checks: [...document.querySelectorAll('.result .checks li')].map(li => li.querySelector('p').textContent) }; })()`);
  ico = await ev(iconAudit);
  assert('07.checkInactive', s.title === '免流未生效' && s.pill === '未生效' && s.advBtn === '打开 usque 并连接' && s.prepNum === '6' && s.checks.length === 3 && s.checks[2] === 'warp=off · 请求未经过 WARP 出口' && icoOk(ico), { s, ico });
  await shot('04_home_inactive');

  await ev(`document.querySelector('.adv-btn').click()`); await sleep(1600);
  calls = await ev(`window.__calls.filter(c => c[0] === 'action' && c[1] === 'openUsque').length`);
  assert('08.connectOpensUsque', calls === 1, calls);
  await ev(`window.__stub.vpn = true`); await sleep(3200);
  s = await ev(`(() => { const q = s => document.querySelector(s); return { title: q('.result-title h3') ? q('.result-title h3').textContent : null, pill: q('.result .pill') ? q('.result .pill').textContent : null, advice: q('.advice p') ? q('.advice p').textContent : null, advBtn: !!q('.adv-btn'), prepNum: q('#prepNum').textContent, prepTitle: q('#prepTitle').textContent, guideCount: q('#guideCount').textContent, heroUse: q('#orbitUse').getAttribute('href'), autoSub: q('#autoSub').textContent, checks: [...document.querySelectorAll('.result .checks li')].map(li => li.querySelector('p').textContent), toast: q('#toast').textContent }; })()`);
  results.checkActive = s;
  assert('09.autoRecheckActive', s.title === '免流已生效' && s.pill === '已生效' && s.advice === '链路完整。离开校园网时记得手动断开隧道。' && s.advBtn === false && s.prepNum === '7' && s.prepTitle === '准备完成' && s.guideCount === '7' && s.heroUse === '#i-shield-check' && s.autoSub === '已开启 · 自动连接服务运行中' && s.checks[2].includes('warp=on · 出口 104.28.240.136（HKG）'), s);
  ico = await ev(iconAudit);
  assert('10.activeIcons', icoOk(ico), ico);
  await shot('05_home_active');

  // 4) 自动模式开关 + 日志页 meta 联动 + 第 6 步
  await ev(`document.querySelector('#swAuto').click()`); await sleep(400);
  s = await ev(`({ autoSub: document.querySelector('#autoSub').textContent, logMeta: document.querySelector('#logMetaText').textContent, dotOff: document.querySelector('#logMetaDot').classList.contains('off'), calls: window.__calls.filter(c => c[0] === 'toggleAuto').map(c => c[1]) })`);
  assert('11.autoOff', s.autoSub === '已关闭 · 需手动连接 usque' && s.logMeta === '服务未运行' && s.dotOff === true && s.calls.join() === 'false', s);
  await ev(`document.querySelector('.tab[data-tab="guide"]').click()`); await sleep(250);
  await ev(`document.querySelector('#stepper [data-step="6"]').click()`); await sleep(300);
  s = await ev(`({ state: document.querySelector('.step-state').textContent, nextText: document.querySelector('#btnNextText').textContent, status: document.querySelector('.step-status span:last-child').textContent, count: document.querySelector('#guideCount').textContent })`);
  assert('12.step6Todo', s.state === '待完成' && s.nextText === '开启自动模式并继续' && s.status === '自动模式：关 · 自动连接服务未运行' && s.count === '6', s);
  await ev(`document.querySelector('#btnNext').click()`); await sleep(500);
  s = await ev(`({ step: document.querySelector('.step-eyebrow').textContent, title: document.querySelector('.step-heading h2').textContent, calls: window.__calls.filter(c => c[0] === 'toggleAuto').map(c => c[1]), logMeta: document.querySelector('#logMetaText').textContent })`);
  assert('13.step6NextTurnsOn', s.step === 'STEP 07 / 07' && s.title === '检测并确认免流生效' && s.calls.join() === 'false,true' && s.logMeta === '服务运行中', s);

  // 5) 名单编辑：多条目新增 / 删除 / 去重 / 空名拦截 / 保存
  await ev(`document.querySelector('.tab[data-tab="home"]').click()`); await sleep(250);
  await ev(`document.querySelector('#btnEditList').click()`); await sleep(200);
  s = await ev(`({ rows: [...document.querySelectorAll('#ssidEditList .ssid-row .ssid-name')].map(x => x.textContent), hidden: document.querySelector('#listEdit').hidden, label: document.querySelector('#btnEditList').textContent, toast: '' })`);
  assert('14.ssidEditOpen', s.rows.join('|') === 'CAUC-DORM' && s.hidden === false && s.label === '取消', s);
  await ev(`document.querySelector('#ssidInput').value = '   '; document.querySelector('#btnAddSsid').click()`); await sleep(150);
  s = await ev(`({ rows: document.querySelectorAll('#ssidEditList .ssid-row').length, toast: document.querySelector('#toast').textContent })`);
  assert('14b.ssidEmptyRejected', s.rows === 1 && s.toast === '请输入 Wi-Fi 名称', s);
  await ev(`var i = document.querySelector('#ssidInput'); i.value = ' CAUC-5G '; document.querySelector('#btnAddSsid').click()`); await sleep(150);
  await ev(`var i = document.querySelector('#ssidInput'); i.value = 'CAUC-LIB'; i.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))`); await sleep(150);
  s = await ev(`({ rows: [...document.querySelectorAll('#ssidEditList .ssid-row .ssid-name')].map(x => x.textContent), input: document.querySelector('#ssidInput').value })`);
  assert('14c.ssidAdd', s.rows.join('|') === 'CAUC-DORM|CAUC-5G|CAUC-LIB' && s.input === '', s);
  await shot('01b_home_editlist');
  await ev(`var i = document.querySelector('#ssidInput'); i.value = 'cauc-5g'; document.querySelector('#btnAddSsid').click()`); await sleep(150);
  s = await ev(`({ rows: document.querySelectorAll('#ssidEditList .ssid-row').length, toast: document.querySelector('#toast').textContent })`);
  assert('14d.ssidDupRejected', s.rows === 3 && s.toast === '该 Wi-Fi 已在名单中', s);
  await ev(`document.querySelectorAll('#ssidEditList [data-del]')[2].click()`); await sleep(150);
  s = await ev(`[...document.querySelectorAll('#ssidEditList .ssid-row .ssid-name')].map(x => x.textContent)`);
  assert('14e.ssidDelete', s.join('|') === 'CAUC-DORM|CAUC-5G', s);
  await ev(`document.querySelector('#btnSaveList').click()`); await sleep(400);
  s = await ev(`({ chips: [...document.querySelectorAll('#ssidChips .chip')].map(c => c.textContent), saved: window.__calls.filter(c => c[0] === 'saveSsids').map(c => c[1]), toast: document.querySelector('#toast').textContent, hidden: document.querySelector('#listEdit').hidden, label: document.querySelector('#btnEditList').textContent })`);
  assert('15.ssidSave', s.saved.length === 1 && s.saved[0] === '["CAUC-DORM","CAUC-5G"]' && s.chips.some(c => c.includes('CAUC-5G')) && s.hidden === true && s.label === '编辑', s);

  // 5b) 连接任一已添加 WiFi（含大小写不同）都应命中免流判定
  await ev(`window.__stub.ssid = 'CAUC-5G'; window.__stub.vpn = true; window.__stub.ipv6 = true;`); await sleep(1200);
  await ev(`document.querySelector('#btnCheck').click()`); await sleep(1300);
  s = await ev(`({ title: document.querySelector('.result-title h3').textContent, check0: document.querySelectorAll('.result .checks li p')[0].textContent, mSsid: document.querySelector('#mSsid').textContent, chips: [...document.querySelectorAll('#ssidChips .chip')].map(c => c.textContent) })`);
  assert('15b.ssidMultiMatch', s.title === '免流已生效' && s.check0.includes('CAUC-5G 在名单内') && s.mSsid === 'CAUC-5G' && s.chips.some(c => c.includes('当前已命中')), s);
  await ev(`window.__stub.ssid = 'cauc-5g';`); await sleep(1200);
  await ev(`document.querySelector('#btnCheck').click()`); await sleep(1300);
  s = await ev(`({ title: document.querySelector('.result-title h3').textContent, check0: document.querySelectorAll('.result .checks li p')[0].textContent })`);
  assert('15c.ssidCaseInsensitive', s.title === '免流已生效' && s.check0.includes('cauc-5g 在名单内'), s);
  // 名单里是输入法长横线（– U+2013）时，也应命中真实 SSID（- ASCII 连字符）
  await ev(`window.__stub.ssid = 'CAUC-DORM'; window.__stub.ssidList = ['CAUC\u2013DORM'];`); await sleep(1200);
  await ev(`document.querySelector('#btnCheck').click()`); await sleep(1300);
  s = await ev(`({ title: document.querySelector('.result-title h3').textContent, check0: document.querySelectorAll('.result .checks li p')[0].textContent })`);
  assert('15c2.ssidDashVariant', s.title === '免流已生效' && s.check0.includes('CAUC-DORM 在名单内'), s);
  await ev(`window.__stub.ssid = 'CAUC-DORM'; window.__stub.ssidList = ['CAUC-DORM', 'CAUC-5G'];`); await sleep(1200);

  // 5c) 全部删除后保存应被拦截；取消退出不保存
  await ev(`document.querySelector('#btnEditList').click()`); await sleep(150);
  await ev(`while (document.querySelector('#ssidEditList [data-del]')) document.querySelector('#ssidEditList [data-del]').click()`); await sleep(150);
  await ev(`document.querySelector('#btnSaveList').click()`); await sleep(250);
  s = await ev(`({ toast: document.querySelector('#toast').textContent, saved: window.__calls.filter(c => c[0] === 'saveSsids').length, hidden: document.querySelector('#listEdit').hidden, emptyHint: document.querySelector('#ssidEditList .ssid-empty') ? document.querySelector('#ssidEditList .ssid-empty').textContent : '' })`);
  assert('15d.ssidAllDeletedRejected', s.toast === '至少保留一个 SSID' && s.saved === 1 && s.hidden === false && s.emptyHint.includes('暂无条目'), s);
  await ev(`document.querySelector('#btnEditList').click()`); await sleep(150);

  // 6) 日志页 + 复制
  await ev(`document.querySelector('.tab[data-tab="logs"]').click()`); await sleep(250);
  s = await ev(`({ meta: document.querySelector('.log-meta span').textContent.trim(), rows: document.querySelectorAll('.log-row').length, count: document.querySelector('#logCount').textContent, hasSub: !!document.querySelector('#view-logs .page-head p') })`);
  assert('16.logsTab', s.meta === '服务运行中' && s.rows === 3 && s.count === '3 条' && s.hasSub === false, s);
  await ev(`document.querySelector('#btnCopyLog').click()`); await sleep(250);
  s = await ev(`window.__calls.filter(c => c[0] === 'copyText').pop()`);
  assert('17.copyLogs', s && s[1] === '已复制 3 条日志', s);
  await shot('06_logs');

  // 7) 更多维护入口
  await ev(`document.querySelector('.tab[data-tab="guide"]').click()`); await sleep(250);
  await ev(`document.querySelector('#stepper [data-step="7"]').click()`); await sleep(200);
  await ev(`document.querySelector('#btnBattery').click(); document.querySelector('#btnVpnSet').click(); document.querySelector('#btnWizard').click()`); await sleep(350);
  s = await ev(`({ acts: window.__calls.filter(c => c[0] === 'action').map(c => c[1]).slice(-2), step: document.querySelector('.step-eyebrow').textContent, state: document.querySelector('.step-state').textContent, strip: !!document.querySelector('.wz-done'), toast: document.querySelector('#toast').textContent })`);
  assert('18.moreCard', s.acts.join() === 'openBattery,openVpnSettings' && s.step === 'STEP 05 / 07' && s.state === '已完成' && s.strip && s.toast === '首次设置向导已完成', s);

  // 8) 其余判定分支：无法判定 / 状态不一致 / 不构成免流
  await ev(`document.querySelector('.tab[data-tab="home"]').click()`); await sleep(250);
  await ev(`window.__stub.vpn = false; window.__traceMode = 'fail';`); await sleep(1200);
  await ev(`document.querySelector('#btnCheck').click()`); await sleep(1300);
  s = await ev(`({ title: document.querySelector('#resultWrap .result-title h3').textContent, pill: document.querySelector('#resultWrap .result .pill').textContent, advice: document.querySelector('#resultWrap .advice p').textContent, advBtn: document.querySelector('#resultWrap .adv-btn') ? document.querySelector('#resultWrap .adv-btn').textContent.trim() : false, mainBtn: document.querySelector('#btnCheckText').textContent, heroUse: document.querySelector('#orbitUse').getAttribute('href') })`);
  assert('19.unknown', s.title === '无法判定' && s.pill === '无法判定' && s.advBtn === '修复 usque' && s.mainBtn === '重新检测' && s.advice.includes('修复 usque') && s.advice.includes('免密绑定 IPv6') && s.heroUse === '#i-question', s);

  await ev(`window.__traceMode = 'warp_on_no_vpn'; window.__stub.vpn = false;`); await sleep(1200);
  await ev(`document.querySelector('#btnCheck').click()`); await sleep(1300);
  s = await ev(`({ title: document.querySelector('.result-title h3').textContent, pill: document.querySelector('.result .pill').textContent, adv: document.querySelector('.adv-btn').textContent.trim(), heroUse: document.querySelector('#orbitUse').getAttribute('href') })`);
  assert('20.inconsistent', s.title === '隧道状态不一致' && s.pill === '状态不一致' && s.adv === '打开 usque 并连接' && s.heroUse === '#i-alert', s);

  await ev(`window.__stub.vpn = true; window.__stub.ssid = 'CMCC-5G'; window.__stub.ipv6 = false;`); await sleep(1200);
  await ev(`document.querySelector('#btnCheck').click()`); await sleep(1300);
  s = await ev(`({ title: document.querySelector('.result-title h3').textContent, pill: document.querySelector('.result .pill').textContent, advice: document.querySelector('.advice p').textContent, adv: document.querySelector('.adv-btn').textContent.trim() })`);
  assert('21.offcampus', s.title === '不构成免流' && s.pill === '不构成免流' && s.adv === '断开 usque 隧道', s);
  await ev(`document.querySelector('.adv-btn').click()`); await sleep(300);
  calls = await ev(`window.__calls.filter(c => c[0] === 'action' && c[1] === 'openUsque').length`);
  assert('22.disconnectOpensUsque', calls === 2, calls);
  ico = await ev(iconAudit);
  assert('23.dynamicIconsAfterAllBranches', icoOk(ico), ico);
  await shot('07_home_offcampus');

  // 8b) 步骤 7 底部「返回总览」只切页，不再重复触发检测（检测由卡片主按钮负责）
  let ckBefore = await ev(`window.__calls.filter(c => c[0] === 'check').length`);
  await ev(`window.__cfTab(1)`); await sleep(200);
  await ev(`document.querySelector('#stepper [data-step="7"]').click()`); await sleep(200);
  s = await ev(`({ nextText: document.querySelector('#btnNextText').textContent, actionText: document.querySelector('#stepAction').textContent.trim() })`);
  await ev(`document.querySelector('#btnNext').click()`); await sleep(250);
  let after7 = await ev(`({ tab: document.querySelector('#view-home').classList.contains('active'), checks: window.__calls.filter(c => c[0] === 'check').length })`);
  assert('23b.step7NextOnlyReturns', s.nextText === '返回总览' && after7.tab === true && after7.checks === ckBefore, { s, after7, ckBefore });

  // 9) 原生 onNewIntent → __cfTab 切页（adb 可驱动）
  await ev(`window.__cfTab(1)`); await sleep(200);
  s = await ev(`document.querySelector('#view-guide').classList.contains('active')`);
  await ev(`window.__cfTab(2)`); await sleep(200);
  let s2 = await ev(`document.querySelector('#view-logs').classList.contains('active')`);
  await ev(`window.__cfTab(0)`); await sleep(200);
  let s3 = await ev(`document.querySelector('#view-home').classList.contains('active')`);
  assert('24.cfTabHook', s && s2 && s3, { s, s2, s3 });

  // 10) 窄屏（360）无横向溢出
  await send('Emulation.setDeviceMetricsOverride', { width: 360, height: 800, deviceScaleFactor: 2, mobile: true }); await sleep(300);
  s = await ev(`({ ox: document.documentElement.scrollWidth - window.innerWidth, guideOx: (() => { document.querySelector('.tab[data-tab="guide"]').click(); return document.documentElement.scrollWidth - window.innerWidth; })() })`);
  assert('25.noOverflow360', s.ox === 0 && s.guideOx === 0, s);

  // 11) 修复 usque：点击进入修复中（按钮转圈/主按钮禁用）→ 进度文案刷新 → 成功回调后自动重新检测并生效
  await send('Emulation.setDeviceMetricsOverride', { width: 412, height: 915, deviceScaleFactor: 2, mobile: true }); await sleep(200);
  await ev(`document.querySelector('.tab[data-tab="home"]').click(); window.__stub.vpn=false; window.__stub.ssid='CAUC-DORM'; window.__stub.ssidList=['CAUC-DORM','CAUC-5G']; window.__stub.ipv6=true; window.__traceMode='auto'; window.__repairMode='ok';`);
  // 等 vpn 变化触发的自动复检结束（检测期间修复按钮禁用）
  await sleep(1300);
  for (let i = 0; i < 25; i++) { if (!(await ev(`document.querySelector('#btnRepair').disabled || document.querySelector('#btnCheck').disabled`))) break; await sleep(200); }
  await sleep(150);
  let ckBase = await ev(`window.__calls.filter(c => c[0]==='check').length`);
  await ev(`document.querySelector('#btnRepair').click()`); await sleep(60);
  s = await ev(`({ calls: window.__calls.filter(c => c[0]==='repairUsque').length, disabled: document.querySelector('#btnRepair').disabled, spin: !!document.querySelector('#btnRepair .spin'), checkDisabled: document.querySelector('#btnCheck').disabled, usqueDisabled: document.querySelector('#btnUsque').disabled })`);
  assert('25b.repairRunning', s.calls === 1 && s.disabled === true && s.spin === true && s.checkDisabled === true && s.usqueDisabled === true, s);
  await sleep(260);
  s = await ev(`({ text: document.querySelector('#btnRepair').textContent.trim(), spin: !!document.querySelector('#btnRepair .spin'), card: (document.querySelector('#repairWrap .result-desc') || {}).textContent || '', cardShown: !!document.querySelector('#repairWrap .repair-card') })`);
  assert('25c.repairProgress', s.text === '正在修复…' && s.spin === true && s.cardShown === true && s.card.includes('探测校园网 IPv6 出口'), s);
  ico = await ev(iconAudit);
  assert('25c2.repairIcons', icoOk(ico), ico);
  await sleep(2300);
  s = await ev(`(() => { const q = s => document.querySelector(s); return { btn: q('#btnRepair').textContent.trim(), disabled: q('#btnRepair').disabled, spin: !!q('#btnRepair .spin'), title: q('#resultWrap .result-title h3') ? q('#resultWrap .result-title h3').textContent : null, pill: q('#resultWrap .result .pill') ? q('#resultWrap .result .pill').textContent : null, repairPill: q('#repairWrap .pill') ? q('#repairWrap .pill').textContent : null, repairSteps: document.querySelectorAll('#repairWrap .checks li').length, checks: window.__calls.filter(c => c[0]==='check').length, vpn: window.__stub.vpn }; })()`);
  assert('25d.repairSuccessRecheck', s.btn === '修复 usque' && s.disabled === false && s.spin === false && s.title === '免流已生效' && s.pill === '已生效' && s.repairPill === '已修复' && s.repairSteps >= 2 && s.checks >= ckBase + 1 && s.vpn === true, { s, ckBase });
  await shot('08_home_repair_done');

  // 11b) 失败路径：IPv6 出口不通回调 → 提示引导去门户重新登录，不触发检测，按钮恢复
  await ev(`window.__stub.vpn=false; window.__traceMode='auto'; window.__repairMode='fail';`);
  await sleep(1300);
  for (let i = 0; i < 25; i++) { if (!(await ev(`document.querySelector('#btnRepair').disabled || document.querySelector('#btnCheck').disabled`))) break; await sleep(200); }
  await sleep(150);
  ckBase = await ev(`window.__calls.filter(c => c[0]==='check').length`);
  await ev(`document.querySelector('#btnRepair').click()`); await sleep(1500);
  s = await ev(`(() => { const q = s => document.querySelector(s); return { btn: q('#btnRepair').textContent.trim(), disabled: q('#btnRepair').disabled, toast: q('#toast').textContent, cardText: (q('#repairWrap')||{}).textContent || '', checks: window.__calls.filter(c => c[0]==='check').length }; })()`);
  assert('25e.repairFailNoRecheck', s.btn === '修复 usque' && s.disabled === false && s.cardText.includes('IPv6 出口不通') && s.cardText.includes('登录页') && s.checks === ckBase && s.cardText.includes('IPv6 出口探测'), { s, ckBase });

  // 11c) 非名单 SSID（CAUC-WIFI）：修复卡片显示一键「加入名单」按钮，点击后保存到名单且不溢出
  await ev(`window.__stub.ssid='CAUC-WIFI'; window.__stub.ssidList=['CAUC-DORM']; window.__stub.vpn=false; window.__repairMode='fail'; window.__calls = window.__calls.filter(c => c[0]!=='saveSsids');`);
  await sleep(1300);
  for (let i = 0; i < 25; i++) { if (!(await ev(`document.querySelector('#btnRepair').disabled || document.querySelector('#btnCheck').disabled`))) break; await sleep(200); }
  await ev(`document.querySelector('#btnRepair').click()`); await sleep(1500);
  s = await ev(`(() => { const b = document.querySelector('#repairWrap [data-repair-act="addSsid"]'); if (b) b.click(); return { hadBtn: !!b, saved: window.__calls.filter(c => c[0]==='saveSsids').map(c => JSON.parse(c[1])), listText: document.querySelector('#mSsid').textContent, ox: document.documentElement.scrollWidth - window.innerWidth }; })()`);
  assert('25f.nonListSsidAddFromRepairCard', s.hadBtn === true && s.saved.length === 1 && s.saved[0].includes('CAUC-WIFI') && s.ox === 0, s);

  // 12) 防踢保活：开关切换、立即保活、非名单 SSID 休眠文案、360/412 宽度无横向溢出
  await ev(`window.__stub.ssid='CAUC-DORM'; window.__stub.ssidList=['CAUC-DORM']; window.__stub.kaOn=true; window.__stub.kaActive=true; window.__stub.kaLastTs=0; window.__calls = window.__calls.filter(c => c[0]!=='toggleKeepalive' && c[0]!=='keepaliveNow');`);
  await sleep(1200);
  s = await ev(`(() => { const q = s => document.querySelector(s); return { on: q('#swKeepalive').classList.contains('on'), aria: q('#swKeepalive').getAttribute('aria-checked'), sub: q('#kaSub').textContent, subAuto: q('#autoSub').textContent, ox: document.documentElement.scrollWidth - window.innerWidth }; })()`);
  assert('25g.keepaliveInitialOn', s.on === true && s.aria === 'true' && s.sub.includes('首次保活') && s.subAuto === '已开启 · 自动连接服务运行中' && s.ox === 0, s);
  await ev(`document.querySelector('#swKeepalive').click()`); await sleep(200);
  s = await ev(`({ on: document.querySelector('#swKeepalive').classList.contains('on'), sub: document.querySelector('#kaSub').textContent, disabled: document.querySelector('#btnKaNow').disabled, calls: window.__calls.filter(c => c[0]==='toggleKeepalive').map(c => c[1]) })`);
  assert('25h.keepaliveToggleOff', s.on === false && s.sub.includes('已关闭') && s.disabled === true && s.calls.join(',') === 'false', s);
  await ev(`document.querySelector('#swKeepalive').click()`); await sleep(650);
  await ev(`document.querySelector('#btnKaNow').click()`); await sleep(1500);
  s = await ev(`({ nowCalls: window.__calls.filter(c => c[0]==='keepaliveNow').length, sub: document.querySelector('#kaSub').textContent, ox: document.documentElement.scrollWidth - window.innerWidth })`);
  assert('25i.keepaliveRunNow', s.nowCalls === 1 && s.sub.includes('门户在线') && s.sub.includes('再保活') && s.ox === 0, s);
  await ev(`window.__stub.kaActive=false; window.__stub.ssid='PhoneHotspot';`);
  await sleep(1200);
  s = await ev(`({ sub: document.querySelector('#kaSub').textContent, ox: document.documentElement.scrollWidth - window.innerWidth })`);
  assert('25j.keepaliveSleepOffCampus', s.sub.includes('休眠中') && s.ox === 0, s);

  results.errors = errors;
  assert('26.noRuntimeErrors', errors.length === 0, errors);
  console.log(JSON.stringify(results, null, 1));
  console.log('\n' + (fails.length ? 'FAILED: ' + fails.join(', ') : 'ALL PASS'));
  if (fails.length) process.exitCode = 1;
} finally {
  try { ws && ws.close(); } catch {}
  chrome.kill();
  await sleep(300);
  try { fs.rmSync(prof, { recursive: true, force: true }); } catch {}
}
