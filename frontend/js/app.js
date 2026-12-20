// מחבר בין הדף, השרת והתצוגה. כל נתון משפטי (טיעונים, משקלים, הכרעה) מגיע מהשרת דרך api.js.
import { api } from './api.js';
import { VIOLATION, categoryLabel, decisionName, escapeHtml, fmt, summaryOf, titleHtml } from './format.js';
import { HearingPlayer } from './hearing.js';
import { renderGraph } from './graph.js';
import { addEntry, addNotice, addRoundMark, clearRecord, fillEntry, focusEntry, markPruned } from './record.js';
import {
  clearVerdict, pendingTip, renderAssessment, renderBalance, renderTimeline, resetAssessment, setTips, showVerdict,
} from './bench.js';

const $ = id => document.getElementById(id);

const USER_INTRO = 'Your arguments enter the graph in turn. The agents decided what each one answers; '
  + 'the bench weighs each one as it enters.';
const LIVE_INTRO = 'Choose a side below and begin the hearing. You speak first, with any argument you like; no case is needed. '
  + 'It is a way to prepare for court: '
  + 'the opposing agent answers every argument, the bench weighs both, and the graph updates after each move.';
const INTRO = 'The prosecution agent argues for the applicant, the defence agent for the Government. '
  + 'Each argument attacks or supports a decision (V: violation, NV: no violation) or an earlier argument; '
  + 'only the bench scores them.';

let caseId = null;
let userSide = 'applicant';
let eventsLoaded = false;
let loadedDemo = false;
let caseAssessed = false;

// ---------- view: מה שהנגן מצייר ----------
const view = {
  roundMark(n, total) {
    // בדיון אינטראקטיבי אין מספר סבבים ידוע מראש
    $('round-note').textContent = total ? `Round ${n} of ${total}` : `Round ${n}`;
    addRoundMark(`Round ${n}`);
  },
  drafting(event) {
    const prosecution = event.side === 'applicant';
    const who = hebrew() && (userMode() || event.agent === 'user') ? `${prosecution ? 'המבקש' : 'הממשלה'} · הטיעון שלך` : userMode() || event.agent === 'user' ? `${prosecution ? 'Applicant' : 'Government'} · your argument` : agentName(event.side);
    const el = addEntry(prosecution ? 'pros' : 'def', `${who} · ${edgesText(event.edges)}`, event.argumentId, null);
    return { fill: () => fillEntry(el, event.text) };
  },
  linking(event) {
    addEntry(event.side === 'applicant' ? 'pros' : 'def', `${agentName(event.side)} · ${hebrew() ? 'שימוש חוזר' : 'reuses'}`, event.argumentId,
      hebrew() ? `אותו טיעון עכשיו גם ${escapeHtml(edgesText(event.edges))}. הוא נשאר קודקוד אחד ולא נספר פעמיים.` : `The same argument now also ${escapeHtml(edgesText(event.edges))}. It stays one node, so it is not counted twice.`);
  },
  pruning(event) {
    markPruned(event.argumentId, event.duplicateOf);
    if (hebrew()) {
      addEntry('ruling', 'השופט · כפילות', event.argumentId,
        `הטיעון חוזר על <span class="mono">${escapeHtml(event.duplicateOf)}</span>, ולכן אוחד איתו ולא נספר פעמיים. ${escapeHtml(event.rationale || '')}`);
      return;
    }
    const moved = event.edges.length
      ? ` Its links moved to ${escapeHtml(event.duplicateOf)}: ${escapeHtml(event.edges.map(e => `${e.from} ${e.relation}s ${e.to}`).join(', '))}.`
      : '';
    addEntry('ruling', 'Bench · duplicate', event.argumentId,
      `Restates <span class="mono">${escapeHtml(event.duplicateOf)}</span>, so it is merged into it and not counted twice.${moved} — ${escapeHtml(event.rationale || '')}`);
  },
  update(hearing, enterId) {
    renderGraph($('graph'), hearing, { enterId, onSelect: focusEntry });
    renderBalance(hearing, { decides: systemDecides() });
    renderTimeline($('timeline'), hearing.history);
  },
  ruling(event) {
    addEntry('ruling', hebrew() ? 'השופט' : 'Bench', event.argumentId,
      `${escapeHtml(categoryLabel(event.category, hebrew()))} · τ <span class="mono">${fmt(event.baseScore)}</span> · σ <span class="mono">${fmt(event.strengths?.[event.argumentId])}</span> — ${escapeHtml(event.rationale)}`);
    renderAssessment(event);
  },
  status: setStatus,
  close(hearing) {
    showVerdict($('graph-wrap'), hearing.verdict, { decides: systemDecides() });
    if (loadedDemo && systemDecides()) {
      document.querySelector('#graph-wrap .verdict-k').textContent = 'Demo data · not a real judgment';
    }
    if (userMode() || interactiveMode()) {
      // בלי תיק אין ניתוח נקודות מפנה; בדיון אינטראקטיבי הן מגיעות עם ההכרעה
      setStatus('Hearing closed · the system has decided', 'done');
      $('round-note').textContent = 'Closed';
      return;
    }
    setStatus('Hearing closed · judgment delivered', 'done');
    $('round-note').textContent = 'Closed';
    loadTippingPoints();
  },
};

const player = new HearingPlayer(view);

/** השפה שהמשתמש בחר לטיעונים ולנימוקים, בכל שלושת המצבים. */
const hebrew = () => $('language').value === 'he';
const agentName = side => hebrew() ? (side === 'applicant' ? 'סוכן התביעה · המבקש' : 'סוכן ההגנה · הממשלה') : side === 'applicant' ? 'Prosecution agent · Applicant' : 'Defence agent · Government';
/** "attacks D1, supports V" */
const edgesText = edges => hebrew() ? edges.map(e => `${e.relation === 'attack' ? 'תוקף את' : 'תומך ב'} ${e.to}`).join(', ') : edges.map(e => `${e.relation === 'attack' ? 'attacks' : 'supports'} ${e.to}`).join(', ');

function setStatus(text, cls = '') {
  $('status-text').textContent = text;
  $('status-dot').className = 'dot ' + cls;
}

function setServer(online, text) {
  $('server-dot').className = 'dot ' + (online ? 'online' : 'offline');
  $('server-text').textContent = text;
}

function syncButtons() {
  if (interactiveMode()) {
    const begun = live.id != null;
    $('btn-play').textContent = live.closed ? 'Hearing closed' : begun ? 'Close hearing & decide' : 'Begin hearing';
    $('btn-play').disabled = live.busy || live.closed || (begun && !player.hearing.nodes.length);
    $('btn-step').disabled = true;
    $('btn-reset').disabled = false;
    return;
  }
  // פונקציונליות 2 לא תלויה בתיק
  const ready = caseId != null || userMode();
  const done = eventsLoaded && player.finished && !player.busy;
  $('btn-play').disabled = !ready || done;
  $('btn-play').textContent = done ? 'Hearing closed'
    : player.playing ? 'Pause'
      : player.pos > 0 ? 'Resume' : userMode() && !eventsLoaded ? 'Build graph & decide' : 'Begin hearing';
  $('btn-step').disabled = !ready || done || player.playing;
  $('btn-reset').disabled = !ready;
}

// ---------- case ----------
async function loadCases(selectId) {
  try {
    const health = await api.health();
    const ready = health.modelAvailable;
    setServer(true, health.model ? `Server online · ${health.model}${ready ? '' : ' (not running)'}` : 'Server online');
    $('engine').options[0].textContent = `Model · ${health.model || 'LLM'}${ready ? '' : ' (not running)'}`;
    // בלי מודל זמין, ברירת המחדל היא נתוני הדגמה, כדי שיהיה מה לראות
    $('engine').value = ready ? 'model' : 'demo';
    $('graph-note').textContent = `QBAF · attack and support edges · node value = final strength σ (${health.semantics || 'DF-QuAD'})`;
  } catch {
    setServer(false, 'Server offline');
    $('case-title').textContent = 'The server is not running';
    $('case-summary').textContent = 'Start it from the project folder with run-local.cmd';
    return;
  }
  const cases = await api.cases();
  const select = $('case-select');
  select.innerHTML = cases.map(c => `<option value="${escapeHtml(c.id)}">${escapeHtml(c.title)}</option>`).join('');
  select.disabled = !cases.length;
  const chosen = cases.find(c => c.id === selectId) ?? cases[0];
  if (chosen) {
    select.value = chosen.id;
    await selectCase(chosen.id);
  }
  else $('case-title').textContent = 'No cases in data/cases';
}

let caseDetails = null;

async function selectCase(id) {
  caseId = id;
  caseDetails = await api.caseDetails(id);
  caseAssessed = caseDetails.assessed;
  $('facts-title').textContent = caseDetails.title;
  $('facts-body').textContent = caseDetails.facts;
  reset();
}

/** הכותרת למעלה: התיק שנבחר, או — בפונקציונליות 2 — הטיעונים של המשתמש, בלי תיק. */
function showCaption() {
  const user = userMode();
  $('case-controls').hidden = user || interactiveMode();
  if (interactiveMode()) {
    $('case-eyebrow').textContent = 'Article 10 · Freedom of expression · Hearing preparation';
    $('case-title').textContent = 'Interactive hearing';
    $('case-summary').textContent = 'Test any argument of your own and see how the other side could answer it.';
    $('btn-facts').hidden = true;
  } else if (user) {
    $('case-eyebrow').textContent = 'Article 10 · Freedom of expression · Your arguments';
    $('case-title').textContent = 'Your arguments';
    $('case-summary').textContent = 'Enter the arguments of both sides. The agents build the graph and the system decides.';
    $('btn-facts').hidden = true;
  } else if (caseDetails) {
    $('case-eyebrow').textContent = `Article 10 · Freedom of expression · HUDOC ${caseDetails.id}`;
    $('case-title').innerHTML = titleHtml(caseDetails.title);
    $('case-summary').textContent = summaryOf(caseDetails.facts);
    $('btn-facts').hidden = false;
  }
}

function reset() {
  player.load([]);
  eventsLoaded = false;
  live = { id: null, busy: false, closed: false };
  $('composer-hint').textContent = '';
  clearRecord(userMode() ? USER_INTRO : interactiveMode() ? LIVE_INTRO : INTRO);
  showCaption();
  showUserForm();
  clearVerdict($('graph-wrap'));
  view.update(player.hearing);
  resetAssessment();
  setTips(pendingTip('Shown once the hearing closes.'));
  $('round-note').textContent = 'Round 0';
  setStatus('Ready');
  syncButtons();
}

// ---------- hearing ----------
/** טוען את אירועי הדיון לפי המצב שנבחר. מחזיר false אם השרת לא סיפק דיון. */
let loadingEvents = null;

function ensureEvents() {
  if (eventsLoaded) return Promise.resolve(true);
  // סימולציה חדשה עולה כסף ולוקחת דקות: לחיצה נוספת בזמן הטעינה מחכה לאותה בקשה
  if (!loadingEvents) loadingEvents = fetchEvents().finally(() => { loadingEvents = null; });
  return loadingEvents;
}

async function fetchEvents() {
  const mode = $('mode').value;
  const simulation = mode === 'simulation';
  const demo = $('engine').value === 'demo';
  const requestedCase = caseId;
  const language = $('language').value;
  let user = null;
  if (mode === 'user') {
    user = { facts: $('user-facts').value.trim(), applicant: userArguments('applicant'), government: userArguments('government') };
    if (!user.applicant.length && !user.government.length) {
      $('user-case-hint').textContent = 'Enter at least one argument.';
      return false;
    }
  }
  setStatus(demo ? 'Preparing demo data…'
    : simulation ? 'The agents are arguing the case… a new simulation can take a few minutes'
      : user ? 'The agents are linking your arguments and the bench is weighing them… this can take a minute'
        : caseAssessed ? (hebrew() ? 'Opening the hearing in Hebrew… the first time, translating it can take a minute' : 'Opening the hearing…')
          : 'First time for this case: the agents are linking the arguments and the bench is weighing them… this can take a few minutes', 'live');
  if (user) $('btn-build').disabled = true;
  try {
    const events = simulation
      ? (await api.startSimulation(requestedCase, 3, demo)).events
      : user ? await api.userHearing(user.facts, user.applicant, user.government, demo, language)
        : await api.hearing(requestedCase, demo, language);
    // בזמן הטעינה החליפו תיק, מצב או מנוע: לא טוענים דיון שכבר לא רלוונטי
    if (requestedCase !== caseId || mode !== $('mode').value || language !== $('language').value
      || demo !== ($('engine').value === 'demo')) return false;
    player.load(events);
    eventsLoaded = true;
    loadedDemo = demo;
    if (!demo && !simulation && !user) caseAssessed = true;
    showUserForm();
    if (demo && user) {
      addNotice('Demo data', 'No model was run. These are your arguments, but which argument answers which '
        + 'and every score are generated at random. Only the graph mechanics are real.');
    } else if (demo) {
      addNotice('Demo data', simulation
        ? 'No model was run. The arguments are placeholders, and who answers whom and every score is generated at random. '
          + 'Only the graph mechanics (attack/support chains, DF-QuAD strengths, the verdict rule) are real.'
        : 'No model was run. These are the real submissions, but which argument answers which and every score are generated at random. '
          + 'Only the graph mechanics are real.');
    }
    return true;
  } catch (e) {
    if (user) {
      $('user-case-hint').textContent = e.message;
      setStatus('Could not build the graph', '');
      return false;
    }
    if (e.notImplemented) {
      addNotice('Agent simulation', 'The live simulation is not available on this server. '
        + 'Choose "Judgment record" to replay the arguments from the judgment.');
      setStatus('Simulation not available');
    } else {
      addNotice(simulation ? 'Agent simulation' : 'Server',
        `${e.message} To see the graph without a model, switch the engine to "Demo data (no model)".`);
      setStatus('Could not open the hearing', '');
    }
    return false;
  }
}

async function play() {
  if (interactiveMode()) return live.id ? closeInteractive() : beginInteractive();
  if (player.playing) {
    player.pause();
    setStatus('Paused');
    syncButtons();
    return;
  }
  if (!(await ensureEvents())) return syncButtons();
  await after(player.play());
}

async function step() {
  if (!(await ensureEvents())) return syncButtons();
  await after(player.step());
}

/** מחכה לנגן; אם בינתיים לחצו Reset, לא דורסים את המצב החדש. */
async function after(run) {
  const generation = player.generation;
  syncButtons();
  await run;
  if (generation !== player.generation) return;
  if (!player.finished) setStatus('Paused');
  syncButtons();
}

async function loadTippingPoints() {
  setTips(pendingTip('Analysing…'));
  try {
    const result = await api.tippingPoints(caseId);
    const tips = result.tips || [];
    setTips(tips.length ? tips.map(t => `<div class="tip">${escapeHtml(t)}</div>`).join('') : pendingTip('No tipping points found.'));
  } catch (e) {
    setTips(pendingTip(e.notImplemented
      ? 'Tipping-point analysis is not connected yet (TippingPointAnalyzer on the server).'
      : e.message));
  }
}

// ---------- your arguments ----------
const userMode = () => $('mode').value === 'user';
/** פונקציונליות 1 (תיק קיים): ההכרעה היא של בית הדין. בשאר המצבים הגרף מכריע. */
const systemDecides = () => $('mode').value !== 'record';

/** הטקסטים שהמשתמש כתב לצד, בלי תיבות ריקות. */
function userArguments(side) {
  return [...$(`args-${side}`).querySelectorAll('textarea')].map(t => t.value.trim()).filter(Boolean);
}

/** ממספר מחדש את התיבות של צד: A1, A2... / G1, G2... — אותם מזהים שיופיעו בגרף. */
function renumber(side) {
  $(`args-${side}`).querySelectorAll('.id').forEach((el, i) => { el.textContent = (side === 'applicant' ? 'A' : 'G') + (i + 1); });
}

function addUserArgument(side, text = '') {
  const row = document.createElement('div');
  row.className = 'user-arg';
  row.innerHTML = `<span class="id"></span><textarea aria-label="Argument"></textarea>
    <button type="button" class="remove" title="Remove this argument" aria-label="Remove">×</button>`;
  row.querySelector('textarea').value = text;
  row.querySelector('.remove').addEventListener('click', () => {
    row.remove();
    if (!$(`args-${side}`).children.length) addUserArgument(side);
    renumber(side);
  });
  $(`args-${side}`).appendChild(row);
  renumber(side);
  return row;
}

/** בטופס כשהמצב "Your arguments" והגרף עוד לא נבנה; אחרי הבנייה מוצג הפרוטוקול. הטקסטים נשמרים גם אחרי Reset. */
function showUserForm() {
  const form = userMode() && !eventsLoaded;
  $('user-case').hidden = !form;
  $('record').hidden = form;
  showComposer();
  $('btn-build').disabled = false;
  $('user-case-hint').textContent = '';
}

// ---------- load a case from HUDOC ----------
async function importCase() {
  const url = $('import-url').value.trim();
  if (!url) return $('import-url').focus();
  $('btn-import-go').disabled = true;
  $('import-status').textContent = 'Downloading the judgment and extracting the arguments… this takes a few minutes';
  try {
    const loaded = await api.importCase(url);
    $('import-status').textContent = '';
    $('import-url').value = '';
    $('import-dialog').close();
    await loadCases(loaded.id);
  } catch (e) {
    $('import-status').textContent = e.message;
  } finally {
    $('btn-import-go').disabled = false;
  }
}

// ---------- interactive hearing ----------
const interactiveMode = () => $('mode').value === 'interactive';

/** הדיון האינטראקטיבי הנוכחי. reset() מחליף את האובייקט, ותשובה שחזרה לדיון ישן נזרקת. */
let live = { id: null, busy: false, closed: false };

function showComposer() {
  $('composer').hidden = !interactiveMode() || live.closed;
  const started = live.id != null;
  $('composer-label').textContent = started
    ? `You argue for the ${userSide === 'applicant' ? 'applicant' : 'Government'}` : 'Choose your side';
  $('side-app').disabled = $('side-gov').disabled = started || live.busy;
  // התיבה תמיד פתוחה לכתיבה; רק השליחה ממתינה לתור של המשתמש
  // באמצע דיון השפה קבועה; Reset משחרר אותה
  $('language').disabled = interactiveMode() && !live.closed && (started || live.busy);
  $('btn-submit').disabled = live.busy;
  // תיאור המקרה נקבע לפני שהדיון מתחיל
  $('live-facts').hidden = started || live.busy;
  $('btn-submit').textContent = started || live.busy ? 'Submit to the court' : 'Begin hearing';
  if (live.busy) $('composer-hint').textContent = 'Please wait for your turn. You can already write your next argument.';
  else if (!started && !$('composer-hint').textContent) $('composer-hint').textContent = 'Choose a side, then begin the hearing.';
}

/** שולח פעולה לשרת ומנגן את האירועים שחזרו. מחזיר את התשובה, או null אם נכשלה או כבר לא רלוונטית. */
async function liveAction(waiting, call) {
  const current = live;
  current.busy = true;
  setStatus(waiting, 'live');
  showComposer();
  syncButtons();
  let update = null;
  try {
    update = await call();
    if (current !== live) return null;
    current.id = update.hearingId;
    eventsLoaded = true;
    player.append(update.events);
    await player.play();
    if (current === live) $('composer-hint').textContent = '';
  } catch (e) {
    if (current !== live) return null;
    $('composer-hint').textContent = e.message;
    setStatus('The last step did not go through');
  }
  if (current !== live) return null;
  current.busy = false;
  showComposer();
  syncButtons();
  return update;
}

async function beginInteractive() {
  const demo = $('engine').value === 'demo';
  loadedDemo = demo;
  if (demo && !document.querySelector('#record .notice')) {
    addNotice('Demo data', 'No model was run. Your arguments are kept as you write them, but the replies are '
      + 'placeholders, and the links and scores are generated at random. Only the graph mechanics are real.');
  }
  const update = await liveAction('Opening the hearing…', () => api.openInteractive($('live-facts').value.trim(), userSide, demo, $('language').value));
  if (!update) return;
  if ($('live-facts').value.trim()) addNotice(hebrew() ? 'המקרה שלך' : 'Your case', $('live-facts').value.trim());
  setStatus('Your turn', 'done');
  $('user-arg').focus();
}

async function submitArgument(text) {
  if (live.busy) return;
  // לפני שהדיון התחיל הכפתור פותח אותו; מה שכבר נכתב נשאר בתיבה
  if (!live.id) return beginInteractive();
  text = text.trim();
  if (!text) return $('user-arg').focus();
  $('user-arg').value = '';
  const current = live;
  const update = await liveAction('The bench is weighing your argument and the opposing agent is preparing a reply…',
    () => api.argueInteractive(current.id, text));
  if (!update) {
    // השליחה נכשלה: מחזירים את הטקסט, בלי לדרוס מה שנכתב בינתיים
    if (current === live && !$('user-arg').value) $('user-arg').value = text;
    return;
  }
  if (!update.events.some(e => e.side && e.side !== userSide)) {
    addNotice(agentName(userSide === 'applicant' ? 'government' : 'applicant'), hebrew() ? 'אין טיעון נוסף בתגובה.' : 'No further argument in reply.');
  }
  setStatus('Your turn', 'done');
  $('user-arg').focus();
}

async function closeInteractive() {
  const update = await liveAction('The court is deciding…', () => api.closeInteractive(live.id));
  if (!update) return;
  live.closed = true;
  showComposer();
  syncButtons();
  setTips(update.tippingPoints.length
    ? update.tippingPoints.map(t => `<div class="tip"><span class="mono">${escapeHtml(t.argumentId)}</span> (round ${t.round}) `
      + `turned the lead to <strong>${decisionName(t.to)}</strong> · σ(V) − σ(NV) = <span class="mono">${fmt(t.margin)}</span></div>`).join('')
    : pendingTip('The lead never changed hands.'));
}

function setSide(side) {
  userSide = side;
  $('side-app').setAttribute('aria-pressed', String(side === 'applicant'));
  $('side-gov').setAttribute('aria-pressed', String(side === 'government'));
}

// ---------- wiring ----------
$('case-select').addEventListener('change', e => selectCase(e.target.value));
$('mode').addEventListener('change', reset);
$('engine').addEventListener('change', reset);
$('language').value = localStorage.getItem('legalbaf-language') === 'he' ? 'he' : 'en';
$('language').addEventListener('change', () => {
  localStorage.setItem('legalbaf-language', $('language').value);
  reset();
});
$('btn-play').addEventListener('click', play);
$('btn-step').addEventListener('click', step);
$('btn-reset').addEventListener('click', reset);
$('speed').addEventListener('change', e => { player.speed = Number(e.target.value) || 1; });
$('side-app').addEventListener('click', () => setSide('applicant'));
$('side-gov').addEventListener('click', () => setSide('government'));
$('composer').addEventListener('submit', e => { e.preventDefault(); submitArgument($('user-arg').value); });
$('user-case').addEventListener('submit', e => { e.preventDefault(); play(); });
document.querySelectorAll('[data-add]').forEach(b => b.addEventListener('click', () => {
  addUserArgument(b.dataset.add).querySelector('textarea').focus();
}));
addUserArgument('applicant');
addUserArgument('government');
$('btn-facts').addEventListener('click', () => $('facts-dialog').showModal());
$('btn-import').addEventListener('click', () => { $('import-dialog').showModal(); $('import-url').focus(); });
$('btn-import-close').addEventListener('click', () => $('import-dialog').close());
$('import-form').addEventListener('submit', e => { e.preventDefault(); importCase(); });
$('btn-facts-close').addEventListener('click', () => $('facts-dialog').close());

loadCases().catch(e => {
  setServer(false, 'Server error');
  $('case-title').textContent = 'Could not load the cases';
  $('case-summary').textContent = e.message;
});
