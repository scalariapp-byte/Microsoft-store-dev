'use strict';

const { app, BrowserWindow, Menu, session, shell, dialog } = require('electron');
const fs = require('fs');
const path = require('path');

// Tableau de bord développeur Microsoft Store (Partner Center).
const HOME_URL = 'https://partner.microsoft.com/dashboard/home';

// Partition "persist:" = cookies, localStorage et IndexedDB écrits sur disque
// dans le dossier userData de l'app. C'est ce qui garde le compte Microsoft connecté.
const PARTITION = 'persist:msstore';

// Durée donnée aux cookies de session Microsoft pour qu'ils survivent à la fermeture.
const COOKIE_LIFETIME_DAYS = 30;

// Domaines ouverts dans l'app. Tout le reste part dans le navigateur par défaut.
const INTERNAL_HOSTS = [
  'microsoft.com',
  'microsoftonline.com',
  'live.com',
  'msauth.net',
  'msftauth.net',
  'msauthimages.net',
  'office.com',
  'azure.com',
  'windows.net',
  'aka.ms',
];

function isInternal(rawUrl) {
  try {
    const { protocol, hostname } = new URL(rawUrl);
    if (protocol !== 'https:') return false;
    return INTERNAL_HOSTS.some((d) => hostname === d || hostname.endsWith('.' + d));
  } catch {
    return false;
  }
}

function isMicrosoftCookieDomain(domain) {
  const host = (domain || '').replace(/^\./, '');
  return INTERNAL_HOSTS.some((d) => host === d || host.endsWith('.' + d));
}

// ---------- état de la fenêtre (taille / position) ----------
const stateFile = () => path.join(app.getPath('userData'), 'window-state.json');

function loadWindowState() {
  try {
    return JSON.parse(fs.readFileSync(stateFile(), 'utf8'));
  } catch {
    return { width: 1400, height: 900 };
  }
}

function saveWindowState(win) {
  try {
    const state = { ...win.getNormalBounds(), maximized: win.isMaximized() };
    fs.writeFileSync(stateFile(), JSON.stringify(state));
  } catch {
    /* non bloquant */
  }
}

// ---------- persistance du compte ----------
// Chromium jette les cookies "de session" (sans date d'expiration) à la fermeture.
// Une partie de l'authentification Microsoft en dépend : on les réécrit avec une
// date d'expiration pour que la connexion survive au redémarrage de l'app.
function makeSessionCookiesPersistent(ses) {
  ses.cookies.on('changed', (_event, cookie, _cause, removed) => {
    if (removed || !cookie.session || !isMicrosoftCookieDomain(cookie.domain)) return;

    const host = cookie.domain.replace(/^\./, '');
    const details = {
      url: `https://${host}${cookie.path || '/'}`,
      name: cookie.name,
      value: cookie.value,
      path: cookie.path,
      secure: cookie.secure,
      httpOnly: cookie.httpOnly,
      sameSite: cookie.sameSite,
      expirationDate: Math.floor(Date.now() / 1000) + COOKIE_LIFETIME_DAYS * 86400,
    };
    // Cookie host-only (ex. préfixe __Host-) : ne pas fixer de domaine.
    if (!cookie.hostOnly) details.domain = cookie.domain;

    ses.cookies.set(details).catch(() => {
      /* certains cookies refusent la réécriture : sans conséquence */
    });
  });
}

function chromeLikeUserAgent(ses) {
  // Retire "Electron/x" et le nom de l'app de l'user-agent : certains services
  // Microsoft affichent un avertissement "navigateur non pris en charge" sinon.
  return ses
    .getUserAgent()
    .replace(/\sElectron\/\S+/, '')
    .replace(new RegExp(`\\s${app.getName().replace(/[^\w-]/g, '\\$&')}\\/\\S+`), '');
}

// ---------- fenêtre ----------
let mainWindow = null;

function createWindow() {
  const ses = session.fromPartition(PARTITION);
  ses.setUserAgent(chromeLikeUserAgent(ses));

  const state = loadWindowState();
  mainWindow = new BrowserWindow({
    width: state.width,
    height: state.height,
    x: state.x,
    y: state.y,
    minWidth: 800,
    minHeight: 600,
    title: 'Microsoft Store Dev',
    autoHideMenuBar: true,
    show: false,
    webPreferences: {
      partition: PARTITION,
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: true,
      spellcheck: true,
    },
  });

  if (state.maximized) mainWindow.maximize();
  mainWindow.once('ready-to-show', () => mainWindow.show());
  mainWindow.on('close', () => saveWindowState(mainWindow));
  mainWindow.on('closed', () => {
    mainWindow = null;
  });

  const wc = mainWindow.webContents;

  // Liens target=_blank / window.open : Microsoft dans l'app (même session),
  // le reste dans le navigateur.
  wc.setWindowOpenHandler(({ url }) => {
    if (isInternal(url)) {
      return {
        action: 'allow',
        overrideBrowserWindowOptions: {
          autoHideMenuBar: true,
          webPreferences: { partition: PARTITION, contextIsolation: true, sandbox: true },
        },
      };
    }
    if (/^(https?|mailto):/i.test(url)) shell.openExternal(url);
    return { action: 'deny' };
  });

  // Navigation dans la fenêtre principale vers un site externe -> navigateur.
  wc.on('will-navigate', (event, url) => {
    if (!isInternal(url)) {
      event.preventDefault();
      if (/^(https?|mailto):/i.test(url)) shell.openExternal(url);
    }
  });

  // Téléchargements (rapports, paquets) : boîte "Enregistrer sous".
  ses.on('will-download', (_event, item) => {
    item.setSaveDialogOptions({
      defaultPath: path.join(app.getPath('downloads'), item.getFilename()),
    });
  });

  wc.on('did-fail-load', (_e, code, desc, url, isMainFrame) => {
    if (!isMainFrame || code === -3 /* ABORTED */) return;
    wc.loadURL(
      'data:text/html;charset=utf-8,' +
        encodeURIComponent(
          `<body style="font-family:Segoe UI,sans-serif;padding:40px">
           <h2>Impossible de charger la page</h2>
           <p>${desc} (${code})<br><small>${url}</small></p>
           <p>Vérifiez la connexion Internet puis appuyez sur F5 / Ctrl+R.</p></body>`
        )
    );
  });

  wc.loadURL(HOME_URL);
}

// ---------- menu ----------
function buildMenu() {
  const nav = (fn) => () => {
    const win = BrowserWindow.getFocusedWindow() || mainWindow;
    if (win) fn(win.webContents);
  };

  const template = [
    {
      label: 'Fichier',
      submenu: [
        { label: 'Accueil Partner Center', accelerator: 'Alt+Home', click: nav((wc) => wc.loadURL(HOME_URL)) },
        { label: 'Ouvrir la page dans le navigateur', click: nav((wc) => shell.openExternal(wc.getURL())) },
        { type: 'separator' },
        { label: 'Se déconnecter (effacer le compte enregistré)…', click: signOut },
        { type: 'separator' },
        { role: 'quit', label: 'Quitter' },
      ],
    },
    {
      label: 'Navigation',
      submenu: [
        { label: 'Précédent', accelerator: 'Alt+Left', click: nav((wc) => wc.navigationHistory.canGoBack() && wc.navigationHistory.goBack()) },
        { label: 'Suivant', accelerator: 'Alt+Right', click: nav((wc) => wc.navigationHistory.canGoForward() && wc.navigationHistory.goForward()) },
        { label: 'Recharger', accelerator: 'CmdOrCtrl+R', click: nav((wc) => wc.reload()) },
        { label: 'Recharger', accelerator: 'F5', visible: false, acceleratorWorksWhenHidden: true, click: nav((wc) => wc.reload()) },
      ],
    },
    {
      label: 'Affichage',
      submenu: [
        { role: 'zoomIn', label: 'Zoom avant' },
        { role: 'zoomOut', label: 'Zoom arrière' },
        { role: 'resetZoom', label: 'Taille réelle' },
        { type: 'separator' },
        { role: 'togglefullscreen', label: 'Plein écran' },
        { role: 'toggleDevTools', label: 'Outils de développement' },
      ],
    },
    { role: 'editMenu', label: 'Édition' },
  ];

  Menu.setApplicationMenu(Menu.buildFromTemplate(template));
}

async function signOut() {
  const { response } = await dialog.showMessageBox(mainWindow, {
    type: 'warning',
    buttons: ['Se déconnecter', 'Annuler'],
    defaultId: 1,
    cancelId: 1,
    message: 'Effacer le compte Microsoft enregistré ?',
    detail: 'Cookies et données de connexion de l’app seront supprimés. Vous devrez vous reconnecter.',
  });
  if (response !== 0) return;
  const ses = session.fromPartition(PARTITION);
  await ses.clearStorageData();
  await ses.clearCache();
  if (mainWindow) mainWindow.webContents.loadURL(HOME_URL);
}

// ---------- cycle de vie ----------
if (!app.requestSingleInstanceLock()) {
  app.quit();
} else {
  app.on('second-instance', () => {
    if (!mainWindow) return;
    if (mainWindow.isMinimized()) mainWindow.restore();
    mainWindow.focus();
  });

  app.whenReady().then(() => {
    makeSessionCookiesPersistent(session.fromPartition(PARTITION));
    buildMenu();
    createWindow();

    app.on('activate', () => {
      if (BrowserWindow.getAllWindows().length === 0) createWindow();
    });
  });

  // Écrit les cookies sur disque avant de quitter.
  let flushed = false;
  app.on('before-quit', (event) => {
    if (flushed) return;
    event.preventDefault();
    session
      .fromPartition(PARTITION)
      .cookies.flushStore()
      .finally(() => {
        flushed = true;
        app.quit();
      });
  });

  app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') app.quit();
  });
}
