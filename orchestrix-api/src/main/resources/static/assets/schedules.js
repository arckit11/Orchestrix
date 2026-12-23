import { h, api, when, json, field, parseJson, formDialog, act, toast, region } from './core.js';
import { tenantField, tenantInput, typeInput, prioritySelect, jobTypes } from './jobs.js';

const PRESETS = [
  ['Every minute', '0 * * * * *'],
  ['Every 15 minutes', '0 */15 * * * *'],
  ['Hourly', '0 0 * * * *'],
  ['Daily at 02:00', '0 0 2 * * *'],
  ['Weekdays at 09:00', '0 0 9 * * MON-FRI'],
];

function newScheduleDialog(onCreated) {
  const tenant = tenantInput();
  const name = h('input', { required: true, maxlength: 255, placeholder: 'nightly-cleanup' });
  const type = typeInput();
  const payload = h('textarea', { rows: 4, required: true }, json({}));
  const priority = prioritySelect();
  const cron = h('input', { required: true, maxlength: 120, class: 'mono', value: PRESETS[3][1] });
  const preset = h('select', { onchange: (e) => { if (e.target.value) cron.value = e.target.value; } },
    h('option', { value: '' }, 'Custom'),
    PRESETS.map(([label, value]) => h('option', { value, selected: value === cron.value }, label)));
  const zone = h('input', { required: true, maxlength: 64, value: Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC' });

  formDialog('New schedule', [
    jobTypes(),
    h('div', { class: 'row' }, tenantField(tenant), field('Name', name)),
    h('div', { class: 'row' }, field('Job type', type), field('Priority', priority)),
    field('Payload (JSON)', payload),
    h('div', { class: 'row' }, field('Repeat', preset), field('Cron expression', cron, 'second minute hour day month weekday')),
    field('Time zone', zone),
  ], 'Create schedule', async () => {
    await api('/api/v1/schedules', {
      method: 'POST',
      body: {
        tenantId: tenant.value.trim(),
        name: name.value.trim(),
        type: type.value.trim(),
        payload: parseJson(payload.value, 'Payload'),
        priority: priority.value,
        cron: cron.value.trim(),
        timeZone: zone.value.trim(),
      },
    });
    toast('Schedule created');
    onCreated();
  });
}

export function schedulesView() {
  const list = region((schedules) => {
    if (schedules.length === 0) return h('div', { class: 'empty' }, 'No schedules yet. A schedule creates a job again and again.');
    return h('div', { class: 'table-scroll' }, h('table', {},
      h('thead', {}, h('tr', {}, ['Name', 'Job type', 'Cron', 'State', 'Next run', 'Last run', 'Tenant', ''].map((c) => h('th', {}, c)))),
      h('tbody', {}, schedules.map((x) => h('tr', {},
        h('td', {}, x.name),
        h('td', {}, x.type),
        h('td', {}, h('span', { class: 'mono' }, x.cron), ` ${x.timeZone}`),
        h('td', {}, h('span', { class: 'badge', 'data-tone': x.enabled ? 'good' : 'neutral' },
          h('i', { 'aria-hidden': true }, x.enabled ? '✓' : '‖'), x.enabled ? 'Active' : 'Paused')),
        h('td', {}, x.enabled ? when(x.nextFireAt) : '–'),
        h('td', {}, when(x.lastFiredAt)),
        h('td', {}, x.tenantId),
        h('td', {}, h('div', { class: 'actions' },
          h('button', {
            class: 'small',
            onclick: (e) => act(e.target, async () => {
              await api(`/api/v1/schedules/${x.id}/${x.enabled ? 'pause' : 'resume'}`, { method: 'POST' });
              await refresh();
            }),
          }, x.enabled ? 'Pause' : 'Resume'),
          h('button', {
            class: 'small danger',
            onclick: (e) => {
              if (!confirm(`Delete schedule “${x.name}”?`)) return;
              act(e.target, async () => {
                await api(`/api/v1/schedules/${x.id}`, { method: 'DELETE' });
                toast('Schedule deleted');
                await refresh();
              });
            },
          }, 'Delete'))))))));
  });

  async function refresh() {
    list.update(await api('/api/v1/schedules'));
  }

  const element = h('div', {},
    h('div', { class: 'page-head' }, h('h1', {}, 'Schedules'),
      h('button', { class: 'primary', onclick: () => newScheduleDialog(() => refresh()) }, 'New schedule')),
    h('div', { class: 'card flush' }, list.element));
  return { element, refresh };
}
