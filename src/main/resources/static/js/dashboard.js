/* BONDQ dashboard: vanilla JS + hand-drawn SVG, no external dependencies (works offline). */
(() => {
  'use strict';
  const $ = (s, r = document) => r.querySelector(s);
  const $$ = (s, r = document) => [...r.querySelectorAll(s)];
  const SVG = 'http://www.w3.org/2000/svg';
  const COLORS = ['#22c55e', '#3b82f6', '#8b5cf6', '#f59e0b', '#6b7280', '#14b8a6'];

  const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 0 });
  const inr2 = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 2 });
  const fmt = (v, d = 2) => Number(v).toLocaleString('en-IN', { minimumFractionDigits: d, maximumFractionDigits: d });
  const crore = v => {
    const a = Math.abs(v);
    if (a >= 1e7) return '₹' + (v / 1e7).toFixed(2) + ' Cr';
    if (a >= 1e5) return '₹' + (v / 1e5).toFixed(1) + ' L';
    return inr.format(v);
  };
  const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const el = (tag, attrs = {}) => { const e = document.createElementNS(SVG, tag); for (const k in attrs) e.setAttribute(k, attrs[k]); return e; };
  const today = () => new Date(Date.now() + 5.5 * 3600e3).toISOString().slice(0, 10);

  const state = { summary: null, scenarios: null, weeks: 52, alloc: 'type', lastValuationId: null };

  /* ---------- API ---------- */
  async function api(path, { method = 'GET', body } = {}) {
    const t0 = performance.now();
    let res;
    try {
      res = await fetch(path, {
        method,
        headers: body ? { 'Content-Type': 'application/json', Accept: 'application/json' } : { Accept: 'application/json' },
        body: body ? JSON.stringify(body) : undefined,
      });
    } catch (e) {
      return { ok: false, status: 0, ms: performance.now() - t0, data: null, error: 'network error: ' + e.message };
    }
    const ms = performance.now() - t0;
    let data = null;
    const text = await res.text();
    try { data = text ? JSON.parse(text) : null; } catch { data = text; }
    const error = res.ok ? null : (data && (data.code ? data.code + ': ' + (data.detail || '') : data.detail)) || ('HTTP ' + res.status);
    return { ok: res.ok, status: res.status, ms, data, error };
  }

  /* ---------- health ---------- */
  async function health() {
    const r = await api('actuator/health');
    const up = r.ok && r.data && r.data.status === 'UP';
    $('#api-dot').className = 'dot ' + (up ? 'ok' : 'bad');
    $('#api-text').textContent = up ? `API connected · ${Math.round(r.ms)} ms` : `API offline (${r.status || 'no response'})`;
    return up;
  }

  /* ---------- summary ---------- */
  async function loadSummary() {
    const asOf = $('#asof').value;
    const r = await api('v1/dashboard/summary' + (asOf ? '?asOf=' + asOf : ''));
    const box = $('#load-error');
    if (!r.ok) {
      box.hidden = false;
      box.textContent = 'Could not load the dashboard: ' + r.error;
      return;
    }
    box.hidden = true;
    state.summary = r.data;
    render();
    await loadScenarios();
  }

  async function loadScenarios() {
    const asOf = $('#asof').value;
    const r = await api('v1/dashboard/scenarios' + (asOf ? '?asOf=' + asOf : ''));
    const status = $('#scenario-status');
    if (!r.ok) {
      status.textContent = 'Unavailable';
      $('#scenario-grid').innerHTML = `<div class="empty">Scenario analysis unavailable: ${esc(r.error)}</div>`;
      $('#scenario-rows').innerHTML = '';
      $('#scenario-holdings').innerHTML = '';
      return;
    }
    state.scenarios = r.data;
    status.textContent = `${r.data.scenarios.length} scenarios · ${Math.round(r.ms)} ms`;
    renderScenarios();
  }

  function renderScenarios() {
    const data = state.scenarios;
    if (!data) return;
    const base = data.scenarios.find(x => x.shockBp === 0);
    const maxAbs = Math.max(1, ...data.scenarios.map(x => Math.abs(x.pnl)));
    $('#scenario-grid').innerHTML = data.scenarios.map(x => {
      const w = Math.max(2, Math.abs(x.pnl) / maxAbs * 100);
      const sign = x.pnl > 0 ? '+' : '';
      const cls = x.pnl > 0 ? 'pos' : x.pnl < 0 ? 'neg' : 'hold';
      return `<div class="scenario-tile ${x.shockBp === 0 ? 'base' : ''}"><div class="scenario-tile-head"><b>${x.shockBp > 0 ? '+' : ''}${x.shockBp} bp</b><span>${x.shockBp === 0 ? 'Base case' : 'Parallel shift'}</span></div><strong class="num">${crore(x.marketValue)}</strong><div class="scenario-pnl ${cls}">${sign}${inr2.format(x.pnl)}</div><div class="scenario-track"><i class="${cls}" style="width:${w}%"></i></div></div>`;
    }).join('');
    $('#scenario-rows').innerHTML = data.scenarios.map(x => `<tr class="${x.shockBp === 0 ? 'scenario-base-row' : ''}"><td><b>${x.shockBp > 0 ? '+' : ''}${x.shockBp} bp</b></td><td class="num">${inr2.format(x.marketValue)}</td><td class="num ${x.pnl >= 0 ? 'pos' : 'neg'}">${x.pnl > 0 ? '+' : ''}${inr2.format(x.pnl)} (${fmt(x.pnlPct, 3)}%)</td><td class="num">${fmt(x.weightedYield * 100, 4)}%</td><td class="num">${fmt(x.modifiedDuration, 4)}</td><td class="num">${fmt(x.convexity, 4)}</td><td class="num">${inr2.format(x.dv01)}</td></tr>`).join('');
    const selected = data.scenarios.find(x => x.shockBp === Number($('#scenario-shock')?.value || 0)) || base;
    $('#scenario-holdings').innerHTML = selected.holdings.map(h => `<tr><td><b>${esc(h.bondId)}</b><br><span class="muted">${esc(h.name)}</span></td><td class="num">${fmt(h.scenarioYield * 100, 4)}%</td><td class="num">${fmt(h.cleanPrice, 6)}</td><td class="num">${fmt(h.dirtyPrice, 6)}</td><td class="num">${inr2.format(h.marketValue)}</td><td class="num ${h.pnl >= 0 ? 'pos' : 'neg'}">${h.pnl > 0 ? '+' : ''}${inr2.format(h.pnl)}</td><td class="num">${fmt(h.modifiedDuration, 4)}</td><td class="num">${fmt(h.convexity, 4)}</td><td class="num">${inr2.format(h.dv01)}</td></tr>`).join('');
    $('#scenario-methodology').textContent = data.methodology;
  }

  function render() {
    const s = state.summary;
    $('#asof-label').textContent = new Date(s.asOf + 'T00:00:00').toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' });
    if (!$('#asof').value) $('#asof').value = s.asOf;
    $('#engine-version').textContent = s.engineVersion;
    renderKpis(s.kpis);
    renderPerf();
    renderAlloc();
    renderWatch(s.marketWatch);
    renderHoldings(s.holdings);
    renderEvents(s.events);
    renderRecent(s.recentValuations);
    if (s.warnings && s.warnings.length) {
      const box = $('#load-error');
      box.hidden = false;
      box.textContent = 'Engine warnings: ' + s.warnings.join('; ');
    }
  }

  function delta(v, unit, invert = false) {
    const up = v >= 0;
    const good = invert ? !up : up;
    return `<span class="delta ${good ? 'up' : 'down'}">${up ? '↑' : '↓'} ${fmt(Math.abs(v), 2)}${unit}</span><span>vs last week</span>`;
  }

  function renderKpis(k) {
    $('[data-kpi=mv]').textContent = inr2.format(k.marketValue);
    $('[data-delta=mv]').innerHTML = delta(k.marketValueChangePct, '%');
    $('[data-kpi=acc]').textContent = inr2.format(k.accruedInterest);
    $('[data-delta=acc]').innerHTML = delta(k.accruedChangePct, '%');
    $('[data-kpi=dv01]').textContent = inr2.format(k.dv01);
    $('[data-delta=dv01]').innerHTML = delta(k.dv01ChangePct, '%');
    $('[data-kpi=yld]').textContent = `${fmt(k.weightedYield * 100, 2)}% · ${fmt(k.modifiedDuration, 2)}y`;
    $('[data-delta=yld]').innerHTML = delta(k.weightedYieldChangeBp, ' bp', true);
  }

  /* ---------- performance chart ---------- */
  function renderPerf() {
    const box = $('#perf-chart');
    const tip = $('#perf-tip');
    box.querySelector('svg')?.remove();
    const pts = state.summary.performance.slice(-(state.weeks + 1));
    const W = box.clientWidth || 700, H = box.clientHeight || 270;
    const pad = { l: 58, r: 12, t: 10, b: 26 };
    const vals = pts.map(p => p.value);
    let lo = Math.min(...vals), hi = Math.max(...vals);
    const span = hi - lo || hi * 0.01;
    lo -= span * 0.12; hi += span * 0.12;
    const x = i => pad.l + (i / Math.max(1, pts.length - 1)) * (W - pad.l - pad.r);
    const y = v => pad.t + (1 - (v - lo) / (hi - lo)) * (H - pad.t - pad.b);
    const svg = el('svg', { viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': 'Portfolio value over time' });
    const defs = el('defs');
    const g = el('linearGradient', { id: 'pg', x1: 0, y1: 0, x2: 0, y2: 1 });
    g.append(el('stop', { offset: '0%', 'stop-color': '#22c55e', 'stop-opacity': .35 }), el('stop', { offset: '100%', 'stop-color': '#22c55e', 'stop-opacity': 0 }));
    defs.append(g); svg.append(defs);
    const axis = el('g', { class: 'axis' });
    for (let i = 0; i <= 4; i++) {
      const v = lo + (i / 4) * (hi - lo), yy = y(v);
      axis.append(el('line', { x1: pad.l, x2: W - pad.r, y1: yy, y2: yy, class: 'gridline' }));
      const t = el('text', { x: pad.l - 10, y: yy + 4, 'text-anchor': 'end' }); t.textContent = crore(v); axis.append(t);
    }
    const step = Math.max(1, Math.round(pts.length / 6));
    pts.forEach((p, i) => {
      if (i % step && i !== pts.length - 1) return;
      const t = el('text', { x: x(i), y: H - 6, 'text-anchor': i === 0 ? 'start' : i === pts.length - 1 ? 'end' : 'middle' });
      t.textContent = new Date(p.date + 'T00:00:00').toLocaleDateString('en-IN', { month: 'short', year: '2-digit', day: state.weeks <= 13 ? 'numeric' : undefined });
      axis.append(t);
    });
    svg.append(axis);
    const line = pts.map((p, i) => `${i ? 'L' : 'M'}${x(i).toFixed(1)},${y(p.value).toFixed(1)}`).join('');
    svg.append(el('path', { d: `${line}L${x(pts.length - 1)},${H - pad.b}L${x(0)},${H - pad.b}Z`, fill: 'url(#pg)' }));
    svg.append(el('path', { d: line, fill: 'none', stroke: '#22c55e', 'stroke-width': 2, 'stroke-linejoin': 'round' }));
    const cross = el('line', { y1: pad.t, y2: H - pad.b, stroke: '#2a3532', opacity: 0 });
    const dot = el('circle', { r: 4.5, fill: '#22c55e', stroke: '#0a0d0c', 'stroke-width': 2, cx: x(pts.length - 1), cy: y(vals[vals.length - 1]) });
    svg.append(cross, dot);
    const first = pts[0].value;
    const show = i => {
      const p = pts[i], xx = x(i), yy = y(p.value), ch = (p.value / first - 1) * 100;
      cross.setAttribute('x1', xx); cross.setAttribute('x2', xx); cross.setAttribute('opacity', 1);
      dot.setAttribute('cx', xx); dot.setAttribute('cy', yy);
      tip.innerHTML = `<span class="muted">${new Date(p.date + 'T00:00:00').toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' })}</span><b class="num">${inr.format(p.value)}</b><span class="${ch >= 0 ? 'pos' : 'neg'}">${ch >= 0 ? '↑' : '↓'} ${fmt(Math.abs(ch))}% over range</span>`;
      tip.style.left = Math.min(Math.max(xx, 90), W - 90) + 'px'; tip.style.top = yy + 'px'; tip.classList.add('show');
    };
    svg.addEventListener('mousemove', e => {
      const r = svg.getBoundingClientRect();
      const px = (e.clientX - r.left) * (W / r.width);
      show(Math.max(0, Math.min(pts.length - 1, Math.round(((px - pad.l) / (W - pad.l - pad.r)) * (pts.length - 1)))));
    });
    svg.addEventListener('mouseleave', () => { tip.classList.remove('show'); cross.setAttribute('opacity', 0); dot.setAttribute('cx', x(pts.length - 1)); dot.setAttribute('cy', y(vals[vals.length - 1])); });
    box.append(svg);
  }

  /* ---------- allocation donut ---------- */
  function renderAlloc() {
    const s = state.summary;
    const slices = state.alloc === 'type' ? s.allocationByType : s.allocationByMaturity;
    const svg = $('#donut');
    svg.innerHTML = '';
    const R = 80, C = 2 * Math.PI * R;
    let acc = 0;
    svg.append(el('circle', { cx: 100, cy: 100, r: R, fill: 'none', stroke: '#1f2826', 'stroke-width': 22 }));
    slices.forEach((sl, i) => {
      if (sl.weight <= 0) return;
      const len = sl.weight * C, gap = slices.length > 1 ? 2 : 0;
      svg.append(el('circle', {
        cx: 100, cy: 100, r: R, fill: 'none', stroke: COLORS[i % COLORS.length], 'stroke-width': 22,
        'stroke-dasharray': `${Math.max(0, len - gap)} ${C}`, 'stroke-dashoffset': -acc, transform: 'rotate(-90 100 100)',
      }));
      acc += len;
    });
    $('#donut-total').textContent = crore(s.kpis.marketValue);
    $('#alloc-legend').innerHTML = slices.map((sl, i) =>
      `<li><i style="background:${COLORS[i % COLORS.length]}"></i><span>${esc(sl.label)}</span><span class="w num">${fmt(sl.weight * 100, 1)}%</span><span class="num">${crore(sl.value)}</span></li>`).join('');
  }

  /* ---------- curve watch ---------- */
  function spark(values, color) {
    const W = 160, H = 38, lo = Math.min(...values), hi = Math.max(...values), s = hi - lo || 1;
    const d = values.map((v, i) => `${i ? 'L' : 'M'}${(i / (values.length - 1) * W).toFixed(1)},${(H - 3 - (v - lo) / s * (H - 6)).toFixed(1)}`).join('');
    return `<svg viewBox="0 0 ${W} ${H}" preserveAspectRatio="none"><path d="${d}L${W},${H}L0,${H}Z" fill="${color}" opacity=".12"/><path d="${d}" fill="none" stroke="${color}" stroke-width="1.6"/></svg>`;
  }
  function renderWatch(q) {
    $('#watch-list').innerHTML = q.map(c => {
      // rising yields are drawn red (prices fall)
      const color = c.changeBp > 0 ? '#ef4444' : '#22c55e';
      return `<div class="quote"><div class="tenor">${esc(c.tenor)}</div><div class="t">INR ${esc(c.tenor)}<small>${c.tenorDays} days · zero</small></div>
        ${spark(c.spark, color)}<div class="px"><b class="num">${fmt(c.rate * 100, 3)}%</b><span class="${c.changeBp > 0 ? 'neg' : 'pos'}">${c.changeBp > 0 ? '↑' : '↓'} ${fmt(Math.abs(c.changeBp), 1)} bp</span></div></div>`;
    }).join('');
  }

  /* ---------- lists ---------- */
  function renderHoldings(h) {
    $('#hold-count').textContent = `${h.length} positions`;
    const max = Math.max(...h.map(x => x.weight));
    $('#holding-list').innerHTML = h.slice(0, 6).map(x => `
      <div class="hold"><div class="top"><span title="${esc(x.issuer)}">${esc(x.name)}</span><span class="num">${fmt(x.weight * 100, 1)}%</span><span class="num">${crore(x.marketValue)}</span></div>
      <div class="bar"><i style="width:${(x.weight / max * 100).toFixed(1)}%"></i></div>
      <small class="muted">${esc(x.type)} · clean ${fmt(x.cleanPrice, 4)} · ytm ${fmt(x.yield * 100, 2)}% · D ${fmt(x.modifiedDuration, 2)}</small></div>`).join('');
  }

  function renderEvents(ev) {
    const tones = { Coupon: ['rgba(34,197,94,.12)', '#22c55e'], 'Coupon + Redemption': ['rgba(245,158,11,.12)', '#f59e0b'], Redemption: ['rgba(139,92,246,.12)', '#8b5cf6'] };
    $('#events').innerHTML = ev.length ? ev.map(e => {
      const [bg, fg] = tones[e.kind] || tones.Coupon;
      const d = new Date(e.date + 'T00:00:00');
      return `<li><div class="badge" style="background:${bg};color:${fg}">${d.toLocaleDateString('en-IN', { day: '2-digit' })}<br>${d.toLocaleDateString('en-IN', { month: 'short' }).toUpperCase()}</div>
        <div class="main"><div>${esc(e.bondName)}</div><small>${esc(e.kind)} · ${d.toLocaleDateString('en-IN', { day: 'numeric', month: 'short', year: 'numeric' })}</small></div><b class="pos num">+${crore(e.amount)}</b></li>`;
    }).join('') : '<li class="empty">No upcoming cash flows</li>';
  }

  function renderRecent(rv) {
    const ul = $('#recent');
    if (!rv || !rv.length) {
      ul.innerHTML = '<li class="empty" style="display:block">No valuations yet — price a bond below and it appears here.</li>';
      return;
    }
    const tone = { PRICE: '#22c55e', YIELD: '#3b82f6', RISK: '#8b5cf6', CURVE_PRICE: '#f59e0b' };
    const short = { PRICE: 'PX', YIELD: 'YTM', RISK: 'RISK', CURVE_PRICE: 'CRV' };
    ul.innerHTML = rv.slice(0, 5).map(v => `
      <li><div class="badge" style="background:${tone[v.kind] || '#6b7280'}1f;color:${tone[v.kind] || '#9ca3af'}">${esc(short[v.kind] || v.kind.slice(0, 4))}</div>
        <div class="main"><div>${esc(v.bondId || '—')} <span class="muted" style="font-size:12px">${esc(v.kind.toLowerCase().replace('_', ' '))}</span></div><small title="${esc(v.outputHash)}">${timeAgo(v.createdAt)} · #${esc(v.outputHash.slice(0, 10))}</small></div>
        <button class="btn small" data-replay="${esc(v.id)}">Replay</button></li>`).join('');
  }

  function timeAgo(iso) {
    const s = Math.max(0, (Date.now() - new Date(iso).getTime()) / 1000);
    if (s < 60) return Math.round(s) + 's ago';
    if (s < 3600) return Math.round(s / 60) + 'm ago';
    if (s < 86400) return Math.round(s / 3600) + 'h ago';
    return new Date(iso).toLocaleDateString('en-IN');
  }

  async function replay(id, btn) {
    btn.disabled = true; btn.textContent = '…';
    const r = await api(`v1/valuations/${id}/replay`, { method: 'POST' });
    btn.disabled = false;
    if (r.ok && r.data.match) { btn.textContent = '✓ Match'; btn.classList.add('primary'); }
    else { btn.textContent = '✗ ' + (r.data && r.data.code ? r.data.code : r.status); btn.style.color = 'var(--red)'; }
    btn.title = r.data && r.data.recomputedOutputHash ? 'recomputed ' + r.data.recomputedOutputHash : (r.error || '');
  }

  /* ---------- pricer ---------- */
  function pricerTerms() {
    const f = new FormData($('#pricer-form'));
    const type = f.get('type');
    return {
      terms: {
        bondId: f.get('bondId') || 'DESK', type, couponRate: type === 'ZERO' ? 0 : Number(f.get('coupon')) / 100,
        frequency: Number(f.get('frequency')), issueDate: f.get('issueDate'), maturityDate: f.get('maturityDate'),
        dayCount: f.get('dayCount'), businessDayConvention: f.get('bdc'), calendar: f.get('calendar'),
      },
      settlementDate: f.get('settlementDate'), yield: Number(f.get('yield')) / 100, notional: Number(f.get('notional')),
    };
  }

  async function runPricer(ev) {
    ev && ev.preventDefault();
    const p = pricerTerms();
    const err = $('#price-error');
    err.hidden = true;
    $('#price-btn').disabled = true;
    const t0 = performance.now();
    const [price, risk, cfs] = await Promise.all([
      api('v1/bonds/price', { method: 'POST', body: { terms: p.terms, settlementDate: p.settlementDate, yield: p.yield } }),
      api('v1/bonds/risk', { method: 'POST', body: { terms: p.terms, settlementDate: p.settlementDate, yield: p.yield, notional: p.notional } }),
      api('v1/bonds/cashflows', { method: 'POST', body: { terms: p.terms } }),
    ]);
    $('#price-btn').disabled = false;
    const bad = [price, risk, cfs].find(r => !r.ok);
    if (bad) {
      err.hidden = false;
      err.textContent = bad.error;
      $('#price-meta').textContent = '';
      return;
    }
    const pr = price.data, rk = risk.data;
    $('#r-clean').textContent = fmt(pr.cleanPrice, 4);
    $('#r-dirty').textContent = fmt(pr.dirtyPrice, 4);
    $('#r-acc').textContent = fmt(pr.accruedInterest, 4);
    $('#r-cf').textContent = cfs.data.count;
    $('#r-mod').textContent = fmt(rk.modifiedDuration, 3);
    $('#r-cx').textContent = fmt(rk.convexity, 2);
    $('#r-dv01').textContent = inr2.format(rk.dv01Notional);
    $('#r-el').textContent = fmt(rk.yieldElasticityOfPrice, 4);
    $('#val-id').textContent = 'valuation ' + pr.valuationId.slice(0, 8);
    $('#price-meta').textContent = `3 calls · ${Math.round(performance.now() - t0)} ms`;
    state.lastValuationId = pr.valuationId;
    renderShock(rk.shockTable, Number(rk.dirtyPrice));
    loadSummary(); // refresh the audit list
  }

  function renderShock(rows, base) {
    const svg = $('#shock');
    svg.innerHTML = '';
    const W = svg.clientWidth || 600, H = 150, mid = H / 2 - 8;
    svg.setAttribute('viewBox', `0 0 ${W} ${H}`);
    const maxAbs = Math.max(...rows.map(r => Math.abs(r.fullRepricePrice - base)), 1e-9);
    const bw = W / rows.length;
    svg.append(el('line', { x1: 0, x2: W, y1: mid, y2: mid, stroke: '#2a3532' }));
    rows.forEach((r, i) => {
      const d = r.fullRepricePrice - base, h = Math.abs(d) / maxAbs * (mid - 8);
      const cx = i * bw + bw / 2;
      svg.append(el('rect', { x: cx - bw * 0.28, width: bw * 0.56, y: d >= 0 ? mid - h : mid, height: Math.max(1, h), rx: 4, fill: d >= 0 ? '#22c55e' : '#ef4444', opacity: .85 }));
      const de = r.durationConvexityEstimate - base;
      svg.append(el('circle', { cx, cy: mid - de / maxAbs * (mid - 8), r: 3, fill: '#e8eeec' }));
      const t = el('text', { x: cx, y: H - 2, 'text-anchor': 'middle', fill: '#8a9693', 'font-size': 11 });
      t.textContent = (r.shockBp > 0 ? '+' : '') + r.shockBp;
      svg.append(t);
      const tt = el('title'); tt.textContent = `${r.shockBp} bp: full ${fmt(r.fullRepricePrice, 4)} · estimate ${fmt(r.durationConvexityEstimate, 4)} · error ${Number(r.error).toExponential(2)}`;
      svg.lastElementChild.previousElementSibling.append(tt);
    });
  }

  /* ---------- connectivity checks ---------- */
  async function runChecks() {
    const tb = $('#checks');
    tb.innerHTML = '';
    const p = pricerTerms();
    const row = (name, req, r, detail) => {
      tb.insertAdjacentHTML('beforeend', `<tr data-check="${esc(name)}" data-ok="${r.ok}"><td>${esc(name)}</td><td><code>${esc(req)}</code></td>
        <td class="${r.ok ? 'ok-text' : 'bad-text'}">${r.ok ? '●' : '●'} ${r.status || 'ERR'}</td><td class="num">${Math.round(r.ms)} ms</td><td class="muted">${esc(r.ok ? detail : r.error)}</td></tr>`);
    };
    const h = await api('actuator/health'); row('Health', 'GET /actuator/health', h, h.data && h.data.status);
    const s = await api('v1/dashboard/summary'); row('Dashboard data', 'GET /v1/dashboard/summary', s, s.ok ? `${s.data.holdings.length} holdings, ${s.data.performance.length} points` : '');
    const c = await api('v1/bonds/cashflows', { method: 'POST', body: { terms: p.terms } }); row('Schedule', 'POST /v1/bonds/cashflows', c, c.ok ? `${c.data.count} flows` : '');
    const pr = await api('v1/bonds/price', { method: 'POST', body: { terms: p.terms, settlementDate: p.settlementDate, yield: p.yield } });
    row('Price', 'POST /v1/bonds/price', pr, pr.ok ? `clean ${pr.data.cleanPrice}` : '');
    const y = pr.ok ? await api('v1/bonds/yield', { method: 'POST', body: { terms: p.terms, settlementDate: p.settlementDate, cleanPrice: Number(pr.data.cleanPrice) } })
      : { ok: false, status: 0, ms: 0, error: 'skipped: price failed' };
    row('Yield round-trip', 'POST /v1/bonds/yield', y, y.ok ? `y=${y.data.yield} (${y.data.iterations} iterations)` : '');
    const rk = await api('v1/bonds/risk', { method: 'POST', body: { terms: p.terms, settlementDate: p.settlementDate, yield: p.yield } });
    row('Risk', 'POST /v1/bonds/risk', rk, rk.ok ? `mod. duration ${rk.data.modifiedDuration}` : '');
    const rp = pr.ok ? await api(`v1/valuations/${pr.data.valuationId}/replay`, { method: 'POST' }) : { ok: false, status: 0, ms: 0, error: 'skipped' };
    row('Audit replay', 'POST /v1/valuations/{id}/replay', rp, rp.ok ? (rp.data.match ? 'hash match' : 'MISMATCH') : '');
    const bad = await api('v1/bonds/price', { method: 'POST', body: { terms: { ...p.terms, frequency: 3 }, settlementDate: p.settlementDate, yield: p.yield } });
    const typed = { ...bad, ok: bad.status === 422 && bad.data && bad.data.code === 'INVALID_TERMS' };
    row('Typed error path', 'POST /v1/bonds/price (frequency 3)', typed, `422 ${bad.data && bad.data.code}`);
    const okCount = $$('tr[data-ok="true"]', tb).length;
    $('#run-checks').textContent = `Run checks · ${okCount}/8 passed`;
    document.body.dataset.checks = `${okCount}/8`;
    loadSummary();
  }

  /* ---------- wiring ---------- */
  function wire() {
    $('[name=settlementDate]').value = today();
    $('#refresh').addEventListener('click', () => { health(); loadSummary(); });
    $('#asof').addEventListener('change', loadSummary);
    $('#export').addEventListener('click', () => {
      if (!state.summary) return;
      const a = document.createElement('a');
      a.href = URL.createObjectURL(new Blob([JSON.stringify(state.summary, null, 2)], { type: 'application/json' }));
      a.download = `bondq-dashboard-${state.summary.asOf}.json`;
      a.click();
      URL.revokeObjectURL(a.href);
    });
    $$('#range button').forEach(b => b.addEventListener('click', () => {
      $$('#range button').forEach(x => x.classList.toggle('on', x === b));
      state.weeks = Number(b.dataset.w);
      if (state.summary) renderPerf();
    }));
    $('#alloc-mode').addEventListener('change', e => { state.alloc = e.target.value; if (state.summary) renderAlloc(); });
    $('#pricer-form').addEventListener('submit', runPricer);
    $('#recent').addEventListener('click', e => { const b = e.target.closest('[data-replay]'); if (b) replay(b.dataset.replay, b); });
    $('#run-checks').addEventListener('click', runChecks);
    $('#scenario-shock').addEventListener('change', renderScenarios);
    const tabs = $$('.tab');
    tabs.forEach(t => t.addEventListener('click', () => tabs.forEach(x => x.classList.toggle('active', x === t))));
    let resize;
    window.addEventListener('resize', () => { clearTimeout(resize); resize = setTimeout(() => state.summary && renderPerf(), 120); });
  }

  async function init() {
    wire();
    await health();
    await loadSummary();
    await runPricer();
    await runChecks();
    setInterval(health, 15000);
  }

  document.addEventListener('DOMContentLoaded', init);
})();
