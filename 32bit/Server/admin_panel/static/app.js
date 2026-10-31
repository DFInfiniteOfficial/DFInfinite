/* Darkfall Infinite admin panel - single page, no external libraries (charts are hand-drawn SVG). */
"use strict";

const HOSTS = ["dbgate", "stats", "gl", "gld", "ai", "webgate", "clanweb", "frontend"];
// categorical slots in fixed order (validated for the dark surface #14161a: CVD dE >= 8.4, normal dE >= 19.3)
const COLORS = ["#3987e5", "#d95926", "#199e70", "#c98500", "#d55181", "#008300", "#9085e9", "#e66767"];
const HC = Object.fromEntries(HOSTS.map((h, i) => [h, COLORS[i]]));
const STATUS = { good: "#0ca30c", warning: "#fab219", serious: "#ec835a", critical: "#d03b3b" };
const PAGES = [
  ["overview", "Overview"], ["performance", "Performance"], ["jvm", "JVM"], ["logs", "Logs"],
  ["players", "Players & world"], ["database", "Database"], ["network", "Network"], ["controls", "Controls"],
  ["audit", "Audit log"], ["staged", "Staged changes"],
];

const S = {
  csrf: null, env: localGet("env") || "live", envs: {}, page: "overview", auto: localGet("auto") !== "0",
  range: localGet("range") || "1h", timer: null, histTimer: null, lastOk: null, hidden: new Set(),
  logFile: null, logLevel: "", logQ: "", logFollow: true, liveDry: true, alertsCount: 0, busy: false,
};

function localGet(k) { try { return localStorage.getItem("dfadmin." + k); } catch (e) { return null; } }
function localSet(k, v) { try { localStorage.setItem("dfadmin." + k, v); } catch (e) { /* private mode */ } }

// ------------------------------------------------------------------------------------------ helpers
const $ = (sel, root) => (root || document).querySelector(sel);
function esc(s) {
  return String(s == null ? "" : s).replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}
function fmtN(v, d = 0) { return v == null || isNaN(v) ? "-" : Number(v).toLocaleString(undefined, { maximumFractionDigits: d, minimumFractionDigits: d }); }
function fmtB(b) {
  if (b == null) return "-";
  const u = ["B", "KB", "MB", "GB", "TB"]; let i = 0; b = Number(b);
  while (b >= 1024 && i < u.length - 1) { b /= 1024; i++; }
  return (i >= 2 ? b.toFixed(b < 10 ? 2 : 1) : b.toFixed(0)) + " " + u[i];
}
function fmtAge(s) {
  if (s == null || isNaN(s)) return "-";
  s = Math.round(s); const neg = s < 0; s = Math.abs(s);
  let r = s < 90 ? s + "s" : s < 5400 ? Math.round(s / 60) + "m" : s < 172800 ? (s / 3600).toFixed(1) + "h" : (s / 86400).toFixed(1) + "d";
  return neg ? "in " + r : r;
}
function fmtT(t, withDate) {
  if (!t) return "-";
  const d = new Date(t * 1000);
  const p = n => String(n).padStart(2, "0");
  const hm = p(d.getHours()) + ":" + p(d.getMinutes()) + ":" + p(d.getSeconds());
  return withDate ? d.getFullYear() + "-" + p(d.getMonth() + 1) + "-" + p(d.getDate()) + " " + hm : hm;
}
function nowS() { return Date.now() / 1000; }
function pct(v, d = 1) { return v == null ? "-" : v.toFixed(d) + "%"; }
function toast(msg, ms = 3500) {
  const t = document.createElement("div"); t.className = "toast"; t.textContent = msg;
  document.body.appendChild(t); setTimeout(() => t.remove(), ms);
}
async function api(path, opts) {
  const o = Object.assign({ credentials: "same-origin", headers: {} }, opts || {});
  if (o.body && typeof o.body !== "string") { o.body = JSON.stringify(o.body); o.headers["Content-Type"] = "application/json"; }
  if ((o.method || "GET") !== "GET") o.headers["X-CSRF-Token"] = S.csrf || "";
  const r = await fetch(path, o);
  if (r.status === 401) { showLogin(); throw new Error("login required"); }
  const j = await r.json().catch(() => ({ error: "bad response " + r.status }));
  if (!r.ok) throw new Error(j.error || ("HTTP " + r.status));
  return j;
}
const get = (p, q) => api(p + "?" + new URLSearchParams(Object.assign({ env: S.env }, q || {})));
const post = (p, body) => api(p, { method: "POST", body });

function table(cols, rows, opts) {
  opts = opts || {};
  if (!rows || !rows.length) return `<div class="muted">${esc(opts.empty || "nothing")}</div>`;
  const th = cols.map(c => `<th class="${c.num ? "num" : ""}">${esc(c.h)}</th>`).join("");
  const tr = rows.map(r => "<tr>" + cols.map(c => {
    const v = c.f ? c.f(r) : esc(r[c.k]);
    return `<td class="${c.num ? "num" : ""} ${c.wrap ? "wrap" : ""}">${v == null ? "-" : v}</td>`;
  }).join("") + "</tr>").join("");
  return `<div class="tw" ${opts.maxh ? `style="max-height:${opts.maxh}px;overflow:auto"` : ""}><table><thead><tr>${th}</tr></thead><tbody>${tr}</tbody></table></div>`;
}
function kv(obj, keys) {
  const ks = keys || Object.keys(obj || {});
  return `<div class="kv">` + ks.map(k => `<div>${esc(k)}</div><div class="mono">${esc(typeof obj[k] === "number" ? fmtN(obj[k], Number.isInteger(obj[k]) ? 0 : 2) : obj[k])}</div>`).join("") + `</div>`;
}
function hostDot(h) { return `<span class="dot" style="background:${HC[h]}"></span>`; }
function statusDot(r) { return `<span class="dot ${!r.up ? "down" : r.stale ? "stale" : "up"}" title="${!r.up ? "down" : r.stale ? "no recent report" : "up"}"></span>`; }
function sevPill(s) { return `<span class="pill ${s}">${s}</span>`; }
function barMeter(frac, label) {
  if (frac == null) return "-";
  const cls = frac > 0.85 ? "crit" : frac > 0.7 ? "warn" : "";
  return `<div class="row" style="gap:6px;flex-wrap:nowrap"><div class="bar ${cls}" style="width:70px"><i style="width:${Math.min(100, frac * 100).toFixed(1)}%"></i></div><span>${esc(label || pct(frac * 100, 0))}</span></div>`;
}

// ------------------------------------------------------------------------------------------ charts (SVG)
/**
 * lineChart(el, {t, series:[{key,name,color,values}], unit, fmt, height, yMin})
 * thin 2px lines, recessive grid, legend (click to hide), crosshair + tooltip on hover.
 */
function lineChart(el, cfg) {
  const W = Math.max(280, el.clientWidth || 600), H = cfg.height || 170;
  const m = { l: 46, r: 10, t: 6, b: 20 };
  const t = cfg.t || [];
  const series = cfg.series.filter(s => s.values && s.values.some(v => v != null));
  const vis = series.filter(s => !S.hidden.has(s.key));
  const fmt = cfg.fmt || (v => fmtN(v, Math.abs(v) < 10 ? 2 : 0));
  let html = "";
  if (series.length > 1) {
    html += `<div class="legend">` + series.map(s =>
      `<span data-k="${esc(s.key)}" class="${S.hidden.has(s.key) ? "off" : ""}"><i style="background:${s.color}"></i>${esc(s.name)}</span>`).join("") + `</div>`;
  }
  if (!t.length || !series.length) {
    el.innerHTML = html + `<div class="empty">no data yet${cfg.emptyNote ? " - " + esc(cfg.emptyNote) : ""}</div>`;
    return;
  }
  let lo = cfg.yMin != null ? cfg.yMin : Infinity, hi = -Infinity;
  for (const s of vis) for (const v of s.values) if (v != null) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
  if (!isFinite(lo)) { lo = 0; hi = 1; }
  if (cfg.yMin == null) lo = Math.min(lo, 0);
  if (hi <= lo) hi = lo + 1;
  const nice = niceScale(lo, hi, 4); lo = nice.lo; hi = nice.hi;
  const t0 = t[0], t1 = t[t.length - 1] === t0 ? t0 + 1 : t[t.length - 1];
  const X = v => m.l + (v - t0) / (t1 - t0) * (W - m.l - m.r);
  const Y = v => m.t + (1 - (v - lo) / (hi - lo)) * (H - m.t - m.b);
  let svg = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${esc(cfg.title || "chart")}">`;
  for (let v = lo; v <= hi + 1e-9; v += nice.step) {
    const y = Y(v).toFixed(1);
    svg += `<line x1="${m.l}" x2="${W - m.r}" y1="${y}" y2="${y}" stroke="var(--grid)" stroke-width="1"/>`;
    svg += `<text x="${m.l - 6}" y="${+y + 4}" fill="var(--text-muted)" font-size="10" text-anchor="end">${esc(fmt(v))}</text>`;
  }
  const span = t1 - t0, ticks = 5;
  for (let i = 0; i <= ticks; i++) {
    const tv = t0 + span * i / ticks, x = X(tv);
    const d = new Date(tv * 1000);
    const lab = span > 86400 * 1.5 ? (d.getMonth() + 1) + "/" + d.getDate() + " " + String(d.getHours()).padStart(2, "0") + "h"
      : String(d.getHours()).padStart(2, "0") + ":" + String(d.getMinutes()).padStart(2, "0");
    svg += `<text x="${x.toFixed(1)}" y="${H - 5}" fill="var(--text-muted)" font-size="10" text-anchor="${i === 0 ? "start" : i === ticks ? "end" : "middle"}">${lab}</text>`;
  }
  const gapS = cfg.gap || (span / Math.max(1, t.length) * 4);
  for (const s of vis) {
    let d = "", pen = false;
    for (let i = 0; i < t.length; i++) {
      const v = s.values[i];
      if (v == null || (i > 0 && t[i] - t[i - 1] > gapS)) { pen = false; if (v == null) continue; }
      d += (pen ? "L" : "M") + X(t[i]).toFixed(1) + " " + Y(v).toFixed(1);
      pen = true;
    }
    svg += `<path d="${d}" fill="none" stroke="${s.color}" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>`;
  }
  svg += `<line class="xh" x1="0" x2="0" y1="${m.t}" y2="${H - m.b}" stroke="var(--text-muted)" stroke-width="1" stroke-dasharray="3 3" style="display:none"/>`;
  svg += `<g class="dots"></g><rect x="${m.l}" y="0" width="${W - m.l - m.r}" height="${H}" fill="transparent" class="hit"/></svg>`;
  el.innerHTML = html + `<div class="chart" style="position:relative">${svg}<div class="tt"></div></div>`;
  el.querySelectorAll(".legend span").forEach(sp => sp.onclick = () => {
    const k = sp.dataset.k; S.hidden.has(k) ? S.hidden.delete(k) : S.hidden.add(k); lineChart(el, cfg);
  });
  const svgEl = el.querySelector("svg"), tt = el.querySelector(".tt"), xh = el.querySelector(".xh"), dots = el.querySelector(".dots");
  const hit = el.querySelector(".hit");
  hit.addEventListener("mousemove", ev => {
    const r = svgEl.getBoundingClientRect(), sx = (ev.clientX - r.left) * W / r.width;
    const tv = t0 + (sx - m.l) / (W - m.l - m.r) * (t1 - t0);
    let bi = 0, bd = Infinity;
    for (let i = 0; i < t.length; i++) { const dd = Math.abs(t[i] - tv); if (dd < bd) { bd = dd; bi = i; } }
    const x = X(t[bi]);
    xh.setAttribute("x1", x); xh.setAttribute("x2", x); xh.style.display = "";
    let rows = "", dd = "";
    const items = vis.map(s => ({ s, v: s.values[bi] })).filter(o => o.v != null).sort((a, b) => b.v - a.v);
    for (const o of items) {
      rows += `<div><span class="sw" style="background:${o.s.color}"></span>${esc(o.s.name)}: <b>${esc(fmt(o.v))}</b>${cfg.unit ? " " + esc(cfg.unit) : ""}</div>`;
      dd += `<circle cx="${x}" cy="${Y(o.v)}" r="4" fill="${o.s.color}" stroke="var(--surface-1)" stroke-width="2"/>`;
    }
    dots.innerHTML = dd;
    tt.innerHTML = `<div class="muted">${fmtT(t[bi], span > 86400)}</div>` + (rows || `<div class="muted">no value</div>`);
    tt.style.display = "block";
    const px = (x / W) * r.width;
    tt.style.left = (px + 14 + tt.offsetWidth > r.width ? px - tt.offsetWidth - 14 : px + 14) + "px";
    tt.style.top = "8px";
  });
  hit.addEventListener("mouseleave", () => { tt.style.display = "none"; xh.style.display = "none"; dots.innerHTML = ""; });
}
function niceScale(lo, hi, n) {
  const range = hi - lo, rough = range / n, mag = Math.pow(10, Math.floor(Math.log10(rough)));
  const step = [1, 2, 2.5, 5, 10].map(f => f * mag).find(s => s >= rough) || 10 * mag;
  return { lo: Math.floor(lo / step) * step, hi: Math.ceil(hi / step) * step, step };
}
/** stacked hourly bars: rows = [[hourTs, errors, warnings, lines]] */
function hourBars(el, rows, title) {
  const W = Math.max(280, el.clientWidth || 600), H = 150, m = { l: 40, r: 8, t: 6, b: 20 };
  if (!rows.length) { el.innerHTML = `<div class="empty muted">no log lines yet</div>`; return; }
  const max = Math.max(1, ...rows.map(r => r[1] + r[2]));
  const nice = niceScale(0, max, 3);
  const n = rows.length, bw = Math.max(3, (W - m.l - m.r) / n - 2);
  const Y = v => m.t + (1 - v / nice.hi) * (H - m.t - m.b);
  let svg = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${esc(title)}">`;
  for (let v = 0; v <= nice.hi + 1e-9; v += nice.step) {
    svg += `<line x1="${m.l}" x2="${W - m.r}" y1="${Y(v)}" y2="${Y(v)}" stroke="var(--grid)"/><text x="${m.l - 6}" y="${Y(v) + 4}" font-size="10" fill="var(--text-muted)" text-anchor="end">${fmtN(v)}</text>`;
  }
  rows.forEach((r, i) => {
    const x = m.l + i * (W - m.l - m.r) / n + 1;
    const ye = Y(r[1]), yw = Y(r[1] + r[2]);
    const base = Y(0);
    if (r[1]) svg += `<rect x="${x}" y="${ye}" width="${bw}" height="${Math.max(0, base - ye)}" fill="${STATUS.critical}" rx="1"/>`;
    if (r[2]) svg += `<rect x="${x}" y="${yw}" width="${bw}" height="${Math.max(0, ye - yw - (r[1] ? 2 : 0))}" fill="${STATUS.warning}" rx="1"/>`;
    svg += `<rect x="${x - 1}" y="0" width="${bw + 2}" height="${H}" fill="transparent" data-i="${i}" class="hb"/>`;
    if (i % Math.ceil(n / 8) === 0) svg += `<text x="${x}" y="${H - 5}" font-size="10" fill="var(--text-muted)">${String(new Date(r[0] * 1000).getHours()).padStart(2, "0")}h</text>`;
  });
  svg += `</svg>`;
  el.innerHTML = `<div class="legend"><span><i style="background:${STATUS.critical}"></i>errors</span><span><i style="background:${STATUS.warning}"></i>warnings</span></div><div class="chart" style="position:relative">${svg}<div class="tt"></div></div>`;
  const tt = el.querySelector(".tt");
  el.querySelectorAll(".hb").forEach(b => {
    b.addEventListener("mouseenter", () => {
      const r = rows[+b.dataset.i];
      tt.innerHTML = `<div class="muted">${fmtT(r[0], true).slice(0, 13)}:00</div><div>errors <b>${fmtN(r[1])}</b></div><div>warnings <b>${fmtN(r[2])}</b></div><div class="muted">${fmtN(r[3])} lines</div>`;
      tt.style.display = "block"; tt.style.left = Math.min(+b.getAttribute("x") / W * el.clientWidth + 10, el.clientWidth - 140) + "px"; tt.style.top = "10px";
    });
    b.addEventListener("mouseleave", () => tt.style.display = "none");
  });
}

// ------------------------------------------------------------------------------------------ shell
function showLogin(msg) {
  clearInterval(S.timer); clearInterval(S.histTimer);
  $("#app").innerHTML = `<form class="login" id="lf"><h1>Darkfall Infinite admin</h1>
    <div class="sub">${location.protocol === "https:" ? "Admin password (or the admin token)." : "Paste the admin token from <code>Source\\admin_panel\\state\\admin_token.txt</code>."}</div>
    <input type="text" name="username" value="admin" autocomplete="username" hidden>
    <input type="password" id="tok" autocomplete="current-password" placeholder="${location.protocol === "https:" ? "password" : "admin token"}" autofocus>
    <div class="row"><button class="btn primary" type="submit">Log in</button><span class="err" id="lerr">${esc(msg || "")}</span></div>
    <div class="muted" style="margin-top:12px">${location.protocol === "https:" ? "HTTPS. Sessions end after 1 hour idle or 12 hours. 5 wrong passwords lock your address out for 15 minutes (longer each time)." : "Bound to 127.0.0.1 only. Sessions last 7 days."}</div></form>`;
  $("#lf").onsubmit = async ev => {
    ev.preventDefault();
    try {
      const r = await fetch("/api/login", { method: "POST", credentials: "same-origin", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ token: $("#tok").value }) });
      const j = await r.json();
      if (!r.ok) throw new Error(j.error || "refused");
      boot();
    } catch (e) { $("#lerr").textContent = e.message; }
  };
}

async function boot() {
  let s;
  try {
    const r = await fetch("/api/session", { credentials: "same-origin" });
    if (r.status === 401) return showLogin();
    s = await r.json();
  } catch (e) { return showLogin("panel not reachable"); }
  S.csrf = s.csrf; S.envs = s.envs; S.liveDry = s.live_dry_run; S.linux = s.platform === "linux";
  if (!S.envs[S.env]) S.env = "live";
  const envOpts = Object.entries(S.envs).map(([k, v]) => `<option value="${k}" ${k === S.env ? "selected" : ""}>${esc(v)}</option>`).join("");
  $("#app").innerHTML = `
    <div class="top"><div class="brand">Darkfall Infinite<small>admin panel</small></div>
      <select id="envsel" title="environment">${envOpts}</select>
      <span id="envbadge"></span>
      <div class="spacer"></div>
      <span class="meta" id="upd">-</span>
      <label class="chk"><input type="checkbox" id="auto" ${S.auto ? "checked" : ""}> auto-refresh 5 s</label>
      <button class="btn small" id="refresh">Refresh</button>
      <button class="btn small" id="logout">Log out</button></div>
    <div class="shell"><nav class="side" id="nav"></nav><main id="view"></main></div>`;
  $("#envsel").onchange = e => { S.env = e.target.value; localSet("env", S.env); S.logFile = null; render(); };
  $("#auto").onchange = e => { S.auto = e.target.checked; localSet("auto", S.auto ? "1" : "0"); schedule(); };
  $("#refresh").onclick = () => render(true);
  $("#logout").onclick = async () => { await post("/api/logout", {}).catch(() => { }); showLogin(); };
  window.onhashchange = () => render();
  render();
}

function navHtml() {
  return PAGES.map(([k, v]) => `<a href="#${k}" class="${S.page === k ? "active" : ""}">${esc(v)}${k === "overview" && S.alertsCount ? `<span class="badge ${S.alertsCrit ? "" : "warn"}">${S.alertsCount}</span>` : ""}</a>`).join("");
}
function envBadge() {
  const b = $("#envbadge"); if (!b) return;
  b.innerHTML = S.env === "live" ? (S.liveDry ? `<span class="drybadge" title="live controls only show the command">LIVE - controls dry-run</span>` : `<span class="livebadge" title="live controls really run">LIVE - controls armed</span>`)
    : `<span class="pill info">test stack - controls real</span>`;
}

function schedule() {
  clearInterval(S.timer); clearInterval(S.histTimer);
  if (S.auto) {
    S.timer = setInterval(() => refresh(false), 5000);
    S.histTimer = setInterval(() => { if (S.page === "performance") loadHistory(); }, 15000);
  }
}

async function render(force) {
  S.page = (location.hash || "#overview").slice(1);
  if (!PAGES.find(p => p[0] === S.page)) S.page = "overview";
  $("#nav").innerHTML = navHtml();
  envBadge();
  const v = $("#view");
  v.innerHTML = `<div class="muted">loading...</div>`;
  v.dataset.page = S.page;
  await refresh(true);
  if (S.page === "performance") loadHistory();
  schedule();
}

async function refresh(first) {
  if (S.busy && !first) return;
  const slow = { jvm: 30, players: 30, database: 30, audit: 15, staged: 1e9 }[S.page];
  if (!first && slow && nowS() - (S.lastFull || 0) < slow) return;
  if (!first && document.querySelector(".modal-bg") && S.page !== "controls") return;
  S.lastFull = nowS();
  S.busy = true;
  try {
    const fn = PAGE_FN[S.page];
    await fn(first);
    S.lastOk = nowS();
    $("#upd").textContent = "updated " + fmtT(S.lastOk);
  } catch (e) {
    if (e.message !== "login required") $("#upd").innerHTML = `<span class="err">${esc(e.message)}</span>`;
  } finally { S.busy = false; }
}

// ------------------------------------------------------------------------------------------ pages
async function pageOverview() {
  const o = await get("/api/overview");
  S.alertsCount = o.alerts.filter(a => a.sev !== "info").length;
  S.alertsCrit = o.alerts.some(a => a.sev === "crit");
  if (S.env === "live") S.liveDry = o.dry_run;
  $("#nav").innerHTML = navHtml(); envBadge();
  const up = o.hosts.filter(h => h.up).length;
  const sf = o.players.status || {};
  const players = sf.fresh ? sf.online : (o.players.frontend_report ? o.players.frontend_report.clients : null);
  const mem = o.machine.mem || {};
  const d = o.disk || {};
  const nb = o.backups.newest;
  const save = o.save.last;
  const git = o.build.git || {};
  const minExit = Math.min(...o.hosts.filter(h => h.stop_eta != null).map(h => h.stop_eta));
  const tiles = [
    ["Hosts up", `${up} / ${o.hosts.length}`, up === o.hosts.length ? "all running" : o.hosts.filter(h => !h.up).map(h => h.name).join(", ") + " down"],
    ["Players online", players == null ? "-" : players, sf.exists ? `status file ${fmtAge(sf.age)} old, ${fmtN(sf.accounts)} accounts` : "no status file"],
    ["Machine CPU", pct(o.machine.cpu, 0), `${o.machine.ncpu} logical CPUs`],
    ["Machine RAM", mem.total ? pct((1 - mem.avail / mem.total) * 100, 0) : "-", `${fmtB(mem.avail)} free of ${fmtB(mem.total)}`],
    ["Disk " + (d.drive || ""), d.total ? pct(d.free / d.total * 100, 0) + " free" : "-", d.total ? fmtB(d.free) + " free" : ""],
    ["Newest backup", nb ? fmtAge(nowS() - nb.mtime) : "none", nb ? `${esc(nb.name)} (${fmtB(nb.bytes)}), ${o.backups.count} kept` : ""],
    ["Last save-all", save ? fmtAge(nowS() - save.ts) + " ago" : "not yet", save ? `took ${fmtN(save.duration, 1)} s; every 1200 s` : "first one 1200 s after gld startup"],
    ["Auto-exit (maxTicks)", isFinite(minExit) ? fmtAge(minExit) : "-", isFinite(minExit) ? "game nodes leave their loop - see Staged #0" : "no budget set"],
  ];
  const al = o.alerts.length ? `<ul class="alerts">` + o.alerts.map(a => `<li><span class="sev ${a.sev}">${a.sev.toUpperCase()}</span><span>${esc(a.text)}</span><span class="spacer"></span><span class="muted" style="margin-left:auto">${esc(a.area)}</span></li>`).join("") + `</ul>` : `<div class="muted">no alerts</div>`;
  const rows = table([
    { h: "", f: r => statusDot(r) },
    { h: "Host", f: r => `${hostDot(r.name)}<b>${esc(r.name)}</b> <span class="muted">${esc(r.label)}</span>` },
    { h: "PID", k: "pid", num: true },
    { h: "Uptime", f: r => r.up ? fmtAge(r.uptime) : `<span class="err">DOWN</span>`, num: true },
    { h: "CPU", f: r => r.up ? pct(r.cpu, 1) : "-", num: true },
    { h: "Working set", f: r => r.up ? fmtB(r.ws) : "-", num: true },
    { h: "Heap used", f: r => r.heap_used ? fmtB(r.heap_used) : "-", num: true },
    { h: "Threads", k: "threads", num: true },
    { h: "Last report", f: r => r.report_age == null ? "-" : `<span class="${r.stale ? "err" : ""}">${fmtAge(r.report_age)} ago</span>`, num: true },
    { h: "Loop/s", f: r => r.tick_rate ? fmtN(r.tick_rate, 1) : "-", num: true },
    { h: "Err/min", f: r => r.err_rate == null ? "-" : fmtN(r.err_rate, 1), num: true },
    { h: "Restarts 24h", k: "restarts_24h", num: true },
    { h: "Auto-exit", f: r => r.stop_eta == null ? "-" : `<span class="${r.stop_eta < 10800 ? "err" : ""}">${fmtAge(r.stop_eta)}</span>`, num: true },
    { h: "Notes", f: r => [r.older_than_classes ? `<span class="pill info" title="classes on disk are newer than this process">old classes</span>` : "",
      (r.pids || []).length > 1 ? `<span class="pill warn">${r.pids.length} processes</span>` : ""].join(" ") },
  ], o.hosts);
  const sess = o.players.sessions || [];
  $("#view").innerHTML = `<h1>Overview <span class="muted" style="font-weight:400;font-size:13px">${esc(o.label)}</span></h1>
    <div class="tiles">${tiles.map(t => `<div class="tile"><div class="k">${esc(t[0])}</div><div class="v">${t[1]}</div><div class="d">${t[2]}</div></div>`).join("")}</div>
    <div class="card section"><h2>Alerts (${o.alerts.length})</h2>${al}</div>
    <div class="card section"><h2>Hosts</h2>${rows}</div>
    <div class="grid g2">
      <div class="card"><h2>Build deployed</h2>${git.short ? kv({ "git HEAD": git.short + " (" + (git.branch || "?") + ")", "commit date": git.date, "subject": git.subject,
        "uncommitted in server_host": git.dirty_server_host }) : `<div class="muted">no git for this environment</div>`}
        <h3>Classes</h3>${kv({ "newest class file": fmtT((o.build.classes || {}).newest, true), "class files": (o.build.classes || {}).count,
          "last deployment backup": o.build.last_deploy ? o.build.last_deploy.name : "-" })}
        <div class="muted" style="margin-top:6px">A host started before the newest class file runs older code ("old classes" note).</div></div>
      <div class="card"><h2>Persistence</h2>${kv({ "gld": (o.save.persistence || {}).text || "-", "GL 300": (o.save.gl_persistence || {}).text || "-",
        "gld startup": o.save.startup ? fmtT(o.save.startup.ts, true) : "-", "last save-all": save ? fmtT(save.ts, true) : "-" })}
        <h3>Online now (${sess.length})</h3>${table([{ h: "Account", k: "account" }, { h: "Char", k: "character" }, { h: "Node", k: "node" }, { h: "Since", f: r => fmtT(r.since) }, { h: "IP", k: "ip" }], sess, { empty: "nobody (from the Frontend log)" })}</div>
      <div class="card"><h2>Storage</h2>${table([{ h: "Folder", f: r => esc(r[0]) }, { h: "Path", f: r => `<span class="mono">${esc(r[1].path)}</span>`, wrap: true }, { h: "Size", f: r => fmtB(r[1].bytes), num: true }, { h: "Files", f: r => fmtN(r[1].files), num: true }],
          Object.entries(o.sizes || {}))}</div>
      <div class="card"><h2>Machine</h2>${kv({ "CPU (all)": pct(o.machine.cpu), "RAM used": fmtB(mem.total - mem.avail) + " of " + fmtB(mem.total),
        "commit charge": fmtB(mem.commit_total - mem.commit_avail) + " of " + fmtB(mem.commit_total), "all java working sets": fmtB(o.machine.java_total_ws),
        "sum of -Xmx (all java)": fmtB(o.machine.java_total_xmx), "TCP sockets": Object.entries(o.machine.tcp_states || {}).map(([k, v]) => k + " " + v).join(", "),
        "panel cycle": fmtN(o.panel.cycle_ms, 0) + " ms", "panel started": fmtT(o.panel.started, true) })}
        ${o.panel.errors && o.panel.errors.length ? `<details><summary class="err">panel collector errors (${o.panel.errors.length})</summary><pre class="box">${esc(o.panel.errors.map(e => fmtT(e.ts) + " " + e.err).join("\n"))}</pre></details>` : ""}</div>
    </div>`;
}

// performance --------------------------------------------------------------------------------
const PERF_CHARTS = [
  ["cpu", "CPU (% of machine)", v => fmtN(v, 1) + "%"],
  ["ws", "Working set (MB)"], ["priv", "Private bytes (MB)"], ["heap", "Heap used (MB, jstat every 30 s)"],
  ["gc", "GC time (ms per s)"], ["tick", "Host loop rate (per s, target 50)"], ["sent", "Messages sent (per s)"],
  ["lin", "Link frames in (per s)"], ["lout", "Link frames out (per s)"], ["thr", "Threads"], ["hnd", "Handles"],
  ["ior", "Process I/O read (KB/s, disk + net)"], ["iow", "Process I/O write (KB/s)"], ["err", "Log errors (per min)"],
  ["conn", "Established TCP connections"], ["q", "Queued messages"],
];
const STACK_CHARTS = [
  [["players"], "Players online"], [["sql", "ops", "reads", "writes"], "dbgate rates (per s)"], [["cwreq"], "Clan web requests (per min)"],
  [["syscpu"], "Machine CPU (%)"], [["memused"], "Machine RAM used (GB)"], [["tcp"], "Stack TCP connections"],
];
async function pagePerformance(first) {
  const p = await get("/api/perf");
  if (first || !$("#perfwrap")) {
    $("#view").innerHTML = `<h1>Performance</h1>
      <div class="row section"><div class="seg" id="rng">${["1h", "6h", "24h"].map(r => `<button data-r="${r}" class="${S.range === r ? "on" : ""}">${r}</button>`).join("")}</div>
      <span class="muted">1 h = 5 s samples (memory); 6 h / 24 h = 1 min averages (also on disk: state\\history_${esc(S.env)}.jsonl). Click a legend entry to hide a host.</span></div>
      <div id="perfwrap"><div class="card section"><h2>Now</h2><div id="perfnow"></div></div>
      <div class="grid g2" id="charts">${PERF_CHARTS.map(c => `<div class="card"><div class="ctitle"><h2>${esc(c[1])}</h2></div><div id="ch_${c[0]}"></div></div>`).join("")}</div>
      <h3>Stack</h3><div class="grid g3">${STACK_CHARTS.map((c, i) => `<div class="card"><div class="ctitle"><h2>${esc(c[1])}</h2></div><div id="sch_${i}"></div></div>`).join("")}</div>
      <h3>Native services reports (latest block per host)</h3><div class="grid g2" id="svc"></div></div>`;
    $("#rng").querySelectorAll("button").forEach(b => b.onclick = () => { S.range = b.dataset.r; localSet("range", S.range); $("#rng").querySelectorAll("button").forEach(x => x.classList.toggle("on", x === b)); loadHistory(); });
  }
  $("#perfnow").innerHTML = table([
    { h: "Host", f: r => `${statusDot(r)}${hostDot(r.name)}${esc(r.name)}` },
    { h: "CPU", f: r => pct(r.cpu, 1), num: true }, { h: "Cores", f: r => fmtN(r.cores, 2), num: true },
    { h: "WS", f: r => fmtB(r.ws), num: true }, { h: "Private", f: r => fmtB(r.priv), num: true }, { h: "Peak WS", f: r => fmtB(r.peak_ws), num: true },
    { h: "Thr", k: "threads", num: true }, { h: "Handles", k: "handles", num: true },
    { h: "I/O r/w", f: r => r.up ? fmtB(r.io_r) + "/s · " + fmtB(r.io_w) + "/s" : "-", num: true },
    { h: "Loop/s", f: r => fmtN(r.tick_rate, 1), num: true },
    { h: "Sensor tick", f: r => r.tick ? `${fmtN(r.tick.hz, 1)} / ${r.tick.target} Hz · work ${r.tick.work_ms} ms · late ${r.tick.lateness_ms} ms <span class="muted">(${fmtAge(nowS() - r.tick.ts)} ago)</span>` : "-" },
    { h: "Sent/s", f: r => fmtN(r.sent_rate, 1), num: true }, { h: "Link in/out per s", f: r => r.link_in_rate == null ? "-" : fmtN(r.link_in_rate, 0) + " / " + fmtN(r.link_out_rate, 0), num: true },
    { h: "Queued", f: r => r.queued == null ? "-" : r.queued, num: true },
    { h: "Remote moves in", f: r => r.alive ? fmtN(r.alive.remote_moves_in) : "-", num: true },
  ], p.hosts) + `<div class="row" style="margin-top:8px">${p.frontend ? `<span class="pill">Frontend clients ${p.frontend.clients}</span> ` + p.frontend.links.map(l => `<span class="pill ${l.state === "up" ? "good" : "crit"}">node${l.node} ${l.state} in ${l.in} / out ${l.out}</span>`).join(" ") : ""}
    ${p.dbgate ? `<span class="pill">dbgate objects ${fmtN(p.dbgate.kv.objects)}</span><span class="pill">sql ${fmtN(p.dbgate.kv.sql)}</span><span class="pill">ops ${fmtN(p.dbgate.kv.ops)}</span>` : ""}
    ${p.clanweb ? `<span class="pill" title="${esc(p.clanweb.text)}">clanweb requests ${fmtN(p.clanweb.kv.requests)}</span>` : ""}</div>`;
  $("#svc").innerHTML = p.hosts.filter(h => h.services).map(h => `<div class="card"><h2>${hostDot(h.name)}${esc(h.name)} <span class="muted" style="font-weight:400">${fmtT(h.services.ts, true)}</span></h2><pre class="box">${esc(h.services.text)}</pre></div>`).join("") || `<div class="muted">none yet</div>`;
}
async function loadHistory() {
  if (!$("#charts")) return;
  const h = await get("/api/history", { range: S.range });
  for (const [k, title, fmt] of PERF_CHARTS) {
    const el = $("#ch_" + k); if (!el) continue;
    lineChart(el, { t: h.t, title, fmt, series: HOSTS.map(n => ({ key: n, name: n, color: HC[n], values: (h.hosts[n] || {})[k] || [] })),
      emptyNote: k === "tick" || k === "sent" ? "from the alive lines (game nodes)" : "" });
  }
  STACK_CHARTS.forEach(([keys, title], i) => {
    const el = $("#sch_" + i); if (!el) return;
    lineChart(el, { t: h.t, title, series: keys.map((k, j) => ({ key: "s_" + k, name: k, color: COLORS[j], values: h.stack[k] || [] })), height: 140 });
  });
}

// JVM ------------------------------------------------------------------------------------------
async function pageJvm() {
  const j = await get("/api/jvm");
  const mem = j.machine.mem || {};
  const rows = j.hosts;
  $("#view").innerHTML = `<h1>JVM</h1>
    <div class="tiles">
      <div class="tile"><div class="k">Sum of -Xmx (all java)</div><div class="v">${fmtB(j.machine.java_total_xmx)}</div><div class="d">physical RAM ${fmtB(mem.total)}</div></div>
      <div class="tile"><div class="k">All java working sets</div><div class="v">${fmtB(j.machine.java_total_ws)}</div><div class="d">${fmtB(mem.avail)} RAM free</div></div>
      <div class="tile"><div class="k">Other java processes</div><div class="v">${(j.others || []).length}</div><div class="d">not part of this stack (tests, map lab / live)</div></div></div>
    <div class="card section"><h2>Heap and GC (jstat -gc every 30 s)</h2>${table([
      { h: "Host", f: r => `${hostDot(r.name)}${esc(r.name)}` }, { h: "PID", k: "pid", num: true },
      { h: "GC", f: r => esc((r.gc || "-").replace("Use", "").replace("GC", "")) },
      { h: "Max heap", f: r => fmtB(r.max_heap) + (r.up && !r.xmx_flag ? ` <span class="pill warn" title="no -Xmx: JVM default 1/4 of RAM">default</span>` : ""), num: true },
      { h: "Heap used / max", f: r => r.max_heap ? barMeter(r.heap_used / r.max_heap, fmtB(r.heap_used)) : "-" },
      { h: "Committed", f: r => fmtB(r.heap_cap), num: true },
      { h: "Old gen", f: r => r.old_cap ? barMeter(r.old_used / r.old_cap, fmtB(r.old_used)) : "-" },
      { h: "Metaspace", f: r => fmtB(r.meta_used), num: true },
      { h: "Young GCs", f: r => r.ygc == null ? "-" : `${fmtN(r.ygc)} <span class="muted">${fmtN(r.ygct, 2)} s</span>`, num: true },
      { h: "Full GCs", f: r => r.fgc == null ? "-" : `${fmtN(r.fgc)} <span class="muted">${fmtN(r.fgct, 2)} s</span>`, num: true },
      { h: "GC ms/s", f: r => fmtN(r.gc_ms_rate, 1), num: true },
      { h: "Tools", f: r => r.up ? `<button class="btn small" data-jc="Thread.print" data-h="${r.name}">threads</button> <button class="btn small" data-jc="VM.flags" data-h="${r.name}">flags</button> <button class="btn small" data-jc="VM.command_line" data-h="${r.name}">cmd</button>` : "" },
      { h: "", f: r => r.error ? `<span class="err" title="${esc(r.error)}">jstat failed</span>` : "" },
    ], rows)}</div>
    <div class="grid g2">${rows.filter(r => r.hist && r.hist.length > 1).map(r => `<div class="card"><div class="ctitle"><h2>${hostDot(r.name)}${esc(r.name)} heap (MB)</h2><span class="now">since panel start</span></div><div id="jh_${r.name}"></div></div>`).join("")}</div>
    <h3>Recommendations (staged, not applied - they would go into the host args in stack.ps1)</h3>
    <div class="card section">${rows.filter(r => r.recommendations && r.recommendations.length).map(r => `<div style="margin-bottom:8px"><b>${esc(r.name)}</b><ul>${r.recommendations.map(x => `<li>${esc(x)}</li>`).join("")}</ul></div>`).join("") || `<div class="muted">none</div>`}</div>
    <h3>Other java processes on this machine</h3><div class="card">${table([{ h: "PID", k: "pid", num: true }, { h: "WS", f: r => fmtB(r.ws), num: true }, { h: "Xmx", f: r => fmtB(r.xmx), num: true }, { h: "Threads", k: "threads", num: true }, { h: "Started", f: r => fmtT(r.created, true) }, { h: "Command line", f: r => `<span class="mono">${esc(r.cmdline)}</span>`, wrap: true }], j.others || [])}</div>`;
  rows.filter(r => r.hist && r.hist.length > 1).forEach(r => {
    lineChart($("#jh_" + r.name), { t: r.hist.map(x => x[0]), height: 120, series: [{ key: "jh_heap_" + r.name, name: "heap used", color: HC[r.name], values: r.hist.map(x => x[1]) }, { key: "jh_old_" + r.name, name: "old gen", color: "#9085e9", values: r.hist.map(x => x[2]) }] });
  });
  document.querySelectorAll("[data-jc]").forEach(b => b.onclick = () => runJcmd(b.dataset.h, b.dataset.jc));
}
async function runJcmd(host, command) {
  const r = await confirmAction("jcmd", { host, command });
  if (!r) return;
  const sum = r.summary ? `<div class="row">${Object.entries(r.summary.states || {}).map(([k, v]) => `<span class="pill">${esc(k)} ${v}</span>`).join(" ")} <span class="pill">${r.summary.threads} threads</span> ${r.summary.deadlock ? `<span class="pill crit">DEADLOCK</span>` : ""}</div>` : "";
  modal(`<h2>jcmd ${esc(command)} - ${esc(host)}</h2>${sum}<pre class="box" style="max-height:60vh">${esc(r.output)}</pre>
    <div class="actions"><a class="btn" href="/api/download?file=${encodeURIComponent(r.file)}">Download</a><button class="btn primary" data-close>Close</button></div>`, true);
}

// logs ------------------------------------------------------------------------------------------
async function pageLogs(first) {
  if (first || !$("#logwrap")) {
    const [list, stats] = await Promise.all([get("/api/logs/list"), get("/api/logs/stats")]);
    if (!S.logFile || ![...list.files, ...list.runs.flatMap(r => r.files)].some(f => f.id === S.logFile)) S.logFile = (list.files.find(f => f.host === "gl" && !/_prev|_console/.test(f.name)) || list.files[0] || {}).id;
    const opts = `<optgroup label="current">` + list.files.map(f => `<option value="${esc(f.id)}" ${f.id === S.logFile ? "selected" : ""}>${esc(f.name)} (${fmtB(f.bytes)})</option>`).join("") + `</optgroup>` +
      list.runs.map(r => `<optgroup label="run ${esc(r.run)}">` + r.files.map(f => `<option value="${esc(f.id)}" ${f.id === S.logFile ? "selected" : ""}>${esc(f.name)} (${fmtB(f.bytes)})</option>`).join("") + `</optgroup>`).join("");
    $("#view").innerHTML = `<h1>Logs</h1><div id="logwrap">
      <div class="card section"><div class="row"><select id="lfile" style="max-width:420px">${opts}</select>
        <select id="llevel"><option value="">all levels</option><option value="E" ${S.logLevel === "E" ? "selected" : ""}>errors</option><option value="EW" ${S.logLevel === "EW" ? "selected" : ""}>errors + warnings</option><option value="W" ${S.logLevel === "W" ? "selected" : ""}>warnings</option></select>
        <input type="text" id="lq" placeholder="filter (substring)" value="${esc(S.logQ)}" style="width:220px">
        <label class="chk"><input type="checkbox" id="lfollow" ${S.logFollow ? "checked" : ""}> follow</label>
        <button class="btn small" id="lgo">Apply</button>
        <span class="spacer"></span>
        <input type="text" id="sq" placeholder="search all logs" style="width:200px"><label class="chk"><input type="checkbox" id="sre"> regex</label><button class="btn small" id="sgo">Search all</button></div>
        <div id="lmeta" class="muted" style="margin:6px 0"></div><div class="logview" id="lview"></div></div>
      <div class="grid g2"><div class="card"><div class="ctitle"><h2>Errors / warnings per hour</h2><select id="hhost"><option value="">all hosts</option>${HOSTS.map(h => `<option>${h}</option>`).join("")}</select></div><div id="hbars"></div>
          <h3>Totals since the panel started reading</h3>${table([{ h: "Host", f: r => hostDot(r[0]) + esc(r[0]) }, { h: "Errors", f: r => fmtN(r[1].E), num: true }, { h: "Warnings", f: r => fmtN(r[1].W), num: true }, { h: "Lines", f: r => fmtN(r[1].lines), num: true }, { h: "Log restarts", f: r => r[1].resets, num: true }], Object.entries(stats.totals))}</div>
        <div class="card"><h2>Recent exceptions (${stats.exceptions.length})</h2><div style="max-height:420px;overflow:auto">${stats.exceptions.map(e => `<details><summary><span class="lv-${e.level}">${fmtT(e.ts, true)}</span> ${hostDot(e.host)}<b>${esc(e.host)}</b> ${esc(e.msg.slice(0, 160))}</summary><pre class="box">${esc(e.msg + "\n" + e.trace.join("\n"))}</pre></details>`).join("") || `<div class="muted">none</div>`}</div></div></div>
      <div class="card section" style="margin-top:12px"><h2>Most frequent errors and warnings (numbers, GUIDs and quoted text normalised)</h2>${table([
        { h: "Lvl", f: r => `<span class="lv-${r.level}">${r.level}</span>` }, { h: "Host", f: r => hostDot(r.host) + esc(r.host) }, { h: "Count", f: r => fmtN(r.count), num: true },
        { h: "Last", f: r => fmtT(r.last, true) }, { h: "Pattern", f: r => `<span class="mono" title="${esc(r.sample)}">${esc(r.pattern)}</span>`, wrap: true },
        { h: "", f: r => `<button class="btn small" data-find="${esc(r.sample.slice(0, 60))}" data-host="${esc(r.file)}">find</button>` }], stats.top, { maxh: 520 })}</div></div>`;
    S._hourly = stats.hourly;
    const drawBars = () => {
      const h = $("#hhost").value;
      const acc = {};
      for (const [host, rows] of Object.entries(S._hourly)) if (!h || h === host) for (const r of rows) { acc[r[0]] = acc[r[0]] || [r[0], 0, 0, 0]; acc[r[0]][1] += r[1]; acc[r[0]][2] += r[2]; acc[r[0]][3] += r[3]; }
      const cur = Math.floor(nowS() / 3600) * 3600, slots = [];
      for (let i = 23; i >= 0; i--) { const k = cur - i * 3600; slots.push(acc[k] || [k, 0, 0, 0]); }
      hourBars($("#hbars"), slots, "errors per hour (last 24 h)");
    };
    $("#hhost").onchange = drawBars; drawBars();
    const apply = () => { S.logFile = $("#lfile").value; S.logLevel = $("#llevel").value; S.logQ = $("#lq").value; S.logFollow = $("#lfollow").checked; loadTail(true); };
    $("#lgo").onclick = apply; $("#lfile").onchange = apply; $("#llevel").onchange = apply; $("#lfollow").onchange = apply;
    $("#lq").onkeydown = e => { if (e.key === "Enter") apply(); };
    const search = async () => {
      const q = $("#sq").value; if (!q) return;
      const r = await get("/api/logs/search", { q, regex: $("#sre").checked ? "1" : "0", file: "all", max: 600 }).catch(e => ({ error: e.message }));
      if (r.error) return toast(r.error);
      S.logFollow = false; $("#lfollow").checked = false;
      $("#lmeta").textContent = `${r.results.length} match(es) for "${q}" across all current logs${r.truncated ? " (truncated)" : ""}`;
      renderLines(r.results.map(x => ({ text: x.text, lv: x.lv, n: x.n, file: x.file.replace("cur:", "") })), q);
    };
    $("#sgo").onclick = search; $("#sq").onkeydown = e => { if (e.key === "Enter") search(); };
    document.querySelectorAll("[data-find]").forEach(b => b.onclick = () => { $("#lq").value = b.dataset.find; const opt = [...$("#lfile").options].find(o => o.value === "cur:" + b.dataset.host); if (opt) $("#lfile").value = opt.value; $("#lfollow").checked = false; apply(); window.scrollTo(0, 0); });
    await loadTail(true);
  } else if (S.logFollow) {
    await loadTail(false);
  }
}
async function loadTail(scroll) {
  if (!S.logFile) return;
  const r = await get("/api/logs/tail", { file: S.logFile, n: 800, level: S.logLevel, q: S.logQ });
  const v = $("#lview"); if (!v) return;
  const atBottom = v.scrollTop + v.clientHeight >= v.scrollHeight - 30;
  $("#lmeta").textContent = `${S.logFile.replace(/^cur:|^run:/, "")}: ${r.lines.length} line(s)${r.filtered ? " matching the filter" : " (tail)"}${r.bytes ? ", " + fmtB(r.bytes) : ""}`;
  renderLines(r.lines, S.logQ);
  if (scroll || (S.logFollow && atBottom)) v.scrollTop = v.scrollHeight;
}
function renderLines(lines, q) {
  const v = $("#lview");
  const hl = q ? new RegExp(q.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"), "gi") : null;
  v.innerHTML = lines.map(l => {
    let t = esc(l.text);
    if (hl) t = t.replace(hl, m => `<mark>${m}</mark>`);
    const pre = l.file ? `<span class="ln">${esc(l.file)}:${l.n || ""}</span> ` : l.n ? `<span class="ln">${l.n}</span>` : "";
    return `<div class="lv-${l.lv || "I"}">${pre}${t}</div>`;
  }).join("") || `<span class="muted">no lines</span>`;
}

// players ------------------------------------------------------------------------------------------
async function pagePlayers() {
  const p = await get("/api/players");
  const sf = p.status || {};
  const hd = p.holdings;
  const aikv = p.ai ? p.ai.kv : null;
  const pickKv = (o, keys) => o ? Object.fromEntries(keys.filter(k => o[k] != null).map(k => [k, o[k]])) : {};
  $("#view").innerHTML = `<h1>Players & world</h1>
    <div class="tiles">
      <div class="tile"><div class="k">Online (status file)</div><div class="v">${sf.online == null ? "-" : sf.online}</div><div class="d">${sf.exists ? (sf.fresh ? "fresh, " : "STALE, ") + fmtAge(sf.age) + " old" : "missing"}</div></div>
      <div class="tile"><div class="k">Client sockets</div><div class="v">${(p.client_sockets || []).length}</div><div class="d">established on the client port</div></div>
      <div class="tile"><div class="k">Accounts</div><div class="v">${p.accounts.length}</div><div class="d">${p.characters.length} characters</div></div>
      <div class="tile"><div class="k">Clans</div><div class="v">${p.clans.length}</div><div class="d">${hd ? hd.owned + " of " + hd.count + " holdings owned" : "holdings: run a dump"}</div></div></div>
    <div class="grid g2">
      <div class="card"><h2>Online now (Frontend log)</h2>${table([{ h: "Account", k: "account" }, { h: "Character", f: r => esc(r.character_name || r.character) }, { h: "Client node", k: "node", num: true }, { h: "Home", k: "home" }, { h: "Since", f: r => fmtT(r.since, true) }, { h: "IP", k: "ip" }, { h: "Last teleport pos", f: r => r.pos ? r.pos.map(x => fmtN(x, 0)).join(", ") : "-" }], p.sessions, { empty: "nobody online" })}
        <div class="muted" style="margin-top:6px">Live positions need the staged Frontend "sessions" command; the log only has teleport targets.</div>
        <h3>Recent sessions</h3>${table([{ h: "Account", k: "account" }, { h: "Character", f: r => esc(r.character_name || r.character || "-") }, { h: "Login", f: r => fmtT(r.since, true) }, { h: "Logout", f: r => fmtT(r.gone, true) }, { h: "Length", f: r => fmtAge((r.duration_ms || 0) / 1000), num: true }, { h: "Records in/out", f: r => fmtN(r.records_in) + " / " + fmtN(r.records_out), num: true }], p.history, { empty: "none in the current Frontend log", maxh: 300 })}
        <h3>Logins</h3>${table([{ h: "Time", f: r => fmtT(r.ts, true) }, { h: "Result", f: r => r.ok ? `<span class="pill good">ok</span>` : `<span class="pill crit">refused</span>` }, { h: "Account", k: "account" }], p.auth, { empty: "none in the current Frontend log", maxh: 240 })}</div>
      <div class="card"><h2>Accounts (no password data)</h2>${table([{ h: "Name", k: "name" }, { h: "ID", k: "id", num: true }, { h: "Access", f: r => r.accessLevel === "16" ? `<span class="pill info">ADMIN 16</span>` : esc(r.accessLevel) }, { h: "Characters", f: r => esc((r.character_names || []).join(", ") || r.characters || "-"), wrap: true }, { h: "Created", k: "created" }, { h: "By", k: "createdBy" }, { h: "Email", k: "email" }, { h: "Pw", f: r => r.has_password ? "hashed" : `<span class="muted">shared</span>` }], p.accounts)}
        <h3>Characters (login_characters.tsv)</h3>${table([{ h: "Char ID", k: "CharacterID", num: true }, { h: "Account", k: "AccountID", num: true }, { h: "Name", f: r => esc(r.FirstName + " " + r.LastName) }, { h: "Race", k: "Race" }, { h: "Gender", k: "Gender" }, { h: "Last update", k: "LastUpdate" }, { h: "Enabled", k: "Enabled" }], p.characters)}
        <h3>Clans</h3>${table([{ h: "Clan", k: "ClanName" }, { h: "Motto", k: "ClanMotto", wrap: true }, { h: "Accepts", k: "AcceptMembers" }, { h: "Created", k: "created" }], p.clans)}
        <h3>Player info</h3>${table([{ h: "Char", f: r => esc(r.name || r.CharacterID) }, { h: "Alignment", k: "Alignment", num: true }, { h: "Clan", k: "ClanName" }, { h: "Rank", k: "Rank", num: true }], p.player_info)}</div>
    </div>
    <div class="card section" style="margin-top:12px"><div class="ctitle"><h2>Holdings (HoldingTool dump)</h2><span><span class="muted">${hd ? "dumped " + fmtT(hd.ts, true) : "not dumped yet"}</span> <button class="btn small primary" id="hdump">Dump now</button></span></div>
      ${hd ? table([{ h: "Name", k: "name" }, { h: "Type", k: "type" }, { h: "Owner", f: r => r.owner ? `<b>${esc(r.owner)}</b>` : `<span class="muted">unowned</span>` }, { h: "Power", f: r => fmtN(r.power), num: true }, { h: "Elements", k: "elements", num: true }, { h: "Built", f: r => fmtN(r.built), num: true }, { h: "Built %", f: r => r.elements ? barMeter(r.built / r.elements, pct(r.built / r.elements * 100, 0)) : "-" }, { h: "Key", f: r => `<span class="mono muted">${esc(r.key)}</span>` }],
        hd.rows.slice().sort((a, b) => (b.owner ? 1 : 0) - (a.owner ? 1 : 0) || b.built - a.built), { maxh: 480 }) : `<div class="muted">Press "Dump now" (reads a copy of storage\\objects.dat; read-only).</div>`}</div>
    <div class="grid g2"><div class="card"><h2>AI node 400 (latest services report)</h2>${aikv ? kv(pickKv(aikv, Object.keys(aikv).filter(k => /^(report|navmesh|sensors|relations|walk|shooter|tick)\./.test(k)).slice(0, 40))) : `<div class="muted">no report yet</div>`}
        <div class="muted" style="margin-top:6px">${p.spawnpoint_queries ? fmtN(p.spawnpoint_queries.count) + " spawn-point navmesh queries logged" : ""}${p.ai_alive ? " · remote moves in " + fmtN(p.ai_alive.remote_moves_in) : ""}</div></div>
      <div class="card"><h2>GameLogic 300 (latest services report)</h2>${p.gl_services ? kv(pickKv(p.gl_services.kv, Object.keys(p.gl_services.kv).filter(k => /^(report|sensors|relations|shooter|walk|tick)\./.test(k)).slice(0, 40))) : `<div class="muted">no report yet</div>`}</div></div>`;
  $("#hdump").onclick = async () => { const r = await confirmAction("holdings", {}); if (r && r.job) watchJob(r.job, () => refresh(true)); };
}

// database ------------------------------------------------------------------------------------------
async function pageDatabase() {
  const d = await get("/api/database");
  const rep = d.report || {};
  const tables = rep.tables ? Object.entries(rep.tables).map(([k, v]) => ({ k, v })) : [];
  $("#view").innerHTML = `<h1>Database</h1>
    <div class="tiles">${["objects", "sql", "ops", "reads", "writes", "deletes", "ranges"].map(k => `<div class="tile"><div class="k">${k}</div><div class="v">${fmtN((rep.kv || {})[k])}</div><div class="d">${rep.rates && rep.rates[k] != null ? fmtN(rep.rates[k] * 60, 1) + " per min" : ""}</div></div>`).join("")}</div>
    <div class="muted section">dbgate report ${rep.ts ? fmtT(rep.ts, true) : "not seen"} (cumulative since the gate started; rates from the last two reports). Backups: <span class="mono">${esc(d.backup_dir)}</span></div>
    <div class="grid g2">
      <div class="card"><h2>Tables (rows, from the report)</h2>${table([{ h: "Table", k: "k" }, { h: "Rows", f: r => fmtN(r.v), num: true }], tables.sort((a, b) => b.v - a.v), { maxh: 400 })}</div>
      <div class="card"><h2>Files in the dbgate folder</h2>${table([{ h: "File", k: "name" }, { h: "Size", f: r => fmtB(r.bytes), num: true }, { h: "Rows", f: r => fmtN(r.rows), num: true }, { h: "Modified", f: r => fmtT(r.mtime, true) }], d.files, { maxh: 400 })}</div>
      <div class="card"><h2>Most frequent SQL (normalised)</h2>${table([{ h: "Count", k: "count", num: true }, { h: "DB", k: "db" }, { h: "Statement", f: r => `<span class="mono">${esc(r.stmt)}</span>`, wrap: true }], d.sql, { maxh: 420 })}</div>
      <div class="card"><h2>Storage operations by class</h2>${table([{ h: "Op", k: "op" }, { h: "Category", k: "category", num: true }, { h: "Class", k: "cls" }, { h: "Count", f: r => fmtN(r.count), num: true }], d.ops, { maxh: 420 })}</div>
      <div class="card"><h2>Backups (${d.backups.length})</h2>${table([{ h: "Zip", k: "name" }, { h: "Size", f: r => fmtB(r.bytes), num: true }, { h: "Age", f: r => fmtAge(nowS() - r.mtime), num: true }], d.backups, { maxh: 360 })}
        <h3>Deployment backups</h3>${table([{ h: "Name", k: "name" }, { h: "When", f: r => fmtT(r.mtime, true) }], d.deploys, { maxh: 260, empty: "none for this environment" })}</div>
      <div class="card"><h2>events.log (newest first)</h2><pre class="box">${esc(d.events.join("\n"))}</pre></div></div>`;
}

// network ------------------------------------------------------------------------------------------
async function pageNetwork() {
  const n = await get("/api/network");
  $("#view").innerHTML = `<h1>Network</h1>
    <div class="row section">${Object.entries(n.tcp_states || {}).sort((a, b) => b[1] - a[1]).map(([k, v]) => `<span class="pill">${esc(k)} ${fmtN(v)}</span>`).join(" ")}<span class="muted">machine-wide TCP sockets</span></div>
    <div class="card section"><h2>Per host</h2>${table([
      { h: "Host", f: r => `${statusDot(r)}${hostDot(r.name)}${esc(r.name)}` },
      { h: "Listening", f: r => (r.listen || []).map(l => `<span class="pill ${l.public ? "warn" : ""}" title="${l.public ? "all interfaces" : "loopback"}">${esc(l.addr)}:${l.port}</span>`).join(" ") || "-", wrap: true },
      { h: "Expected", f: r => (r.expected || []).join(", ") || "-" },
      { h: "Missing", f: r => { const have = new Set((r.listen || []).map(l => l.port)); const miss = (r.expected || []).filter(p => !have.has(p)); return r.up && miss.length ? `<span class="err">${miss.join(", ")}</span>` : "-"; } },
      { h: "Established", k: "established", num: true },
      { h: "States", f: r => Object.entries(r.states || {}).map(([k, v]) => `${k} ${v}`).join(", "), wrap: true },
      { h: "Top peers", f: r => (r.peers || []).slice(0, 6).map(p => `${esc(p[0])}${p[1] > 1 ? " ×" + p[1] : ""}`).join(", "), wrap: true },
    ], n.hosts)}<div class="muted" style="margin-top:6px">Yellow = listening on all interfaces. Client port ${n.client_port} and HTTP ${n.http_port} are meant to be public; node ports (31xxx / 36xxx) should be firewalled.</div></div>
    <div class="grid g2"><div class="card"><h2>Game clients connected (port ${n.client_port})</h2>${table([{ h: "Remote", k: "remote" }, { h: "Port", k: "rport", num: true }], n.clients || [], { empty: "no client sockets" })}</div>
      <div class="card"><h2>Frontend node links (last report)</h2>${n.frontend ? table([{ h: "Node", k: "node" }, { h: "State", f: r => `<span class="pill ${r.state === "up" ? "good" : "crit"}">${r.state}</span>` }, { h: "In", k: "in", num: true }, { h: "Out", k: "out", num: true }], n.frontend.links) + `<div class="muted">${fmtT(n.frontend.ts, true)}</div>${n.frontend.detail ? `<pre class="box">${esc(n.frontend.detail.join("\n"))}</pre>` : ""}` : `<div class="muted">no report yet</div>`}</div></div>`;
}

// controls ------------------------------------------------------------------------------------------
async function pageControls(first) {
  const [o, jobs] = await Promise.all([get("/api/overview"), get("/api/jobs", { env: S.env })]);
  S.liveDry = S.env === "live" ? o.dry_run : S.liveDry;
  envBadge();
  if (!first && $("#ctlwrap")) { $("#jobs").innerHTML = jobsTable(jobs.jobs); bindJobs(); updateHostButtons(o); return; }
  const isLive = S.env === "live";
  const hostRows = o.hosts.map(h => `<tr><td class="wrap">${statusDot(h)}${hostDot(h.name)}<b>${esc(h.name)}</b> <span class="muted">${esc(h.label)}</span>${["stats", "gl", "gld"].includes(h.name) ? `<div class="muted" style="font-size:11px;margin-left:30px">acts on the whole game group (stats, gl, gld, ai, webgate)</div>` : ""}</td>
      <td class="num" data-up="${h.name}">${h.up ? "up " + fmtAge(h.uptime) : `<span class="err">down</span>`}</td>
      <td><button class="btn small" data-act="start" data-h="${h.name}">Start</button> <button class="btn small danger" data-act="restart" data-h="${h.name}">Restart</button> <button class="btn small danger" data-act="stop" data-h="${h.name}">Stop</button></td>
</tr>`).join("");
  $("#view").innerHTML = `<h1>Controls <span class="muted" style="font-weight:400;font-size:13px">${esc(o.label)}</span></h1><div id="ctlwrap">
    ${isLive ? `<div class="card section"><div class="row"><b>Live controls:</b> ${o.dry_run ? `<span class="drybadge">DRY RUN</span> <span class="sub">buttons only show the command they would run</span>` : `<span class="livebadge">ARMED</span> <span class="sub">buttons really stop / start live hosts</span>`}
      <span class="spacer"></span><button class="btn ${o.dry_run ? "danger" : "primary"}" id="drytoggle">${o.dry_run ? "Arm live controls" : "Back to dry run"}</button></div></div>`
      : `<div class="card section"><span class="pill info">test stack</span> <span class="sub">Map lab controls run for real against the map lab's server\\maplab_stack.ps1 (DFI_MAPLAB_DIR) (isolated ports 36xxx / 21500). Its files are never written by the panel.</span></div>`}
    <div class="grid g2">
      <div class="card"><h2>Stack (${esc(S.linux ? "linux/stack.sh" : isLive ? "stack.ps1" : "maplab_stack.ps1")})</h2>
        <div class="row section"><button class="btn primary" data-act="start">Start all</button><button class="btn danger" data-act="restart" data-h="gl">Restart game group</button><button class="btn danger" data-act="restart">Full restart</button><button class="btn danger" data-act="stop">Stop all</button></div>
        <div class="tw"><table><tbody>${hostRows}</tbody></table></div>
        <div class="muted" style="margin-top:8px">Output of every run goes to a file (state\\jobs), never a pipe. The script expands gl / gld / stats to the whole group itself (STATE_OF_THE_WORK "Live stack restart").</div></div>
      <div class="card"><h2>Maintenance</h2>
        <div class="row"><button class="btn primary" data-simple="backup">Backup now</button><span class="sub">${S.linux ? "linux/backup_db.sh (dbgate + accounts tar.gz, keeps 20)" : isLive ? "backup_db.ps1 (dbgate + accounts zip, keeps 20)" : "panel zip of the map lab dbgate into state\\maplab_backups"}</span></div>
        <div class="row"><button class="btn" data-simple="holdings">Holdings dump</button><span class="sub">HoldingTool dump (city owners, built elements) - see Players & world</span></div>
        <div class="row"><button class="btn" data-simple="diag">Diagnostics bundle</button><span class="sub">zip of recent logs + status + panel snapshots, then download</span></div>
        ${S.linux ? "" : `<div class="row"><span class="sub">Open folder:</span>${(isLive ? ["logs", "archive", "backups", "dbgate", "panel"] : ["logs", "backups", "dbgate", "panel"]).map(f => `<button class="btn small" data-folder="${f}">${f}</button>`).join("")}</div>`}
        <h3>Players</h3>
        <div class="row"><input type="text" id="bmsg" placeholder="broadcast text" style="flex:1" disabled><button class="btn" disabled title="needs a server change - see Staged">Broadcast</button></div>
        <div class="row"><input type="text" id="kname" placeholder="account to kick" disabled><button class="btn danger" disabled title="needs a server change - see Staged">Kick</button><button class="btn" disabled title="needs a server change - see Staged">Save-all now</button></div>
        <div class="muted" style="margin-top:4px">Broadcast, kick and an on-demand save-all have no server-side entry point today (GM commands only travel from a game client's chat). Staged as a localhost admin port on the Frontend: <a href="#staged">Staged changes</a>. The gld saves everything every 1200 s by itself.</div>
        ${isLive ? `<h3>Launcher message of the day</h3><div class="row"><input type="text" id="motd" maxlength="300" style="flex:1" placeholder="news.json motd"><button class="btn" id="motdset">Set</button></div><div class="muted">Shown by the launcher (GET /api/status); not in-game.</div>` : ""}
      </div></div>
    <div class="card section" style="margin-top:12px"><h2>Jobs</h2><div id="jobs">${jobsTable(jobs.jobs)}</div></div></div>`;
  document.querySelectorAll("[data-act]").forEach(b => b.onclick = async () => {
    const only = b.dataset.h ? [b.dataset.h] : [];
    const r = await confirmAction(b.dataset.act, { only });
    if (r && r.job) watchJob(r.job);
  });
  document.querySelectorAll("[data-simple]").forEach(b => b.onclick = async () => { const r = await confirmAction(b.dataset.simple, {}); if (r && r.job) watchJob(r.job); });
  document.querySelectorAll("[data-folder]").forEach(b => b.onclick = async () => { await confirmAction("open_folder", { folder: b.dataset.folder }); });
  if ($("#drytoggle")) $("#drytoggle").onclick = async () => { const r = await confirmAction("settings", { live_dry_run: !o.dry_run }, true); if (r) { S.liveDry = r.live_dry_run; render(); } };
  if ($("#motdset")) $("#motdset").onclick = async () => { const r = await confirmAction("motd", { motd: $("#motd").value }); if (r && r.job) watchJob(r.job); else if (r) toast("message of the day set"); };
  bindJobs();
}
function updateHostButtons(o) { o.hosts.forEach(h => { const c = document.querySelector(`[data-up="${h.name}"]`); if (c) c.innerHTML = h.up ? "up " + fmtAge(h.uptime) : `<span class="err">down</span>`; }); }
function jobsTable(jobs) {
  return table([{ h: "Started", f: r => fmtT(r.started, true) }, { h: "Env", k: "env" }, { h: "Job", f: r => esc(r.title) },
    { h: "State", f: r => `<span class="pill ${r.state === "ok" ? "good" : r.state === "failed" ? "crit" : r.state === "dry-run" ? "info" : "warn"}">${esc(r.state)}</span>` },
    { h: "rc", k: "rc", num: true }, { h: "Took", f: r => r.finished ? fmtN(r.finished - r.started, 1) + " s" : "...", num: true },
    { h: "", f: r => `<button class="btn small" data-job="${r.id}">output</button>` }], jobs, { empty: "no jobs yet" });
}
function bindJobs() { document.querySelectorAll("[data-job]").forEach(b => b.onclick = () => watchJob(b.dataset.job)); }

// audit / staged ------------------------------------------------------------------------------------
async function pageAudit() {
  const a = await get("/api/audit");
  $("#view").innerHTML = `<h1>Audit log</h1><div class="muted section">Every login and control action (state\\audit.log, JSON lines).</div><div class="card">${table([
    { h: "Time", k: "ts" }, { h: "Env", k: "env" }, { h: "Action", f: r => `<b>${esc(r.action)}</b>` }, { h: "Dry run", f: r => r.dry_run ? `<span class="pill info">dry</span>` : "" },
    { h: "Result", k: "result" }, { h: "Params", f: r => `<span class="mono">${esc(JSON.stringify(r.params))}</span>`, wrap: true }, { h: "Client", k: "client" }], a.entries)}</div>`;
}
async function pageStaged(first) {
  if (!first) return;
  const s = await get("/api/staged");
  $("#view").innerHTML = `<h1>Staged server changes</h1><div class="muted section">Not applied. Source: Source\\admin_panel\\STAGED_SERVER_CHANGES.md</div><div class="card">${mdLite(s.text)}</div>`;
}
function mdLite(t) {
  const out = []; let inList = false;
  for (const raw of t.split("\n")) {
    let l = esc(raw).replace(/`([^`]+)`/g, "<code>$1</code>").replace(/\*\*([^*]+)\*\*/g, "<b>$1</b>");
    if (/^#{1,3} /.test(raw)) { if (inList) { out.push("</ul>"); inList = false; } const lvl = raw.match(/^#+/)[0].length; out.push(`<h${lvl + 1} style="margin-top:14px">${l.replace(/^#+ /, "")}</h${lvl + 1}>`); continue; }
    if (/^\s*\* /.test(raw)) { if (!inList) { out.push("<ul>"); inList = true; } out.push("<li>" + l.replace(/^\s*\* /, "") + "</li>"); continue; }
    if (/^\s{2,}\S/.test(raw) && inList) { out[out.length - 1] = out[out.length - 1].replace(/<\/li>$/, " " + l.trim() + "</li>"); continue; }
    if (inList) { out.push("</ul>"); inList = false; }
    out.push(raw.trim() ? `<p style="margin:6px 0">${l}</p>` : "");
  }
  if (inList) out.push("</ul>");
  return out.join("\n");
}

// ------------------------------------------------------------------------------------------ modal / actions
function modal(html, wide) {
  closeModal();
  const bg = document.createElement("div"); bg.className = "modal-bg"; bg.id = "mbg";
  bg.innerHTML = `<div class="modal ${wide ? "wide" : ""}">${html}</div>`;
  bg.addEventListener("click", e => { if (e.target === bg || e.target.hasAttribute("data-close")) closeModal(); });
  document.body.appendChild(bg);
  return bg;
}
function closeModal() { const m = $("#mbg"); if (m) { if (m._timer) clearInterval(m._timer); m.remove(); } }
document.addEventListener("keydown", e => { if (e.key === "Escape") closeModal(); });

/** preview -> confirm dialog stating the effect -> run. Returns the run result or null. */
async function confirmAction(action, params, forceConfirm) {
  let pv;
  try { pv = await post("/api/action", { env: S.env, action, params, preview: true }); }
  catch (e) { toast(e.message); return null; }
  const armedLive = S.env === "live" && !pv.dry_run && pv.danger;
  const needType = armedLive && ["start", "stop", "restart"].includes(action);
  return new Promise(resolve => {
    const bg = modal(`<h2>${esc(pv.title)} ${pv.dry_run ? `<span class="drybadge">DRY RUN</span>` : S.env === "live" && pv.danger ? `<span class="livebadge">LIVE</span>` : ""}</h2>
      <ul>${pv.effect.map(x => `<li>${esc(x)}</li>`).join("")}</ul>
      ${pv.cmdline ? `<div class="muted">Command</div><pre class="box">${esc(pv.cmdline)}</pre>` : ""}
      ${needType ? `<div style="margin-top:10px">Type <b>live</b> to confirm: <input type="text" id="ctype" autocomplete="off" style="width:90px"></div>` : ""}
      <div class="actions"><button class="btn" data-close>Cancel</button><button class="btn ${pv.danger ? "danger" : "primary"}" id="cgo">${pv.dry_run ? "Show (dry run)" : "Confirm"}</button></div>`);
    let done = false;
    const finish = v => { if (!done) { done = true; resolve(v); } };
    bg.addEventListener("click", e => { if (e.target === bg || e.target.hasAttribute("data-close")) finish(null); });
    $("#cgo").onclick = async () => {
      if (needType && $("#ctype").value.trim() !== "live") { $("#ctype").focus(); return; }
      $("#cgo").disabled = true;
      try { const r = await post("/api/action", { env: S.env, action, params, preview: false }); closeModal(); finish(r); }
      catch (e) { closeModal(); toast(e.message, 6000); finish(null); }
    };
  });
}
function watchJob(id, onDone) {
  const bg = modal(`<h2 id="jt">job ${esc(id)}</h2><div id="jmeta" class="muted"></div><pre class="box" id="jout" style="max-height:55vh">...</pre>
    <div class="actions"><span id="jdl"></span><button class="btn primary" data-close>Close</button></div>`, true);
  const tick = async () => {
    try {
      const j = await get("/api/job", { id });
      $("#jt").textContent = j.title;
      $("#jmeta").innerHTML = `${j.dry ? `<span class="drybadge">DRY RUN</span> ` : ""}<span class="pill">${esc(j.state)}</span> started ${fmtT(j.started, true)}${j.finished ? ", took " + fmtN(j.finished - j.started, 1) + " s, rc " + j.rc : " - running"}`;
      const out = $("#jout"); out.textContent = j.output; out.scrollTop = out.scrollHeight;
      const m = /DOWNLOAD:(\S+)/.exec(j.output || "");
      if (m) $("#jdl").innerHTML = `<a class="btn primary" href="/api/download?file=${encodeURIComponent(m[1])}">Download ${esc(m[1])}</a>`;
      if (j.finished) { clearInterval(bg._timer); if (onDone) onDone(j); if (S.page === "controls") refresh(false); }
    } catch (e) { clearInterval(bg._timer); }
  };
  bg._timer = setInterval(tick, 1000); tick();
}

const PAGE_FN = { overview: pageOverview, performance: pagePerformance, jvm: pageJvm, logs: pageLogs, players: pagePlayers,
  database: pageDatabase, network: pageNetwork, controls: pageControls, audit: pageAudit, staged: pageStaged };

boot();
