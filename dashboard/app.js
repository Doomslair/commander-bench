'use strict';
// Commander Bench dashboard. Plain JS, no build step. Talks to the local engine's JSON API.

const $ = (sel, el = document) => el.querySelector(sel);
const app = $('#app');
const state = { info: null, runs: [], poll: null };

const esc = s => String(s ?? '').replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const fmt = v => v == null || Number.isNaN(v) ? '–' : (Math.abs(v - Math.round(v)) < 1e-9 ? String(Math.round(v)) : v.toFixed(1));
const pct = v => v == null ? '–' : `${v.toFixed(0)}%`;
const signed = v => (v > 0 ? '+' : '') + fmt(v);

async function api(path, opts = {}) {
  const res = await fetch('/api/' + path, {
    headers: opts.body ? { 'Content-Type': 'application/json' } : {},
    ...opts,
    body: opts.body ? JSON.stringify(opts.body) : undefined,
  });
  const ct = res.headers.get('content-type') || '';
  const data = ct.includes('json') ? await res.json() : await res.text();
  if (!res.ok) throw new Error(data.error || data || res.statusText);
  return data;
}

function store(k, v) { try { localStorage.setItem('cb.' + k, v); } catch (e) { /* storage unavailable */ } }
function load(k, d) { try { return localStorage.getItem('cb.' + k) ?? d; } catch (e) { return d; } }

// ---------------------------------------------------------------- tooltip
const tip = $('#tip');
function showTip(e, html) {
  tip.innerHTML = html;
  tip.hidden = false;
  const x = Math.min(e.clientX + 14, window.innerWidth - tip.offsetWidth - 8);
  const y = Math.min(e.clientY + 14, window.innerHeight - tip.offsetHeight - 8);
  tip.style.left = x + 'px';
  tip.style.top = y + 'px';
}
function hideTip() { tip.hidden = true; }

// ---------------------------------------------------------------- router
window.addEventListener('hashchange', route);
async function route() {
  clearInterval(state.poll);
  hideTip();
  const h = location.hash || '#/';
  try {
    if (h.startsWith('#/run/')) return await viewRun(decodeURIComponent(h.slice(6)));
    if (h.startsWith('#/runs')) return await viewRuns();
    if (h.startsWith('#/compare')) return await viewCompare(new URLSearchParams(h.split('?')[1] || ''));
    return await viewNew();
  } catch (e) {
    app.innerHTML = `<div class="banner bad"><b>Error:</b> ${esc(e.message)}</div>`;
  }
}

async function init() {
  try {
    state.info = await api('info');
    const i = state.info;
    $('#engine').textContent = `Engine: Forge ${i.forgeVersion} (${String(i.forgeCommit).slice(0, 10)}) · ${i.cards.toLocaleString()} cards · runs in ${i.where}`;
  } catch (e) {
    $('#engine').textContent = 'Engine not reachable — start it with scripts/run.sh server';
  }
  route();
}

// ---------------------------------------------------------------- new run
const OBJECTIVES = [
  ['damage', 'Player damage'], ['mana', 'Usable mana'], ['cards', 'Card draw & access'], ['interaction', 'Interaction'], ['board', 'Board'],
];
const PRESETS = {
  quick: { trials: 10, switchTurns: [1], label: 'Quick: 10 trials, 1 plan variant' },
  standard: { trials: 100, switchTurns: [1, 5], label: 'Standard: 100 trials, 2 plan variants' },
  thorough: { trials: 100, switchTurns: [1, 4, 8], label: 'Thorough: 100 trials, 3 plan variants' },
};

async function viewNew() {
  state.runs = await api('runs').catch(() => []);
  const precons = await api('precons').catch(() => []);
  const baseRuns = state.runs.filter(r => r.kind === 'goldfish' && r.status === 'done');
  const mode = load('mode', 'goldfish');
  app.innerHTML = `
    <h1>Benchmark a Commander deck</h1>
    <p class="muted">Capacity goldfish measures when a deck's engines come online against passive opponents; precon pods play real games against official precons. Neither predicts win rates at a real table.</p>
    <div class="grid2">
      <section class="card">
        <label for="deck">Decklist (plain text: "1 Sol Ring", sections "Commander" / "Deck", or *CMDR* marker)</label>
        <textarea id="deck" spellcheck="false" placeholder="Commander&#10;1 Atraxa, Praetors' Voice&#10;&#10;Deck&#10;1 Sol Ring&#10;...">${esc(load('deck', ''))}</textarea>
        <div class="row">
          <div><label for="commander">Commander (if the list has no section)</label><input id="commander" type="text" value="${esc(load('commander', ''))}"></div>
          <div><label for="label">Run label</label><input id="label" type="text" placeholder="e.g. v2 – more ramp" value=""></div>
        </div>
        <div class="row">
          <div><label for="precon">Or load an official precon (from Forge's list)</label>
            <select id="precon"><option value="">—</option>${precons.map(p => `<option>${esc(p)}</option>`).join('')}</select></div>
          <div style="flex:0 0 auto"><button id="check">Check deck</button></div>
        </div>
        <div id="checkOut"></div>
      </section>
      <section class="card">
        <div class="tabs" role="tablist">
          <button role="tab" data-mode="goldfish" aria-selected="${mode === 'goldfish'}">Capacity goldfish</button>
          <button role="tab" data-mode="pods" aria-selected="${mode === 'pods'}">Precon pods</button>
        </div>
        <div id="settings"></div>
        <div style="margin-top:14px"><button class="primary" id="go">Start run</button></div>
        <div id="goOut"></div>
      </section>
    </div>`;
  const deckEl = $('#deck');
  deckEl.addEventListener('input', () => store('deck', deckEl.value));
  $('#commander').addEventListener('input', e => store('commander', e.target.value));
  $('#precon').addEventListener('change', async e => {
    if (!e.target.value) return;
    deckEl.value = await api('precons/' + encodeURIComponent(e.target.value));
    $('#label').value = e.target.value;
    store('deck', deckEl.value);
  });
  $('#check').addEventListener('click', checkDeck);
  app.querySelectorAll('[data-mode]').forEach(b => b.addEventListener('click', () => {
    store('mode', b.dataset.mode);
    app.querySelectorAll('[data-mode]').forEach(x => x.setAttribute('aria-selected', x === b));
    renderSettings(b.dataset.mode, baseRuns);
  }));
  renderSettings(mode, baseRuns);
  $('#go').addEventListener('click', startRun);
}

function renderSettings(mode, baseRuns) {
  const s = $('#settings');
  s.dataset.mode = mode;
  const cores = state.info?.cores || 1;
  if (mode === 'pods') {
    s.innerHTML = `
      <p class="small muted">Each trial seats your deck with distinct official precons (seed-controlled pod, seating and shuffles), all opponents piloted by Forge's AI. Results are performance against those decks and pilots.</p>
      <div class="row">
        <div><label for="pTrials">Trials</label><input id="pTrials" type="number" min="1" max="2000" value="100"></div>
        <div><label for="pOpp">Pod</label><select id="pOpp"><option value="2">3 players (2 precons)</option><option value="3">4 players (3 precons)</option></select></div>
        <div><label for="pSeed">First seed</label><input id="pSeed" type="number" value="1"></div>
      </div>
      <label for="pFilter">Precon pool filter (optional, comma-separated: e.g. "[C21], 2023")</label><input id="pFilter" type="text">
      <h3>Pilot policy (your deck)</h3>
      <div class="checks">
        <label><input type="checkbox" id="pPing" checked> Pingers ping instead of attacking</label>
        <label><input type="checkbox" id="pAttack"> Attack with every creature able</label>
      </div>
      <div class="row">
        <div><label for="pProfile">Your AI profile</label><select id="pProfile">${['Default', 'Cautious', 'Reckless', 'Experimental'].map(p => `<option>${p}</option>`).join('')}</select></div>
        <div><label for="pOppProfile">Opponents' AI profile</label><select id="pOppProfile">${['Default', 'Cautious', 'Reckless', 'Experimental'].map(p => `<option>${p}</option>`).join('')}</select></div>
      </div>
      <p class="small muted">Forge plays full games (~10–60 s each); ${cores} core(s) here run games in parallel.</p>`;
    return;
  }
  s.innerHTML = `
    <div class="row">
      ${Object.entries(PRESETS).map(([k, p]) => `<button data-preset="${k}" title="${esc(p.label)}">${k[0].toUpperCase() + k.slice(1)}</button>`).join('')}
    </div>
    <div class="row">
      <div><label for="gTrials">Trials (seeds)</label><input id="gTrials" type="number" min="1" max="2000" value="100"></div>
      <div><label for="gSeed">First seed</label><input id="gSeed" type="number" value="1"></div>
      <div><label for="gOpp">Passive opponents</label><select id="gOpp"><option value="3">3</option><option value="2">2</option></select></div>
    </div>
    <div class="row">
      <div><label for="gCp">Checkpoints (end of your turn N)</label><input id="gCp" type="text" value="1,3,5,10,20"></div>
      <div><label for="gSw">Plan variants: switch to objective at turn</label><input id="gSw" type="text" value="1,5"></div>
    </div>
    <label>Objective runs (each a separate game from the same opening)</label>
    <div class="checks">${OBJECTIVES.map(([k, l]) => `<label><input type="checkbox" name="obj" value="${k}" checked> ${l}</label>`).join('')}</div>
    <div class="row">
      <div><label for="gMull">Mulligan</label><select id="gMull"><option value="forge-ai">Forge AI decides</option><option value="keep7">Always keep 7</option></select></div>
      <div><label for="gUns">Unsupported cards</label><select id="gUns"><option value="block">Refuse to run</option><option value="remove">Run without them (flagged)</option></select></div>
    </div>
    <label for="gBase">Revision of (matched seeds, aligned library, same settings)</label>
    <select id="gBase"><option value="">— new baseline —</option>${baseRuns.map(r => `<option value="${esc(r.id)}">${esc(r.label || r.deck)} · ${esc(r.id)}</option>`).join('')}</select>
    <details style="margin-top:10px"><summary>Interaction fixture (opponents' inert targets)</summary>
      <div class="row">
        <div><label for="dC">Creatures each</label><input id="dC" type="number" min="0" value="3"></div>
        <div><label for="dP">P/T</label><input id="dP" type="text" value="2/2"></div>
        <div><label for="dA">Artifacts</label><input id="dA" type="number" min="0" value="1"></div>
        <div><label for="dE">Enchantments</label><input id="dE" type="number" min="0" value="1"></div>
      </div>
      <div class="checks" style="margin-top:6px"><label><input type="checkbox" id="dR" checked> Top up at the start of each of your turns</label></div>
    </details>
    <p class="small muted" id="estimate"></p>`;
  const est = () => {
    const t = +$('#gTrials').value || 0;
    const v = $('#gSw').value.split(',').filter(x => x.trim()).length || 1;
    const o = s.querySelectorAll('[name=obj]:checked').length;
    const games = t * v * o;
    const last = Math.max(...$('#gCp').value.split(',').map(Number).filter(Boolean), 1);
    const per = last >= 15 ? [8, 30] : last >= 8 ? [3, 10] : [1, 4];
    const lo = games * per[0] / cores / 60, hi = games * per[1] / cores / 60;
    const h = m => m >= 90 ? (m / 60).toFixed(1) + ' h' : Math.round(m) + ' min';
    $('#estimate').textContent = `${games} Forge games. Rough time on ${cores} core(s): ${h(lo)}–${h(hi)} (late turns with big boards are slow in the rules engine).`;
  };
  s.addEventListener('input', est);
  s.querySelectorAll('[data-preset]').forEach(b => b.addEventListener('click', () => {
    const p = PRESETS[b.dataset.preset];
    $('#gTrials').value = p.trials;
    $('#gSw').value = p.switchTurns.join(',');
    est();
  }));
  est();
}

async function checkDeck() {
  const out = $('#checkOut');
  out.innerHTML = '<p class="muted">Checking against Forge\'s card database…</p>';
  try {
    const r = await api('check', { method: 'POST', body: { decklist: $('#deck').value, commander: $('#commander').value } });
    out.innerHTML = deckReport(r);
  } catch (e) {
    out.innerHTML = `<div class="banner bad">${esc(e.message)}</div>`;
  }
}

function deckReport(r) {
  const n = (r.commanders?.length || 0) + (r.main?.length || 0);
  let h = `<div class="banner ${r.unsupported.length ? 'bad' : 'info'}"><b>${n} cards resolved</b> · commander: ${esc((r.commanders || []).join(' + ') || 'none')}</div>`;
  if (r.unsupported.length) {
    h += `<div class="banner bad"><b>${r.unsupported.length} not supported by Forge</b> (not ignored — the run will refuse unless you choose to run without them):<ul>${r.unsupported.map(i => `<li>line ${i.lineNo}: ${esc(i.text)} — ${esc(i.reason)}</li>`).join('')}</ul></div>`;
  }
  if (r.aiLimited.length) {
    h += `<div class="banner warn"><b>${r.aiLimited.length} card(s) Forge's AI may play poorly</b> (rules supported): ${r.aiLimited.map(esc).join(', ')}</div>`;
  }
  if (r.warnings.length) h += `<div class="banner warn">${r.warnings.map(esc).join('<br>')}</div>`;
  if (r.ignoredLines.length) {
    h += `<details><summary>${r.ignoredLines.length} line(s) not read as deck cards</summary><ul>${r.ignoredLines.map(i => `<li>line ${i.lineNo}: ${esc(i.text)} — ${esc(i.reason)}</li>`).join('')}</ul></details>`;
  }
  return h;
}

const ints = s => s.split(',').map(x => parseInt(x.trim(), 10)).filter(x => !Number.isNaN(x));

async function startRun() {
  const mode = $('#settings').dataset.mode;
  const out = $('#goOut');
  const body = { decklist: $('#deck').value, commander: $('#commander').value || null, label: $('#label').value || null };
  try {
    let res;
    if (mode === 'pods') {
      body.config = {
        trials: +$('#pTrials').value, opponents: +$('#pOpp').value, baseSeed: +$('#pSeed').value,
        poolFilter: $('#pFilter').value.split(',').map(x => x.trim()).filter(Boolean),
        opponentProfile: $('#pOppProfile').value,
        pilot: { preferPingOverAttack: $('#pPing').checked, alwaysAttack: $('#pAttack').checked, aiProfile: $('#pProfile').value },
      };
      res = await api('pods', { method: 'POST', body });
    } else {
      const [pw, tg] = $('#dP').value.split('/').map(Number);
      body.config = {
        trials: +$('#gTrials').value, baseSeed: +$('#gSeed').value, opponents: +$('#gOpp').value,
        checkpoints: ints($('#gCp').value), switchTurns: ints($('#gSw').value),
        objectives: [...document.querySelectorAll('[name=obj]:checked')].map(x => x.value),
        mulligan: $('#gMull').value, unsupportedPolicy: $('#gUns').value,
        dummies: { creatures: +$('#dC').value, power: pw || 2, toughness: tg || 2, artifacts: +$('#dA').value, enchantments: +$('#dE').value, refill: $('#dR').checked },
      };
      body.alignTo = $('#gBase').value || null;
      res = await api('goldfish', { method: 'POST', body });
    }
    location.hash = '#/run/' + res.id;
  } catch (e) {
    out.innerHTML = `<div class="banner bad">${esc(e.message)}</div>`;
  }
}

// ---------------------------------------------------------------- runs list
async function viewRuns() {
  state.runs = await api('runs');
  app.innerHTML = `<h1>Runs</h1>
    <div class="card table-wrap"><table>
      <thead><tr><th>Run</th><th>Kind</th><th>Status</th><th>Progress</th><th>Created</th></tr></thead>
      <tbody>${state.runs.map(r => `<tr class="click" data-id="${esc(r.id)}">
        <td><b>${esc(r.label || r.deck || r.id)}</b><span class="sub">${esc(r.id)}${r.alignedTo ? ' · revision of ' + esc(r.alignedTo) : ''}</span></td>
        <td>${esc(r.kind)}</td><td><span class="pill ${esc(r.status)}">${esc(r.status)}</span></td>
        <td>${r.progress ? `${r.progress.done}/${r.progress.total}` : ''}</td><td>${esc((r.created || '').replace('T', ' ').slice(0, 16))}</td></tr>`).join('') || '<tr><td colspan="5" class="muted">No runs yet.</td></tr>'}</tbody>
    </table></div>`;
  app.querySelectorAll('[data-id]').forEach(tr => tr.addEventListener('click', () => { location.hash = '#/run/' + tr.dataset.id; }));
  if (state.runs.some(r => r.status === 'running' || r.status === 'queued')) {
    state.poll = setInterval(() => { if (location.hash.startsWith('#/runs')) viewRuns(); }, 4000);
  }
}

// ---------------------------------------------------------------- run view
async function viewRun(id) {
  const r = await api('runs/' + encodeURIComponent(id));
  const live = r.status === 'running' || r.status === 'queued';
  const header = runHeader(r);
  if (live || r.status !== 'done') {
    app.innerHTML = header;
    if (live) state.poll = setInterval(async () => {
      const x = await api('runs/' + encodeURIComponent(id)).catch(() => null);
      if (!x || !location.hash.includes(id)) return;
      if (x.status === 'done' || x.status === 'failed' || x.status === 'blocked') { clearInterval(state.poll); viewRun(id); return; }
      const p = $('#prog');
      if (p) p.outerHTML = progressHtml(x);
    }, 2500);
    return;
  }
  if (r.kind === 'pods') return renderPods(r, header);
  return renderGoldfish(r, header);
}

function progressHtml(r) {
  const p = r.progress || { done: 0, total: 0 };
  const f = p.total ? p.done / p.total : 0;
  const eta = p.done > 0 && r.elapsedMs ? Math.round(r.elapsedMs / p.done * (p.total - p.done) / 60000) : null;
  return `<div id="prog"><div class="progress" role="progressbar" aria-valuenow="${Math.round(f * 100)}" aria-valuemin="0" aria-valuemax="100"><div style="width:${(f * 100).toFixed(1)}%"></div></div>
    <div class="small muted">${p.done}/${p.total} games · ${esc(p.current || '')}${eta != null ? ` · about ${eta} min left` : ''}</div></div>`;
}

function runHeader(r) {
  const d = r.deck || {};
  const eng = r.engine || {};
  let h = `<h1>${esc(r.label || d.name || r.id)}</h1>
    <div class="small muted">${esc(r.kind === 'pods' ? 'Precon pod benchmark' : 'Capacity goldfish')} · ${esc(r.id)} · deck ${esc(d.hash || '')} · ${esc((d.commanders || []).join(' + '))}
    ${eng.version ? ` · Forge ${esc(eng.version)} (${esc(String(eng.commit).slice(0, 10))})` : ''}${eng.where ? ` · ${esc(eng.where)}` : ''}
    ${r.elapsedMs ? ` · ${Math.round(r.elapsedMs / 60000)} min` : ''}
    ${r.alignedTo ? ` · revision of <a href="#/run/${esc(r.alignedTo)}">${esc(r.alignedTo)}</a> (<a href="#/compare?a=${esc(r.alignedTo)}&b=${esc(r.id)}">compare</a>)` : ''}</div>
    <div class="row" style="margin:10px 0"><span class="pill ${esc(r.status)}" style="flex:0 0 auto">${esc(r.status)}</span>
      ${r.status === 'done' ? `<a class="btn" style="flex:0 0 auto" href="/api/runs/${esc(r.id)}/export.json">Export JSON</a><a class="btn" style="flex:0 0 auto" href="/api/runs/${esc(r.id)}/export.csv">Export CSV</a>` : ''}</div>`;
  if (r.status === 'running' || r.status === 'queued') h += progressHtml(r);
  if (r.error) h += `<div class="banner bad"><b>${esc(r.status)}:</b> ${esc(r.error)}</div>`;
  if (d.unsupported?.length) {
    h += `<div class="banner ${d.unsupportedRemoved ? 'warn' : 'bad'}"><b>${d.unsupported.length} unsupported card(s)${d.unsupportedRemoved ? ' removed — results describe an incomplete deck' : ''}:</b> ${d.unsupported.map(i => esc(i.text)).join(', ')}</div>`;
  }
  if (d.aiLimited?.length) h += `<div class="banner warn"><b>Forge's AI may play these poorly</b> (rules are supported): ${d.aiLimited.map(esc).join(', ')}</div>`;
  if (d.warnings?.length) h += `<div class="banner warn">${d.warnings.map(esc).join('<br>')}</div>`;
  if (r.assumptions?.length) h += `<details class="card"><summary><b>Assumptions & labels</b> (${r.assumptions.length})</summary><ul>${r.assumptions.map(a => `<li>${esc(a)}</li>`).join('')}</ul></details>`;
  return h;
}

// ---------------------------------------------------------------- goldfish
function renderGoldfish(r, header) {
  const objs = Object.keys(r.summary || {});
  const cur = objs.includes(load('obj', 'damage')) ? load('obj', 'damage') : objs[0];
  app.innerHTML = header + `
    <div class="banner info">Values are <b>best found</b> per checkpoint over plan variants (switch turns ${esc(r.config.switchTurns.join(', '))}), median of ${r.trials.length} seeded trials with the 10th–90th percentile range. Not optimal play, not a win-rate prediction.</div>
    <div class="tabs" role="tablist">${objs.map(o => `<button role="tab" data-obj="${o}" aria-selected="${o === cur}">${esc(objLabel(o))}</button>`).join('')}</div>
    <div id="objView"></div>`;
  app.querySelectorAll('[data-obj]').forEach(b => b.addEventListener('click', () => {
    store('obj', b.dataset.obj);
    app.querySelectorAll('[data-obj]').forEach(x => x.setAttribute('aria-selected', x === b));
    renderObjective(r, b.dataset.obj);
  }));
  renderObjective(r, cur);
}

const objLabel = o => (OBJECTIVES.find(x => x[0] === o) || [o, o])[1] + ' run';
const metricDefs = (r, o) => r.metrics.filter(m => m.objective === o);
const trialVals = (r, o, m, cp) => r.trials.map(t => t.objectives[o]?.best?.[cp]?.metrics?.[m]).filter(v => v != null);

function renderObjective(r, o) {
  const defs = metricDefs(r, o);
  const prim = defs.find(d => d.primary) || defs[0];
  const cps = r.config.checkpoints;
  const flags = r.flags?.[o] || {};
  const view = load('view', 'cumulative');
  const el = $('#objView');
  const metricSel = load('thrMetric.' + o, prim.key);
  let h = '';
  if (flags.trialsWithUnboundedLoop) {
    h += `<div class="banner bad"><b>Unbounded loop demonstrated in ${flags.trialsWithUnboundedLoop} trial(s).</b> The same position recurred with more output each time, so the output could be repeated without limit; the numbers below include only the capped part (${r.config.loopCap} plays per turn).</div>`;
  } else if (flags.trialsWithActivationCap) {
    h += `<div class="banner warn">${flags.trialsWithActivationCap} trial(s) hit the per-turn activation cap without a recurring position (possible loop, not demonstrated).</div>`;
  }
  if (flags.trialsEndedEarly) h += `<div class="banner warn">${flags.trialsEndedEarly} trial(s) had a variant end before the last checkpoint (pilot lost or won, or timeout); its final state is carried forward. See the trial list.</div>`;
  if (flags.trialsWithInconsistentOpening) h += `<div class="banner bad">${flags.trialsWithInconsistentOpening} trial(s) did not start from the same opening across runs.</div>`;
  h += `<div class="card"><h2 style="margin-top:0">${esc(prim.label)} <span class="small muted">${prim.cumulative ? 'cumulative' : 'at checkpoint'}</span></h2>
    <p class="small muted">${esc(prim.help)}</p>
    <div class="chart" id="chart"></div>
    <div class="legend"><span><span class="sw" style="background:var(--series-1)"></span>median</span><span><span class="sw" style="background:var(--band-inner)"></span>25th–75th pct</span><span><span class="sw" style="background:var(--band-outer)"></span>10th–90th pct</span></div></div>`;
  h += `<div class="card"><div class="row" style="justify-content:space-between"><h3 style="margin:0;flex:1 1 auto">All ${esc(o)} metrics</h3>
      <div class="tabs" style="margin:0;border:none;flex:0 1 auto"><button data-view="cumulative" aria-selected="${view === 'cumulative'}">By checkpoint</button><button data-view="interval" aria-selected="${view === 'interval'}">Gained since previous</button></div></div>
    <div class="table-wrap">${metricTable(r, o, defs, cps, view)}</div>
    <p class="small muted">Median, with 10th–90th percentile below. Hover a metric name for its definition. "Gained since previous checkpoint" applies to cumulative metrics only.</p></div>`;
  h += `<div class="card"><h3 style="margin-top:0">Share of trials meeting a threshold</h3>
    <div class="row"><div><label for="thrM">Metric</label><select id="thrM">${defs.map(d => `<option value="${d.key}" ${d.key === metricSel ? 'selected' : ''}>${esc(d.label.trim())}</option>`).join('')}</select></div>
    <div><label for="thrV">At least</label><input id="thrV" type="number" value="${esc(load('thr.' + o + '.' + metricSel, defaultThreshold(r, o, metricSel)))}"></div></div>
    <div class="table-wrap" id="thrOut"></div></div>`;
  h += `<div class="card"><h3 style="margin-top:0">Trials and sample play sequence</h3>
    <p class="small muted">Pick a trial to read the play log of the plan variant that produced its best value at the chosen checkpoint. Lines marked [steer] are objective-steered plays; everything else is Forge's AI.</p>
    <div class="table-wrap" style="max-height:340px;overflow:auto">${trialTable(r, o, prim, cps)}</div>
    <div id="logOut"></div></div>`;
  el.innerHTML = h;
  drawBandChart($('#chart'), cps, r.summary[o][prim.key], prim.label);
  el.querySelectorAll('[data-view]').forEach(b => b.addEventListener('click', () => { store('view', b.dataset.view); renderObjective(r, o); }));
  const thr = () => {
    const m = $('#thrM').value, v = +$('#thrV').value;
    store('thrMetric.' + o, m); store('thr.' + o + '.' + m, v);
    $('#thrOut').innerHTML = `<table><thead><tr><th></th>${cps.map(c => `<th>T${c}</th>`).join('')}</tr></thead><tbody>
      <tr><td>% of trials with ${esc(defs.find(d => d.key === m).label.trim())} ≥ ${fmt(v)}</td>${cps.map(c => {
        const vals = trialVals(r, o, m, c);
        return `<td>${vals.length ? pct(100 * vals.filter(x => x >= v).length / vals.length) : '–'}</td>`;
      }).join('')}</tr></tbody></table>`;
  };
  $('#thrM').addEventListener('change', () => { $('#thrV').value = load('thr.' + o + '.' + $('#thrM').value, defaultThreshold(r, o, $('#thrM').value)); thr(); });
  $('#thrV').addEventListener('input', thr);
  thr();
  el.querySelectorAll('[data-help]').forEach(x => {
    x.addEventListener('mousemove', e => showTip(e, esc(x.dataset.help)));
    x.addEventListener('mouseleave', hideTip);
  });
  el.querySelectorAll('[data-seed]').forEach(tr => tr.addEventListener('click', () => {
    el.querySelectorAll('[data-seed]').forEach(x => x.classList.toggle('sel', x === tr));
    showTrial(r, o, +tr.dataset.seed);
  }));
  const first = el.querySelector('[data-seed]');
  if (first) first.click();
}

function defaultThreshold(r, o, m) {
  const s = r.summary[o][m];
  const last = r.config.checkpoints[r.config.checkpoints.length - 1];
  return s?.[last] ? Math.round(s[last].median) : 0;
}

function metricTable(r, o, defs, cps, view) {
  const src = view === 'interval' ? r.perInterval[o] : r.summary[o];
  return `<table><thead><tr><th>Metric</th>${cps.map((c, i) => `<th>${view === 'interval' ? (i ? `T${cps[i - 1]}→T${c}` : `→T${c}`) : `T${c}`}</th>`).join('')}</tr></thead><tbody>
    ${defs.map(d => {
      const row = src[d.key];
      if (!row) return `<tr><td data-help="${esc(d.help)}">${esc(d.label)}</td>${cps.map(() => '<td class="muted">n/a</td>').join('')}</tr>`;
      return `<tr class="${d.primary ? 'primary' : ''}"><td data-help="${esc(d.help)}">${esc(d.label)}</td>${cps.map(c => {
        const s = row[c];
        return s ? `<td>${fmt(s.median)}<span class="sub">${fmt(s.p10)}–${fmt(s.p90)}</span></td>` : '<td>–</td>';
      }).join('')}</tr>`;
    }).join('')}</tbody></table>`;
}

function trialTable(r, o, prim, cps) {
  return `<table><thead><tr><th>Seed</th>${cps.map(c => `<th>T${c}</th>`).join('')}<th>Flags</th></tr></thead><tbody>
    ${r.trials.map(t => {
      const ot = t.objectives[o];
      const flags = [];
      if (ot.variants.some(v => v.loopDemonstrated)) flags.push('∞ loop');
      if (ot.variants.some(v => v.activationCapHit && !v.loopDemonstrated)) flags.push('cap');
      if (ot.variants.some(v => v.end !== 'completed')) flags.push('ended early');
      if (!t.openingConsistent) flags.push('opening differs');
      return `<tr class="click" data-seed="${t.seed}"><td>${t.seed}</td>${cps.map(c => {
        const cell = ot.best[c];
        return `<td>${cell ? fmt(cell.metrics[prim.key]) : '–'}${cell && r.config.switchTurns.length > 1 ? `<span class="sub">switch T${cell.switchTurn}</span>` : ''}</td>`;
      }).join('')}<td>${esc(flags.join(', '))}</td></tr>`;
    }).join('')}</tbody></table>`;
}

async function showTrial(r, o, seed) {
  const t = r.trials.find(x => x.seed === seed);
  const ot = t.objectives[o];
  const cps = r.config.checkpoints;
  const cp = +load('logCp', cps[cps.length - 1]);
  const usedCp = cps.includes(cp) ? cp : cps[cps.length - 1];
  const out = $('#logOut');
  const cell = ot.best[usedCp];
  const variant = ot.variants.find(v => v.switchTurn === cell?.switchTurn) || ot.variants[0];
  out.innerHTML = `<h3>Seed ${seed}</h3>
    <div class="small">Opening hand: ${esc((t.openingHand || []).join(', '))}${t.openingConsistent ? ' <span class="muted">(same opening and library order in every run of this seed)</span>' : ' <b class="neg">(opening differed between runs)</b>'}</div>
    <div class="row" style="margin:8px 0">
      <div><label for="logCp">Show the variant that was best at</label><select id="logCp">${cps.map(c => `<option value="${c}" ${c === usedCp ? 'selected' : ''}>T${c}</option>`).join('')}</select></div>
      <div><label for="logFilter">Lines</label><select id="logFilter"><option value="all">All</option><option value="pilot">Turn markers, pilot plays, steering, checkpoints</option></select></div>
    </div>
    <div class="small muted">Variant: Forge AI plan until turn ${variant.switchTurn}, then ${esc(o)} steering · ${variant.steeredPlays} steered plays · ${esc(variant.end)}${variant.loopDemonstrated ? ` · <b class="neg">unbounded loop with ${esc(variant.loopCard)} (turn ${variant.loopTurn})</b>` : ''}</div>
    <div class="log" id="logText">Loading…</div>`;
  $('#logCp').addEventListener('change', e => { store('logCp', e.target.value); showTrial(r, o, seed); });
  let text = '';
  if (variant.log) {
    try { text = await api(`runs/${encodeURIComponent(r.id)}/log/${encodeURIComponent(variant.log)}`); } catch (e) { text = 'Log not available: ' + e.message; }
  } else text = 'Logs were not kept for this run.';
  const paint = () => {
    const pilotOnly = $('#logFilter').value === 'pilot';
    const lines = text.split('\n').filter(l => !pilotOnly || /^(===|---|\[steer|\[loop|\[fixture|\[policy|Land: Pilot|Add To Stack: Pilot|Combat|Damage)/.test(l));
    $('#logText').innerHTML = lines.map(l => {
      const cls = l.startsWith('===') ? 'turn' : l.startsWith('[steer') || l.startsWith('[policy') ? 'steer' : l.startsWith('[loop') ? 'loop' : l.startsWith('---') ? 'cp' : l.startsWith('[fixture') ? 'fixture' : '';
      return cls ? `<span class="${cls}">${esc(l)}</span>` : esc(l);
    }).join('\n');
  };
  $('#logFilter').value = load('logFilter', 'pilot');
  $('#logFilter').addEventListener('change', e => { store('logFilter', e.target.value); paint(); });
  paint();
}

// ---------------------------------------------------------------- charts (inline SVG)
function scaleFor(maxV) {
  if (maxV <= 0) return { max: 1, ticks: [0, 1] };
  const raw = maxV / 4;
  const mag = Math.pow(10, Math.floor(Math.log10(raw)));
  const step = [1, 2, 2.5, 5, 10].map(m => m * mag).find(s => s >= raw);
  const max = Math.ceil(maxV / step) * step;
  const ticks = [];
  for (let v = 0; v <= max + 1e-9; v += step) ticks.push(v);
  return { max, ticks };
}

function drawBandChart(el, cps, byCp, label) {
  const W = 760, H = 260, L = 48, R = 16, T = 12, B = 30;
  const pts = cps.map(c => ({ c, s: byCp?.[c] })).filter(p => p.s);
  if (!pts.length) { el.innerHTML = '<p class="muted">No data.</p>'; return; }
  const { max, ticks } = scaleFor(Math.max(...pts.map(p => p.s.p90)));
  const x = i => L + (cps.length === 1 ? (W - L - R) / 2 : i * (W - L - R) / (cps.length - 1));
  const y = v => T + (H - T - B) * (1 - v / max);
  const xi = c => x(cps.indexOf(c));
  const area = (lo, hi) => pts.map(p => `${xi(p.c)},${y(p.s[hi])}`).join(' ') + ' ' + pts.slice().reverse().map(p => `${xi(p.c)},${y(p.s[lo])}`).join(' ');
  el.innerHTML = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${esc(label)} by checkpoint: median with percentile bands">
    ${ticks.map(t => `<line x1="${L}" x2="${W - R}" y1="${y(t)}" y2="${y(t)}" stroke="var(--grid)"/><text x="${L - 6}" y="${y(t) + 4}" text-anchor="end">${fmt(t)}</text>`).join('')}
    ${cps.map((c, i) => `<text x="${x(i)}" y="${H - 10}" text-anchor="middle">T${c}</text>`).join('')}
    <polygon points="${area('p10', 'p90')}" fill="var(--band-outer)" opacity=".7"/>
    <polygon points="${area('p25', 'p75')}" fill="var(--band-inner)" opacity=".8"/>
    <polyline points="${pts.map(p => `${xi(p.c)},${y(p.s.median)}`).join(' ')}" fill="none" stroke="var(--series-1)" stroke-width="2"/>
    ${pts.map(p => `<circle cx="${xi(p.c)}" cy="${y(p.s.median)}" r="4.5" fill="var(--series-1)" stroke="var(--surface)" stroke-width="2"/>`).join('')}
    ${pts.length ? `<text x="${xi(pts[pts.length - 1].c) - 6}" y="${y(pts[pts.length - 1].s.median) - 9}" text-anchor="end" style="fill:var(--text)">${fmt(pts[pts.length - 1].s.median)}</text>` : ''}
    ${pts.map((p, i) => `<rect class="hit" x="${xi(p.c) - 30}" y="${T}" width="60" height="${H - T - B}" fill="transparent" data-i="${i}"/>`).join('')}
  </svg>`;
  el.querySelectorAll('.hit').forEach(h => {
    const p = pts[+h.dataset.i];
    h.addEventListener('mousemove', e => showTip(e, `<b>End of turn ${p.c}</b><br>median ${fmt(p.s.median)}<br>25th–75th: ${fmt(p.s.p25)}–${fmt(p.s.p75)}<br>10th–90th: ${fmt(p.s.p10)}–${fmt(p.s.p90)}<br>min–max: ${fmt(p.s.min)}–${fmt(p.s.max)} · n=${p.s.n}`));
    h.addEventListener('mouseleave', hideTip);
  });
}

function drawPairChart(el, cps, a, b, la, lb) {
  const W = 760, H = 240, L = 48, R = 16, T = 12, B = 30;
  const vals = [...cps.map(c => a[c]), ...cps.map(c => b[c])].filter(v => v != null);
  const { max, ticks } = scaleFor(Math.max(...vals, 0));
  const x = i => L + (cps.length === 1 ? (W - L - R) / 2 : i * (W - L - R) / (cps.length - 1));
  const y = v => T + (H - T - B) * (1 - v / max);
  const line = (d, col) => `<polyline points="${cps.map((c, i) => d[c] != null ? `${x(i)},${y(d[c])}` : '').join(' ')}" fill="none" stroke="${col}" stroke-width="2"/>` +
    cps.map((c, i) => d[c] != null ? `<circle cx="${x(i)}" cy="${y(d[c])}" r="4.5" fill="${col}" stroke="var(--surface)" stroke-width="2"/>` : '').join('');
  const last = cps.length - 1;
  const endLabels = () => {
    const va = a[cps[last]], vb = b[cps[last]];
    if (va == null || vb == null) return '';
    const clampY = v => Math.max(T + 10, Math.min(H - B - 4, v));
    const lx = x(last) - 10;
    if (Math.abs(y(va) - y(vb)) < 14) {
      return `<text x="${lx}" y="${clampY(y(Math.max(va, vb)) - 9)}" text-anchor="end" style="fill:var(--text)">${va === vb ? 'A = B' : 'A, B'}</text>`;
    }
    const hiA = va >= vb;
    return `<text x="${lx}" y="${clampY(y(va) + (hiA ? -9 : 16))}" text-anchor="end" style="fill:var(--text)">A</text>`
      + `<text x="${lx}" y="${clampY(y(vb) + (hiA ? 16 : -9))}" text-anchor="end" style="fill:var(--text)">B</text>`;
  };
  el.innerHTML = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="Median by checkpoint, A versus B">
    ${ticks.map(t => `<line x1="${L}" x2="${W - R}" y1="${y(t)}" y2="${y(t)}" stroke="var(--grid)"/><text x="${L - 6}" y="${y(t) + 4}" text-anchor="end">${fmt(t)}</text>`).join('')}
    ${cps.map((c, i) => `<text x="${x(i)}" y="${H - 10}" text-anchor="middle">T${c}</text>`).join('')}
    ${line(a, 'var(--series-1)')}${line(b, 'var(--series-2)')}
    ${endLabels()}
    ${cps.map((c, i) => `<rect class="hit" x="${x(i) - 30}" y="${T}" width="60" height="${H - T - B}" fill="transparent" data-c="${c}"/>`).join('')}
  </svg>`;
  el.querySelectorAll('.hit').forEach(h => {
    const c = +h.dataset.c;
    h.addEventListener('mousemove', e => showTip(e, `<b>End of turn ${c}</b><br><span class="sw" style="background:var(--series-1)"></span>A ${esc(la)}: ${fmt(a[c])}<br><span class="sw" style="background:var(--series-2)"></span>B ${esc(lb)}: ${fmt(b[c])}`));
    h.addEventListener('mouseleave', hideTip);
  });
}

// ---------------------------------------------------------------- compare
async function viewCompare(params) {
  state.runs = await api('runs');
  const gold = state.runs.filter(r => r.kind === 'goldfish' && r.status === 'done');
  const a = params.get('a') || '', b = params.get('b') || '';
  const opt = sel => gold.map(r => `<option value="${esc(r.id)}" ${r.id === sel ? 'selected' : ''}>${esc(r.label || r.deck)} · ${esc(r.id)}</option>`).join('');
  app.innerHTML = `<h1>Compare two versions</h1>
    <p class="muted">Matched seeds: for each seed, B's best-found value minus A's, at each checkpoint. Start B as a "revision of" A so shared cards keep their library positions and settings match.</p>
    <div class="card row"><div><label for="ca">A (baseline)</label><select id="ca"><option value="">—</option>${opt(a)}</select></div>
      <div><label for="cb">B (revision)</label><select id="cb"><option value="">—</option>${opt(b)}</select></div></div>
    <div id="cmpOut"></div>`;
  const go = () => { location.hash = `#/compare?a=${encodeURIComponent($('#ca').value)}&b=${encodeURIComponent($('#cb').value)}`; };
  $('#ca').addEventListener('change', go);
  $('#cb').addEventListener('change', go);
  if (!a || !b) return;
  const [c, ra, rb] = await Promise.all([api(`compare?a=${encodeURIComponent(a)}&b=${encodeURIComponent(b)}`), api('runs/' + a), api('runs/' + b)]);
  const objs = [...new Set(c.rows.map(x => x.objective))];
  const cps = [...new Set(c.rows.map(x => x.checkpoint))].sort((x, y) => x - y);
  let h = c.warnings.map(w => `<div class="banner warn">${esc(w)}</div>`).join('');
  h += `<div class="row" style="margin:8px 0"><a class="btn" style="flex:0 0 auto" href="/api/compare?a=${encodeURIComponent(a)}&b=${encodeURIComponent(b)}&format=csv">Export CSV</a></div>`;
  for (const o of objs) {
    const rows = c.rows.filter(x => x.objective === o);
    const prim = rows.find(x => x.primary);
    const am = {}, bm = {};
    rows.filter(x => x.metric === prim.metric).forEach(x => { am[x.checkpoint] = x.medianA; bm[x.checkpoint] = x.medianB; });
    const metrics = [...new Set(rows.map(x => x.metric))];
    h += `<div class="card"><h2 style="margin-top:0">${esc(objLabel(o))}: ${esc(prim.label)}</h2>
      <div class="legend"><span><span class="sw" style="background:var(--series-1)"></span>A ${esc(ra.label || ra.id)}</span><span><span class="sw" style="background:var(--series-2)"></span>B ${esc(rb.label || rb.id)}</span></div>
      <div class="chart" id="pc-${o}"></div>
      <div class="table-wrap"><table><thead><tr><th>Metric</th>${cps.map(cp => `<th>T${cp}</th>`).join('')}</tr></thead><tbody>
      ${metrics.map(m => {
        const rr = rows.filter(x => x.metric === m);
        return `<tr class="${rr[0].primary ? 'primary' : ''}"><td>${esc(rr[0].label)}</td>${cps.map(cp => {
          const x = rr.find(z => z.checkpoint === cp);
          if (!x) return '<td>–</td>';
          return `<td><span class="${x.medianDiff > 0 ? 'pos' : x.medianDiff < 0 ? 'neg' : ''}">${signed(x.medianDiff)}</span>
            <span class="sub">${fmt(x.medianA)} → ${fmt(x.medianB)} · B better ${pct(x.pctBBetter)}, worse ${pct(x.pctBWorse)}</span></td>`;
        }).join('')}</tr>`;
      }).join('')}</tbody></table></div>
      <p class="small muted">Top: median of per-seed differences (B − A). Below: median A → median B, and the share of seeds where B beat or trailed A.</p></div>`;
  }
  $('#cmpOut').innerHTML = h;
  for (const o of objs) {
    const rows = c.rows.filter(x => x.objective === o && x.primary);
    const am = {}, bm = {};
    rows.forEach(x => { am[x.checkpoint] = x.medianA; bm[x.checkpoint] = x.medianB; });
    drawPairChart($('#pc-' + o), cps, am, bm, ra.label || ra.id, rb.label || rb.id);
  }
}

// ---------------------------------------------------------------- pods
function renderPods(r, header) {
  const s = r.summary;
  const cps = r.config.checkpoints;
  const pc = v => (v * 100).toFixed(0) + '%';
  let h = header + `<div class="banner info"><b>Performance against these decks and pilots, not a real-table win rate.</b> ${r.config.opponents} Forge-AI-piloted official precons per pod, drawn from ${r.poolSize}.</div>
    <div class="tiles">
      <div class="tile"><div class="lbl">Win rate vs these precons</div><div class="big">${pc(s.winRate)}</div><div class="small muted">95% interval ${pc(s.winRateLow95)}–${pc(s.winRateHigh95)}</div></div>
      <div class="tile"><div class="lbl">Wins / losses / draws</div><div class="big">${s.wins}/${s.losses}/${s.draws}</div><div class="small muted">${s.timeoutsOrErrors} timeouts or errors (not counted)</div></div>
      <div class="tile"><div class="lbl">Game length (your turns)</div><div class="big">${fmt(s.gameLengthPilotTurns.median)}</div><div class="small muted">10th–90th: ${fmt(s.gameLengthPilotTurns.p10)}–${fmt(s.gameLengthPilotTurns.p90)}</div></div>
      <div class="tile"><div class="lbl">Turn you won (median)</div><div class="big">${fmt(s.winTurnPilotTurns.median)}</div><div class="small muted">over ${s.wins} wins</div></div>
    </div>
    <div class="card"><h3 style="margin-top:0">By checkpoint (your turn N)</h3><p class="small muted">A game that ended before a checkpoint keeps its final state there (a loss shows your life at 0).</p><div class="table-wrap"><table><thead><tr><th>Metric</th>${cps.map(c => `<th>T${c}</th>`).join('')}</tr></thead><tbody>
      ${Object.entries(s.checkpoints).map(([k, row]) => `<tr><td>${esc({ 'pilot.life': 'Your life', 'pilot.damageDealt': 'Damage you dealt to opponents (cumulative)', 'pilot.boardPower': 'Your total power', 'opponents.alive': 'Opponents still alive' }[k] || k)}</td>${cps.map(c => row[c] ? `<td>${fmt(row[c].median)}<span class="sub">${fmt(row[c].p10)}–${fmt(row[c].p90)}</span></td>` : '<td>–</td>').join('')}</tr>`).join('')}
    </tbody></table></div></div>
    <div class="grid2"><div class="card"><h3 style="margin-top:0">By opponent deck</h3><div class="table-wrap" style="max-height:320px;overflow:auto"><table><thead><tr><th>Precon</th><th>Pods</th><th>Your wins</th></tr></thead><tbody>
      ${s.byOpponent.slice().sort((x, y) => y.games - x.games).map(o => `<tr><td>${esc(o.deck)}</td><td>${o.games}</td><td>${o.pilotWins}</td></tr>`).join('')}</tbody></table></div></div>
      <div class="card"><h3 style="margin-top:0">By your seat</h3><table><thead><tr><th>Seat</th><th>Games</th><th>Win rate</th></tr></thead><tbody>
      ${Object.entries(s.winsBySeat).map(([seat, v]) => `<tr><td>${seat}${seat === '1' ? ' (goes first)' : ''}</td><td>${v[1]}</td><td>${pc(v[0] / v[1])}</td></tr>`).join('')}</tbody></table></div></div>
    <div class="card"><h3 style="margin-top:0">Games</h3><div class="table-wrap" style="max-height:340px;overflow:auto"><table><thead><tr><th>Seed · seats</th><th>Result</th><th>Your turns</th><th>Damage dealt</th></tr></thead><tbody>
      ${r.trials.map(t => `<tr class="click" data-pseed="${t.seed}"><td>${t.seed} · <span class="small">${t.seats.map(x => x === 'PILOT' ? '<b>you</b>' : esc(x.replace('.dck', ''))).join(' → ')}</span></td><td>${esc(t.result)}${t.winner && t.result === 'loss' ? `<span class="sub">${esc(t.winner)}</span>` : ''}</td><td>${t.pilotTurns}</td><td>${t.damageDealtByPilot}</td></tr>`).join('')}
    </tbody></table></div><div id="podLog"></div></div>`;
  app.innerHTML = h;
  app.querySelectorAll('[data-pseed]').forEach(tr => tr.addEventListener('click', async () => {
    app.querySelectorAll('[data-pseed]').forEach(x => x.classList.toggle('sel', x === tr));
    const t = r.trials.find(x => x.seed === +tr.dataset.pseed);
    const txt = t.log ? await api(`runs/${encodeURIComponent(r.id)}/log/${encodeURIComponent(t.log)}`).catch(e => e.message) : 'No log kept.';
    $('#podLog').innerHTML = `<h3>Seed ${t.seed}: ${esc(t.result)} (${esc(t.reason || '')})</h3><div class="log">${esc(txt)}</div>`;
  }));
}

init();
