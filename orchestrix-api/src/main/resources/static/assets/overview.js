import { h, s, api, number, statusInfo, region, JOB_STATUSES } from './core.js';
import { jobTable, newJobDialog } from './jobs.js';

const hourLabel = new Intl.DateTimeFormat(undefined, { hour: '2-digit', minute: '2-digit' });
const tooltip = h('div', { class: 'tooltip', hidden: true });
document.body.append(tooltip);

function showTooltip(target, value, label) {
  const box = target.getBoundingClientRect();
  tooltip.replaceChildren(h('strong', {}, value), h('span', {}, label));
  tooltip.hidden = false;
  tooltip.style.left = `${Math.min(box.left, window.innerWidth - tooltip.offsetWidth - 8)}px`;
  tooltip.style.top = `${Math.max(8, box.top - tooltip.offsetHeight - 4)}px`;
}
const hideTooltip = () => { tooltip.hidden = true; };

/** A round number at or above the largest value, divisible into four steps. */
function axisTop(max) {
  if (max <= 4) return 4;
  const magnitude = 10 ** Math.floor(Math.log10(max));
  return [1, 2, 4, 5, 8, 10].map((m) => m * magnitude).find((top) => top >= max);
}

function columnChart(hours) {
  hideTooltip();
  const width = 640, height = 200, left = 34, bottom = 20, top = 8;
  const plotHeight = height - top - bottom;
  const slot = (width - left) / hours.length;
  const barWidth = Math.min(24, slot - 4);
  const max = axisTop(Math.max(...hours.map((x) => x.created)));
  const y = (value) => top + plotHeight - (value / max) * plotHeight;

  const column = (x, value) => {
    const barHeight = Math.max((value / max) * plotHeight, 2);
    const radius = Math.min(4, barHeight);
    const base = top + plotHeight;
    // Rounded at the data end, square on the baseline
    return `M${x},${base} v${radius - barHeight} q0,${-radius} ${radius},${-radius} h${barWidth - 2 * radius} q${radius},0 ${radius},${radius} v${barHeight - radius} z`;
  };

  return s('svg', { class: 'chart', viewBox: `0 0 ${width} ${height}`, role: 'group', 'aria-label': 'Jobs created per hour over the last 24 hours' },
    [0, 0.25, 0.5, 0.75, 1].map((f) => {
      const value = max * f;
      return [
        s('line', { class: f === 0 ? 'baseline' : 'gridline', x1: left, x2: width, y1: y(value), y2: y(value) }),
        Number.isInteger(value) && s('text', { x: left - 6, y: y(value) + 4, 'text-anchor': 'end' }, number(value)),
      ];
    }),
    hours.map((hour, i) => {
      const x = left + i * slot;
      const label = `${hourLabel.format(new Date(hour.start))} – ${hourLabel.format(new Date(Date.parse(hour.start) + 3600000))}`;
      const count = `${number(hour.created)} ${hour.created === 1 ? 'job' : 'jobs'}`;
      const show = (e) => showTooltip(e.currentTarget, count, label);
      return s('g', { tabindex: 0, 'aria-label': `${label}: ${count}`, onpointerenter: show, onpointerleave: hideTooltip, onfocus: show, onblur: hideTooltip },
        s('rect', { class: 'hit', x, y: top, width: slot, height: plotHeight }),
        hour.created > 0 && s('path', { class: 'column', d: column(x + (slot - barWidth) / 2, hour.created) }));
    }),
    hours.map((hour, i) => i % 4 === 3 && s('text', { x: left + i * slot + slot / 2, y: height - 4, 'text-anchor': 'middle' }, hourLabel.format(new Date(hour.start)))));
}

function hourTable(hours) {
  return h('div', { class: 'table-scroll' }, h('table', {},
    h('thead', {}, h('tr', {}, h('th', {}, 'Hour starting'), h('th', { class: 'num' }, 'Jobs created'))),
    h('tbody', {}, hours.map((x) => h('tr', {}, h('td', {}, hourLabel.format(new Date(x.start))), h('td', { class: 'num' }, number(x.created)))))));
}

function statusBars(byStatus) {
  const max = Math.max(1, ...Object.values(byStatus));
  return h('div', { class: 'bars' }, JOB_STATUSES.map((status) => {
    const count = byStatus[status] || 0;
    const bar = h('span', { class: 'fill' });
    bar.style.width = count ? `max(4px, ${(count / max) * 100}%)` : '0';
    return [h('a', { href: `#/jobs?status=${status}` }, statusInfo(status).label),
      h('span', { class: 'track' }, bar),
      h('span', { class: 'count' }, number(count))];
  }));
}

function tile(label, value, href) {
  return h('a', { class: 'tile', href }, h('div', {}, label), h('div', { class: 'value' }, number(value)));
}

export function overviewView({ open, navigate }) {
  let asTable = false;
  let stats;

  const tiles = region((b) => h('div', { class: 'tiles' },
    tile('Total jobs', stats.total, '#/jobs'),
    ...['RUNNING', 'QUEUED', 'COMPLETED', 'RETRYING', 'FAILED', 'DEAD_LETTER']
      .map((status) => tile(statusInfo(status).label, b[status], `#/jobs?status=${status}`))));
  const chart = region(({ hours, table }) => (table ? hourTable(hours) : columnChart(hours)));
  const bars = region(statusBars);
  const recent = region((jobs) => jobTable(jobs, open, 'No jobs yet. Submit your first one with “New job”.'));

  const drawChart = () => chart.update({ hours: stats.createdPerHour, table: asTable });
  const toggle = h('button', {
    class: 'small',
    onclick: () => {
      asTable = !asTable;
      toggle.textContent = asTable ? 'Show chart' : 'Show table';
      drawChart();
    },
  }, 'Show table');

  async function refresh() {
    const [nextStats, jobs] = await Promise.all([api('/api/v1/stats'), api('/api/v1/jobs?size=8')]);
    stats = nextStats;
    tiles.update(stats.byStatus);
    drawChart();
    bars.update(stats.byStatus);
    recent.update(jobs.content);
  }

  const element = h('div', {},
    h('div', { class: 'page-head' }, h('h1', {}, 'Overview'),
      h('button', { class: 'primary', onclick: () => newJobDialog(null, (job) => navigate(`#/jobs/${job.id}`)) }, 'New job')),
    tiles.element,
    h('div', { class: 'columns' },
      h('section', { class: 'card' }, h('div', { class: 'card-head' }, h('h2', {}, 'Jobs created, last 24 hours'), toggle), chart.element),
      h('section', { class: 'card' }, h('h2', {}, 'Jobs by status'), bars.element)),
    h('section', { class: 'card flush' }, recent.element));

  return { element, refresh, dispose: hideTooltip };
}
