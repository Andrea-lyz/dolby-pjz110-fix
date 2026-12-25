'use strict';
// 模块在 KernelSU 里的页面。读状态、改设置都经过 webui.sh，页面自己不碰文件。
const ksu = window.ksu;
const $ = id => document.getElementById(id);

let moduleDir = '/data/adb/modules/dolby_pjz110_fix';
try { moduleDir = JSON.parse(ksu.moduleInfo()).moduleDir || moduleDir; } catch { }

let calls = 0;
// ksu.exec 会卡住整个页面直到命令结束，所以优先用 ksu.spawn（一行一行地回传）。
function exec(command) {
  return new Promise((resolve, reject) => {
    const name = `dolby_${++calls}`;
    const end = (code, out, err) => {
      setTimeout(() => delete window[name], 1000);      // spawn 出错时会报两次
      if (code === 0) resolve(out); else reject(new Error((err || '').trim() || '没有成功，请查看日志'));
    };
    const out = [], err = [];
    const stream = lines => ({ emit: (event, line) => { if (event === 'data') lines.push(line); } });
    try {
      if (ksu.spawn) {
        window[name] = {
          stdout: stream(out), stderr: stream(err),
          emit: (event, code) => { if (event === 'exit') end(code, out.join('\n'), err.join('\n')); },
        };
        ksu.spawn(command, '[]', '{}', name);
      } else {
        window[name] = end;
        ksu.exec(command, '{}', name);
      }
    } catch { delete window[name]; reject(new Error('请在 KernelSU 管理器里打开')); }
  });
}
const script = args => `sh '${moduleDir}/webui.sh' ${args}`;
// 读取的内容编码成一行传回来：行数多时快得多，日志里有什么字符都不怕
async function read(args) {
  const text = await exec(`${script(args)} | base64 -w 0`);
  return new TextDecoder().decode(Uint8Array.from(atob(text.trim()), c => c.charCodeAt(0)));
}

let toastTimer;
function toast(text) {
  $('toast').textContent = text;
  $('toast').classList.add('show');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => $('toast').classList.remove('show'), 3200);
}

function el(tag, props = {}, ...children) {
  const node = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (key in node) node[key] = value; else node.setAttribute(key, value);
  }
  node.append(...children);
  return node;
}

// ---- 应用名和图标 ----
const labels = new Map();
const BLANK = 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 42 42"><path d="M14 16h14a6 6 0 0 1 6 7l-1 4a3 3 0 0 1-5 1l-2-3H16l-2 3a3 3 0 0 1-5-1l-1-4a6 6 0 0 1 6-7z" fill="none" stroke="#a09d92" stroke-width="2"/></svg>');
function readLabels(packages) {
  const missing = packages.filter(p => !labels.has(p));
  if (!missing.length) return;
  try {
    for (const info of JSON.parse(ksu.getPackagesInfo(JSON.stringify(missing)))) {
      if (info.packageName) labels.set(info.packageName, info.appLabel || info.packageName);
    }
  } catch { }
}
const label = p => labels.get(p) || p;
function icon(p) {
  const img = el('img', { alt: '', loading: 'lazy' });
  img.onerror = () => { img.onerror = null; img.src = BLANK; img.className = 'blank'; };
  img.src = `ksu://icon/${p}`;
  return img;
}

// ---- 状态 ----
let state;
const OPLUS = {
  on: '开着',
  module: '已停用。卸载模块会自动恢复；只是在 KernelSU 里停用模块的话，请先在这里打开',
  user: '已停用，不是由本模块停用的',
  none: '系统里没有',
};
function parse(text) {
  const s = { items: [], games: [], dolby: [], active: ['no', ''], mode: ['', '', ''], check: ['', ''] };
  for (const line of text.split('\n')) {
    const [kind, ...rest] = line.split('\t');
    if (kind === 'item') s.items.push({ group: rest[0], level: rest[1], name: rest[2], text: rest[3] });
    else if (kind === 'game') s.games.push({ name: rest[0], status: rest[1] });
    else if (kind === 'dolby') s.dolby.push(rest[0]);
    else if (kind === 'active') s.active = rest;
    else if (kind === 'gamemode') s.mode = rest;
    else if (kind === 'check') s.check = rest;
    else if (kind === 'blocked') s.blocked = rest[0];
    else if (kind === 'version') s.version = rest[0];
    else if (kind === 'oplus' && OPLUS[rest[0]]) {
      s.items.push({
        group: 'feature', level: rest[0] === 'on' ? 'good' : 'off', name: 'OPLUS 音效中心', text: OPLUS[rest[0]],
        set: rest[0] === 'none' ? undefined : 'oplus',      // 右边带开关，拨动时执行的命令
      });
    }
  }
  return s;
}

const row = item => el('div', { className: 'item' }, el('i', { className: item.level }),
  el('div', {}, el('h3', { textContent: item.name }), el('p', { textContent: item.text, className: item.level === 'bad' ? 'bad' : '' })),
  ...(item.set ? [el('input', {
    type: 'checkbox', role: 'switch', checked: item.level === 'good', 'aria-label': item.name,
    onchange() { change(`${item.set} ${this.checked ? 'on' : 'off'}`, `${this.checked ? '已打开' : '已停用'} ${item.name}`); },
  })] : []));

function summary() {
  const [phase, why] = state.active.map(v => (v || '').trim());
  const wrong = state.items.filter(i => i.level === 'bad').length;
  if (phase === 'no') return ['bad', state.blocked ? '保护已触发，本次开机未启用' : `本次开机未启用：${why}`];
  if (phase === 'unstable') return ['bad', `开机检查没通过：${why}`];
  if (wrong) return ['bad', `已生效，有 ${wrong} 项需要留意`];
  if (phase === 'checking') return ['good', '已生效，正在观察稳定性，约 1 分半钟有结论'];
  return ['good', '已生效，一切正常'];
}

function drawStatus() {
  const [level, text] = summary();
  $('dot').className = level;
  $('status').textContent = text;
  $('blocked').hidden = !state.blocked;
  $('blocked-why').textContent = state.blocked || '';
  for (const group of ['run', 'feature']) {
    const items = state.items.filter(i => i.group === group);
    $(`${group}-section`).hidden = !items.length;
    $(group).replaceChildren(...items.map(row));
  }
  $('version').textContent = state.version ? `模块版本 ${state.version}` : '';
}

// ---- 游戏 ----
const TRASH = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h16M9 7V4.5h6V7M6.5 7l.8 12.5h9.4L17.5 7M10.2 11v5M13.8 11v5"/></svg>';
const ready = () => state.mode[0] === '3' && state.mode[1] === '3';

function gameText(status) {
  if (status === 'missing') return ['没有安装，装上后打开这个页面就会放行', false];
  if (status === 'excluded') return ['在 NoMount 里被排除了，看不到本模块，打不开全景声', true];
  if (status === 'saving') return ['正在保存…', false];
  if (!ready()) return ['已在名单里', false];
  return status === 'ok' ? ['已放行', false] : ['没有放行成功，请重启手机', true];
}

function drawGames() {
  const [set, now, why] = state.mode;
  const [level, text] = !set ? ['bad', '读不到状态'] : set === '0' ? ['off', '已在 config.conf 里关闭（ATMOS_GAME=0）']
    : set !== now ? ['bad', `本次开机没有生效。${(why || '').replace(/^ATMOS_GAME \d fail /, '')}`]
    : set === '3' ? ['good', '已生效，由杜比游戏音效渲染']
    : ['good', `已生效（${set} 档），所有游戏都能打开，不看下面的名单`];
  $('game-dot').className = level;
  $('game-status').textContent = text;

  readLabels(state.games.map(g => g.name));
  $('games').replaceChildren(...state.games.map(game => {
    const [note, bad] = gameText(game.status);
    return el('div', { className: 'item game' }, icon(game.name),
      el('div', {}, el('h3', { textContent: label(game.name) }), ...(labels.has(game.name) ? [el('p', { textContent: game.name })] : []),
        el('p', { textContent: note, className: bad ? 'bad' : '' })),
      el('button', {
        className: 'remove', type: 'button', innerHTML: TRASH, 'aria-label': `移除 ${label(game.name)}`,
        onclick() {
          state.games = state.games.filter(g => g !== game);
          drawGames();
          change(`games remove ${game.name}`, `已移除 ${label(game.name)}`);
        },
      }));
  }));
  if (!state.games.length) {
    $('games').append(el('div', { className: 'empty' }, el('p', { textContent: '还没有添加游戏' }),
      el('button', { className: 'primary', type: 'button', textContent: '添加游戏', onclick: openPicker })));
  }

  const [result, time] = state.check;
  const passed = (result || '').startsWith('通过');
  const skipped = !result || result.startsWith('跳过');
  $('check-result').replaceChildren(row({
    level: passed ? 'good' : skipped ? 'off' : 'bad',
    name: passed ? '通过' : !result ? '还没有结果' : skipped ? '跳过' : '没通过',
    text: result ? [result.replace(/^[^：]*：/, ''), time, !passed && !skipped && state.active[0] === 'checking' && '观察结束后会再确认一次'].filter(Boolean).join(' · ') : '每次开机进桌面后自动跑一次',
  }));
}

// ---- 日志 ----
let logText = '';
async function loadLogs() {
  try {
    logText = (await read('logs')).trim();
    // 每份日志以“—— 名称”开头；刷新时保持展开的那几份
    const open = new Set([...document.querySelectorAll('#logs details[open] summary')].map(s => s.textContent));
    $('logs').replaceChildren(...logText.split(/^—— /m).filter(Boolean).map(part => {
      const at = part.indexOf('\n');
      const name = part.slice(0, at);
      return el('details', { open: open.has(name) }, el('summary', { textContent: name }), el('pre', { textContent: part.slice(at + 1).trim() }));
    }));
    $('copy').disabled = false;
  } catch (error) { $('logs').replaceChildren(el('p', { className: 'empty', textContent: error.message })); }
}

function report() {
  const lines = [`模块版本：${state.version}`, `状态：${summary()[1]}`];
  if (state.blocked) lines.push(`保护已触发：${state.blocked}`);
  for (const i of state.items) lines.push(`${i.name}：${i.text}`);
  lines.push(`游戏全景声：${$('game-status').textContent}`);
  for (const g of state.games) lines.push(`  ${g.name}：${gameText(g.status)[0]}`);
  lines.push(`游戏自检：${state.check.filter(Boolean).join(' · ') || '还没有结果'}`);
  return `${lines.join('\n')}\n\n${logText}\n`;
}
async function copy(text) {
  try { await navigator.clipboard.writeText(text); return true; } catch { }
  const box = el('textarea', { value: text });
  document.body.append(box);
  box.select();
  const done = document.execCommand('copy');
  box.remove();
  return done;
}

// ---- 读取和修改 ----
let queue = Promise.resolve();
let waiting = 0, changes = 0;
// 改动一个接一个执行；全部做完再读一次状态，免得旧状态盖掉刚点的
function change(args, done) {
  waiting++;
  changes++;
  queue = queue.then(async () => {
    let ok = true;
    try { await exec(script(args)); if (done) toast(done); } catch (error) { ok = false; toast(error.message); }
    waiting--;
    await load();
    return ok;
  });
  return queue;
}

let loading, synced = '';
function load() {
  if (waiting) return Promise.resolve();
  const before = changes;
  return loading ??= (async () => {
    try {
      const next = parse(await read('state'));
      if (changes !== before) return;      // 读的时候又改过，这份已经旧了
      // 刚稳定时，音频信息小程序和自检的复查正要开始，过一会儿再看
      if (state?.active[0] === 'checking' && next.active[0] === 'stable') setTimeout(load, 12000);
      state = next;
      drawStatus();
      drawGames();
      // 游戏重装后 UID 会变，打开页面时自动补放行；同样的情况只试一次
      const closed = state.games.filter(g => g.status === 'closed').map(g => g.name).join(' ');
      if (ready() && closed && closed !== synced) { synced = closed; setTimeout(() => change('games sync')); }
    } catch (error) {
      $('dot').className = $('game-dot').className = 'bad';
      $('status').textContent = $('game-status').textContent = error.message;
    } finally { loading = undefined; }
  })().then(() => { if (changes !== before) return load(); });
}

// ---- 添加游戏 ----
let installed;
async function readInstalled() {
  if (installed) return;
  let names;
  try { names = JSON.parse(ksu.listPackages('user')); } catch {
    names = (await exec('pm list packages -3')).split('\n').map(l => l.replace('package:', '').trim());
  }
  // 包名会拼进命令，只留和 webui.sh 认的写法一致的
  names = names.filter(n => /^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$/.test(n));
  readLabels(names);
  installed = names.sort((a, b) => label(a).localeCompare(label(b), 'zh-CN'));
}

function drawResults() {
  const query = $('search').value.trim().toLowerCase();
  const found = installed.filter(n => !state.games.some(g => g.name === n) && (label(n).toLowerCase().includes(query) || n.toLowerCase().includes(query)));
  const one = name => el('button', { className: 'result', type: 'button', onclick: () => { closePicker(); addGame(name); } },
    icon(name), el('span', {}, el('b', { textContent: label(name) }), el('small', { textContent: name })));
  const dolby = found.filter(n => state.dolby.includes(n)), others = found.filter(n => !state.dolby.includes(n));
  const nodes = [];
  if (dolby.length) nodes.push(el('p', { className: 'group', textContent: '带杜比全景声插件' }), ...dolby.map(one));
  if (others.length) nodes.push(el('p', { className: 'group', textContent: dolby.length ? '其他应用' : '应用' }), ...others.map(one));
  if (!nodes.length) nodes.push(el('p', { className: 'empty', textContent: '没有找到' }));
  $('results').replaceChildren(...nodes);
}

async function openPicker() {
  if (!state) return;
  $('search').value = '';
  $('results').replaceChildren(el('p', { className: 'empty', textContent: '正在读取应用…' }));
  $('picker').showModal();
  history.pushState({ picker: true }, '');
  await new Promise(done => setTimeout(done, 30));      // 先让弹层画出来
  try { await readInstalled(); drawResults(); } catch (error) { toast(error.message); }
}
function closePicker() { if ($('picker').open) history.back(); }

function addGame(name) {
  state.games.push({ name, status: 'saving' });
  drawGames();
  change(`games add ${name}`, ready() ? `已添加，完全退出 ${label(name)} 再打开即可` : '已保存到名单');
}

// ---- 按钮 ----
const page = () => document.querySelector('.dock [aria-current]').dataset.page;
for (const b of document.querySelectorAll('.dock button')) {
  b.onclick = () => {
    for (const other of document.querySelectorAll('.dock button')) {
      if (other === b) other.setAttribute('aria-current', 'page'); else other.removeAttribute('aria-current');
      $(`page-${other.dataset.page}`).hidden = other !== b;
    }
    document.body.scrollTo(0, 0);
    if (page() === 'logs') loadLogs();
  };
}
$('add').onclick = openPicker;
$('close').onclick = closePicker;
$('search').oninput = () => installed && drawResults();
$('picker').onclick = event => { if (event.target === $('picker')) closePicker(); };
$('picker').oncancel = event => { event.preventDefault(); closePicker(); };
window.addEventListener('popstate', () => $('picker').close());
$('check').onclick = async () => {
  $('check').disabled = true;
  $('check').textContent = '正在自检…';
  await change('check');
  $('check').disabled = false;
  $('check').textContent = '重新自检';
};
$('copy').onclick = async () => { if (state) toast(await copy(report()) ? '已复制' : '没有复制成功，请展开后手动选取'); };
$('unblock').onclick = async () => { if (await change('unblock')) $('restart').hidden = false; };
let armed;
$('reboot').onclick = () => {      // 点两次才重启，免得误触
  if (armed) { exec('svc power reboot || reboot').catch(error => toast(error.message)); return; }
  $('reboot').textContent = '再点一次重启';
  armed = setTimeout(() => { armed = 0; $('reboot').textContent = '重启'; }, 3000);
};

load();
// 开机后还没有结论时，隔几秒再看；平时只在切回页面时刷新
setInterval(() => { if (!document.hidden && state?.active[0] === 'checking') load(); }, 5000);
document.addEventListener('visibilitychange', () => { if (!document.hidden) { load(); if (page() === 'logs') loadLogs(); } });
