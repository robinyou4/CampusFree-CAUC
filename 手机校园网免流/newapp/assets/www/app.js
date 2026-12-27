(function(){
'use strict';

var CF = window.CF || null;
var $ = function(sel, root){ return (root || document).querySelector(sel); };
var $$ = function(sel, root){ return Array.prototype.slice.call((root || document).querySelectorAll(sel)); };
var esc = function(s){
  return String(s).replace(/[&<>"']/g, function(c){
    return {'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c];
  });
};
var icon = function(name, cls){ return '<svg class="' + (cls || 'ic') + '" aria-hidden="true"><use href="#i-' + name + '"/></svg>'; };
var normSsid = function(s){ return String(s == null ? '' : s).trim(); };
// 连字符变体（‐ ‑ ‒ – — ― − －）折叠为 ASCII '-'，与原生 Prefs.foldSsid 一致
var foldSsid = function(s){ return normSsid(s).replace(/[\u2010-\u2015\u2212\uff0d\u00ad]/g, '-'); };
var sameSsid = function(a, b){ return foldSsid(a).toLowerCase() === foldSsid(b).toLowerCase(); };
// 与原生 NetState.onCampus / Prefs.matches 保持一致：去空白、忽略大小写
var inList = function(ssid, list){
  var t = normSsid(ssid);
  if (!t) return false;
  return (list || []).some(function(x){ return sameSsid(x, t); });
};
var dedupeList = function(arr){
  var out = [];
  (arr || []).forEach(function(x){
    var t = normSsid(x);
    if (!t) return;
    if (out.some(function(e){ return sameSsid(e, t); })) return;
    out.push(t);
  });
  return out;
};
var pad2 = function(n){ return String(n).padStart(2, '0'); };
function nowStamp(){
  var d = new Date();
  return pad2(d.getHours()) + ':' + pad2(d.getMinutes()) + ':' + pad2(d.getSeconds());
}

var LV_NAME = { info:'信息', ok:'完成', warn:'警告', err:'错误' };
var STAGE_NAMES = ['读取网络环境', '请求 Cloudflare trace', '判定免流是否生效'];
var RING_C = 2 * Math.PI * 18;

// ------------------------------------------------------------ 首次使用 usque 参数
var USQUE_FIELDS = [
  { k:'端点选择', v:'自定义（手动输入）' },
  { k:'端点 IPv6', v:'2606:4700:104::2' },
  { k:'端点 IP 偏好', v:'仅 IPv6' }
];
var USQUE_DEFAULTS = '端点 IPv4 162.159.198.2 · 端口 443 · SNI speed.cloudflare.com · 传输协议 自动';

// ------------------------------------------------------------ 引导步骤
var STEPS = [
  {
    n:1, icon:'wifi', title:'连接校园网 Wi-Fi', actionLabel:'打开 WLAN 设置', act:'openWifi',
    why:'先连上名为 CAUC-DORM 的校园网，并在浏览器完成校园网门户认证。',
    tip:''
  },
  {
    n:2, icon:'pin', title:'授予定位权限', actionLabel:'去授权定位', act:'askLocation',
    why:'用于读取当前 Wi-Fi 名称，判断是否在校园网名单内。',
    tip:'已授权仍读不到 Wi-Fi 名称时，请检查系统“位置信息”开关。'
  },
  {
    n:3, icon:'tap', title:'开启无障碍自动点击', actionLabel:'打开无障碍设置', act:'openA11y',
    why:'用于自动点击 usque 的「连接」、MIUI 授权确认页和系统 VPN 弹窗。',
    tip:'小米机型：勿对本应用点「强行停止」，也勿在最近任务里上滑划掉本应用（都会清空无障碍）；失效时到 系统设置 → 无障碍 重新开启。'
  },
  {
    n:4, icon:'pip', title:'允许后台弹出界面', actionLabel:'允许显示在其他应用上层', act:'openOverlay',
    why:'两项都允许后，应用在后台才能直接拉起 usque，不再弹「启动应用」确认页或被系统拦截。',
    tip:'① 点下方按钮允许「显示在其他应用上层」；② 小米机型还需在「应用信息 → 权限 → 后台弹出界面」中允许。'
  },
  {
    n:5, icon:'terminal', title:'首次使用设置向导', actionLabel:'我已按上表设好 usque',
    wizard:true, why:'', tip:''
  },
  {
    n:6, icon:'bolt', title:'打开自动模式', actionLabel:'开启自动模式',
    why:'自动模式开启后，自动连接服务会监听网络变化：连上名单内且带 IPv6 的校园网、而隧道未连接时，自动拉起 usque 并建隧道。',
    tip:'自动连接服务会常驻一条通知；建议把本应用加入电池优化白名单并允许自启动，避免被 MIUI 清理（入口见本页底部）。'
  },
  {
    n:7, icon:'radar', title:'检测并确认免流生效', actionLabel:'立即检测免流状态',
    why:'执行 WARP 检测：同时满足「校园网环境 + WARP 隧道已连接 + trace 返回 warp=on」才判定免流生效；否则会指出卡在哪一环。',
    tip:'判定不通过时，结果卡会直接给出对应操作：连接 usque、重新认证 IPv6 或断开隧道。'
  }
];
var TOTAL_STEPS = STEPS.length;
var STEP_OPEN_TOAST = {
  1:'已打开 WLAN 设置，完成后返回应用',
  2:'请授予定位权限；若已授权请打开系统“位置信息”开关',
  3:'已打开无障碍设置，完成后返回应用',
  4:'已打开“显示在其他应用上层”设置，完成后返回应用'
};

// ------------------------------------------------------------ 状态
var state = {
  tab:'home', step:1,
  env:{ ssid:'', ssidList:[], ipv6:false, vpn:false, usque:false, auto:false },
  flags:{ locPerm:false, locOn:false, a11y:false, a11yBound:false, overlay:false, setupDone:false, watching:false, usque:false },
  logs:[], result:null, detecting:false, detStage:0, connecting:false,
  repairing:false, repairMsg:'', repairSummary:'', repairDone:false, repairOk:false, repairSteps:[],
  ka:{ on:true, running:false, active:false, lastTs:0, lastOk:false, msg:'', portal:-1, nextIn:-1 },
  editingList:false, editList:[], timers:[], toastTimer:null, raw:null
};
var pendingCheck = null, checkStart = 0, checkSeq = 0;
var pendingRepair = null, repairSeq = 0;
var lastSig = '';

function clearTimers(){
  state.timers.forEach(function(id){ clearTimeout(id); });
  state.timers = [];
}
function later(fn, ms){
  var id = setTimeout(fn, ms);
  state.timers.push(id);
  return id;
}
function toast(msg){
  var el = $('#toast');
  el.textContent = msg;
  el.classList.add('show');
  clearTimeout(state.toastTimer);
  state.toastTimer = setTimeout(function(){ el.classList.remove('show'); }, 2300);
}

// ------------------------------------------------------------ 完成度（全部取自真实状态）
function isDone(n){
  var f = state.flags, e = state.env;
  if (n === 1) return !!(e.ssid && inList(e.ssid, e.ssidList));
  if (n === 2) return !!(f.locPerm && f.locOn);
  if (n === 3) return !!f.a11y;
  if (n === 4) return !!f.overlay;
  if (n === 5) return !!f.setupDone;
  if (n === 6) return !!e.auto;
  if (n === 7) return !!(state.result && state.result.status === 'active');
  return false;
}
function doneCount(){
  return STEPS.filter(function(s){ return isDone(s.n); }).length;
}

// 由原生日志文本推断级别（LogBuf 只存一行文本）
function lvOf(m){
  if (/失败|错误|异常|未安装|无法打开|Abort/.test(m)) return 'err';
  if (/未连接|未开启|未授权|未允许|不触发|不在|停止|已关闭|: 关|冷却|警告|无 IPv6|未授予|超时|关闭/.test(m)) return 'warn';
  if (/已|✓|通过|完成|成功|建立|启动|开启|: 开/.test(m)) return 'ok';
  return 'info';
}

  function judge(env){
    var t = env.trace;
    var inListNow = inList(env.ssid, env.ssidList);
    var campus = inListNow && env.ipv6;
    var tunnel = !!env.vpn;
    var probed = !!(t.ok && t.warp === 'on');

    var checks = [
      {
        label:'校园网环境',
        state: campus ? 'ok' : 'fail',
        text: campus
          ? (env.ssid + ' 在名单内 · IPv6 默认路由可用')
          : (!inListNow
              ? ('当前 SSID「' + env.ssid + '」不在校园网名单内')
              : (env.ssid + ' 有 IPv6 路由，但公网不可达'))
      },
      {
        label:'WARP 隧道',
        state: tunnel ? 'ok' : 'fail',
        text: tunnel
          ? '系统 VPN 已接管 · tun0 已建立（外层走校园 IPv6）'
          : '隧道未连接 · 流量仍从物理网卡发出'
      },
      {
        label:'出口验证（Cloudflare trace）',
        state: !t.ok ? 'unknown' : (probed ? 'ok' : 'fail'),
        text: !t.ok
          ? ('请求失败：' + t.error)
          : (probed
              ? ('warp=on · 出口 ' + t.ip + '（' + t.colo + '）')
              : ('warp=' + t.warp + ' · 请求未经过 WARP 出口'))
      }
    ];

    // 1) trace 不可达 → 无法判定
    if (!t.ok) {
      var aUnknown = (env.ipv6)
        ? { text:'有 IPv6 默认路由但公网/隧道不通：点「修复 usque」会直接探测 IPv6 443，并在门户已登录时自动免密绑定 IPv6、重连验证。', action:'repair' }
        : { text:'先连上校园网并完成认证，再回来重新检测。', action:'guide1' };
      return {
        status:'unknown', tone:'unknown', pill:'无法判定', title:'无法判定',
        desc:'检测请求没有拿到结果，暂时无法确认免流是否生效。',
        heroDesc:'检测端点不可达，先排查校园网认证与 IPv6 连通性。',
        checks:checks, advice:aUnknown
      };
    }

    // 2) 出口没经过 WARP（warp != on）
    if (!probed) {
      if (!tunnel) {
        if (campus) {
          return {
            status:'inactive', tone:'bad', pill:'未生效', title:'免流未生效',
            desc:'WARP 隧道尚未建立，流量仍直接从校园网物理网卡发出，未进入免流链路。',
            heroDesc:'WARP 隧道未连接，流量仍走物理网卡。',
            checks:checks,
            advice:{ text:'拉起 usque 并点击「连接」，隧道建立后会自动重新检测。', action:'connect' }
          };
        }
        return {
          status:'inactive', tone:'bad', pill:'未生效', title:'免流未生效',
          desc: inListNow
            ? '当前 Wi-Fi 有 IPv6 路由却不可用，不满足“校园网 IPv6”条件，无法承载免流隧道。'
            : '当前既不在校园网名单内，也没有可用的 WARP 隧道。',
          heroDesc:'当前网络不满足免流条件。',
          checks:checks,
          advice:{ text:'先连接校园网 CAUC-DORM 并完成认证，按引导完成准备后再检测。', action:'guide1' }
        };
      }
      return {
        status:'inactive', tone:'bad', pill:'未生效', title:'免流未生效',
        desc:'系统 VPN 显示已连接，但 Cloudflare 出口没有识别为 WARP，请求未进入 WARP 隧道。',
        heroDesc:'出口不是 WARP，请重连 usque。',
        checks:checks,
        advice:{ text:'VPN 接口存在但出口未走 WARP（残留假隧道或 IPv6 绑定已失效）：点「修复 usque」自动验证并重连。', action:'repair' }
      };
    }

    // 3) warp=on 但系统隧道状态不一致 → 警告
    if (!tunnel) {
      return {
        status:'inconsistent', tone:'warn', pill:'状态不一致', title:'隧道状态不一致',
        desc:'检测请求经过了 WARP 出口，但系统隧道显示未建立——可能有其他代理或残留路由接管了流量。',
        heroDesc:'WARP 响应正常，但系统隧道显示未建立。',
        checks:checks,
        advice:{ text:'打开 usque 重新连接系统 VPN，确认 tun0 建立后再检测。', action:'connect' }
      };
    }

    // 4) warp=on 且隧道在，但不在校园网 IPv6 环境 → 不构成免流
    if (!campus) {
      return {
        status:'offcampus', tone:'warn', pill:'不构成免流', title:'不构成免流',
        desc: inListNow
          ? 'WARP 已开启，但当前 Wi-Fi 缺少可用的 IPv6 默认路由，外层无法走校园 IPv6，不计入校园网免流。'
          : 'WARP 隧道仍开着，但当前不在校园网（SSID 不在名单），流量走的是蜂窝或其他网络，不构成免流。',
        heroDesc:'WARP 已开启，但不在校园网 IPv6 环境。',
        checks:checks,
        advice: inListNow
          ? { text:'切换到有 IPv6 的校园网（CAUC-DORM）并完成认证，再重新检测。', action:'guide1' }
          : { text:'离开校园网时请手动断开 usque，避免继续消耗蜂窝流量。', action:'disconnect' }
      };
    }

    // 5) 三项全部通过 → 生效
    return {
      status:'active', tone:'ok', pill:'已生效', title:'免流已生效',
      desc:'流量经 WARP 隧道从校园 IPv6 发出，公网 IPv4 不经过物理网卡。',
      heroDesc:'外层走校园 IPv6，流量不过物理 IPv4。',
      checks:checks,
      advice:{ text:'链路完整。离开校园网时记得手动断开隧道。', action:null }
    };
  }

// ------------------------------------------------------------ 检测流程（异步等原生 trace 回调）
var RESULT_TOAST = {
  active:'检测通过：免流已生效 ✓',
  inactive:'免流未生效，按建议处理',
  offcampus:'不构成免流，注意流量计费',
  inconsistent:'隧道状态不一致，请重连 usque',
  unknown:'无法判定：检测请求失败'
};

function runCheck(){
  if (state.detecting) return;
  if (!CF) { toast('原生桥不可用'); return; }
  clearTimers();
  state.detecting = true;
  state.detStage = 0;
  state.result = null;
  pendingCheck = 'ck' + (++checkSeq);
  checkStart = Date.now();
  renderAll();
  later(function(){ if (state.detecting) { state.detStage = 1; renderAll(); } }, 430);
  later(function(){ if (state.detecting) { state.detStage = 2; renderAll(); } }, 880);
  CF.check(pendingCheck);
  later(function(){
    if (state.detecting && pendingCheck) {
      pendingCheck = null;
      state.env.trace = { ok:false, error:'请求超时（15s）', warp:'', ip:null, colo:null };
      finishCheck();
    }
  }, 15000);   // 原生侧 connect 5s + read 5s，最多约 10s；前端留 5s 余量兜底
}

window.__cfCheck = function(token, res){
  if (!state.detecting || token !== pendingCheck) return;
  pendingCheck = null;
  var wait = Math.max(0, 780 - (Date.now() - checkStart));
  if (wait > 0) {
    later(function(){
      if (!state.detecting) return;
      state.env.trace = res;
      finishCheck();
    }, wait);
  } else {
    state.env.trace = res;
    finishCheck();
  }
};

function finishCheck(){
  state.detecting = false;
  state.detStage = 0;
  var r = judge(state.env);
  r.at = nowStamp();
  state.result = r;
  renderAll();
  toast(RESULT_TOAST[r.status] || ('判定：' + r.pill));
}

// ------------------------------------------------------------ 状态同步（轮询原生）
function applyState(st){
  var e = state.env;
  e.ssid = st.ssid || '';
  e.ssidList = dedupeList(Array.isArray(st.ssidList) ? st.ssidList : []);
  e.ipv6 = !!st.ipv6;
  e.vpn = !!st.vpn;
  e.auto = !!st.auto;
  e.usque = !!st.usque;
  state.flags = {
    locPerm: !!st.locPerm,
    locOn: st.locOn !== false,
    a11y: !!st.a11y,
    a11yBound: !!st.a11yBound,
    overlay: !!st.overlay,
    setupDone: !!st.setupDone,
    watching: !!st.watching,
    usque: !!st.usque,
    v6Cernet: !!st.v6Cernet
  };
  state.ka = {
    on: !!st.kaOn,
    running: !!st.kaRunning,
    active: !!st.kaActive,
    lastTs: st.kaLastTs || 0,
    lastOk: !!st.kaLastOk,
    msg: st.kaMsg || '',
    portal: typeof st.kaPortal === 'number' ? st.kaPortal : -1,
    nextIn: typeof st.kaNextInSec === 'number' ? st.kaNextInSec : -1
  };
  state.raw = st;
}

function sync(){
  if (!CF) return;
  var st;
  try { st = JSON.parse(CF.state()); } catch(err){ return; }
  if (!st || st.ssid === undefined) return;
  var prevVpn = state.env.vpn;
  applyState(st);

  var lines;
  try { lines = JSON.parse(CF.logs()) || []; } catch(err){ lines = []; }
  state.logs = lines.map(function(l){ return { t: l.t, lv: lvOf(l.m), m: l.m }; });

  var tail = '';
  if (state.logs.length) {
    var a = state.logs[0], b = state.logs[state.logs.length - 1];
    tail = a.t + a.m + b.t + b.m;
  }
  var sig = JSON.stringify([
    state.tab, state.step, state.editingList, state.detecting, state.connecting,
    state.repairing, state.repairMsg, state.repairSummary, state.repairDone, state.repairOk,
    state.repairSteps.map(function(s){ return s.label + ':' + s.state + ':' + s.text; }).join('|'),
    state.env, state.flags, state.ka, state.logs.length, tail,
    state.result ? [state.result.at, state.result.status, state.result.title, state.result.pill] : null
  ]);
  if (sig !== lastSig) {
    lastSig = sig;
    renderAll();
  }
  // 离开/返回应用或 usque 手动连上后，若此前已检测过，自动复检一次
  if (!state.detecting && prevVpn !== state.env.vpn && state.result && state.tab === 'home') {
    runCheck();
  }
}

// ------------------------------------------------------------ 动作
function connectUsque(){
  if (state.connecting || state.repairing) return;
  if (!CF) { toast('原生桥不可用'); return; }
  clearTimers();
  state.connecting = true;
  renderPrimary();
  CF.action('openUsque');
  later(function(){
    state.connecting = false;
    renderPrimary();
    toast('已打开 usque · 点「连接」建立隧道，返回后自动复检');
  }, 900);
}

function disconnectUsque(){
  CF.action('openUsque');
  toast('已打开 usque，请在里面点「断开」');
}

// usque 一键修复：原生侧绑定 Wi-Fi 探测 IPv6 443 → 不通自动免密绑定门户 IPv6 → 清假隧道并自动重连 → 以 warp=on 验收
function repairUsque(){
  if (state.repairing || state.detecting) return;
  if (!CF) { toast('原生桥不可用'); return; }
  clearTimers();
  state.repairing = true;
  state.repairMsg = '开始诊断…';
  state.repairSummary = '';
  state.repairDone = false;
  state.repairOk = false;
  state.repairSteps = [];
  pendingRepair = 'rp' + (++repairSeq);
  renderAll();
  CF.repairUsque(pendingRepair);
  later(function(){
    if (state.repairing && pendingRepair) {
      pendingRepair = null;
      state.repairing = false;
      state.repairDone = true;
      state.repairOk = false;
      state.repairSummary = '修复超时（75 秒）：请查看下方已完成的诊断步骤，或稍后重试';
      renderAll();
      toast('修复超时：请稍后重试');
    }
  }, 75000);   // 原生最长约 17s IPv6 联动 + 6s 假隧道断开 + 30s 重连验证，留足余量
}

// 原生修复进度 / 结果回调：done=false 实时刷新按钮与步骤明细卡片；done=true 收尾并保留明细卡片，成功则自动重新检测
window.__cfRepair = function(token, res){
  if (!state.repairing || token !== pendingRepair || !res) return;
  state.repairSteps = res.steps || [];
  if (!res.done) {
    state.repairMsg = res.msg || '处理中…';
    if (state.tab === 'home') renderPrimary();
    return;
  }
  pendingRepair = null;
  state.repairing = false;
  state.repairMsg = '';
  state.repairDone = true;
  state.repairOk = !!res.ok;
  state.repairSummary = res.msg || '';
  renderAll();
  if (res.ok) later(function(){ runCheck(); }, 500);
};

function toggleAuto(){
  var next = !state.env.auto;
  state.env.auto = next;
  state.flags.watching = next;
  CF.toggleAuto(next);
  renderAll();
  toast(next ? '自动模式已开启' : '自动模式已关闭');
  later(sync, 450);
}

function turnAutoOn(){
  if (state.env.auto) { toast('自动模式已是开启状态'); return; }
  state.env.auto = true;
  state.flags.watching = true;
  CF.toggleAuto(true);
  renderAll();
  toast('自动模式已开启');
  later(sync, 450);
}

function toggleKeepalive(){
  if (!CF) { toast('原生桥不可用'); return; }
  var next = !state.ka.on;
  state.ka.on = next;
  CF.toggleKeepalive(next);
  renderAll();
  toast(next ? '防踢保活已开启 · 每 10 分钟向校内免费服务器发少量报文' : '防踢保活已关闭');
  later(sync, 500);
}

function kaNow(){
  if (!CF) { toast('原生桥不可用'); return; }
  if (!state.ka.on) { toast('请先打开防踢保活开关'); return; }
  CF.keepaliveNow();
  toast('正在执行一次保活（校内免费目标直连）…');
  later(sync, 1800);
  later(sync, 6000);
}

function toggleEditList(){
  state.editingList = !state.editingList;
  if (state.editingList) {
    state.editList = state.env.ssidList.slice();
    renderSsids();
    var inp = $('#ssidInput');
    inp.value = '';
    inp.focus();
  } else {
    state.editList = [];
    renderSsids();
  }
}

function addSsid(){
  var inp = $('#ssidInput');
  var val = normSsid(inp.value);
  if (!val) { toast('请输入 Wi-Fi 名称'); inp.focus(); return false; }
  if (state.editList.some(function(x){ return sameSsid(x, val); })) {
    toast('该 Wi-Fi 已在名单中');
    inp.focus();
    inp.select();
    return false;
  }
  state.editList.push(val);
  inp.value = '';
  renderSsids();
  inp.focus();
  return true;
}

function removeSsid(index){
  if (index < 0 || index >= state.editList.length) return;
  state.editList.splice(index, 1);
  renderSsids();
}

function saveList(){
  // 输入框里尚未点「添加」的名称一并纳入（空值/重复自动忽略）
  var inp = $('#ssidInput');
  if (inp) {
    var pending = normSsid(inp.value);
    if (pending && !state.editList.some(function(x){ return sameSsid(x, pending); })) {
      state.editList.push(pending);
    }
  }
  var list = dedupeList(state.editList);
  if (!list.length) { toast('至少保留一个 SSID'); return; }
  state.env.ssidList = list;
  state.editList = [];
  state.editingList = false;
  CF.saveSsids(JSON.stringify(list));
  renderAll();
  toast('名单已更新，重新检测后按新名单判定');
  later(sync, 350);
}

function copyUsqueParams(){
  CF.wizardCopyParams();
}

function openUsqueFromWizard(){
  CF.action('wizardOpenUsque');
  toast('已打开 usque · 设置 → 高级网络设置');
  later(sync, 600);
}

function finishWizard(){
  if (state.flags.setupDone) return;
  state.flags.setupDone = true;
  CF.wizardDone();
  state.step = 5;
  renderAll();
  toast('已记录。之后连上校园网会自动开启隧道');
  later(sync, 350);
}

function showWizard(){
  state.step = 5;
  renderAll();
  setTab('guide');
  $('#screenScroll').scrollTop = 0;
  toast(state.flags.setupDone ? '首次设置向导已完成' : '已定位到首次设置向导（第 5 步）');
}

function copyLogs(){
  var text = state.logs.map(function(l){ return l.t + ' [' + LV_NAME[l.lv] + '] ' + l.m; }).join('\n');
  CF.copyText(text, '已复制 ' + state.logs.length + ' 条日志');
}

// ------------------------------------------------------------ 渲染：总览
function renderHero(){
  var e = state.env;
  var tone = 'neutral', pill = '待检测', time = '尚未检测',
      title = '等待检测', desc = '验证流量是否经校园 IPv6 隧道发出。',
      orbit = 'radar';

  if (state.detecting) {
    tone = 'detect'; pill = '检测中'; time = '刚刚'; title = '正在检测…';
    desc = ['1 / 3　读取当前网络环境', '2 / 3　请求 Cloudflare trace', '3 / 3　判定免流是否生效'][state.detStage] || '';
  } else if (state.result) {
    var r = state.result;
    tone = r.tone; pill = r.pill; time = '检测于 ' + r.at.slice(0, 5);
    title = r.title; desc = r.heroDesc;
    orbit = r.tone === 'ok' ? 'shield-check' : (r.tone === 'unknown' ? 'question' : 'alert');
  }

  $('#hero').dataset.tone = tone;
  $('#heroPill').textContent = pill;
  $('#heroTime').textContent = time;
  $('#heroTitle').textContent = title;
  $('#heroDesc').textContent = desc;
  $('#orbitUse').setAttribute('href', '#i-' + orbit);

  $('#mSsid').textContent = e.ssid || '—';
  $('#mV6').textContent = e.ipv6 ? '有' : '无';
  $('#mV6').classList.toggle('off', !e.ipv6);
  $('#mVpn').textContent = e.vpn ? '已连接' : '未连接';
  $('#mVpn').classList.toggle('off', !e.vpn);
}

  function renderPrimary(){
    var btn = $('#btnCheck');
    if (state.detecting) {
      btn.disabled = true;
      $('#btnCheckIcon').innerHTML = '<span class="spin"></span>';
      $('#btnCheckText').textContent = '检测中 · ' + (STAGE_NAMES[state.detStage] || '');
    } else {
      btn.disabled = state.connecting || state.repairing;
      $('#btnCheckIcon').innerHTML = icon('radar');
      $('#btnCheckText').textContent = state.result ? '重新检测' : '检测免流状态';
    }
    var ub = $('#btnUsque');
    if (state.connecting) {
      ub.disabled = true;
      ub.innerHTML = '<span class="spin"></span><span>正在拉起 usque…</span>';
    } else {
      ub.disabled = state.detecting || state.repairing;
      ub.innerHTML = icon('pulse') + '<span>打开 usque 并连接</span>';
    }
    var rb = $('#btnRepair');
    if (rb) {
      if (state.repairing) {
        rb.disabled = true;
        rb.innerHTML = '<span class="spin"></span><span>正在修复…</span>';
      } else {
        rb.disabled = state.detecting || state.connecting;
        rb.innerHTML = icon('rotate') + '<span>修复 usque</span>';
      }
    }
    renderRepair();
  }

  function repairCardHTML(){
    var steps = state.repairSteps || [];
    var tone, pill, title, ic;
    if (state.repairing) {
      tone = 'tone-detect'; pill = '修复中'; title = '正在诊断并修复 usque…';
      ic = '<span class="spin-dark"></span>';
    } else if (state.repairOk) {
      tone = 'tone-ok'; pill = '已修复'; title = 'usque 自动修复完成';
      ic = icon('shield-check');
    } else {
      tone = 'tone-warn'; pill = '未全部完成'; title = 'usque 修复报告';
      ic = icon('alert');
    }
    var summary = state.repairing ? state.repairMsg : (state.repairSummary || state.repairMsg);
    var list = steps.map(function(s){
      var cls = s.state === 'ok' ? 'is-ok' : (s.state === 'warn' ? 'is-unk' : (s.state === 'doing' ? 'is-doing' : 'is-fail'));
      var glyph = s.state === 'ok' ? 'check' : (s.state === 'warn' ? 'minus' : (s.state === 'doing' ? 'minus' : 'x'));
      return '<li class="' + cls + '"><span class="ck">' + icon(glyph) + '</span><div><b>' + esc(s.label) + '</b><p>' + esc(s.text) + '</p></div></li>';
    }).join('');
    // 当前 Wi-Fi 不在名单时提供一键加入（只改名单，不影响本次已执行的修复）
    var extra = '';
    if (!state.repairing && state.env.ssid && !inList(state.env.ssid, state.env.ssidList)) {
      extra = '<div class="advice repair-advice"><p>当前 SSID「' + esc(state.env.ssid) + '」不在自动名单内：加入后，以后连上它时自动模式也会帮你拉起免流。</p>' +
        '<button class="adv-btn adv-btn-ghost" type="button" data-repair-act="addSsid">' + icon('wifi') + '<span>把「' + esc(state.env.ssid) + '」加入名单</span></button></div>';
    }
    return '<article class="result ' + tone + ' repair-card">' +
      '<div class="result-head">' +
        '<div class="result-icon">' + ic + '</div>' +
        '<div class="result-title"><small>usque 修复报告</small><h3>' + esc(title) + '</h3></div>' +
        '<span class="pill">' + pill + '</span>' +
      '</div>' +
      (summary ? '<p class="result-desc">' + esc(summary) + '</p>' : '') +
      (list ? '<ul class="checks">' + list + '</ul>' : '') +
      extra +
    '</article>';
  }

  function renderRepair(){
    var host = $('#repairWrap');
    if (!host) return;
    if (!state.repairing && !state.repairDone && !(state.repairSteps && state.repairSteps.length)) { host.innerHTML = ''; return; }
    host.innerHTML = repairCardHTML();
  }

  function detectingHTML(){
    var e = state.env, st = state.detStage;
    var rows = [
      {
        label:'读取网络环境',
        desc: st >= 1
          ? (e.ssid + ' · IPv6 默认路由' + (e.ipv6 ? '可用' : '不可用') + ' · 隧道' + (e.vpn ? '已连接' : '未连接'))
          : '读取当前 SSID、IPv6 默认路由与系统 VPN 状态…'
      },
      {
        label:'请求 Cloudflare trace',
        desc: st >= 2
          ? (e.trace.ok
              ? ('warp=' + e.trace.warp + (e.trace.warp === 'on' ? (' · 出口 ' + e.trace.ip + '（' + e.trace.colo + '）') : ''))
              : ('请求失败：' + e.trace.error))
          : '经隧道访问 cloudflare.com/cdn-cgi/trace…'
      },
      {
        label:'判定免流是否生效',
        desc: st >= 2 ? '综合三个条件，生成结论与建议操作…' : '三项同时满足才算生效；否则指出卡在哪一环'
      }
    ];
    var list = rows.map(function(r, i){
      var s = i < st ? 'done' : (i === st ? 'doing' : 'pending');
      var ck = s === 'done' ? icon('check') : (s === 'doing' ? '<span class="pulse-dot"></span>' : '<span class="idle-dot"></span>');
      var cls = s === 'done' ? 'is-ok' : (s === 'doing' ? 'is-doing' : 'is-pending');
      return '<li class="' + cls + '"><span class="ck">' + ck + '</span><div><b>' + r.label + '</b><p>' + esc(r.desc) + '</p></div></li>';
    }).join('');

    return '<article class="result tone-detect">' +
      '<div class="result-head">' +
        '<div class="result-icon"><span class="spin-dark"></span></div>' +
        '<div class="result-title"><small>免流判定 · 进行中</small><h3>' + (STAGE_NAMES[st] || '检测中') + '…</h3></div>' +
        '<span class="pill">' + (st + 1) + ' / 3</span>' +
      '</div>' +
      '<ul class="checks">' + list + '</ul>' +
    '</article>';
  }

  var ADVICE_LABEL = {
    connect:'打开 usque 并连接',
    reconnect:'重新连接 usque',
    repair:'修复 usque',
    guide1:'查看第 1 步引导',
    disconnect:'断开 usque 隧道'
  };

  function actionIcon(a){
    if (a === 'connect' || a === 'reconnect') return 'pulse';
    if (a === 'repair') return 'rotate';
    if (a === 'disconnect') return 'x';
    if (a === 'guide1') return 'compass';
    return 'arrow-right';
  }

  function resultHTML(r){
    var ic = r.status === 'active' ? 'shield-check'
      : r.status === 'unknown' ? 'question'
      : (r.status === 'inactive' ? 'x' : 'alert');
    var list = r.checks.map(function(c){
      var cls = c.state === 'ok' ? 'is-ok' : (c.state === 'unknown' ? 'is-unk' : 'is-fail');
      var glyph = c.state === 'ok' ? 'check' : (c.state === 'unknown' ? 'minus' : 'x');
      return '<li class="' + cls + '"><span class="ck">' + icon(glyph) + '</span><div><b>' + c.label + '</b><p>' + esc(c.text) + '</p></div></li>';
    }).join('');
  var act = (r.advice && r.advice.action)
      ? '<button class="adv-btn" type="button" data-act="' + r.advice.action + '"' + ((state.connecting || state.repairing) ? ' disabled' : '') + '>' +
          icon(actionIcon(r.advice.action)) + '<span>' + (ADVICE_LABEL[r.advice.action] || '继续') + '</span></button>'
      : '';
    var adv = r.advice
      ? '<div class="advice"><p>' + esc(r.advice.text) + '</p>' + act + '</div>'
      : '';

    return '<article class="result tone-' + r.tone + '">' +
      '<div class="result-head">' +
        '<div class="result-icon">' + icon(ic) + '</div>' +
        '<div class="result-title"><small>免流判定 · ' + esc(r.at.slice(0, 5)) + '</small><h3>' + r.title + '</h3></div>' +
        '<span class="pill">' + r.pill + '</span>' +
      '</div>' +
      '<p class="result-desc">' + esc(r.desc) + '</p>' +
      '<ul class="checks">' + list + '</ul>' +
      adv +
    '</article>';
  }

  function renderResult(){
    var host = $('#resultWrap');
    if (state.detecting) { host.innerHTML = detectingHTML(); return; }
    if (!state.result) { host.innerHTML = ''; return; }
    host.innerHTML = resultHTML(state.result);
  }

  function renderPrep(){
    var count = doneCount();
    var pct = count / TOTAL_STEPS;
    var bar = $('#prepRing');
    bar.style.strokeDasharray = (RING_C * pct).toFixed(1) + ' ' + RING_C.toFixed(1);
    bar.style.stroke = count === TOTAL_STEPS ? '#10B981' : '#2563EB';
    $('#prepNum').textContent = count;
    $('#prepTitle').textContent = count === TOTAL_STEPS ? '准备完成' : '首次使用准备';
    if (count === TOTAL_STEPS) {
      $('#prepSub').textContent = TOTAL_STEPS + ' / ' + TOTAL_STEPS + ' 步已完成 · 免流链路已就绪';
    } else {
      var next = STEPS.filter(function(s){ return !isDone(s.n); })[0];
      $('#prepSub').textContent = count + ' / ' + TOTAL_STEPS + ' 已完成 · 下一步：' + (next ? next.title : '');
    }
  }

  function renderAuto(){
    var on = !!state.env.auto, run = !!state.flags.watching;
    var sw = $('#swAuto');
    sw.classList.toggle('on', on);
    sw.setAttribute('aria-checked', on ? 'true' : 'false');
    $('#autoSub').textContent = on
      ? (run ? '已开启 · 自动连接服务运行中' : '已开启 · 自动连接服务启动中…')
      : '已关闭 · 需手动连接 usque';
  }

  function renderKeepalive(){
    var k = state.ka;
    var sw = $('#swKeepalive');
    if (!sw) return;
    sw.classList.toggle('on', k.on);
    sw.setAttribute('aria-checked', k.on ? 'true' : 'false');
    var btn = $('#btnKaNow');
    if (btn) btn.disabled = !k.on;
    var sub = $('#kaSub');
    if (!k.on) { sub.textContent = '已关闭 · 长时间无 IPv4 流量可能被校园网踢下线'; return; }
    if (!k.active) { sub.textContent = '已开启 · 休眠中（连上名单内校园网自动生效）'; return; }
    if (!k.lastTs) { sub.textContent = '已开启 · 正在执行首次保活…'; return; }
    var d = new Date(k.lastTs);
    var hm = pad2(d.getHours()) + ':' + pad2(d.getMinutes());
    var ptxt = k.portal === 1 ? '门户在线' : (k.portal === 0 ? '门户离线' : (k.lastOk ? '已发包' : '状态未知'));
    var s = '已开启 · 上次 ' + hm + ' ' + ptxt;
    if (k.nextIn >= 0) s += ' · ' + (k.nextIn >= 60 ? Math.max(1, Math.round(k.nextIn / 60)) + ' 分钟后' : (k.nextIn + ' 秒后')) + '再保活';
    sub.textContent = s;
  }

  function renderEditList(){
    var host = $('#ssidEditList');
    if (!host) return;
    if (!state.editList.length) {
      host.innerHTML = '<div class="ssid-empty">暂无条目，在下方输入 Wi-Fi 名称并点「添加」</div>';
      return;
    }
    host.innerHTML = state.editList.map(function(x, i){
      return '<div class="ssid-row">' + icon('wifi') +
        '<span class="ssid-name">' + esc(x) + '</span>' +
        '<button class="ssid-del" type="button" data-del="' + i + '" aria-label="删除 ' + esc(x) + '">' +
          icon('x') + '<span>删除</span></button>' +
        '</div>';
    }).join('');
  }

  function renderSsids(){
    var e = state.env, editing = state.editingList;
    $('#listEdit').hidden = !editing;
    $('#btnEditList').textContent = editing ? '取消' : '编辑';

    var chips = e.ssidList.map(function(x){
      return '<span class="chip">' + icon('wifi') + esc(x) + '</span>';
    });
    if (e.ssid && !inList(e.ssid, e.ssidList)) {
      chips.push('<span class="chip warn">' + icon('alert') + '当前「' + esc(e.ssid) + '」不在名单</span>');
    } else if (e.ssid) {
      chips.push('<span class="chip cur">' + icon('check') + '当前已命中</span>');
    }
    $('#ssidChips').innerHTML = chips.join('');
    if (editing) renderEditList();
  }

  function stepStatus(step){
    var e = state.env, n = step.n, d = isDone(n), f = state.flags;
    var hit = inList(e.ssid, e.ssidList);
    if (n === 1) {
      if (hit) return 'Wi-Fi：' + e.ssid;
      return e.ssid ? ('当前 Wi-Fi：' + e.ssid + '（非校园网）') : '尚未连接校园网 CAUC-DORM';
    }
    if (n === 2) {
      if (d) return '定位权限：已授权 · 系统“位置信息”已开启';
      if (f.locPerm) return '定位权限：已授权 · 请打开系统“位置信息”开关';
      return '定位权限：未授权，无法读取 Wi-Fi 名称';
    }
    if (n === 3) {
      if (!f.a11y) return '无障碍服务：未开启';
      return f.a11yBound ? '无障碍服务：已开启 · 自动点击就绪' : '无障碍服务：已开启 · 等待系统绑定';
    }
    if (n === 4) return d ? '后台弹出界面：已允许' : '后台弹出界面：未允许';
    if (n === 5) return d ? 'usque 参数：已确认（端点自定义 · 仅 IPv6）' : 'usque 参数：待设置（7 项）';
    if (n === 6) {
      if (!d) return '自动模式：关 · 自动连接服务未运行';
      return '自动模式：开 · 自动连接服务' + (f.watching ? '运行中' : '启动中');
    }
    if (state.detecting) return '检测进行中：读取网络环境并请求 trace…';
    if (!state.result) return '尚未检测';
    return '上次判定：' + state.result.pill + '（' + state.result.at.slice(0, 5) + '）';
  }

  function wizardHTML(){
    var rows = USQUE_FIELDS.map(function(f){
      return '<div class="wz-row"><span>' + esc(f.k) + '</span><code>' + esc(f.v) + '</code></div>';
    }).join('');
    var defaults = '<div class="wz-defaults">其余保持默认：' + esc(USQUE_DEFAULTS) + '</div>';
    return '<div class="wz" id="wizardCard">' +
      '<div class="wz-head"><b>首次使用设置向导（只需做一次）</b><span class="wz-badge todo">待设置</span></div>' +
      '<p class="wz-lead">打开 usque，按下面 4 步操作，最后回到本页确认。</p>' +
      '<ol class="wz-steps">' +
        '<li>点「打开 usque」→ 底部「设置」→「高级网络设置」。</li>' +
        '<li>端点选择点「自定义」→ 下方选「手动输入」，按下表修改 3 项：' +
          '<div class="wz-table">' + rows + defaults + '</div>' +
        '</li>' +
        '<li>点底部「应用修改」→ 断开 usque → 重新点「连接」。</li>' +
        '<li>回到本页，点「我已按上表设好 usque」。</li>' +
      '</ol>' +
      '<div class="wz-btns">' +
        '<button class="wz-btn" id="wzCopy" type="button">' + icon('copy') + '<span>复制 usque 参数</span></button>' +
        '<button class="wz-btn primary" id="wzOpen" type="button">' + icon('pulse') + '<span>打开 usque</span></button>' +
      '</div>' +
      '<button class="wz-btn confirm" id="wzDone" type="button">' + icon('shield-check') + '<span>我已按上表设好 usque</span></button>' +
    '</div>';
  }

  function renderGuide(){
    var count = doneCount();
    $('#guideSub').textContent = '按 ' + TOTAL_STEPS + ' 步完成一次配置，之后全程自动';
    $('#guideTotal').textContent = '/ ' + TOTAL_STEPS + ' 已完成';
    $('#guideCount').textContent = count;
    $('#guideBar').style.width = (count / TOTAL_STEPS * 100).toFixed(1) + '%';

    $('#stepper').innerHTML = STEPS.map(function(s, i){
      var d = isDone(s.n), cur = state.step === s.n;
      var line = (i > 0 && isDone(STEPS[i - 1].n)) ? ' line-on' : '';
      return '<button class="snode' + (d ? ' done' : '') + (cur ? ' cur' : '') + line + '" data-step="' + s.n + '" type="button" role="tab" aria-selected="' + cur + '" title="第 ' + s.n + ' 步：' + esc(s.title) + '">' +
        '<span class="snode-dot">' + (d ? icon('check') : s.n) + '</span>' +
      '</button>';
    }).join('');

    var step = STEPS[state.step - 1];
    var d = isDone(step.n);
    var isWz = !!step.wizard;
    var statusCls = d ? 'on' : ((step.n === TOTAL_STEPS && state.detecting) ? 'busy' : '');
    var actIcon = d ? 'check' : (step.n === TOTAL_STEPS ? 'radar' : 'arrow-right');
    var actLabel = (d && step.n === TOTAL_STEPS) ? '重新检测免流状态'
      : (d && step.n === 6) ? '自动模式已开启'
      : step.actionLabel;

    $('#stepHost').innerHTML = '<article class="step-card' + (d ? ' is-done' : '') + (isWz ? ' wz-on' : '') + '" data-step="' + step.n + '">' +
      '<div class="step-top">' +
        '<div class="step-ic">' + icon(step.icon) + '</div>' +
        '<div class="step-heading">' +
          '<span class="step-eyebrow">STEP ' + pad2(step.n) + ' / ' + pad2(TOTAL_STEPS) + '</span>' +
          '<h2>' + step.title + '</h2>' +
        '</div>' +
        '<span class="step-state ' + (d ? 'done' : 'todo') + '">' + (d ? '已完成' : '待完成') + '</span>' +
      '</div>' +
      (step.why ? '<p class="step-why">' + step.why + '</p>' : '') +
      (step.tip ? '<div class="step-tip">' + icon('info') + '<p>' + step.tip + '</p></div>' : '') +
      '<div class="step-status"><span class="sd ' + statusCls + '"></span><span>' + esc(stepStatus(step)) + '</span></div>' +
      (isWz
        ? (d
            ? '<div class="wz-done">' + icon('check') + '<span>已按上表设好 usque</span></div>'
            : wizardHTML())
        : '<button class="step-action' + (d ? ' is-done' : '') + '" id="stepAction" type="button">' + icon(actIcon) + '<span>' + actLabel + '</span></button>') +
    '</article>';

    $('#btnPrev').disabled = state.step === 1;
    $('#btnNextText').textContent = state.step === TOTAL_STEPS
      ? '返回总览'
      : (d ? '下一步' : (isWz ? '已设好，继续' : (step.n === 6 ? '开启自动模式并继续' : '去完成本步')));
  }

  function renderLogs(){
    var box = $('#logBox');
    box.innerHTML = state.logs.length
      ? state.logs.map(function(l){
          return '<div class="log-row">' +
            '<span class="log-t">' + l.t + '</span>' +
            '<span class="log-lv ' + l.lv + '">' + LV_NAME[l.lv] + '</span>' +
            '<span class="log-m">' + esc(l.m) + '</span>' +
          '</div>';
        }).join('')
      : '<div class="log-row"><span class="log-m">暂无日志</span></div>';
    $('#logCount').textContent = state.logs.length + ' 条';
    var running = !!(state.env.auto && state.flags.watching);
    var lmDot = $('#logMetaDot'), lmText = $('#logMetaText');
    if (lmDot) lmDot.classList.toggle('off', !running);
    if (lmText) lmText.textContent = running ? '服务运行中'
      : (state.env.auto ? '服务启动中' : '服务未运行');
    if (state.tab === 'logs') {
      var sc = $('#screenScroll');
      sc.scrollTop = sc.scrollHeight;
    }
  }

  function renderAll(){
    renderHero();
    renderPrimary();
    renderResult();
    renderPrep();
    renderAuto();
    renderKeepalive();
    renderSsids();
    renderGuide();
    renderLogs();
  }

  function setTab(tab){
    state.tab = tab;
    $$('.view').forEach(function(v){ v.classList.toggle('active', v.id === 'view-' + tab); });
    $$('.tab').forEach(function(b){ b.classList.toggle('active', b.dataset.tab === tab); });
    var sc = $('#screenScroll');
    if (tab === 'logs') { renderLogs(); sc.scrollTop = sc.scrollHeight; }
    else {
      if (tab === 'guide') renderGuide();
      sc.scrollTop = 0;
    }
  }

  function goStep(n){
    state.step = Math.max(1, Math.min(TOTAL_STEPS, n));
    renderGuide();
    $('#screenScroll').scrollTop = 0;
  }

// ------------------------------------------------------------ 导航与交互
function onStepAction(){
  var n = state.step;
  if (n === TOTAL_STEPS) { setTab('home'); runCheck(); return; }
  if (n === 6) { turnAutoOn(); return; }
  if (n === 5) return;
  if (!CF) { toast('原生桥不可用'); return; }
  CF.action(STEPS[n - 1].act);
  toast(STEP_OPEN_TOAST[n] || '已打开系统设置，完成后返回应用');
}

function onNext(){
  var n = state.step;
  if (n === TOTAL_STEPS) {
    setTab('home');
    return;
  }
  if (!isDone(n)) {
    if (n === 5) {
      finishWizard();
      if (state.flags.setupDone) {
        state.step = 6;
        renderAll();
        $('#screenScroll').scrollTop = 0;
      }
      return;
    }
    if (n === 6) {
      turnAutoOn();
      state.step = 7;
      renderAll();
      $('#screenScroll').scrollTop = 0;
      return;
    }
    onStepAction();
    return;
  }
  state.step = Math.min(TOTAL_STEPS, n + 1);
  renderAll();
  $('#screenScroll').scrollTop = 0;
}

function onAdviceClick(ev){
  var b = ev.target.closest('[data-act]');
  if (!b || b.disabled) return;
  var act = b.dataset.act;
  if (act === 'connect' || act === 'reconnect') connectUsque();
  else if (act === 'disconnect') disconnectUsque();
  else if (act === 'repair') repairUsque();
  else if (act === 'guide1') { state.step = 1; setTab('guide'); goStep(1); }
}

function bind(){
  $$('.tab').forEach(function(b){
    b.addEventListener('click', function(){ setTab(b.dataset.tab); });
  });
  $('#btnCheck').addEventListener('click', runCheck);
  $('#btnUsque').addEventListener('click', connectUsque);
  $('#btnRepair').addEventListener('click', repairUsque);
  $('#prepCard').addEventListener('click', function(){ setTab('guide'); });
  $('#btnLogTop').addEventListener('click', function(){ setTab('logs'); });
  $('#swAuto').addEventListener('click', toggleAuto);
  $('#swKeepalive').addEventListener('click', toggleKeepalive);
  $('#btnKaNow').addEventListener('click', kaNow);
  $('#btnEditList').addEventListener('click', toggleEditList);
  $('#btnSaveList').addEventListener('click', saveList);
  $('#btnAddSsid').addEventListener('click', addSsid);
  $('#ssidInput').addEventListener('keydown', function(e){ if (e.key === 'Enter') { e.preventDefault(); addSsid(); } });
  $('#ssidEditList').addEventListener('click', function(e){
    var del = e.target.closest('[data-del]');
    if (del) removeSsid(Number(del.dataset.del));
  });
  $('#btnPrev').addEventListener('click', function(){ if (state.step > 1) goStep(state.step - 1); });
  $('#btnNext').addEventListener('click', onNext);
  $('#stepper').addEventListener('click', function(e){
    var n = e.target.closest('[data-step]');
    if (n) goStep(Number(n.dataset.step));
  });
  $('#stepHost').addEventListener('click', function(e){
    if (e.target.closest('#wzCopy')) { copyUsqueParams(); return; }
    if (e.target.closest('#wzOpen')) { openUsqueFromWizard(); return; }
    if (e.target.closest('#wzDone')) { finishWizard(); return; }
    if (e.target.closest('#stepAction')) onStepAction();
  });
  $('#resultWrap').addEventListener('click', onAdviceClick);
  $('#repairWrap').addEventListener('click', function(ev){
    var b = ev.target.closest('[data-repair-act="addSsid"]');
    if (!b || b.disabled || !CF || !state.env.ssid) return;
    var ssid = state.env.ssid;
    var list = dedupeList(state.env.ssidList.concat([ssid]));
    state.env.ssidList = list;
    CF.saveSsids(JSON.stringify(list));
    renderAll();
    later(sync, 350);
    toast('已把「' + ssid + '」加入校园网名单');
  });
  $('#btnBattery').addEventListener('click', function(){ CF.action('openBattery'); });
  $('#btnVpnSet').addEventListener('click', function(){ CF.action('openVpnSettings'); });
  $('#btnWizard').addEventListener('click', showWizard);
  $('#btnCopyLog').addEventListener('click', copyLogs);
}

window.__cfResume = function(){ sync(); };
window.__cfTab = function(tab){
  if (tab === 0) setTab('home');
  else if (tab === 1) setTab('guide');
  else if (tab === 2) setTab('logs');
};
document.addEventListener('visibilitychange', function(){ if (!document.hidden) sync(); });

bind();
sync();
setInterval(sync, 1000);
})();
