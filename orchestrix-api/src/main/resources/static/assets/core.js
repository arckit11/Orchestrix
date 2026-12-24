// DOM, API and formatting helpers. All data reaches the page as text nodes, never as HTML.

const SVG_NS = 'http://www.w3.org/2000/svg';

function fill(element, attributes, children) {
  for (const [name, value] of Object.entries(attributes || {})) {
    if (name.startsWith('on')) element.addEventListener(name.slice(2), value);
    else if (value === true) element.setAttribute(name, '');
    else if (value !== false && value !== null && value !== undefined) element.setAttribute(name, value);
  }
  element.append(...children.flat(Infinity).filter((c) => c !== null && c !== undefined && c !== false));
  return element;
}

export const h = (tag, attributes, ...children) => fill(document.createElement(tag), attributes, children);
export const s = (tag, attributes, ...children) => fill(document.createElementNS(SVG_NS, tag), attributes, children);

const KEY = 'orchestrix.apiKey';

export const session = {
  get key() { return sessionStorage.getItem(KEY); },
  set key(value) { value ? sessionStorage.setItem(KEY, value) : sessionStorage.removeItem(KEY); },
  me: null,
  onUnauthorized: () => {},
};

export class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

export async function api(path, { method = 'GET', body, headers = {} } = {}) {
  const request = { method, headers: { ...headers } };
  if (session.key) request.headers['X-API-Key'] = session.key;
  if (body instanceof FormData) {
    request.body = body; // the browser sets the multipart content type itself
  } else if (body !== undefined) {
    request.headers['Content-Type'] = 'application/json';
    request.body = JSON.stringify(body);
  }
  let response;
  try {
    response = await fetch(path, request);
  } catch {
    throw new ApiError(0, 'Can not reach the Orchestrix API.');
  }
  if (response.status === 204) return null;
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    if (response.status === 401) session.onUnauthorized();
    const fields = (data?.validationErrors || []).map((e) => `${e.field}: ${e.message}`).join('\n');
    throw new ApiError(response.status, fields || data?.message || `Request failed (${response.status})`);
  }
  return data;
}

/** For images and downloads, which need the API key and so can not be plain links. */
export async function fetchBlob(path) {
  const response = await fetch(path, { headers: session.key ? { 'X-API-Key': session.key } : {} });
  if (!response.ok) {
    if (response.status === 401) session.onUnauthorized();
    throw new ApiError(response.status, `Request failed (${response.status})`);
  }
  return response.blob();
}

export function saveFile(name, blob) {
  const url = URL.createObjectURL(blob);
  h('a', { href: url, download: name }).click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

const STATUS = {
  CREATED: ['Created', '○', 'neutral'],
  QUEUED: ['Queued', '◔', 'neutral'],
  RUNNING: ['Running', '▶', 'active'],
  COMPLETED: ['Completed', '✓', 'good'],
  RETRYING: ['Retrying', '↻', 'warning'],
  FAILED: ['Failed', '!', 'serious'],
  DEAD_LETTER: ['Dead letter', '✕', 'critical'],
  CANCELLED: ['Cancelled', '⊘', 'neutral'],
};

export const JOB_STATUSES = Object.keys(STATUS);
export const statusInfo = (status) => {
  const [label, symbol, tone] = STATUS[status] || [status, '•', 'neutral'];
  return { label, symbol, tone };
};
export const badge = (status) => {
  const { label, symbol, tone } = statusInfo(status);
  return h('span', { class: 'badge', 'data-tone': tone }, h('i', { 'aria-hidden': true }, symbol), label);
};

const dateTime = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'medium' });
export const when = (iso) => (iso ? dateTime.format(new Date(iso)) : '–');
export const number = (n) => new Intl.NumberFormat().format(n);
export const shortId = (id) => id.slice(0, 8);
export const json = (value) => JSON.stringify(value, null, 2);

export function toast(message) {
  const element = h('div', { class: 'toast' }, message);
  document.getElementById('toasts').append(element);
  setTimeout(() => element.remove(), 4000);
}

/** Runs a button's action once at a time and reports failures. */
export async function act(button, action) {
  button.disabled = true;
  try {
    await action();
  } catch (error) {
    toast(error.message);
  } finally {
    button.disabled = false;
  }
}

/** Re-renders a region only when its data changed, so that polling does not steal focus or hover. */
export function region(render) {
  const element = h('div');
  let previous;
  return {
    element,
    update(data) {
      const next = JSON.stringify(data);
      if (next === previous) return;
      previous = next;
      element.replaceChildren(...[render(data)].flat(Infinity).filter(Boolean));
    },
  };
}

export const field = (label, control, hint) =>
  h('label', { class: 'field' }, h('span', {}, label), control, hint && h('small', {}, hint));

export function parseJson(text, name) {
  try {
    return JSON.parse(text);
  } catch {
    throw new Error(`${name} is not valid JSON.`);
  }
}

/** A modal form. `submit` may throw (shown in the form) or return work to do once it has closed. */
export function formDialog(title, fields, submitLabel, submit) {
  const error = h('p', { class: 'error-text', role: 'alert', hidden: true });
  const button = h('button', { class: 'primary', type: 'submit' }, submitLabel);
  const dialog = h('dialog', { class: 'modal', 'aria-label': title, onclose: () => dialog.remove() });
  const form = h('form', {
    class: 'dialog-body',
    onsubmit: async (event) => {
      event.preventDefault();
      button.disabled = true;
      error.hidden = true;
      try {
        const afterClose = await submit();
        dialog.close();
        afterClose?.();
      } catch (e) {
        error.textContent = e.message;
        error.hidden = false;
        button.disabled = false;
      }
    },
  },
  h('div', { class: 'dialog-head' }, h('h2', {}, title)),
  fields, error,
  h('div', { class: 'actions' }, h('button', { type: 'button', onclick: () => dialog.close() }, 'Cancel'), button));
  dialog.append(form);
  document.body.append(dialog);
  dialog.showModal();
}
