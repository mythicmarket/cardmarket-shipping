'use strict';

const $ = (selector) => document.querySelector(selector);

// Bygger element utan innerHTML: namn och fel kommer utifrån.
function el(tag, attributes = {}, ...children) {
  const node = document.createElement(tag);
  for (const [name, value] of Object.entries(attributes)) {
    if (name === 'onclick') node.addEventListener('click', value);
    else if (name === 'class') node.className = value;
    else if (value !== null && value !== undefined && value !== false) node.setAttribute(name, value === true ? '' : value);
  }
  node.append(...children.filter((child) => child !== null && child !== undefined));
  return node;
}

function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  svg.setAttribute('class', 'icon');
  svg.setAttribute('aria-hidden', 'true');
  const use = document.createElementNS('http://www.w3.org/2000/svg', 'use');
  use.setAttribute('href', `#i-${name}`);
  svg.append(use);
  return svg;
}

async function api(method, path, body, type = 'application/json') {
  const response = await fetch(`/api/app/${path}`, {
    method,
    headers: {'X-Cardmarket-Shipping': '1', ...(body === undefined ? {} : {'Content-Type': type})},
    body: body === undefined ? undefined : (type === 'application/json' ? JSON.stringify(body) : body),
  });
  const text = await response.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { /* inte JSON */ }
  if (!response.ok) throw new Error(data?.message || `Programmet svarade med fel ${response.status}.`);
  return data;
}

let messageTimer;
function say(text, isError = false) {
  const box = $('#message');
  box.hidden = true;
  box.textContent = text;
  box.classList.toggle('error', isError);
  void box.offsetWidth; // startar om animationen
  box.hidden = false;
  clearTimeout(messageTimer);
  messageTimer = setTimeout(() => { box.hidden = true; }, isError ? 8000 : 3500);
}

// Kör något från en knapp: låst under tiden, fel i klartext.
async function run(button, working, action) {
  const label = button.textContent;
  button.disabled = true;
  button.textContent = working;
  try {
    return await action();
  } catch (error) {
    say(error instanceof TypeError ? 'Programmet svarar inte. Starta Cardmarket Shipping igen.' : error.message, true);
    return undefined;
  } finally {
    button.disabled = false;
    button.textContent = label;
  }
}

// ---------------------------------------------------------------- läget

let status = null;
let lastJson = '';
let offline = false;
let installingTo = null; // versionen vi väntar på medan programmet är stängt
let installStarted = 0;
let updatedTo = sessionStorage.getItem('updatedTo');
sessionStorage.removeItem('updatedTo');

async function refresh() {
  try {
    const next = await api('GET', 'status');
    const cameBack = offline;
    offline = false;
    if (installingTo && next.update.phase === 'IDLE') {
      if (next.update.currentVersion === installingTo) {
        // Ny version, och därmed kanske ett nytt gränssnitt.
        sessionStorage.setItem('updatedTo', installingTo);
        location.reload();
        return;
      }
      if (cameBack || next.update.error) installingTo = null;
    }
    const json = JSON.stringify(next);
    if (json === lastJson && !cameBack) return;
    lastJson = json;
    status = next;
  } catch (error) {
    if (offline && !installingTo) return;
    offline = true;
  }
  render();
}

function render() {
  renderReady();
  renderNotices();
  if (!status) return;
  renderLabels();
  renderVersions();
}

function renderReady() {
  const box = $('#ready');
  let text = 'Redo att skriva ut';
  let good = true;
  if (offline) [text, good] = [installingTo ? 'Uppdaterar' : 'Programmet svarar inte', false];
  else if (!status) return;
  else if (status.missing.length) [text, good] = ['Inställningar saknas', false];
  else if (status.testMode) [text, good] = ['Testläge, ingen frakt bokas', false];
  else if (!status.printerEnabled) [text, good] = ['Direktutskrift avstängd', false];
  else if (!status.printerFound) [text, good] = ['Skrivaren hittas inte', false];
  box.classList.toggle('attention', !good);
  const printer = !offline && status?.printerEnabled && status.printerName
    ? el('span', {class: 'printer'}, status.printerName) : null;
  box.replaceChildren(icon(good ? 'check' : 'warning'), el('strong', {}, text), ...(printer ? [printer] : []));
}

function notice({kind = '', symbol = 'warning', title, details = [], action = null}) {
  return el('div', {class: `notice ${kind}`}, icon(symbol),
    el('div', {class: 'body'}, el('p', {}, el('strong', {}, title)), ...details), action);
}

// Texten från releasen: rader med "- " blir en lista, resten stycken. Rubriker och länkar till GitHub hoppas över.
function releaseNotes(text) {
  const lines = (text || '').split(/\r?\n/).map((line) => line.trim())
    .filter((line) => line && !line.startsWith('#') && !/^\*\*Full Changelog/i.test(line));
  const nodes = [];
  let list = null;
  for (const line of lines.slice(0, 12)) {
    const bullet = line.match(/^[-*]\s+(.*)$/);
    if (bullet) {
      if (!list) nodes.push(list = el('ul'));
      list.append(el('li', {}, bullet[1]));
    } else {
      list = null;
      nodes.push(el('p', {}, line));
    }
  }
  return nodes;
}

function renderNotices() {
  const notices = [];
  if (installingTo && (offline || status?.update.phase === 'INSTALLING')) {
    const slow = Date.now() - installStarted > 180000;
    notices.push(notice({symbol: 'download', title: `Installerar version ${installingTo}`, details: [
      el('p', {}, slow
        ? 'Det tar längre tid än vanligt. Starta Cardmarket Shipping från startmenyn om inget händer.'
        : 'Programmet stängs och startar igen av sig självt. Det brukar ta under en minut.')]}));
  } else if (offline) {
    notices.push(notice({kind: 'error', title: 'Programmet är inte igång',
      details: [el('p', {}, 'Starta Cardmarket Shipping från startmenyn. Det här fönstret kopplar upp sig själv.')]}));
  } else if (status) {
    const {update, userscript, missing, testMode} = status;
    if (updatedTo) {
      notices.push(notice({symbol: 'check', title: `Uppdaterat till version ${updatedTo}`,
        action: el('button', {type: 'button', onclick: () => { updatedTo = null; renderNotices(); }}, 'Stäng')}));
    }
    if (update.phase === 'DOWNLOADING') {
      notices.push(notice({symbol: 'download', title: `Hämtar version ${update.available}`,
        details: [el('progress', {max: 100, value: update.percent, 'aria-label': 'Hämtat'})]}));
    } else if (update.available) {
      notices.push(notice({symbol: 'download', title: `Version ${update.available} finns`,
        details: releaseNotes(update.notes),
        action: update.canInstall
          ? el('button', {type: 'button', class: 'primary', onclick: install}, 'Uppdatera nu') : null}));
    }
    if (update.error) notices.push(notice({kind: 'error', title: update.error}));
    if (missing.length) {
      notices.push(notice({title: 'Några uppgifter saknas innan du kan skriva ut',
        details: [el('p', {}, `Fyll i ${missing.join(', ')}.`)],
        action: el('button', {type: 'button', onclick: () => show('settings')}, 'Öppna inställningar')}));
    }
    if (testMode && !missing.length) {
      notices.push(notice({title: 'Testläget är på, etiketterna går inte att skicka',
        action: el('button', {type: 'button', onclick: () => show('settings')}, 'Öppna inställningar')}));
    }
    if (userscript.outdated) {
      notices.push(notice({title: `Knappen på Cardmarket är gammal (${userscript.installed}, nyaste är ${userscript.latest})`,
        details: [el('p', {}, 'Sidan som öppnas är Tampermonkeys. Tryck på Uppdatera där.')],
        action: el('button', {type: 'button', onclick: openUserscript}, 'Uppdatera knappen')}));
    }
  }
  $('#notices').replaceChildren(...notices);
}

async function install() {
  const version = status.update.available;
  installingTo = version;
  installStarted = Date.now();
  try {
    await api('POST', 'update/install');
  } catch (error) {
    installingTo = null;
    say(error.message, true);
  }
  refresh();
}

async function openUserscript(event) {
  await run(event.currentTarget, 'Öppnar…', () => api('POST', 'userscript/open'));
}

// ---------------------------------------------------------------- etiketterna

const dayFormat = new Intl.DateTimeFormat('sv-SE', {weekday: 'long', day: 'numeric', month: 'long'});
const timeFormat = new Intl.DateTimeFormat('sv-SE', {hour: '2-digit', minute: '2-digit'});

function dayName(date) {
  const start = (d) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  const days = Math.round((start(new Date()) - start(date)) / 86400000);
  if (days === 0) return 'I dag';
  if (days === 1) return 'I går';
  const text = dayFormat.format(date);
  return text[0].toUpperCase() + text.slice(1);
}

function renderLabels() {
  const query = $('#search').value.trim().toLowerCase();
  const all = status.labels;
  const labels = all.filter((label) => !query || [label.recipient, label.orderId, label.trackingNumber, label.city, label.country]
    .some((value) => (value || '').toLowerCase().includes(query)));
  $('#search').hidden = all.length === 0;
  $('#labels-note').hidden = all.length === 0;

  if (!all.length) { $('#labels').replaceChildren(emptyState()); return; }
  if (!labels.length) {
    $('#labels').replaceChildren(el('div', {class: 'empty'}, el('p', {}, `Ingen etikett matchar "${$('#search').value.trim()}".`)));
    return;
  }
  const nodes = [];
  let day = null;
  let body = null;
  for (const label of labels) {
    const name = dayName(new Date(label.time));
    if (name !== day) {
      day = name;
      body = el('tbody');
      nodes.push(el('h2', {class: 'day'}, name), el('table', {'aria-label': `Etiketter ${name}`}, body));
    }
    body.append(row(label));
  }
  $('#labels').replaceChildren(...nodes);
}

function row(label) {
  const order = label.orderId.startsWith('svm-') ? `SvenskaMagic ${label.orderId.slice(4)}` : label.orderId;
  const canOpen = /^(svm-)?\d+$/.test(label.orderId);
  return el('tr', {},
    el('td', {class: 'c-time'}, timeFormat.format(new Date(label.time))),
    el('td', {}, el('span', {class: 'name'}, label.recipient), el('small', {}, `${label.city}, ${label.country}`)),
    el('td', {class: 'c-order number'},
      canOpen ? el('button', {type: 'button', class: 'link', title: 'Öppna ordern i webbläsaren', onclick: () =>
        api('POST', `labels/${label.id}/open-order`).catch((error) => say(error.message, true))}, order) : order,
      el('small', {}, label.trackingNumber || label.service)),
    el('td', {class: 'c-state', colspan: label.outcome === 'FAILED' ? 2 : null}, ...state(label)),
    label.outcome === 'FAILED' ? null : el('td', {class: 'c-do'},
      el('button', {type: 'button', onclick: (event) => printAgain(event.currentTarget, label)},
        label.outcome === 'PRINTED' ? 'Skriv ut igen' : 'Skriv ut')));
}

function state(label) {
  const parts = {
    PRINTED: ['ok', 'check', 'Utskriven'],
    SENT_TO_BROWSER: ['warn', 'warning', label.error ? 'Bokad, ej utskriven' : 'Nedladdad'],
    FAILED: ['bad', 'cross', 'Ingen etikett'],
  }[label.outcome];
  return [
    el('span', {class: `state ${parts[0]}`}, icon(parts[1]), el('span', {}, parts[2], ' ',
      label.testMode ? el('span', {class: 'tag'}, 'Test') : null)),
    ...(label.error ? [el('p', {class: 'error-text', title: label.error}, label.error)] : []),
  ];
}

async function printAgain(button, label) {
  const done = await run(button, 'Skriver ut…', async () => { await api('POST', `labels/${label.id}/print`); return true; });
  if (done) say(`Etiketten till ${label.recipient} är skickad till skrivaren.`);
  refresh();
}

function emptyState() {
  return el('div', {class: 'empty'},
    el('h2', {}, 'Här hamnar etiketterna du skriver ut'),
    el('ol', {},
      el('li', {}, 'Öppna en betald order på Cardmarket.'),
      el('li', {}, 'Tryck på "Generate Label" under adressen.'),
      el('li', {}, 'Etiketten skrivs ut och spårningsnumret fylls i på ordern.')),
    el('p', {}, 'Ser du ingen knapp på ordern? ',
      el('button', {type: 'button', class: 'link', onclick: openUserscript}, 'Installera den i Tampermonkey')));
}

// ---------------------------------------------------------------- inställningar

const form = $('#settings');
const texts = ['senderName', 'senderStreet', 'senderZipCode', 'senderCity', 'senderEori', 'customerNumber', 'issuerCode', 'applicationId',
  'elinContactPerson', 'elinSsid'];
const checks = ['printerEnabled', 'safetyDeclaration', 'testMode'];
let saved = null;

function readForm() {
  const values = {printerName: form.printerName.value, labelLengthMm: Number(form.labelLengthMm.value), apiKey: form.apiKey.value.trim() || null};
  for (const name of texts) values[name] = form[name].value.trim();
  for (const name of checks) values[name] = form[name].checked;
  return values;
}

function fillForm(page) {
  const {settings, printers} = page;
  const names = [...printers];
  if (settings.printerName && !names.includes(settings.printerName)) names.unshift(settings.printerName);
  form.printerName.replaceChildren(
    ...(settings.printerName ? [] : [el('option', {value: ''}, 'Välj skrivare')]),
    ...names.map((name) => el('option', {value: name}, printers.includes(name) ? name : `${name} (hittas inte)`)));
  form.printerName.value = settings.printerName;
  form.labelLengthMm.value = settings.labelLengthMm;
  for (const name of texts) form[name].value = settings[name];
  for (const name of checks) form[name].checked = settings[name];
  form.apiKey.value = '';
  $('#api-key-state').textContent = settings.apiKeySet ? 'Sparad. Lämna tomt för att behålla den.' : 'Saknas';
  $('#autostart').checked = page.autostart;
  $('#autostart-row').hidden = !page.autostartSupported;
  showSignature(page.hasSignature);
  saved = JSON.stringify(readForm());
  markDirty();
}

function showSignature(exists) {
  $('#signature').hidden = !exists;
  $('#no-signature').hidden = exists;
  $('#pick-signature').textContent = exists ? 'Byt bild' : 'Välj bild';
  if (exists) $('#signature').src = `/api/app/signature?${Date.now()}`;
}

function isDirty() {
  return saved !== null && JSON.stringify(readForm()) !== saved;
}

function markDirty() {
  $('#savebar').hidden = !isDirty();
}

async function loadSettings() {
  try {
    fillForm(await api('GET', 'settings'));
  } catch (error) {
    say('Inställningarna gick inte att läsa. Är programmet igång?', true);
  }
}

form.addEventListener('input', markDirty);
form.addEventListener('submit', async (event) => {
  event.preventDefault();
  const page = await run(form.querySelector('[type=submit]'), 'Sparar…', () => api('PUT', 'settings', readForm()));
  if (!page) return;
  fillForm(page);
  say('Inställningarna är sparade.');
  refresh();
});
$('#undo').addEventListener('click', loadSettings);

$('#test-print').addEventListener('click', async (event) => {
  if (isDirty()) { say('Spara ändringarna först, testetiketten använder de sparade inställningarna.', true); return; }
  const done = await run(event.currentTarget, 'Skriver ut…', async () => { await api('POST', 'test-print'); return true; });
  if (done) say('Testetiketten är skickad till skrivaren.');
});

$('#pick-signature').addEventListener('click', () => $('#signature-file').click());
$('#signature-file').addEventListener('change', async (event) => {
  const file = event.currentTarget.files[0];
  event.currentTarget.value = '';
  if (!file) return;
  const done = await run($('#pick-signature'), 'Sparar…', async () => { await api('PUT', 'signature', file, file.type); return true; });
  if (done) { showSignature(true); say('Namnteckningen är sparad.'); }
});

$('#autostart').addEventListener('change', async (event) => {
  const box = event.currentTarget;
  try {
    await api('PUT', 'autostart', {enabled: box.checked});
  } catch (error) {
    box.checked = !box.checked;
    say(error.message, true);
  }
});

$('#check-update').addEventListener('click', async (event) => {
  const next = await run(event.currentTarget, 'Söker…', () => api('POST', 'update/check'));
  if (!next) return;
  await refresh();
  if (!next.update.error) say(next.update.available ? `Version ${next.update.available} finns.` : 'Du har den senaste versionen.');
});
$('#open-script').addEventListener('click', openUserscript);
$('#open-logs').addEventListener('click', (event) => run(event.currentTarget, 'Öppnar…', () => api('POST', 'open-logs')));

function renderVersions() {
  const {update, userscript} = status;
  $('#app-version').textContent = update.currentVersion;
  $('#script-version').textContent = userscript.installed
    ? `${userscript.installed}${userscript.outdated ? `, nyaste är ${userscript.latest}` : ''}`
    : 'Syns här när du öppnat en order på Cardmarket';
}

// ---------------------------------------------------------------- eLIN

let elin = null;
let elinJson = '';
let elinDate = null; // inlämningsdagen du valt, annars i dag

async function refreshElin() {
  try { showElin(await api('GET', 'elin')); } catch { /* fönstret säger redan till när programmet är stängt */ }
}

function showElin(next) {
  const json = JSON.stringify(next);
  if (json === elinJson) return;
  elinJson = json;
  elin = next;
  const count = $('#elin-count');
  count.hidden = !next.count;
  count.textContent = next.count;
  renderElin();
}

function weightName(limits, max) {
  const at = limits.indexOf(max);
  const number = (grams) => grams.toLocaleString('sv-SE');
  return at <= 0 ? `högst ${number(max)} g` : `${number(limits[at - 1] + 1)}–${number(max)} g`;
}

function letters(count) {
  return `${count} brev`;
}

function renderElin() {
  const nodes = [];
  // Efter inlämningsdagen är filen använd, då ska den inte gå att ångra av misstag.
  if (elin.lastFile && elin.lastFile.handInDate >= elin.today) nodes.push(elinFile(elin.lastFile));
  if (!elin.letters.length) {
    nodes.push(el('div', {class: 'empty'},
      el('h2', {}, 'Inga brev väntar'),
      el('ol', {},
        el('li', {}, 'Tryck på "Generate Label" på ordrarna som vanligt. Ospårade brev räknas här, efter land och vikt.'),
        el('li', {}, 'Skapa filen när du är klar med det du ska lämna in.'),
        el('li', {}, 'Importera filen i eLIN, kontrollera den och skicka.')),
      el('p', {}, 'Spårade brev och rek räknas inte, de betalas på bokningen.')));
  } else {
    nodes.push(elinSummary(), elinLetters());
  }
  $('#elin').replaceChildren(...nodes);
}

function elinFile(file) {
  const act = (path, working) => (event) => run(event.currentTarget, working, () => api('POST', `elin/${path}`));
  return el('div', {class: 'scan-note elin-file'}, icon('check'),
    el('div', {},
      el('p', {}, el('strong', {}, `${file.name} är skapad`), ` med ${letters(file.count)}, ${when(file.created)}.`),
      el('p', {}, `Tryck på Importera i eLIN och välj filen i ${file.folder}. Kontrollera antalen och skicka underlaget till PostNord.`),
      el('div', {class: 'actions'},
        el('button', {type: 'button', onclick: act('open', 'Öppnar…')}, 'Öppna eLIN'),
        el('button', {type: 'button', onclick: act('show-file', 'Öppnar…')}, 'Visa filen'),
        el('button', {type: 'button', onclick: undoElin, title: 'Tar bort filen och lägger tillbaka breven i listan'},
          'Ångra filen'))));
}

async function undoElin(event) {
  const next = await run(event.currentTarget, 'Ångrar…', () => api('POST', 'elin/undo'));
  if (!next) return;
  showElin(next);
  say('Breven ligger i listan igen. Har du redan importerat filen måste underlaget tas bort i eLIN också.');
}

function elinSummary() {
  const date = el('input', {type: 'date', name: 'handInDate', required: true, min: elin.today,
    value: elinDate && elinDate >= elin.today ? elinDate : elin.today});
  date.addEventListener('change', () => { elinDate = date.value; });
  const create = el('button', {type: 'submit', class: 'primary', disabled: !elin.count || elin.missing.length > 0},
    'Skapa eLIN-fil');
  const form = el('form', {class: 'elin-form'},
    el('label', {}, 'Lämnas in', date),
    create,
    elin.missing.length ? el('p', {}, `Fyll i ${elin.missing.join(' och ')} först. `,
      el('button', {type: 'button', class: 'link', onclick: () => show('settings')}, 'Öppna inställningar')) : null);
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const file = await run(create, 'Skapar…', () => api('POST', 'elin/create', {handInDate: date.value}));
    if (!file) return;
    elinDate = null;
    say(`${file.name} med ${letters(file.count)} är skapad.`);
    await refreshElin();
    window.scrollTo(0, 0);
  });
  return el('div', {class: 'elin-summary'},
    el('table', {'aria-label': 'Rader i fakturaunderlaget'},
      el('thead', {}, el('tr', {}, el('th', {}, '1:a-klassbrev'), el('th', {}, 'Vikt'), el('th', {class: 'sum'}, 'Antal'))),
      el('tbody', {}, ...elin.rows.map((line) => el('tr', {}, el('td', {}, line.title),
        el('td', {}, weightName(elin.limits, line.maxGrams)), el('td', {class: 'sum number'}, String(line.count))))),
      el('tfoot', {}, el('tr', {}, el('td', {colspan: 2}, 'Summa'), el('td', {class: 'sum number'}, String(elin.count))))),
    form);
}

function elinLetters() {
  const change = async (letter, body) => {
    try { showElin(await api('PUT', `elin/letters/${letter.id}`, body)); } catch (error) {
      say(error.message, true);
      renderElin();
    }
  };
  const rows = elin.letters.map((letter) => {
    const included = el('input', {type: 'checkbox', checked: letter.included, 'aria-label': `Ta med brevet till ${letter.recipient}`});
    included.addEventListener('change', () => change(letter, {included: included.checked}));
    const weight = el('select', {'aria-label': `Vikt på brevet till ${letter.recipient}`}, ...elin.limits.map((max) =>
      el('option', {value: max, selected: max === letter.maxGrams}, weightName(elin.limits, max))));
    weight.addEventListener('change', () => change(letter, {maxGrams: Number(weight.value)}));
    return el('tr', {class: letter.included ? null : 'left-out'},
      el('td', {class: 'c-pick'}, included),
      el('td', {}, el('span', {class: 'name'}, letter.recipient), el('small', {}, letter.country),
        letter.repeats ? el('small', {class: 'repeat'}, `Ordern är redan med i ${letter.repeats}. Bocka i om det är ett nytt brev.`) : null),
      el('td', {class: 'c-order number'}, letter.orderId.startsWith('svm-') ? `SvenskaMagic ${letter.orderId.slice(4)}` : letter.orderId,
        el('small', {}, when(letter.time))),
      el('td', {class: 'c-weight'}, weight),
      el('td', {class: 'c-do'}, el('button', {type: 'button', onclick: async (event) => {
        const next = await run(event.currentTarget, 'Tar bort…', () => api('DELETE', `elin/letters/${letter.id}`));
        if (next) showElin(next);
      }}, 'Ta bort')));
  });
  return el('div', {class: 'elin-letters'},
    el('h2', {class: 'day'}, 'Breven'),
    el('table', {'aria-label': 'Brev som väntar'}, el('tbody', {}, ...rows)),
    el('p', {class: 'footnote'}, 'Bocka ur brev som ska lämnas in senare, de ligger kvar till nästa fil. Vikten är uppskattad efter antalet kort.'));
}

// ---------------------------------------------------------------- skanningar

const CONDITIONS = ['MT', 'NM', 'EX', 'GD', 'LP', 'PL', 'PO'];
const LANGS = [['EN', 'Engelska'], ['DE', 'Tyska'], ['FR', 'Franska'], ['IT', 'Italienska'], ['ES', 'Spanska'],
  ['PT', 'Portugisiska'], ['JA', 'Japanska'], ['KO', 'Koreanska'], ['RU', 'Ryska'],
  ['ZH', 'Kinesiska, förenklad'], ['ZHT', 'Kinesiska, traditionell']];

let scan = null;
let scanJson = '';
let scanDraft = null; // det du valt för batchen som ligger i mappen: {fingerprint, series, condition, foil, lang}
let scanShown = null; // den nya batch fönstret redan hoppat till
let editFolder = false;

async function refreshScan() {
  let next;
  try { next = await api('GET', 'scan'); } catch { return; }
  const before = scan;
  const json = JSON.stringify(next);
  scan = next;
  const count = $('#scan-count');
  count.hidden = !next.count;
  count.textContent = next.count;
  if (before?.waiting && !next.waiting && next.lastSent?.name === before.waiting.name && !next.archiveError) {
    say(`${next.lastSent.name} ligger i Scroll Rack. Bilderna är flyttade till Skickade.`);
  }
  // En ny batch är sparad: visa den direkt, en gång.
  if (next.fresh && scanShown !== next.fingerprint) {
    scanShown = next.fingerprint;
    if (!isDirty()) show('scan');
  }
  if (json === scanJson) return;
  scanJson = json;
  renderScan();
}

function sameDay(a, b) {
  return a.getFullYear() === b.getFullYear() && a.getMonth() === b.getMonth() && a.getDate() === b.getDate();
}

function when(time) {
  const date = new Date(time);
  const day = sameDay(date, new Date()) ? 'i dag' : dayName(date).toLowerCase();
  return `${day} ${timeFormat.format(date)}`;
}

function batchName(series, count) {
  return `${series}_${String(count).padStart(4, '0')}`;
}

function renderScan() {
  const box = $('#scan');
  if (!scan) return;
  const nodes = [];
  if (scan.archiveError) nodes.push(el('div', {class: 'scan-note bad'}, icon('warning'), el('p', {}, scan.archiveError)));
  if (scan.waiting) {
    nodes.push(el('div', {class: 'scan-note'}, icon('warning'),
      el('p', {}, el('strong', {}, `${scan.waiting.name} väntar på Scroll Rack. `),
        `Skickad ${when(scan.waiting.sent)}. Svara Tillåt om webbläsaren frågar om Scroll Rack får ansluta till program på datorn.`),
      el('button', {type: 'button', onclick: (event) => run(event.currentTarget, 'Öppnar…', () => api('POST', 'scan/open'))},
        'Öppna Scroll Rack igen')));
  }
  if (!scan.folderFound) {
    nodes.push(el('div', {class: 'empty'},
      el('h2', {}, scan.folder ? 'Skanningsmappen finns inte' : 'Var sparar skannern bilderna?'),
      el('p', {}, scan.folder ? `${scan.folder} går inte att hitta. Skriv in mappen där skannerprogrammet sparar bilderna.`
        : 'Skriv in mappen där skannerprogrammet sparar bilderna, så hittar programmet batcharna själv.'),
      folderForm()));
  } else if (!scan.count) {
    nodes.push(el('div', {class: 'empty'},
      el('h2', {}, 'Inga skanningar väntar'),
      el('ol', {},
        el('li', {}, 'Skanna korten och spara i skannerprogrammet. Namnet spelar ingen roll.'),
        el('li', {}, 'Batchen dyker upp här. Välj serie och skick.'),
        el('li', {}, 'Scroll Rack öppnas och börjar läsa korten.')),
      scan.lastSent ? el('p', {}, `Senast skickad: ${scan.lastSent.name}, ${scan.lastSent.count} kort, ${when(scan.lastSent.time)}.`) : null));
  } else {
    nodes.push(scanBatch());
  }
  if (scan.folderFound) {
    nodes.push(editFolder ? el('div', {class: 'scan-folder'}, folderForm())
      : el('p', {class: 'footnote'}, `Mapp: ${scan.folder} `,
        el('button', {type: 'button', class: 'link', onclick: () => { editFolder = true; renderScan(); }}, 'Byt mapp')));
  }
  box.replaceChildren(...nodes);
}

function folderForm() {
  const input = el('input', {type: 'text', value: scan.folder, 'aria-label': 'Skanningsmapp', spellcheck: 'false',
    placeholder: 'C:\\Users\\…\\Skanningar'});
  const save = el('button', {type: 'submit', class: scan.folderFound ? null : 'primary'}, 'Spara mapp');
  return el('form', {class: 'folder-form'}, input, save,
    scan.folderFound ? el('button', {type: 'button', onclick: () => { editFolder = false; renderScan(); }}, 'Avbryt') : null);
}

function scanBatch() {
  if (!scanDraft || scanDraft.fingerprint !== scan.fingerprint) {
    scanDraft = {fingerprint: scan.fingerprint, series: scan.suggestion, condition: scan.condition, foil: scan.foil, lang: scan.lang,
      browser: scan.browser};
  }
  const draft = scanDraft;
  const stamp = encodeURIComponent(scan.fingerprint);
  const thumb = (index, caption, name) => el('figure', {},
    el('img', {src: `/api/app/scan/image/${index}?${stamp}`, alt: `${caption} kortet i batchen`, loading: 'lazy'}),
    el('figcaption', {}, el('strong', {}, caption), el('small', {}, name)));

  const name = el('strong', {class: 'number'});
  const series = el('input', {type: 'text', name: 'series', value: draft.series, required: true, maxlength: 12,
    autocomplete: 'off', spellcheck: 'false', placeholder: 't.ex. QQ3'});
  const showName = () => { name.textContent = draft.series ? batchName(draft.series, scan.count) : 'serie_antal'; };
  series.addEventListener('input', () => { draft.series = series.value.trim(); showName(); });
  showName();

  const conditions = el('div', {class: 'seg', role: 'radiogroup', 'aria-label': 'Skick'}, ...CONDITIONS.map((code) => {
    const radio = el('input', {type: 'radio', name: 'condition', value: code, checked: code === draft.condition});
    radio.addEventListener('change', () => { draft.condition = code; });
    return el('label', {}, radio, el('span', {}, code));
  }));
  const foil = el('input', {type: 'checkbox', checked: draft.foil});
  foil.addEventListener('change', () => { draft.foil = foil.checked; });
  const lang = el('select', {name: 'lang'}, ...LANGS.map(([code, label]) =>
    el('option', {value: code, selected: code === draft.lang}, `${code} · ${label}`)));
  lang.addEventListener('change', () => { draft.lang = lang.value; });

  // Scroll Rack sparar batcharna i webbläsaren den öppnas i: den ska vara samma varje gång.
  const browser = el('select', {name: 'browser'}, el('option', {value: '', selected: !draft.browser}, 'Datorns standardwebbläsare'),
    ...scan.browsers.map(({id, name}) => el('option', {value: id, selected: id === draft.browser}, name)));
  browser.addEventListener('change', () => { draft.browser = browser.value; });

  const send = el('button', {type: 'submit', class: 'primary'}, scan.waiting ? 'Skicka igen' : 'Skicka till Scroll Rack');
  const form = el('form', {class: 'scan-form'},
    el('label', {}, 'Serie', series, el('small', {}, 'Batchen heter ', name, '. Kommentaren på varje kort blir serien och platsen.')),
    el('div', {}, el('span', {class: 'label-text'}, 'Skick'), el('div', {class: 'scan-row'}, conditions,
      el('label', {class: 'check'}, foil, el('span', {}, 'Foil')))),
    el('label', {}, 'Språk', lang, el('small', {}, 'För kort där språket inte går att läsa. Står det på kortet används det.')),
    el('label', {}, 'Öppna Scroll Rack i', browser, el('small', {}, 'Välj webbläsaren där du granskar och plockar. Batchen sparas där.')),
    el('div', {}, send));
  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const sent = await run(send, 'Packar…', () => api('POST', 'scan/send',
      {series: draft.series, condition: draft.condition, foil: draft.foil, lang: draft.lang, browser: draft.browser}));
    if (sent) say(`${sent.name} med ${sent.count} kort öppnas i Scroll Rack.`);
    refreshScan();
  });

  return el('div', {class: 'scan-batch'},
    el('div', {class: 'scan-summary'},
      el('h2', {}, `${scan.count} ${scan.count === 1 ? 'bild' : 'bilder'}`),
      el('p', {}, `Sparade ${when(scan.saved)}`),
      scan.prefixes.length > 1 ? el('p', {class: 'scan-warn'}, icon('warning'),
        `Bilderna är sparade under flera namn (${scan.prefixes.join(', ')}). Kontrollera att första och sista kortet stämmer.`) : null,
      el('div', {class: 'thumbs'}, thumb(0, 'Första', scan.first),
        scan.count > 1 ? thumb(scan.count - 1, 'Sista', scan.last) : null)),
    form);
}

document.addEventListener('submit', async (event) => {
  if (!event.target.matches('.folder-form')) return;
  event.preventDefault();
  const button = event.target.querySelector('[type=submit]');
  const next = await run(button, 'Sparar…', () => api('PUT', 'scan/folder', {folder: event.target.querySelector('input').value}));
  if (!next) return;
  editFolder = false;
  scanJson = '';
  refreshScan();
});

// ---------------------------------------------------------------- vyer

function show(view) {
  for (const button of document.querySelectorAll('[data-view]')) {
    if (button.dataset.view === view) button.setAttribute('aria-current', 'page');
    else button.removeAttribute('aria-current');
  }
  $('#view-labels').hidden = view !== 'labels';
  $('#view-elin').hidden = view !== 'elin';
  $('#view-scan').hidden = view !== 'scan';
  $('#view-settings').hidden = view !== 'settings';
  if (view === 'elin') refreshElin();
  if (view === 'scan') refreshScan();
  // Osparade ändringar ligger kvar om man byter vy fram och tillbaka.
  if (view === 'settings' && !isDirty()) loadSettings();
  window.scrollTo(0, 0);
}

for (const button of document.querySelectorAll('[data-view]')) {
  button.addEventListener('click', () => show(button.dataset.view));
}
$('#search').addEventListener('input', () => status && renderLabels());

async function loop() {
  if (!document.hidden || installingTo) await refresh();
  if (!document.hidden && !installingTo) { await refreshElin(); await refreshScan(); }
  setTimeout(loop, installingTo || (status && status.update.phase !== 'IDLE') ? 700 : 2000);
}
document.addEventListener('visibilitychange', () => { if (!document.hidden) { refresh(); refreshElin(); refreshScan(); } });
loop();
