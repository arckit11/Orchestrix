// The document pipeline: upload a PDF, watch workers read it page by page, crash one, get the report.
import { h, api, fetchBlob, session, badge, when, number, toast, act, region, saveFile } from './core.js';

const MAX_BYTES = 10 * 1024 * 1024;
const time = new Intl.DateTimeFormat(undefined, { timeStyle: 'medium' });

// Each worker keeps one colour for as long as the page is open. The name is always shown beside it.
const workerSlots = new Map();
function workerChip(id) {
  if (!workerSlots.has(id)) workerSlots.set(id, workerSlots.size + 1);
  const slot = workerSlots.get(id);
  return h('span', { class: 'worker-chip' },
    h('i', { class: slot <= 8 ? `dot w${slot}` : 'dot', 'aria-hidden': true }), id);
}

const size = (bytes) => (bytes < 1024 * 1024
  ? `${Math.max(1, Math.round(bytes / 1024))} KB`
  : `${(bytes / 1024 / 1024).toFixed(1)} MB`);

const plural = (n, word) => `${number(n)} ${word}${n === 1 ? '' : 's'}`;

function progress(label) {
  const fill = h('i');
  const element = h('div', { class: 'progress', role: 'progressbar', 'aria-label': label, 'aria-valuemin': 0 }, fill);
  return {
    element,
    update(done, total) {
      fill.style.width = `${total ? (done / total) * 100 : 0}%`;
      element.setAttribute('aria-valuemax', total);
      element.setAttribute('aria-valuenow', done);
    },
  };
}

// ---- Upload and list ----

export function documentsView({ navigate }) {
  const slow = h('input', { type: 'checkbox' });
  const picker = h('input', {
    type: 'file', accept: 'application/pdf,.pdf', hidden: true,
    onchange: () => { upload(picker.files[0]); picker.value = ''; },
  });
  const status = h('p', { class: 'drop-status', role: 'status' });
  const choose = h('button', { class: 'primary', type: 'button', onclick: () => picker.click() }, 'Choose a PDF');
  let busy = false;

  async function start(label, request) {
    if (busy) return;
    busy = true;
    status.textContent = label;
    try {
      const { id } = await request();
      navigate(`#/documents/${id}`);
    } catch (error) {
      toast(error.message);
    } finally {
      busy = false;
      status.textContent = '';
    }
  }

  function upload(file) {
    if (!file) return;
    if (file.size > MAX_BYTES) {
      toast('That file is larger than 10 MB.');
      return;
    }
    const body = new FormData();
    body.append('file', file);
    start(`Uploading ${file.name}…`, () => api(`/api/v1/documents?slowMotion=${slow.checked}`, { method: 'POST', body }));
  }

  const sample = (slowMotion) => start('Preparing the sample…',
    () => api(`/api/v1/documents/sample?slowMotion=${slowMotion}`, { method: 'POST' }));

  const drop = h('div', {
    class: 'dropzone card',
    ondragover: (event) => { event.preventDefault(); drop.classList.add('over'); },
    ondragleave: (event) => { if (!drop.contains(event.relatedTarget)) drop.classList.remove('over'); },
    ondrop: (event) => {
      event.preventDefault();
      drop.classList.remove('over');
      upload(event.dataTransfer.files[0]);
    },
  },
  h('div', { class: 'drop-icon', 'aria-hidden': true }, '⇪'),
  h('h2', {}, 'Drop a PDF here'),
  h('p', { class: 'muted' }, 'Up to 10 MB and 50 pages. Scanned pages are read too. No outside services are used.'),
  h('div', { class: 'drop-actions' },
    choose,
    h('button', { type: 'button', onclick: () => sample(false) }, 'Try the sample'),
    session.me.demo && session.me.admin
      && h('button', { type: 'button', onclick: () => sample(true) }, 'Run the crash demo')),
  h('label', { class: 'check' }, slow, 'Slow motion for my upload (8 seconds per page)'),
  status, picker);

  const list = region((documents) => {
    if (documents.length === 0) return h('div', { class: 'card empty' }, 'Your documents will appear here.');
    return h('div', { class: 'doc-grid' }, documents.map((d) => {
      const bar = progress(`Pages read in ${d.filename}`);
      bar.update(d.pagesDone, d.pageCount);
      return h('a', { class: 'card doc-card', href: `#/documents/${d.id}` },
        h('div', { class: 'doc-name' }, d.filename),
        h('div', { class: 'muted' }, `${plural(d.pageCount, 'page')} · ${size(d.sizeBytes)} · ${when(d.createdAt)}`),
        bar.element,
        h('div', { class: 'card-head' }, badge(d.status),
          h('span', { class: 'muted' }, `${d.pagesDone} of ${d.pageCount} read`)));
    }));
  });

  const element = h('div', {},
    h('div', { class: 'page-head' }, h('h1', {}, 'Documents')),
    drop,
    h('ol', { class: 'how' },
      [['Upload', 'The PDF is stored and counted.'], ['Split', 'Every page becomes its own job.'],
        ['Read', 'Workers take pages in parallel.'], ['Report', 'A last job combines the results.']]
        .map(([title, text]) => h('li', {}, h('strong', {}, title), h('span', {}, text)))),
    h('h2', {}, 'Recent documents'),
    list.element);

  return { element, refresh: async () => list.update(await api('/api/v1/documents')) };
}

// ---- One document ----

function pageTile(documentId, number_, open) {
  const image = h('img', { alt: `Preview of page ${number_}`, hidden: true });
  const state = h('div', { class: 'tile-state' });
  const meta = h('div', { class: 'tile-meta' });
  let jobId = null;
  let requested = false;
  let url = null;
  let previous = '';
  const element = h('button', { type: 'button', class: 'page-tile', onclick: () => jobId && open(jobId) },
    h('span', { class: 'sheet' }, image),
    h('span', { class: 'tile-title' }, `Page ${number_}`),
    state, meta);

  return {
    element,
    update(page, lost) {
      jobId = page.jobId;
      if (page.preview && !requested) {
        requested = true;
        fetchBlob(`/api/v1/documents/${documentId}/pages/${page.page}/preview`)
          .then((blob) => { url = URL.createObjectURL(blob); image.src = url; image.hidden = false; })
          .catch(() => { requested = false; });
      }
      const last = page.attempts.at(-1);
      const next = JSON.stringify([page.status, page.source, page.words, last?.workerId, page.attempts.length, lost]);
      if (next === previous) return;
      previous = next;
      element.dataset.state = lost ? 'lost' : page.status.toLowerCase();
      state.replaceChildren(lost
        ? h('span', { class: 'badge', 'data-tone': 'serious' }, h('i', { 'aria-hidden': true }, '!'), 'Worker lost')
        : badge(page.status));
      meta.replaceChildren(...[
        last && workerChip(last.workerId),
        h('span', { class: 'tags' },
          page.source === 'ocr' && h('span', { class: 'tag' }, 'Scanned'),
          page.source === 'unreadable' && h('span', { class: 'tag' }, 'Unreadable'),
          page.attempts.length > 1 && h('span', { class: 'tag strong' }, `Attempt ${page.attempts.length}`),
          page.words !== null && h('span', { class: 'muted' }, plural(page.words, 'word'))),
      ].filter(Boolean));
    },
    dispose() { if (url) URL.revokeObjectURL(url); },
  };
}

/** Everything that happened, newest first, built from the attempt history. */
function events(document_) {
  const list = [];
  const add = (step, attempts) => attempts.forEach((a) => {
    list.push({ at: a.startedAt, worker: a.workerId, text: `started ${step}${a.attempt > 1 ? ` (attempt ${a.attempt})` : ''}` });
    if (a.outcome === 'COMPLETED') list.push({ at: a.finishedAt, worker: a.workerId, text: `finished ${step}` });
    if (a.outcome === 'FAILED') list.push({ at: a.finishedAt, worker: a.workerId, text: `failed on ${step}`, tone: 'serious' });
    if (a.outcome === 'LOST') {
      list.push({ at: a.finishedAt, worker: a.workerId, text: `stopped responding; ${step} was taken back`, tone: 'serious' });
    }
  });
  document_.pages.forEach((p) => add(`page ${p.page}`, p.attempts));
  if (document_.report) add('the report', document_.report.attempts);
  return list.sort((a, b) => Date.parse(b.at) - Date.parse(a.at));
}

function reportText(document_) {
  const r = document_.report.result;
  return [
    `Report for ${document_.filename}`,
    `${r.pages} pages, ${r.words} words, ${r.ocrPages} scanned`,
    '', 'Summary', ...r.summary.map((s) => `- ${s.text} (page ${s.page})`),
    '', 'Keywords', r.keywords.map((k) => `${k.word} (${k.count})`).join(', '), '',
  ].join('\n');
}

function reportCard(document_) {
  const report = document_.report;
  if (!report?.result) {
    const failed = document_.status === 'FAILED' || document_.status === 'CANCELLED';
    return h('div', { class: 'card report waiting' },
      h('h2', {}, 'Report'),
      h('p', { class: 'muted' }, failed
        ? `No report: the document ${document_.status.toLowerCase()}. Open a page to see why.`
        : 'Written by the last job, once every page has been read.'));
  }
  const r = report.result;
  const base = document_.filename.replace(/\.pdf$/i, '');
  const download = h('button', {
    class: 'small',
    onclick: () => act(download, async () => saveFile(`${base}.txt`, await fetchBlob(`/api/v1/documents/${document_.id}/text`))),
  }, 'Download full text');
  return h('div', { class: 'card report' },
    h('div', { class: 'card-head' }, h('h2', {}, 'Report'),
      h('span', { class: 'actions' },
        h('button', {
          class: 'small primary',
          onclick: () => saveFile(`${base}-report.txt`, new Blob([reportText(document_)], { type: 'text/plain' })),
        }, 'Download report'),
        download)),
    h('div', { class: 'figures' },
      [['Pages', r.pages], ['Words', r.words], ['Scanned pages', r.ocrPages],
        r.unreadablePages > 0 && ['Unreadable pages', r.unreadablePages]].filter(Boolean)
        .map(([label, value]) => h('div', {}, h('div', { class: 'muted' }, label), h('strong', {}, number(value))))),
    h('h3', {}, 'Summary: the most representative sentences'),
    r.summary.length === 0
      ? h('p', { class: 'muted' }, 'There were no full sentences to pick from.')
      : h('ul', { class: 'summary' }, r.summary.map((s) => h('li', {}, s.text, ' ', h('span', { class: 'tag' }, `p. ${s.page}`)))),
    h('h3', {}, 'Most frequent words'),
    h('div', { class: 'keywords' }, r.keywords.map((k) => h('span', { class: 'keyword' }, k.word, h('b', {}, number(k.count))))));
}

export function documentView({ id, open }) {
  const tiles = new Map();
  let running = true;

  const title = h('h1', {}, 'Document');
  const headline = h('div', { class: 'headline' });
  const bar = progress('Pages read');
  const counter = h('div', { class: 'muted' });
  const notice = region((n) => n && h('div', { class: `notice ${n.tone}` }, h('strong', {}, n.title), ' ', n.text));
  const grid = h('div', { class: 'page-grid' });
  const workersHeading = h('h2', {}, 'Workers');

  const crash = (worker) => {
    const button = h('button', {
      class: 'small crash',
      onclick: () => act(button, async () => {
        await api(`/api/v1/workers/${encodeURIComponent(worker)}/crash`, { method: 'POST' });
        toast(`${worker} will crash within a second.`);
      }),
    }, 'Crash');
    return button;
  };

  const workers = region((list) => {
    if (list.length === 0) return h('div', { class: 'card empty' }, 'No workers are running, so nothing will be processed.');
    const canCrash = session.me.demo && session.me.admin;
    return h('div', { class: 'worker-grid' }, list.map((w) => {
      const pages = [...w.pages].sort((a, b) => a - b)
        .map((p) => (p === null ? 'the report' : `page ${p}`)).join(', ');
      return h('div', { class: 'card worker', 'data-state': !w.alive ? 'down' : w.busy ? 'busy' : 'idle' },
        h('div', { class: 'card-head' }, workerChip(w.id), canCrash && w.alive && crash(w.id)),
        h('div', { class: 'worker-state' },
          !w.alive ? (pages ? `Not responding. Its work (${pages}) will be reassigned.` : 'Not responding')
            : w.busy ? (pages ? `Reading ${pages}${w.others ? ` and ${plural(w.others, 'other job')}` : ''}` : `Running ${plural(w.busy, 'other job')}`)
              : 'Idle'));
    }));
  });

  const report = region(reportCard);
  const timeline = region((list) => (list.length === 0
    ? h('p', { class: 'muted' }, 'Nothing yet.')
    : h('ol', { class: 'timeline' }, list.map((e) => h('li', { 'data-tone': e.tone },
      h('time', {}, time.format(new Date(e.at))), workerChip(e.worker), h('span', {}, e.text))))));

  async function refresh() {
    const [document_, fleet] = await Promise.all([api(`/api/v1/documents/${id}`), api('/api/v1/workers')]);
    running = document_.status === 'RUNNING';
    const alive = new Set(fleet.filter((w) => w.alive).map((w) => w.id));
    fleet.forEach((w) => workerChip(w.id)); // assign colours in the order workers started

    title.textContent = document_.filename;
    headline.replaceChildren(badge(document_.status), h('span', { class: 'muted' },
      `${plural(document_.pageCount, 'page')} · ${size(document_.sizeBytes)} · uploaded ${when(document_.createdAt)}`
      + `${document_.slowMotion ? ' · slow motion' : ''}`));
    const done = document_.pages.filter((p) => p.status === 'COMPLETED').length;
    bar.update(done, document_.pageCount);
    counter.textContent = `${done} of ${document_.pageCount} pages read`;

    for (const page of document_.pages) {
      if (!tiles.has(page.page)) {
        const tile = pageTile(id, page.page, open);
        tiles.set(page.page, tile);
        grid.append(tile.element);
      }
      const holder = page.attempts.at(-1)?.workerId;
      tiles.get(page.page).update(page, page.status === 'RUNNING' && !alive.has(holder));
    }

    const attempts = [...document_.pages.flatMap((p) => p.attempts), ...(document_.report?.attempts || [])];
    const lost = attempts.filter((a) => a.outcome === 'LOST').length;
    notice.update(lost > 0
      ? {
        tone: 'good',
        title: document_.status === 'COMPLETED' ? 'Recovered.' : 'Recovering.',
        text: `${plural(lost, 'job')} ${lost === 1 ? 'was' : 'were'} taken back from a worker that stopped responding${document_.status === 'COMPLETED' ? ', and the document still finished.' : ' and given to another.'}`,
      }
      : running && document_.slowMotion && session.me.demo && session.me.admin
        ? { tone: 'tip', title: 'Try it:', text: 'press Crash on a busy worker. About 10 seconds later another worker picks up its pages.' }
        : null);

    // A finished document only needs the workers that are still running
    workers.update(fleet.filter((w) => w.alive || running).map((w) => {
      const mine = w.running.filter((t) => t.documentId === id);
      return {
        id: w.id,
        alive: w.alive,
        busy: w.running.length,
        others: w.running.length - mine.length,
        pages: mine.map((t) => t.page),
      };
    }));
    report.update(document_);
    // Once there is a report it is what the reader came for, so it moves above the workings
    if (document_.report?.result && report.element.nextSibling !== workersHeading) workersHeading.before(report.element);
    timeline.update(events(document_));
  }

  const element = h('div', {},
    h('a', { href: '#/documents' }, '← Documents'),
    h('div', { class: 'page-head' }, title),
    headline,
    h('div', { class: 'progress-row' }, bar.element, counter),
    notice.element,
    workersHeading, workers.element,
    h('h2', {}, 'Pages'), grid,
    report.element,
    h('div', { class: 'card' }, h('h2', {}, 'What happened'), timeline.element));

  return {
    element,
    refresh,
    interval: () => (running ? 1000 : 3000),
    dispose: () => tiles.forEach((tile) => tile.dispose()),
  };
}
