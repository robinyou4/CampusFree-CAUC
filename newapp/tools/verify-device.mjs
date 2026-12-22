// 真机/模拟器端到端验证：经 adb forward 连接 WebView DevTools，直接调用真实 CF 桥并检查页面。
// 前置：adb forward tcp:9222 localabstract:webview_devtools_remote_<pid>，然后 node newapp/tools/verify-device.mjs
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const PORT = Number(process.env.CDP_PORT || 9222);
const sleep = ms => new Promise(r => setTimeout(r, ms));
const out = {};

const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
const page = list.find(p => p.type === 'page' && /index\.html/.test(p.url)) || list.find(p => p.type === 'page');
if (!page) throw new Error('no page target: ' + JSON.stringify(list));
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise((res, rej) => { ws.onopen = res; ws.onerror = rej; });
let seq = 0; const pend = new Map();
ws.onmessage = e => {
  const m = JSON.parse(e.data);
  if (m.id && pend.has(m.id)) { const p = pend.get(m.id); pend.delete(m.id); m.error ? p.rej(new Error(JSON.stringify(m.error))) : p.res(m.result); }
};
const send = (method, params = {}) => new Promise((res, rej) => { const id = ++seq; pend.set(id, { res, rej }); ws.send(JSON.stringify({ id, method, params })); });
const ev = async x => {
  const r = await send('Runtime.evaluate', { expression: x, returnByValue: true, awaitPromise: true });
  if (r.exceptionDetails) throw new Error('EVAL ' + r.exceptionDetails.text + ' ' + (r.exceptionDetails.exception?.description || ''));
  return r.result.value;
};

out.page = { title: await ev('document.title'), url: await ev('location.href') };
out.icons = await ev(`(() => {
  const symbols = [...document.querySelectorAll('symbol[id]')].map(s => s.id);
  const uses = [...document.querySelectorAll('use')];
  const unresolved = uses.map(u => u.getAttribute('href') || '').filter(h => !h.startsWith('#') || !symbols.includes(h.slice(1)));
  const vis = uses.filter(u => { const r = u.closest('svg').getBoundingClientRect(); return r.width > 0 && r.height > 0; });
  let drawn = 0; for (const u of vis) { try { const b = u.getBBox(); if (b.width > 0 && b.height > 0) drawn++; } catch(e){} }
  return { symbols: symbols.length, uses: uses.length, visible: vis.length, drawn, unresolved };
})()`);
out.bridge = await ev(`({ keys: Object.keys(window.CF || {}), types: Object.fromEntries(Object.keys(window.CF || {}).map(k => [k, typeof window.CF[k]])) })`);
out.state = JSON.parse(await ev('CF.state()'));
out.logsBefore = JSON.parse(await ev('CF.logs()')).slice(-3);

// 真实点击“检测免流状态”，等原生 trace 回调并完成判定
await ev(`document.querySelector('#btnCheck').click()`);
let stages = [];
for (let i = 0; i < 40; i++) {
  await sleep(400);
  const s = await ev(`({ txt: document.querySelector('#btnCheckText').textContent, title: document.querySelector('.result-title h3') ? document.querySelector('.result-title h3').textContent : '', detecting: !!document.querySelector('.result.tone-detect') })`);
  if (s.detecting && !stages.includes(s.txt)) stages.push(s.txt);
  if (!s.detecting && s.title) break;
}
out.stages = stages;
out.result = await ev(`(() => { const q = s => document.querySelector(s); return {
  title: q('.result-title h3') ? q('.result-title h3').textContent : null,
  pill: q('.result .pill') ? q('.result .pill').textContent : null,
  desc: q('.result-desc') ? q('.result-desc').textContent : null,
  advice: q('.advice p') ? q('.advice p').textContent : null,
  advBtn: q('.adv-btn') ? q('.adv-btn').textContent.trim() : null,
  checks: [...document.querySelectorAll('.result .checks li')].map(li => [li.querySelector('b').textContent, li.querySelector('p').textContent]),
  heroUse: q('#orbitUse').getAttribute('href'),
  heroTitle: q('#heroTitle').textContent,
  prepNum: q('#prepNum').textContent, prepSub: q('#prepSub').textContent,
  btnCheck: q('#btnCheckText').textContent,
  toast: q('#toast').textContent
}; })()`);
out.resultIcons = await ev(`(() => { const uses = [...document.querySelectorAll('#view-home use')]; const unresolved = uses.map(u => u.getAttribute('href')).filter(h => !document.getElementById(h.slice(1))); const vis = uses.filter(u => u.closest('svg').getBoundingClientRect().width > 0); let drawn = 0; for (const u of vis) { try { const b = u.getBBox(); if (b.width > 0 && b.height > 0) drawn++; } catch(e){} } return { uses: uses.length, visible: vis.length, drawn, unresolved }; })()`);
out.logsAfter = JSON.parse(await ev('CF.logs()')).slice(-5);

// 引导页 7 步真实状态文案
out.steps = await ev(`(() => {
  window.__cfTab(1);
  const r = [];
  for (let n = 1; n <= 7; n++) {
    document.querySelector('#stepper [data-step="' + n + '"]').click();
    r.push({ n, title: document.querySelector('.step-heading h2').textContent, state: document.querySelector('.step-state').textContent, status: document.querySelector('.step-status span:last-child').textContent,
      nextText: document.querySelector('#btnNextText') ? document.querySelector('#btnNextText').textContent : '',
      actionText: document.querySelector('#stepAction') ? document.querySelector('#stepAction').textContent.trim() : '',
      why: document.querySelector('.step-why') ? document.querySelector('.step-why').textContent.trim() : '',
      tip: document.querySelector('.step-tip') ? document.querySelector('.step-tip').textContent.trim() : '',
      wzRows: [...document.querySelectorAll('.wz-row')].map(x => x.textContent.trim()),
      wzDefaults: document.querySelector('.wz-defaults') ? document.querySelector('.wz-defaults').textContent.trim() : '' });
  }
  window.__cfTab(0);
  return r;
})()`);
// 临时把 setupDone 置 false（只在页面状态里，不改持久化），采集第 5 步 W2 精简后的参数表与文案，随后恢复
out.wizardPreview = await ev(`(() => {
  let res = null, err = null;
  const origState = CF.state;
  try {
    CF.state = function(){ const o = JSON.parse(origState.call(CF)); o.setupDone = false; return JSON.stringify(o); };
    window.__cfResume();
    window.__cfTab(1);
    document.querySelector('#stepper [data-step="5"]').click();
    res = {
      stepTitle: document.querySelector('.step-heading h2').textContent,
      rows: [...document.querySelectorAll('.wz-row')].map(x => x.textContent.trim()),
      defaults: document.querySelector('.wz-defaults') ? document.querySelector('.wz-defaults').textContent.trim() : '',
      stepWhy: document.querySelector('.step-why') ? document.querySelector('.step-why').textContent.trim() : '',
      copyBtn: document.querySelector('#wzCopy') ? document.querySelector('#wzCopy').textContent.trim() : '',
      btns: [...document.querySelectorAll('#wizardCard .wz-btn')].map(x => x.textContent.trim())
    };
  } catch (e) { err = String(e); }
  try {
    window.__cfTab(0);
    delete CF.state;
    if (CF.state !== origState) CF.state = origState;
    window.__cfResume();
  } catch (e) {}
  return err ? { error: err } : res;
})()`);
// 步骤 7 底部按钮只回总览，不触发检测
out.step7Next = await ev(`(() => {
  window.__cfTab(1);
  document.querySelector('#stepper [data-step="7"]').click();
  const before = { check: document.querySelector('#btnCheckText').textContent, tab: document.querySelector('#view-home').classList.contains('active') };
  document.querySelector('#btnNext').click();
  const after = { check: document.querySelector('#btnCheckText').textContent, tab: document.querySelector('#view-home').classList.contains('active'), detecting: !!document.querySelector('.result.tone-detect') };
  window.__cfTab(0);
  return { before, after };
})()`);
out.logMeta = await ev(`(() => { window.__cfTab(2); const t = document.querySelector('#logMetaText') ? document.querySelector('#logMetaText').textContent : null; const d = document.querySelector('#logMetaDot') ? document.querySelector('#logMetaDot').className : null; window.__cfTab(0); return { text: t, dot: d }; })()`);
out.step4AdbInDom = await ev(`/adb|appops/i.test(document.body.innerText)`);

try {
  const shot = await send('Page.captureScreenshot', { format: 'png' });
  fs.writeFileSync(path.join(HERE, 'shots', 'device_real_check.png'), Buffer.from(shot.data, 'base64'));
  out.screenshot = 'shots/device_real_check.png';
} catch (e) { out.screenshot = 'skipped: ' + e.message; }

console.log(JSON.stringify(out, null, 1));
ws.close();
