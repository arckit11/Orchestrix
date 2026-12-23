import {
  h, api, session, badge, statusInfo, when, shortId, json, field, parseJson, formDialog, act, toast, region,
  JOB_STATUSES,
} from './core.js';

export const tenantField = (input) =>
  field('Tenant', input, session.me.tenantId ? 'Fixed by your API key' : null);

export const tenantInput = () => h('input', {
  required: true, maxlength: 255, value: session.me.tenantId || '', readonly: Boolean(session.me.tenantId),
});

export const typeInput = (value = 'echo') => h('input', { required: true, maxlength: 255, list: 'job-types', value });
export const jobTypes = () => h('datalist', { id: 'job-types' }, h('option', { value: 'echo' }), h('option', { value: 'sleep' }));
export const prioritySelect = (value = 'NORMAL') => h('select', {},
  ['LOW', 'NORMAL', 'HIGH', 'CRITICAL'].map((p) => h('option', { value: p, selected: p === value }, p)));

export function newJobDialog(source, onCreated) {
  const tenant = tenantInput();
  if (source && !session.me.tenantId) tenant.value = source.tenantId;
  const type = typeInput(source?.type);
  const payload = h('textarea', { rows: 6, required: true }, json(source ? source.payload : { hello: 'world' }));
  const priority = prioritySelect(source?.priority);
  const attempts = h('input', { type: 'number', min: 1, max: 20, value: source?.maxAttempts ?? 3 });
  const runAt = h('input', { type: 'datetime-local' });
  // One key per dialog, so that a repeated click or a retried request creates one job
  const idempotencyKey = globalThis.crypto.randomUUID?.();

  formDialog(source ? 'Run again' : 'New job', [
    jobTypes(),
    h('div', { class: 'row' }, tenantField(tenant), field('Type', type, 'Built in: echo, sleep')),
    field('Payload (JSON)', payload, 'sleep expects {"millis": 5000}'),
    h('div', { class: 'row' }, field('Priority', priority), field('Max attempts', attempts)),
    field('Run at (optional)', runAt, 'Leave empty to run now'),
  ], 'Submit job', async () => {
    const job = await api('/api/v1/jobs', {
      method: 'POST',
      headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : {},
      body: {
        tenantId: tenant.value.trim(),
        type: type.value.trim(),
        payload: parseJson(payload.value, 'Payload'),
        priority: priority.value,
        maxAttempts: Number(attempts.value) || null,
        scheduledAt: runAt.value ? new Date(runAt.value).toISOString() : null,
      },
    });
    toast(`Job ${shortId(job.id)} submitted`);
    return () => onCreated(job);
  });
}

export const jobTable = (jobs, open, emptyText) => jobs.length === 0
  ? h('div', { class: 'empty' }, emptyText)
  : h('div', { class: 'table-scroll' }, h('table', {},
    h('thead', {}, h('tr', {}, ['Job', 'Type', 'Status', 'Priority', 'Tenant', 'Created'].map((c) => h('th', {}, c)))),
    h('tbody', {}, jobs.map((job) => h('tr', { class: 'clickable', onclick: () => open(job.id) },
      h('td', {}, h('a', { href: `#/jobs/${job.id}`, class: 'mono', onclick: (e) => e.stopPropagation() }, shortId(job.id))),
      h('td', {}, job.type),
      h('td', {}, badge(job.status)),
      h('td', {}, job.priority),
      h('td', {}, job.tenantId),
      h('td', {}, when(job.createdAt)))))));

export function jobsView({ query, open, navigate }) {
  const filters = {
    status: query.get('status') || '', type: query.get('type') || '', priority: query.get('priority') || '',
  };
  let page = 0;

  const list = region((data) => [
    jobTable(data.content, open, 'No jobs match. Submit one with “New job”.'),
    data.totalPages > 1 && h('div', { class: 'pager' },
      h('span', {}, `Page ${data.number + 1} of ${data.totalPages} · ${data.totalElements} jobs`),
      h('span', { class: 'actions' },
        h('button', { class: 'small', disabled: data.first, onclick: () => turn(-1) }, 'Previous'),
        h('button', { class: 'small', disabled: data.last, onclick: () => turn(1) }, 'Next'))),
  ]);

  async function refresh() {
    const params = new URLSearchParams({ page, size: 20 });
    for (const [name, value] of Object.entries(filters)) if (value) params.set(name, value);
    list.update(await api(`/api/v1/jobs?${params}`));
  }

  const reload = () => refresh().catch((e) => toast(e.message));
  function turn(step) { page += step; reload(); }
  function filter(name, value) { filters[name] = value; page = 0; reload(); }

  const select = (name, label, options) => h('select', {
    'aria-label': label, onchange: (e) => filter(name, e.target.value),
  }, h('option', { value: '' }, label), options.map(([v, text]) => h('option', { value: v, selected: filters[name] === v }, text)));

  const element = h('div', {},
    h('div', { class: 'page-head' }, h('h1', {}, 'Jobs'),
      h('button', { class: 'primary', onclick: () => newJobDialog(null, (job) => { reload(); navigate(`#/jobs/${job.id}`); }) }, 'New job')),
    h('div', { class: 'filters' },
      select('status', 'All statuses', JOB_STATUSES.map((v) => [v, statusInfo(v).label])),
      select('priority', 'All priorities', ['LOW', 'NORMAL', 'HIGH', 'CRITICAL'].map((v) => [v, v])),
      h('input', { placeholder: 'Type (exact)', 'aria-label': 'Filter by type', value: filters.type, onchange: (e) => filter('type', e.target.value.trim()) })),
    h('div', { class: 'card flush' }, list.element));

  return { element, refresh };
}

/** The job detail drawer. Returns a handle whose refresh() follows the job while it runs. */
export function jobDrawer(id, { onClose, onChange }) {
  const dialog = h('dialog', { class: 'drawer', 'aria-label': 'Job details' });
  const body = region(render);
  dialog.append(h('div', { class: 'dialog-body' },
    h('div', { class: 'dialog-head' }, h('h2', {}, 'Job ', h('span', { class: 'mono' }, shortId(id))),
      h('button', { onclick: () => dialog.close() }, 'Close')),
    body.element));
  dialog.addEventListener('close', () => { dialog.remove(); onClose(); });
  document.body.append(dialog);
  dialog.showModal();

  async function refresh() {
    body.update(await api(`/api/v1/jobs/${encodeURIComponent(id)}`));
  }

  async function change(path, options, message) {
    await api(`/api/v1/jobs/${encodeURIComponent(id)}/${path}`, { method: 'POST', ...options });
    toast(message);
    await refresh();
    onChange();
  }

  function render(job) {
    const cancellable = ['CREATED', 'QUEUED', 'RUNNING'].includes(job.status);
    const retryable = job.status === 'FAILED' && session.me.admin;
    const detail = (label, value) => [h('dt', {}, label), h('dd', {}, value)];
    const block = (title, value) => [h('h3', {}, title), h('pre', {}, value)];

    return [
      h('dl', {},
        detail('Status', badge(job.status)),
        detail('Type', job.type),
        detail('Tenant', job.tenantId),
        detail('Priority', job.priority),
        detail('Attempts', `${job.attempts} of ${job.maxAttempts}`),
        job.scheduledAt && detail('Scheduled for', when(job.scheduledAt)),
        job.nextRetryAt && detail('Next retry', when(job.nextRetryAt)),
        detail('Created', when(job.createdAt)),
        detail('Updated', when(job.updatedAt)),
        job.workflowId && detail('Workflow', h('a', { href: `#/workflows/${job.workflowId}`, onclick: () => dialog.close() }, job.stepName)),
        detail('ID', h('span', { class: 'mono' }, job.id))),
      job.lastError && block('Last error', job.lastError),
      block('Payload', json(job.payload)),
      job.result !== null && block('Result', json(job.result)),
      h('h3', {}, 'Actions'),
      h('div', { class: 'actions' },
        h('button', { onclick: () => newJobDialog(job, onChange) }, 'Run again'),
        retryable && h('button', {
          onclick: (e) => act(e.target, () => change('transition', { body: { targetStatus: 'RETRYING' } }, 'Retry requested')),
        }, 'Retry'),
        cancellable && h('button', {
          class: 'danger',
          onclick: (e) => {
            if (confirm('Cancel this job?')) act(e.target, () => change('cancel', {}, 'Job cancelled'));
          },
        }, 'Cancel job')),
    ];
  }

  refresh().catch((error) => { toast(error.message); dialog.close(); });
  return { id, refresh, close: () => dialog.close() };
}
