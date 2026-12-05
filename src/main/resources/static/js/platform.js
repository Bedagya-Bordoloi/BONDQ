(() => {
  'use strict';

  const $ = (s, r = document) => r.querySelector(s);
  const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 2 });

  async function req(url, opts = {}) {
    const res = await fetch(url, {
      method: opts.method || 'GET',
      headers: opts.body ? { 'Content-Type': 'application/json' } : undefined,
      body: opts.body ? JSON.stringify(opts.body) : undefined
    });
    const text = await res.text();
    const data = text ? JSON.parse(text) : null;
    if (!res.ok) throw new Error((data && (data.detail || data.title)) || `HTTP ${res.status}`);
    return data;
  }

  let instruments = [];
  let quotesById = {};

  async function loadMarketStatus() {
    try {
      const st = await req('/api/v1/market-data/status');
      $('#md-text').textContent = `Data: ${st.overallQualityStatus} (${st.activeQuotes})`;
      const dot = $('#md-dot');
      if (st.overallQualityStatus === 'LIVE') dot.style.background = '#22c55e';
      else if (st.overallQualityStatus === 'FALLBACK' || st.overallQualityStatus === 'STALE') dot.style.background = '#f59e0b';
      else dot.style.background = '#ef4444';
    } catch (e) {
      $('#md-text').textContent = 'Data: ERR';
    }
  }

  async function loadExplorer() {
    const [insts, quotes] = await Promise.all([
      req('/api/v1/instruments'),
      req('/api/v1/market-data/quotes')
    ]);
    instruments = insts;
    quotesById = Object.fromEntries(quotes.map(q => [q.instrumentId, q]));
    populateSelects();
    renderExplorer();
  }

  function populateSelects() {
    const opts = instruments.map(i => `<option value="${i.instrumentId}">${i.bondName} (${i.creditRating})</option>`).join('');
    $('#lc-inst').innerHTML = opts;
    $('#cr-inst').innerHTML = opts;
  }

  function renderExplorer() {
    const q = ($('#exp-search').value || '').toLowerCase();
    const filtered = instruments.filter(i =>
      !q || i.instrumentId.toLowerCase().includes(q) || i.bondName.toLowerCase().includes(q) || i.issuerName.toLowerCase().includes(q)
    );
    $('#exp-rows').innerHTML = filtered.map(i => {
      const qt = quotesById[i.instrumentId];
      const y = qt && qt.yieldRate != null ? (qt.yieldRate * 100).toFixed(2) + '%' : '–';
      const sp = qt && qt.creditSpreadBps != null ? qt.creditSpreadBps : '–';
      const st = qt && qt.provenance ? qt.provenance.qualityStatus : 'UNAVAILABLE';
      return `<tr>
        <td><b>${i.bondName}</b><br><small class="muted">${i.instrumentId}</small></td>
        <td>${i.issuerName}</td>
        <td>${i.sector}</td>
        <td><span class="pill">${i.creditRating}</span></td>
        <td class="num">${(i.terms.couponRate * 100).toFixed(2)}%</td>
        <td class="num">${i.terms.maturityDate}</td>
        <td class="num">${y}</td>
        <td class="num">${sp}</td>
        <td><span class="pill">${st}</span></td>
      </tr>`;
    }).join('');
  }

  async function runLifecycle(e) {
    if (e) e.preventDefault();
    const fd = new FormData($('#lc-form'));
    $('#lc-error').hidden = true;
    try {
      const resp = await req('/api/v1/lifecycle/simulate', {
        method: 'POST',
        body: {
          instrumentId: fd.get('instrumentId'),
          purchaseDate: fd.get('purchaseDate'),
          faceValuePurchased: Number(fd.get('faceValuePurchased')),
          exitMode: fd.get('exitMode'),
          exitDate: fd.get('exitDate'),
          exitYield: Number(fd.get('exitYield')),
          reinvestmentRate: Number(fd.get('reinvestmentRate')),
          applyInstitutionalCosts: fd.get('applyInstitutionalCosts') === 'true'
        }
      });
      const r = resp.result;
      $('#lc-cost').textContent = inr.format(r.entry.totalAcquisitionCost);
      $('#lc-coup').textContent = inr.format(r.returns.couponIncome);
      $('#lc-reinv').textContent = inr.format(r.returns.reinvestmentIncome);
      $('#lc-cap').textContent = inr.format(r.returns.capitalGainLoss);
      $('#lc-tx').textContent = inr.format(r.returns.totalTransactionCosts);
      $('#lc-tax').textContent = inr.format(r.returns.totalTax);
      $('#lc-net').textContent = inr.format(r.returns.netProfit);
      $('#lc-xirr').textContent = r.xirr.rate != null ? (r.xirr.rate * 100).toFixed(2) + '%' : r.xirr.status;
      $('#lc-tax-class').textContent = `${r.tax.holdingClassification} · ${r.tax.holdingPeriodDays}d`;
      $('#lc-meta').textContent = `sim ${resp.simulationId.slice(0, 8)}`;
    } catch (err) {
      $('#lc-error').hidden = false;
      $('#lc-error').textContent = err.message;
    }
  }

  async function runCredit(e) {
    if (e) e.preventDefault();
    const fd = new FormData($('#cr-form'));
    const res = await req('/api/v1/credit/analyze', {
      method: 'POST',
      body: {
        instrumentId: fd.get('instrumentId'),
        holdingFaceValue: Number(fd.get('holdingFaceValue'))
      }
    });
    $('#cr-spread').textContent = res.spreadBps.toFixed(1) + ' bp';
    $('#cr-surv').textContent = (res.survivalProbabilityToMaturity * 100).toFixed(2) + '%';
    $('#cr-pd').textContent = (res.cumulativeDefaultProbability * 100).toFixed(2) + '%';
    $('#cr-ecl').textContent = inr.format(res.expectedCreditLoss);
    $('#cr-sdur').textContent = Number(res.spreadDuration).toFixed(2) + 'y';
    $('#cr-cs01').textContent = Number(res.cs01Per100Face).toFixed(4);
  }

  async function runOptimization(e) {
    if (e) e.preventDefault();
    const fd = new FormData($('#opt-form'));
    const resp = await req('/api/v1/optimization/run', {
      method: 'POST',
      body: {
        strategy: fd.get('strategy'),
        budget: Number(fd.get('budget')),
        minDurationYears: 0.5,
        maxDurationYears: 12.0,
        minCreditRating: fd.get('minCreditRating'),
        maxIssuerConcentrationPct: Number(fd.get('maxIssuerConcentrationPct'))
      }
    });
    const res = resp.result;
    $('#opt-status').textContent = `${res.status} · ${inr.format(res.allocatedCapital)}`;
    $('#opt-rows').innerHTML = res.allocations.map(a => `<tr>
      <td>${a.bondName}</td>
      <td>${a.rating}</td>
      <td class="num">${a.weightPct.toFixed(1)}%</td>
      <td class="num">${a.yieldPct.toFixed(2)}%</td>
      <td class="num">${a.modifiedDuration.toFixed(2)}y</td>
      <td class="num">${inr.format(a.expectedCreditLoss)}</td>
    </tr>`).join('');
  }

  async function runBacktest() {
    const res = await req('/api/v1/backtests', {
      method: 'POST',
      body: {
        startDate: '2025-01-01',
        endDate: '2026-06-01',
        initialCapital: 1000000,
        strategy: $('#bt-strat').value,
        rebalanceFrequency: 'QUARTERLY',
        transactionCostBps: 5.0,
        riskFreeRateAnnualPct: 6.5
      }
    });
    $('#bt-final').textContent = inr.format(res.finalPortfolioValue);
    $('#bt-ret').textContent = res.totalReturnPct.toFixed(2) + '%';
    $('#bt-xirr').textContent = Number(res.xirrPct).toFixed(2) + '%';
    $('#bt-dd').textContent = res.maxDrawdownPct.toFixed(2) + '%';
    $('#bt-sharpe').textContent = res.sharpeRatio.toFixed(2);
    $('#bt-ex').textContent = (res.benchmarkExcessReturnPct >= 0 ? '+' : '') + res.benchmarkExcessReturnPct.toFixed(2) + '%';
  }

  let nseCache = [];
  async function loadNseRealMarketData() {
    const errEl = $('#nse-error');
    const recPill = $('#nse-rec-pill');
    const provEl = $('#nse-providers');
    try {
      const [provs, recs, insts] = await Promise.all([
        req('/api/v1/market-data/providers'),
        req('/api/v1/market-data/reconciliation'),
        req('/api/v1/market-data/eod/instruments?limit=30')
      ]);
      errEl.hidden = true;
      provEl.innerHTML = (provs || []).map(p =>
        `<div class="metric"><span>${p.providerId} (${p.deliveryMode})</span><b class="num">${p.status} · ${p.observationCount}</b></div>`
      ).join('');
      if (recs && recs.length > 0) {
        const r = recs[0];
        recPill.textContent = `${r.fromDate} → ${r.toDate}: +${r.addedCount} / -${r.removedCount} / Δ${r.changedCount}`;
      } else {
        recPill.textContent = 'No reconciliation records';
      }
      nseCache = insts || [];
      renderNseEod();
    } catch (e) {
      recPill.textContent = 'Unavailable';
      errEl.textContent = 'Market-data service unavailable: ' + e.message;
      errEl.hidden = false;
    }
  }

  function renderNseEod() {
    const q = ($('#nse-search') ? $('#nse-search').value : '').trim().toLowerCase();
    const rows = nseCache.filter(m => !q || (m.isin || '').toLowerCase().includes(q) || (m.issueDesc || '').toLowerCase().includes(q));
    const tbody = $('#nse-eod-rows');
    if (!tbody) return;
    if (rows.length === 0) {
      tbody.innerHTML = '<tr><td colspan="9" class="muted">No matching NSE instruments.</td></tr>';
      return;
    }
    tbody.innerHTML = rows.slice(0, 20).map(m => `<tr>
      <td class="num">${m.isin}</td>
      <td>${m.sectype || '–'}</td>
      <td>${m.issueDesc || m.issueName || '–'}</td>
      <td class="num">${m.couponRate != null ? (m.couponRate * 100).toFixed(2) + '%' : '–'}</td>
      <td class="num">${m.maturityDate || '–'}</td>
      <td class="num">${m.lastTradedPrice != null ? Number(m.lastTradedPrice).toFixed(4) : '–'}</td>
      <td class="num">${m.lastTradedDate || '–'}</td>
      <td>${m.sourceProvider || '–'}</td>
      <td><span class="pill">EOD</span></td>
    </tr>`).join('');
  }

  window.addEventListener('DOMContentLoaded', async () => {
    $('#exp-search').addEventListener('input', renderExplorer);
    if ($('#nse-search')) $('#nse-search').addEventListener('input', renderNseEod);
    $('#exp-refresh').addEventListener('click', async () => {
      await req('/api/v1/market-data/refresh', { method: 'POST' });
      await loadMarketStatus();
      await loadExplorer();
    });
    $('#lc-form').addEventListener('submit', runLifecycle);
    $('#cr-form').addEventListener('submit', runCredit);
    $('#opt-form').addEventListener('submit', runOptimization);
    $('#bt-run').addEventListener('click', runBacktest);

    await loadMarketStatus();
    await loadExplorer();
    await loadNseRealMarketData();
    await runLifecycle();
    await runCredit();
    await runOptimization();
    await runBacktest();
  });
})();
