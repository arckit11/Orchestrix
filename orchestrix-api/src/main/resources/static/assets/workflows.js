import { h, s, api, badge, statusInfo, when, field, parseJson, formDialog, act, toast, region } from './core.js';
import { tenantField, tenantInput, typeInput, jobTypes } from './jobs.js';

function newWorkflowDialog(onCreated) {
  const tenant = tenantInput();
  const name = h('input', { required: true, maxlength: 255, placeholder: 'nightly-report' });
  const list = h('div');
  const steps = [];

  // Each step may depend on any step above it, so the form can not create a cycle
  function drawDependencies() {
    steps.forEach((step, index) => {
      const chosen = new Set(step.dependencies());
      step.checks.replaceChildren(...steps.slice(0, index).map((other) => h('label', {},
        h('input', { type: 'checkbox', checked: chosen.has(other), 'data-step': true }),
        other.name.value || '(unnamed)')));
      [...step.checks.querySelectorAll('input')].forEach((box, i) => { box.dependsOn = steps[i]; });
      step.depends.hidden = index === 0;
    });
  }

  function addStep() {
    const step = {
      name: h('input', { required: true, maxlength: 255, value: `step-${steps.length + 1}`, onchange: drawDependencies }),
      type: typeInput(),
      payload: h('textarea', { rows: 2, required: true }, '{}'),
      checks: h('div', { class: 'checks' }),
    };
    step.dependencies = () => [...step.checks.querySelectorAll('input:checked')].map((box) => box.dependsOn);
    step.depends = field('Runs after', step.checks);
    step.element = h('div', { class: 'step' },
      h('div', { class: 'row' }, field('Step name', step.name), field('Type', step.type)),
      field('Payload (JSON)', step.payload),
      step.depends,
      h('div', { class: 'actions' }, h('button', {
        type: 'button', class: 'small danger',
        onclick: () => {
          if (steps.length === 1) return;
          steps.splice(steps.indexOf(step), 1);
          step.element.remove();
          drawDependencies();
        },
      }, 'Remove step')));
    steps.push(step);
    list.append(step.element);
    drawDependencies();
  }
  addStep();

  formDialog('New workflow', [
    jobTypes(),
    h('div', { class: 'row' }, tenantField(tenant), field('Name', name)),
    list,
    h('p', {}, h('button', { type: 'button', class: 'small', onclick: addStep }, 'Add step')),
  ], 'Start workflow', async () => {
    const workflow = await api('/api/v1/workflows', {
      method: 'POST',
      body: {
        tenantId: tenant.value.trim(),
        name: name.value.trim(),
        steps: steps.map((step) => ({
          name: step.name.value.trim(),
          type: step.type.value.trim(),
          payload: parseJson(step.payload.value, `Payload of ${step.name.value}`),
          dependsOn: step.dependencies().map((other) => other.name.value.trim()),
        })),
      },
    });
    toast('Workflow started');
    return () => onCreated(workflow);
  });
}

export function workflowsView({ navigate }) {
  let page = 0;
  const list = region((data) => {
    if (data.totalElements === 0) return h('div', { class: 'empty' }, 'No workflows yet. A workflow runs several jobs in order.');
    return [
      h('div', { class: 'table-scroll' }, h('table', {},
        h('thead', {}, h('tr', {}, ['Name', 'Status', 'Steps completed', 'Tenant', 'Created'].map((c) => h('th', {}, c)))),
        h('tbody', {}, data.content.map((w) => {
          const done = h('i');
          done.style.width = `${w.totalSteps ? (w.completedSteps / w.totalSteps) * 100 : 0}%`;
          return h('tr', { class: 'clickable', onclick: () => navigate(`#/workflows/${w.id}`) },
            h('td', {}, h('a', { href: `#/workflows/${w.id}` }, w.name)),
            h('td', {}, badge(w.status)),
            h('td', {}, h('span', { class: 'meter', 'aria-hidden': true }, done), `${w.completedSteps} of ${w.totalSteps}`),
            h('td', {}, w.tenantId),
            h('td', {}, when(w.createdAt)));
        })))),
      data.totalPages > 1 && h('div', { class: 'pager' },
        h('span', {}, `Page ${data.number + 1} of ${data.totalPages}`),
        h('span', { class: 'actions' },
          h('button', { class: 'small', disabled: data.first, onclick: () => { page -= 1; refresh(); } }, 'Previous'),
          h('button', { class: 'small', disabled: data.last, onclick: () => { page += 1; refresh(); } }, 'Next'))),
    ];
  });

  async function refresh() {
    list.update(await api(`/api/v1/workflows?page=${page}&size=20`));
  }

  const element = h('div', {},
    h('div', { class: 'page-head' }, h('h1', {}, 'Workflows'),
      h('button', { class: 'primary', onclick: () => newWorkflowDialog((w) => navigate(`#/workflows/${w.id}`)) }, 'New workflow')),
    h('div', { class: 'card flush' }, list.element));
  return { element, refresh };
}

/** Columns are dependency depth: each step sits to the right of everything it waits for. */
function graph(steps, open) {
  const byName = new Map(steps.map((step) => [step.name, step]));
  const depths = new Map();
  const depth = (step) => {
    if (!depths.has(step.name)) {
      depths.set(step.name, Math.max(-1, ...step.dependsOn.map((d) => depth(byName.get(d)))) + 1);
    }
    return depths.get(step.name);
  };
  const columns = [];
  steps.forEach((step) => { (columns[depth(step)] ||= []).push(step); });

  const width = 180, height = 54, gapX = 60, gapY = 18;
  const positions = new Map();
  columns.forEach((column, x) => column.forEach((step, y) => {
    positions.set(step.name, { x: x * (width + gapX) + 2, y: y * (height + gapY) + 2 });
  }));
  const totalWidth = columns.length * (width + gapX) - gapX + 4;
  const totalHeight = Math.max(...columns.map((c) => c.length)) * (height + gapY) - gapY + 4;
  const clip = (text) => (text.length > 22 ? `${text.slice(0, 21)}…` : text);

  return s('svg', { class: 'graph', width: totalWidth, height: totalHeight, role: 'group', 'aria-label': 'Workflow graph' },
    s('defs', {}, s('marker', { id: 'arrow', viewBox: '0 0 8 8', refX: 7, refY: 4, markerWidth: 8, markerHeight: 8, orient: 'auto' },
      s('path', { class: 'arrow', d: 'M0,0 L8,4 L0,8 z' }))),
    steps.flatMap((step) => step.dependsOn.map((dependency) => {
      const from = positions.get(dependency), to = positions.get(step.name);
      const x1 = from.x + width, y1 = from.y + height / 2, x2 = to.x, y2 = to.y + height / 2;
      return s('path', { class: 'edge', 'marker-end': 'url(#arrow)', d: `M${x1},${y1} C${x1 + gapX / 2},${y1} ${x2 - gapX / 2},${y2} ${x2},${y2}` });
    })),
    steps.map((step) => {
      const { x, y } = positions.get(step.name);
      const info = statusInfo(step.status);
      return s('g', {
        class: 'node', tabindex: 0, role: 'button', 'aria-label': `${step.name}: ${info.label}`,
        onclick: () => open(step.jobId),
        onkeydown: (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); open(step.jobId); } },
      },
      s('title', {}, step.name),
      s('rect', { x, y, width, height, rx: 8 }),
      s('text', { class: 'name', x: x + 12, y: y + 22 }, clip(step.name)),
      s('text', { class: 'symbol', 'data-tone': info.tone, x: x + 12, y: y + 41 }, info.symbol),
      s('text', { x: x + 30, y: y + 41 }, info.label));
    }));
}

export function workflowView({ id, open }) {
  const body = region((w) => [
    h('div', { class: 'page-head' },
      h('div', {}, h('a', { href: '#/workflows' }, '← Workflows'), h('h1', {}, w.name)),
      w.status === 'RUNNING' && h('button', {
        class: 'danger',
        onclick: (e) => {
          if (!confirm('Cancel this workflow and its unfinished steps?')) return;
          act(e.target, async () => {
            await api(`/api/v1/workflows/${w.id}/cancel`, { method: 'POST' });
            toast('Workflow cancelled');
            await refresh();
          });
        },
      }, 'Cancel workflow')),
    h('div', { class: 'card' }, h('dl', {},
      h('dt', {}, 'Status'), h('dd', {}, badge(w.status)),
      h('dt', {}, 'Tenant'), h('dd', {}, w.tenantId),
      h('dt', {}, 'Created'), h('dd', {}, when(w.createdAt)))),
    h('section', { class: 'card' }, h('h2', {}, 'Steps'), h('div', { class: 'graph-scroll' }, graph(w.steps, open))),
  ]);

  async function refresh() {
    body.update(await api(`/api/v1/workflows/${encodeURIComponent(id)}`));
  }

  return { element: body.element, refresh };
}
