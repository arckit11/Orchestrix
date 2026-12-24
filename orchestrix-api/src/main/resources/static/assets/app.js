// Sign-in, navigation (hash routes) and polling.
import { h, api, session, toast } from './core.js';
import { jobsView, jobDrawer } from './jobs.js';
import { overviewView } from './overview.js';
import { workflowsView, workflowView } from './workflows.js';
import { schedulesView } from './schedules.js';
import { documentsView, documentView } from './documents.js';

const POLL_MS = 3000;
const THEME = 'orchestrix.theme';
const root = document.getElementById('app');

let view = null;
let viewKey = null;
let drawer = null;
let main = null;
let banner = null;
let navLinks = [];

const storedTheme = localStorage.getItem(THEME);
if (storedTheme) document.documentElement.dataset.theme = storedTheme;

function toggleTheme() {
  const dark = document.documentElement.dataset.theme
    ? document.documentElement.dataset.theme === 'dark'
    : matchMedia('(prefers-color-scheme: dark)').matches;
  document.documentElement.dataset.theme = dark ? 'light' : 'dark';
  localStorage.setItem(THEME, document.documentElement.dataset.theme);
}

function signOut(message) {
  session.key = null;
  session.me = null;
  view?.dispose?.();
  view = viewKey = main = null;
  document.querySelectorAll('dialog').forEach((d) => d.remove());
  drawer = null;
  showSignIn(message);
}
session.onUnauthorized = () => { if (session.me) signOut('Your API key is no longer accepted.'); };

function showSignIn(message) {
  const input = h('input', { type: 'password', required: true, autocomplete: 'current-password', autofocus: true });
  const error = h('p', { class: 'error-text', role: 'alert', hidden: !message }, message || '');
  root.replaceChildren(h('div', { class: 'signin' }, h('form', {
    class: 'card',
    onsubmit: async (event) => {
      event.preventDefault();
      session.key = input.value.trim();
      try {
        await start();
      } catch (e) {
        session.key = null;
        error.textContent = e.status === 401 ? 'That API key was not accepted.' : e.message;
        error.hidden = false;
      }
    },
  },
  h('div', { class: 'brand' }, h('img', { src: '/favicon.svg', alt: '' }), 'Orchestrix'),
  h('label', { class: 'field' }, h('span', {}, 'API key'), input,
    h('small', {}, 'A tenant key or the admin key from your .env file. It is kept only until you close this tab.')),
  error,
  h('div', { class: 'actions' }, h('button', { class: 'primary', type: 'submit' }, 'Sign in')))));
}

function showShell() {
  const { me } = session;
  navLinks = [['documents', 'Documents'], ['overview', 'Overview'], ['jobs', 'Jobs'], ['workflows', 'Workflows'], ['schedules', 'Schedules']]
    .map(([path, label]) => h('a', { href: `#/${path}` }, label));
  banner = h('div', { class: 'banner', role: 'alert', hidden: true });
  main = h('div');
  root.replaceChildren(h('div', { class: 'shell' },
    h('aside', { class: 'sidebar' },
      h('div', { class: 'brand' }, h('img', { src: '/favicon.svg', alt: '' }), 'Orchestrix'),
      h('nav', { class: 'nav' }, navLinks),
      h('div', { class: 'sidebar-foot' },
        h('div', { class: 'identity' },
          h('strong', {}, me.admin ? 'Administrator' : me.tenantId),
          me.authEnabled ? (me.admin ? 'All tenants' : 'Tenant key') : 'Security is switched off'),
        h('a', { class: 'identity', href: '/swagger-ui.html', target: '_blank', rel: 'noopener' }, 'API documentation'),
        h('button', { class: 'quiet', onclick: toggleTheme }, 'Light / dark'),
        me.authEnabled && h('button', { class: 'quiet', onclick: () => signOut() }, 'Sign out'))),
    h('main', {}, banner, main)));
}

const parseHash = () => {
  const [path, queryString] = location.hash.replace(/^#\/?/, '').split('?');
  const [section = 'documents', id] = path.split('/');
  return { section: section || 'documents', id, query: new URLSearchParams(queryString) };
};

const navigate = (hash) => { location.hash = hash; };

/** Opens a job in the drawer, on top of whatever page is showing. */
function openJob(id) {
  if (drawer?.id === id) return;
  const previous = drawer;
  drawer = null;
  previous?.close();
  drawer = jobDrawer(id, {
    onClose: () => {
      if (drawer?.id !== id) return;
      drawer = null;
      if (parseHash().section === 'jobs' && parseHash().id) history.replaceState(null, '', '#/jobs');
    },
    onChange: () => refresh(),
  });
}

function route() {
  if (!session.me) return;
  // A form belongs to the page it was opened from, for example when the Back button is used
  document.querySelectorAll('dialog.modal').forEach((dialog) => dialog.close());
  const { section, id, query } = parseHash();
  const builders = {
    documents: () => (id ? documentView({ id, open: openJob }) : documentsView({ navigate })),
    overview: () => overviewView({ open: openJob, navigate }),
    jobs: () => jobsView({ query, open: openJob, navigate }),
    workflows: () => (id ? workflowView({ id, open: openJob }) : workflowsView({ navigate })),
    schedules: () => schedulesView(),
  };
  const name = builders[section] ? section : 'documents';
  // /jobs/{id} shows the drawer over the job list, so it does not rebuild the list
  const key = name === 'jobs' ? `jobs?${query}` : `${name}/${id || ''}`;

  if (key !== viewKey) {
    view?.dispose?.();
    viewKey = key;
    view = builders[name]();
    main.replaceChildren(view.element);
    refresh();
  }
  navLinks.forEach((link) => {
    if (link.getAttribute('href') === `#/${name}`) link.setAttribute('aria-current', 'page');
    else link.removeAttribute('aria-current');
  });

  if (name === 'jobs' && id) openJob(id);
  else if (drawer) drawer.close();
}

async function refresh() {
  if (!view) return;
  try {
    await Promise.all([view.refresh(), drawer?.refresh()]);
    banner.hidden = true;
  } catch (error) {
    if (!banner || error.status === 401) return;
    banner.textContent = error.status === 0 ? `${error.message} Retrying…` : error.message;
    banner.hidden = false;
    if (error.status === 404 && parseHash().id) toast(error.message);
  }
}

async function start() {
  session.me = await api('/api/v1/me');
  showShell();
  viewKey = null;
  route();
}

window.addEventListener('hashchange', route);

(async function poll() {
  if (session.me && !document.hidden) await refresh();
  setTimeout(poll, view?.interval?.() ?? POLL_MS);
}());

start().catch((error) => {
  const stale = Boolean(session.key);
  session.key = null;
  showSignIn(error.status === 401 ? (stale ? 'Please sign in again.' : '') : error.message);
});
