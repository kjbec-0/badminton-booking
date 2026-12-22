'use strict';
/* 羽动场馆 · 用户端（零构建静态单页）。接口见 /swagger-ui.html；开发者控制台见 /console.html */

const $app = document.getElementById('app');
const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c]));
const pad = n => String(n).padStart(2, '0');
const hh = h => pad(h) + ':00';
const WEEK = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'];
const fmtDate = d => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const money = v => '¥' + Number(v).toFixed(Number(v) % 1 === 0 ? 0 : 2);
// 演示定位：支持切换城市
const CITIES = {
  nanjing: {key: 'nanjing', label: '南京', lng: 118.784, lat: 32.041, name: '南京 · 新街口（演示定位）'},
  shanghai: {key: 'shanghai', label: '上海', lng: 121.473, lat: 31.230, name: '上海 · 人民广场（演示定位）'}
};
function curCity() {
  const k = localStorage.getItem('bk_city');
  return CITIES[k] || CITIES.nanjing;
}
function setCity(k) {
  if (CITIES[k]) localStorage.setItem('bk_city', k);
}

/* ---------- 登录态 ---------- */
const store = {
  get user() { try { return JSON.parse(localStorage.getItem('bk_user') || 'null'); } catch (e) { return null; } },
  set user(u) { u ? localStorage.setItem('bk_user', JSON.stringify(u)) : localStorage.removeItem('bk_user'); }
};

async function api(method, url, body) {
  const headers = {};
  if (body) headers['Content-Type'] = 'application/json';
  const u = store.user;
  if (u) headers['Authorization'] = 'Bearer ' + u.token;
  let resp, json = null;
  try {
    resp = await fetch(url, {method, headers, body: body ? JSON.stringify(body) : undefined});
  } catch (e) {
    toast('网络异常，请稍后重试', 'err');
    return {status: 0, ok: false, body: null};
  }
  try { json = await resp.json(); } catch (e) { /* 无响应体 */ }
  if (resp.status === 401 && u) {            // token 过期：清除并提示重新登录
    store.user = null; renderMe();
  }
  return {status: resp.status, ok: resp.ok, body: json, data: json && json.data, msg: json && json.message};
}

function ensureLogin() {
  return new Promise(resolve => {
    if (store.user) return resolve(store.user);
    openLogin(resolve);
  });
}

function openLogin(done) {
  modal(`
    <h3>登录 / 注册</h3>
    <div class="meta">演示环境：输入任意用户 ID 即可登录（无密码体系）。</div>
    <label class="meta" style="display:block;margin:14px 0 4px">用户 ID</label>
    <input id="lgId" type="number" value="20001" min="1" autofocus>
    <div class="hint">建议：20001~20010 为演示用户；订单、动态均按该 ID 归属。</div>
    <div class="acts"><button class="btn ghost" data-close>取消</button><button class="btn" id="lgOk">登录</button></div>`,
  m => {
    const go = async () => {
      const id = Number(m.querySelector('#lgId').value);
      if (!id || id < 1) return toast('请输入有效的用户 ID', 'err');
      const r = await api('POST', '/api/auth/login', {userId: id});
      if (!r.ok) return toast(r.msg || '登录失败', 'err');
      store.user = {id: r.data.userId, token: r.data.token};
      closeModal(); renderMe(); toast('登录成功，欢迎回来', 'ok');
      done && done(store.user);
    };
    m.querySelector('#lgOk').onclick = go;
    m.querySelector('#lgId').onkeydown = e => { if (e.key === 'Enter') go(); };
  });
}

async function logout() {
  await api('POST', '/api/auth/logout');
  store.user = null; renderMe(); toast('已退出登录');
  if (location.hash.startsWith('#/orders')) location.hash = '#/';
  route();
}

function renderMe() {
  const u = store.user;
  document.getElementById('me').innerHTML = u
    ? `<span class="avatar">${esc(String(u.id).slice(-2))}</span><span>用户 ${esc(u.id)}</span><button class="btn ghost sm" id="btnOut">退出</button>`
    : `<button class="btn sm" id="btnIn">登录 / 注册</button>`;
  const o = document.getElementById('btnOut'); if (o) o.onclick = logout;
  const i = document.getElementById('btnIn'); if (i) i.onclick = () => openLogin(() => route());
}

/* ---------- 弹窗 / 提示 ---------- */
function modal(html, setup) {
  closeModal();
  const host = document.getElementById('modalHost');
  host.innerHTML = `<div class="mask"><div class="modal">${html}</div></div>`;
  const m = host.querySelector('.modal');
  host.querySelector('.mask').onclick = e => { if (e.target.classList.contains('mask')) closeModal(); };
  m.querySelectorAll('[data-close]').forEach(b => b.onclick = closeModal);
  setup && setup(m);
}
function closeModal() { document.getElementById('modalHost').innerHTML = ''; }
let toastTimer;
function toast(msg, type) {
  const h = document.getElementById('toastHost');
  h.innerHTML = `<div class="toast ${type || ''}">${esc(msg)}</div>`;
  clearTimeout(toastTimer); toastTimer = setTimeout(() => h.innerHTML = '', 2600);
}
function confirmBox(title, text, okText) {
  return new Promise(resolve => modal(`<h3>${esc(title)}</h3><div class="meta">${esc(text)}</div>
    <div class="acts"><button class="btn ghost" data-close>再想想</button><button class="btn danger" id="cfOk">${esc(okText)}</button></div>`,
  m => { m.querySelector('#cfOk').onclick = () => { closeModal(); resolve(true); }; m.querySelectorAll('[data-close]').forEach(b => b.addEventListener('click', () => resolve(false))); }));
}

/* ---------- 数据缓存 ---------- */
const venueCache = {};
async function getVenue(id) {
  if (venueCache[id]) return venueCache[id];
  const r = await api('GET', '/api/venues/' + id);
  if (r.ok) venueCache[id] = r.data;
  return venueCache[id];
}
const coverClass = id => 'c' + (id % 4);

/* ---------- 路由 ---------- */
function route() {
  const h = location.hash || '#/';
  document.querySelectorAll('[data-nav]').forEach(a => a.classList.remove('on'));
  document.getElementById('barHost').innerHTML = '';
  selection = [];
  let m;
  if ((m = h.match(/^#\/venue\/(\d+)/))) { setNav(''); return pageVenue(Number(m[1])); }
  if (h.startsWith('#/orders')) { setNav('orders'); return pageOrders(); }
  if (h.startsWith('#/feeds')) { setNav('feeds'); return pageFeeds(); }
  setNav('home'); return pageHome();
}
function setNav(n) { const a = document.querySelector(`[data-nav="${n}"]`); if (a) a.classList.add('on'); }
window.addEventListener('hashchange', route);

/* ---------- 首页：场馆列表 ---------- */
let homeVenues = [];
async function pageHome() {
  const loc = curCity();
  $app.innerHTML = `
    <section class="hero">
      <h1>找场馆 · 约场地 · 打球去</h1>
      <p>实时查看各场馆空场，选好时段一键预约，最多可连续预约 2 小时。</p>
      <div class="search"><input id="kw" placeholder="搜索场馆名称或地址"><button class="btn" id="kwBtn">搜索</button></div>
      <div class="loc">📍 ${esc(loc.name)}
        ${Object.values(CITIES).map(c => `<button type="button" class="city-btn ${c.key === loc.key ? 'on' : ''}" data-city="${c.key}">${esc(c.label)}</button>`).join('')}
      </div>
    </section>
    <h2 class="sec">${esc(loc.label)}附近场馆 <small id="cnt"></small></h2>
    <div class="grid" id="vList"><div class="empty" style="grid-column:1/-1">加载中…</div></div>
    <div class="foot">开发者入口：<a href="/console.html">接口控制台</a> · <a href="/swagger-ui.html">API 文档</a></div>`;
  $app.querySelectorAll('[data-city]').forEach(b => b.onclick = () => {
    setCity(b.dataset.city);
    pageHome();
  });
  let r = await api('GET', `/api/venues/nearby?lng=${loc.lng}&lat=${loc.lat}&radiusKm=60&limit=20`);
  if (r.ok && (!r.data || !r.data.length)) {       // 首次运行：自动生成演示时段与 GEO 索引
    $app.querySelector('#vList').innerHTML = '<div class="empty" style="grid-column:1/-1">首次使用，正在初始化场馆与时段数据…</div>';
    await api('POST', '/api/admin/demo/init');
    r = await api('GET', `/api/venues/nearby?lng=${loc.lng}&lat=${loc.lat}&radiusKm=60&limit=20`);
  }
  homeVenues = (r.data || []);
  const draw = () => {
    const kw = $app.querySelector('#kw').value.trim();
    const list = homeVenues.filter(d => !kw || (d.venue.name + d.venue.address).includes(kw));
    $app.querySelector('#cnt').textContent = `共 ${list.length} 家`;
    $app.querySelector('#vList').innerHTML = list.map(d => {
      const v = d.venue; venueCache[v.id] = v;
      return `<a class="card hover" href="#/venue/${v.id}">
        <div class="cover ${coverClass(v.id)}"><span>${esc(v.name)}</span><span class="dist">${(d.distanceMeters / 1000).toFixed(1)} km</span></div>
        <div class="body">
          <div class="meta">📍 ${esc(v.city)}${esc(v.address)}</div>
          <div class="meta">🕘 营业 ${esc(v.openHours)} &nbsp; ☎ ${esc(v.phone || '—')}</div>
          <div class="row"><span class="price">${money(v.pricePerHr)}<small> /小时起</small></span><span class="btn sm">去订场</span></div>
        </div></a>`;
    }).join('') || '<div class="empty" style="grid-column:1/-1">没有找到符合条件的场馆</div>';
  };
  $app.querySelector('#kw').oninput = draw;
  $app.querySelector('#kwBtn').onclick = draw;
  draw();
}

/* ---------- 场馆页：选时段预约 ---------- */
let selection = [];       // 已选时段（同一场地、连续、至多 2 个）
let curVenue = null, curDate = null, curSlots = [];

async function pageVenue(id) {
  $app.innerHTML = '<div class="empty">加载中…</div>';
  const v = await getVenue(id);
  if (!v) { $app.innerHTML = '<div class="empty">场馆不存在或已下线。<br><a href="#/" style="color:var(--g-dark)">返回首页</a></div>'; return; }
  curVenue = v; curDate = fmtDate(new Date());
  const days = [...Array(7)].map((_, i) => { const d = new Date(); d.setDate(d.getDate() + i); return d; });
  $app.innerHTML = `
    <div class="crumb"><a href="#/">首页</a> › ${esc(v.name)}</div>
    <div class="card vhead">
      <div><h1>${esc(v.name)}</h1>
        <div class="meta">📍 ${esc(v.city)}${esc(v.address)}</div>
        <div class="meta">🕘 营业时间 ${esc(v.openHours)} &nbsp; ☎ ${esc(v.phone || '—')}</div></div>
      <div class="side"><span class="price">${money(v.pricePerHr)}<small> /小时起</small></span><div class="meta">每次最多连续预约 2 小时</div></div>
    </div>
    <div class="dates" id="dates">${days.map((d, i) => `<button type="button" class="dchip ${i === 0 ? 'on' : ''}" data-d="${fmtDate(d)}"><b>${i === 0 ? '今天' : i === 1 ? '明天' : WEEK[d.getDay()]}</b>${pad(d.getMonth() + 1)}-${pad(d.getDate())}</button>`).join('')}</div>
    <div class="legend"><span><i style="background:#f3fbf7;border-color:#b7e4cc"></i>可预约</span><span><i style="background:#12a05c;border-color:#12a05c"></i>已选中</span><span><i style="background:#f0f2f4"></i>已订满</span><span><i style="background:repeating-linear-gradient(45deg,#f4f6f8,#f4f6f8 3px,#e1e5e9 3px,#e1e5e9 6px)"></i>已结束</span></div>
    <div class="tbl-wrap" id="slotBox"><div class="empty" style="border:0">加载中…</div></div>`;
  $app.querySelectorAll('.dchip').forEach(c => c.onclick = () => {
    $app.querySelectorAll('.dchip').forEach(x => x.classList.remove('on')); c.classList.add('on');
    curDate = c.dataset.d; selection = []; loadSlots();
  });
  loadSlots();
}

async function loadSlots() {
  const box = document.getElementById('slotBox'); if (!box) return;
  const r = await api('GET', `/api/venues/${curVenue.id}/slots?date=${curDate}`);
  curSlots = r.data || [];
  selection = selection.filter(s => curSlots.some(c => c.id === s.id && c.stock > 0));
  drawSlots(); drawBar();
}

const slotStarted = s => new Date(`${s.slotDate}T${pad(s.startHour)}:00:00`).getTime() <= Date.now();

function drawSlots() {
  const box = document.getElementById('slotBox'); if (!box) return;
  if (!curSlots.length) { box.innerHTML = '<div class="empty" style="border:0">该日期暂无可预约时段</div>'; return; }
  const courts = [...new Set(curSlots.map(s => s.courtNo))].sort((a, b) => a - b);
  const hours = [...new Set(curSlots.map(s => s.startHour))].sort((a, b) => a - b);
  const map = {}; curSlots.forEach(s => map[s.courtNo + '_' + s.startHour] = s);
  const selIds = new Set(selection.map(s => s.id));
  box.innerHTML = `<table class="slots"><thead><tr><th></th>${courts.map(c => `<th>${c} 号场</th>`).join('')}</tr></thead><tbody>
    ${hours.map(h => `<tr><td class="hour">${hh(h)}</td>${courts.map(c => {
      const s = map[c + '_' + h];
      if (!s) return '<td><button class="cell" disabled>—</button></td>';
      if (slotStarted(s)) return '<td><button class="cell past" disabled>已结束</button></td>';
      if (s.stock <= 0) return '<td><button class="cell" disabled>已订满</button></td>';
      const extra = s.totalStock > 1 ? `<small>余 ${s.stock}</small>` : '';
      return `<td><button class="cell ${selIds.has(s.id) ? 'sel' : ''}" data-id="${s.id}">${money(s.price)}${extra}</button></td>`;
    }).join('')}</tr>`).join('')}</tbody></table>`;
  box.querySelectorAll('.cell[data-id]').forEach(b => b.onclick = () => pick(curSlots.find(s => s.id === Number(b.dataset.id))));
}

function pick(s) {
  const i = selection.findIndex(x => x.id === s.id);
  if (i >= 0) selection.splice(i, 1);
  else if (!selection.length) selection = [s];
  else if (selection.length === 1 && selection[0].courtNo === s.courtNo && Math.abs(selection[0].startHour - s.startHour) === 1) {
    selection = [...selection, s].sort((a, b) => a.startHour - b.startHour);
  } else {
    if (selection.length === 2 && selection[0].courtNo === s.courtNo) toast('一次最多连续预约 2 小时，已为你重新选择');
    else toast('仅支持同一场地连续时段，已为你重新选择');
    selection = [s];
  }
  const selIds = new Set(selection.map(s => s.id));
  const boxEl = document.getElementById('slotBox');
  if (boxEl.querySelector('.cell[data-id]')) {
    boxEl.querySelectorAll('.cell[data-id]').forEach(b => b.classList.toggle('sel', selIds.has(Number(b.dataset.id))));
    drawBar();
    return;
  }
  drawSlots(); drawBar();
}

function drawBar() {
  const host = document.getElementById('barHost');
  if (!selection.length) {
    host.innerHTML = `<div class="bar"><div class="bar-in"><span class="sum">请选择时段（点选 1 个为 1 小时，相邻 2 个为连续 2 小时）</span><button class="btn" disabled>立即预约</button></div></div>`;
    return;
  }
  const total = selection.reduce((a, s) => a + Number(s.price), 0);
  const a = selection[0], b = selection[selection.length - 1];
  host.innerHTML = `<div class="bar"><div class="bar-in">
    <span class="sum"><b>${esc(curVenue.name)}</b> · ${curDate.slice(5)} · <b>${a.courtNo} 号场 ${hh(a.startHour)}-${hh(b.endHour)}</b>（${selection.length} 小时）
      &nbsp; 合计 <span class="price">${money(total)}</span></span>
    <button class="btn" id="btnBook">立即预约</button></div></div>`;
  document.getElementById('btnBook').onclick = book;
}

async function book() {
  const u = await ensureLogin();
  const btn = document.getElementById('btnBook'); if (btn) btn.disabled = true;
  const ids = selection.map(s => s.id);
  const desc = `${selection[0].courtNo} 号场 ${hh(selection[0].startHour)}-${hh(selection[selection.length - 1].endHour)}`;
  const r = await api('POST', '/api/bookings', {userId: u.id, slotIds: ids});
  if (btn) btn.disabled = false;
  if (r.status === 202) {
    selection = [];
    modal(`<h3>🎉 预约已受理</h3>
      <div class="meta" style="margin-top:6px">${esc(curVenue.name)}<br>${esc(curDate)} ${esc(desc)}</div>
      <div class="hint">订单号 ${esc(r.data.orderId)}，系统正在为你确认场地，稍后可在「我的订单」查看。</div>
      <div class="acts"><button class="btn ghost" data-close>继续选场</button><button class="btn" id="goOrders">查看我的订单</button></div>`,
    m => m.querySelector('#goOrders').onclick = () => { closeModal(); setTimeout(() => location.hash = '#/orders', 300); });
    setTimeout(loadSlots, 1500);
    drawBar();
  } else if (r.status === 409) {
    toast(r.msg || '手慢了，该时段已被订走', 'err'); loadSlots();
  } else if (r.status === 401) {
    toast('登录已失效，请重新登录', 'err');
  } else {
    toast(r.msg || '预约失败，请稍后重试', 'err');
  }
}

/* ---------- 我的订单 ---------- */
let orderFilter = 'all';
let feedDraft = null;

async function pageOrders() {
  if (!store.user) {
    $app.innerHTML = '<div class="empty">登录后查看我的订单<br><br><button class="btn" id="goLogin">登录 / 注册</button></div>';
    document.getElementById('goLogin').onclick = () => openLogin(() => route());
    return;
  }
  $app.innerHTML = `<h2 class="sec" style="margin-top:6px">我的订单</h2>
    <div class="tabs" id="oTabs">
      <button type="button" class="tab ${orderFilter === 'all' ? 'on' : ''}" data-f="all">全部</button>
      <button type="button" class="tab ${orderFilter === 'active' ? 'on' : ''}" data-f="active">已预约</button>
      <button type="button" class="tab ${orderFilter === 'canceled' ? 'on' : ''}" data-f="canceled">已取消</button>
    </div>
    <div id="oList"><div class="empty">加载中…</div></div>`;
  const r = await api('GET', `/api/bookings/user/${store.user.id}`);
  const allOrders = r.data || [];
  if (!allOrders.length) { document.getElementById('oList').innerHTML = '<div class="empty">还没有订单，去<a href="#/" style="color:var(--g-dark)">订个场</a>吧</div>'; return; }
  const details = await Promise.all(allOrders.map(o => api('GET', '/api/bookings/' + o.id)));
  const enriched = [];
  for (let i = 0; i < allOrders.length; i++) {
    const o = allOrders[i], items = ((details[i].data || {}).items || []).filter(t => o.status === 2 || t.status === 1)
      .sort((a, b) => a.startHour - b.startHour);
    const v = await getVenue(o.venueId);
    enriched.push({o, items, v});
  }
  const renderOrders = () => {
    const list = enriched.filter(({o}) => orderFilter === 'all' || (orderFilter === 'canceled' ? o.status === 2 : o.status !== 2));
    const html = list.map(({o, items, v}) => {
      const canceled = o.status === 2;
      let time = `${o.courtNo} 号场 · ${o.slotCount} 小时`, started = false;
      if (items.length) {
        time = `${items[0].courtNo} 号场 ${hh(items[0].startHour)}-${hh(items[items.length - 1].startHour + 1)}`;
        started = new Date(`${o.slotDate}T${pad(items[0].startHour)}:00:00`).getTime() <= Date.now();
      }
      const shareBtn = (!canceled && !started)
        ? `<button class="btn ghost sm" data-share="${esc(o.id)}">去发约球</button> `
        : '';
      const action = canceled ? '' : started
        ? '<span class="tag gray">已开始，不可取消</span>'
        : `${shareBtn}<button class="btn danger sm" data-cancel="${esc(o.id)}">取消预约</button>`;
      return `<div class="card order ${canceled ? 'canceled' : ''}">
        <div><h3>${esc(v ? v.name : '场馆 ' + o.venueId)}</h3>
          <div class="t">${esc(o.slotDate)} &nbsp; ${esc(time)}</div>
          <div class="no">订单号 ${esc(o.id)} · 下单于 ${esc(String(o.createdAt).replace('T', ' '))}</div></div>
        <div class="side"><div class="price">${money(o.totalAmount)}</div>
          <div style="margin:6px 0"><span class="tag ${canceled ? 'gray' : ''}">${canceled ? '已取消' : '已预约'}</span></div>${action}</div></div>`;
    });
    document.getElementById('oList').innerHTML = html.join('') || '<div class="empty">当前筛选下暂无订单</div>';
    document.querySelectorAll('[data-share]').forEach(b => b.onclick = () => {
      const hit = enriched.find(x => String(x.o.id) === b.dataset.share);
      if (!hit) return;
      const t = hit.items.length
        ? `${hit.items[0].courtNo}号场 ${hh(hit.items[0].startHour)}-${hh(hit.items[hit.items.length - 1].startHour + 1)}`
        : `${hit.o.courtNo}号场 ${hit.o.slotCount}小时`;
      feedDraft = {
        venueId: hit.o.venueId,
        title: `${hit.o.slotDate.slice(5)} ${t} 约球缺球友`,
        content: `已订场地，欢迎中羽同水平球友一起双打，费用 AA。`
      };
      location.hash = '#/feeds';
    });
    document.querySelectorAll('[data-cancel]').forEach(b => b.onclick = async () => {
      if (!await confirmBox('确认取消预约？', '取消后时段将释放给其他球友，已开始的时段不可取消。', '确认取消')) return;
      const c = await api('DELETE', '/api/bookings/' + b.dataset.cancel);
      toast(c.ok ? '已取消，场地已释放' : (c.msg || '取消失败'), c.ok ? 'ok' : 'err');
      pageOrders();
    });
  };
  document.querySelectorAll('#oTabs .tab').forEach(t => t.onclick = () => {
    orderFilter = t.dataset.f;
    document.querySelectorAll('#oTabs .tab').forEach(x => x.classList.toggle('on', x === t));
    renderOrders();
  });
  renderOrders();
}

/* ---------- 约球广场 ---------- */
let feedCursor = {maxTime: null, offset: 0};
async function pageFeeds() {
  const loc = curCity();
  const rNear = await api('GET', `/api/venues/nearby?lng=${loc.lng}&lat=${loc.lat}&radiusKm=60&limit=20`);
  const cityVenues = (rNear.data || []).map(d => { venueCache[d.venue.id] = d.venue; return d.venue; });
  const allVenues = cityVenues.length ? cityVenues : (await Promise.all([1, 2, 3, 4].map(getVenue))).filter(Boolean);
  if (feedDraft && !allVenues.some(v => v.id === feedDraft.venueId)) {
    const dv = await getVenue(feedDraft.venueId);
    if (dv) allVenues.unshift(dv);
  }
  $app.innerHTML = `<h2 class="sec" style="margin-top:6px">约球广场 <small>${esc(loc.label)} · 找球友、组局打球</small></h2>
    <div class="two"><div><div id="fList"></div>
      <div style="text-align:center;margin-top:14px"><button class="btn ghost" id="fMore" style="display:none">加载更多</button></div></div>
      <aside class="card form"><b>发布约球</b>
        <label>选择场馆</label><select id="fVenue">${allVenues.map(v => `<option value="${v.id}">${esc(v.name)}（${esc(v.city)}）</option>`).join('')}</select>
        <label>标题</label><input id="fTitle" maxlength="120" placeholder="如：今晚 19 点双打缺 1 人">
        <label>内容</label><textarea id="fContent" rows="4" maxlength="500" placeholder="水平、费用、联系方式等"></textarea>
        <button class="btn" style="width:100%;margin-top:12px" id="fPub">发布</button></aside></div>`;
  if (feedDraft) {
    document.getElementById('fVenue').value = String(feedDraft.venueId);
    document.getElementById('fTitle').value = feedDraft.title;
    document.getElementById('fContent').value = feedDraft.content;
    feedDraft = null;
  }
  feedCursor = {maxTime: null, offset: 0};
  document.getElementById('fMore').onclick = () => loadFeeds(false);
  document.getElementById('fPub').onclick = async () => {
    const u = await ensureLogin();
    const title = document.getElementById('fTitle').value.trim(), content = document.getElementById('fContent').value.trim();
    if (!title || !content) return toast('请填写标题和内容', 'err');
    const r = await api('POST', '/api/feeds', {userId: u.id, venueId: Number(document.getElementById('fVenue').value), title, content});
    if (r.ok) { toast('发布成功', 'ok'); document.getElementById('fTitle').value = ''; document.getElementById('fContent').value = ''; loadFeeds(true); }
    else toast(r.msg || '发布失败', 'err');
  };
  loadFeeds(true);
}
async function loadFeeds(reset) {
  if (reset) { feedCursor = {maxTime: null, offset: 0}; document.getElementById('fList').innerHTML = ''; }
  let url = `/api/feeds/scroll?count=8&offset=${feedCursor.offset}`;
  if (feedCursor.maxTime) url += `&maxTime=${feedCursor.maxTime}`;
  const r = await api('GET', url), d = r.data;
  if (!d) return;
  const names = {};
  for (const p of d.list) if (!names[p.venueId]) { const v = await getVenue(p.venueId); names[p.venueId] = v ? v.name : '场馆 ' + p.venueId; }
  const list = document.getElementById('fList');
  list.insertAdjacentHTML('beforeend', d.list.map(p => `<div class="card post">
      <div class="by"><span class="avatar" style="width:24px;height:24px;font-size:11px">${esc(String(p.userId).slice(-2))}</span>用户 ${esc(p.userId)} · ${esc(String(p.createdAt).replace('T', ' ').slice(0, 16))}</div>
      <h3>${esc(p.title)}</h3><div>${esc(p.content)}</div>
      <div class="row"><span class="tag">📍 ${esc(names[p.venueId])}</span><a class="btn ghost sm" href="#/venue/${esc(p.venueId)}">去订场</a></div></div>`).join('')
    || (reset ? '<div class="empty">还没有人发布约球，来发第一条吧</div>' : ''));
  feedCursor = {maxTime: d.minTime, offset: d.offset};
  document.getElementById('fMore').style.display = d.hasMore ? '' : 'none';
}

renderMe();
route();
