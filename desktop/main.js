'use strict';

const { app, BrowserWindow, ipcMain } = require('electron');
const path = require('path');
const onu = require('./src/onu');
const updater = require('./src/updater');
const { detectConnection } = require('./src/network');

const APP_ROOT = __dirname;
let mainWindow = null;

function createWindow() {
  mainWindow = new BrowserWindow({
    width: 1120,
    height: 820,
    minWidth: 960,
    minHeight: 700,
    backgroundColor: '#f3f0e8',
    title: 'FiberFix Desktop',
    show: false,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true,
      nodeIntegration: false,
      sandbox: false,
    },
  });
  mainWindow.once('ready-to-show', () => mainWindow.show());
  mainWindow.loadFile(path.join(__dirname, 'renderer', 'index.html'));
  mainWindow.on('closed', () => {
    mainWindow = null;
  });
}

app.setName('FiberFix Desktop');

app.whenReady().then(() => {
  createWindow();
  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) createWindow();
  });
});

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit();
});

function profiles() {
  return onu.loadProfiles(APP_ROOT);
}

function safeProfiles() {
  return profiles().map((p) => ({
    id: p.id,
    displayName: p.displayName,
    models: p.models || [],
    softwarePatterns: p.softwarePatterns || [],
    hookMd5: p.hookMd5,
    defaultAdminPassword: (p.web && p.web.defaultAdminPassword) || '',
    adminUser: (p.web && p.web.loginUser) || 'admin',
  }));
}

function emitter(event) {
  const log = (msg) => {
    if (!event.sender.isDestroyed()) event.sender.send('fiberfix:log', msg);
  };
  const progress = (p) => {
    if (!event.sender.isDestroyed()) event.sender.send('fiberfix:progress', p);
  };
  return { log, progress };
}

ipcMain.handle('fiberfix:info', () => ({
  version: app.getVersion(),
  name: 'FiberFix Desktop',
  platform: process.platform,
}));

ipcMain.handle('fiberfix:profiles', () => safeProfiles());

ipcMain.handle('fiberfix:connectionInfo', (_event, args) => detectConnection(args && args.host));

ipcMain.handle('fiberfix:updateCheck', async () => updater.checkForUpdate(app.getVersion()));

ipcMain.handle('fiberfix:updateInstall', async (event) => {
  const progress = (p) => {
    if (!event.sender.isDestroyed()) event.sender.send('fiberfix:updateProgress', p);
  };
  try {
    const info = await updater.checkForUpdate(app.getVersion());
    if (!info.ok) return { ok: false, error: info.error || 'Gagal cek update.' };
    if (!info.hasUpdate) return { ok: false, error: `Aplikasi sudah versi terbaru (v${info.currentVersion}).` };
    const res = await updater.installUpdate(info, progress);
    setTimeout(() => app.quit(), 900);
    return { ok: true, latestVersion: info.latestVersion, targetApp: res.targetApp, willRestart: res.willRestart };
  } catch (e) {
    return { ok: false, error: e.message };
  }
});

ipcMain.handle('fiberfix:check', async (event, args) => {
  const { log, progress } = emitter(event);
  progress({ step: 'check', status: 'running', detail: 'Cek modem' });
  const res = await onu.checkModem({
    host: args.host,
    adminPassword: args.adminPassword,
    profiles: profiles(),
    appRoot: APP_ROOT,
    log,
  });
  progress({
    step: 'check',
    status: res.ok ? 'ok' : 'fail',
    detail: res.ok ? 'Modem siap dicek' : res.error || 'Gagal cek modem',
  });
  return res;
});

ipcMain.handle('fiberfix:install', async (event, args) => {
  const { log, progress } = emitter(event);
  return onu.installPatch({
    host: args.host,
    adminPassword: args.adminPassword,
    profiles: profiles(),
    profileId: args.profileId,
    appRoot: APP_ROOT,
    log,
    progress,
  });
});

ipcMain.handle('fiberfix:verify', async (event, args) => {
  const { log, progress } = emitter(event);
  return onu.verifyPatch({
    host: args.host,
    adminPassword: args.adminPassword,
    profiles: profiles(),
    profileId: args.profileId,
    appRoot: APP_ROOT,
    log,
    progress,
  });
});

ipcMain.handle('fiberfix:rollback', async (event, args) => {
  const { log, progress } = emitter(event);
  return onu.rollbackPatch({
    host: args.host,
    adminPassword: args.adminPassword,
    profiles: profiles(),
    profileId: args.profileId,
    appRoot: APP_ROOT,
    log,
    progress,
  });
});

function serviceArgs(event, args) {
  const { log, progress } = emitter(event);
  return {
    host: args.host,
    adminPassword: args.adminPassword,
    profiles: profiles(),
    profileId: args.profileId,
    appRoot: APP_ROOT,
    log,
    progress,
    wan: args.wan,
    index: args.index,
    ssid: args.ssid,
    wifiPassword: args.wifiPassword,
    ssidIndex: args.ssidIndex,
    patch: args.patch,
  };
}

ipcMain.handle('fiberfix:inspect', async (event, args) => onu.inspectService(serviceArgs(event, args)));
ipcMain.handle('fiberfix:addWan', async (event, args) => onu.addWanService(serviceArgs(event, args)));
ipcMain.handle('fiberfix:editWan', async (event, args) => onu.editWanService(serviceArgs(event, args)));
ipcMain.handle('fiberfix:deleteWan', async (event, args) => onu.deleteWanService(serviceArgs(event, args)));
ipcMain.handle('fiberfix:testWan', async (event, args) => onu.testWanService(serviceArgs(event, args)));
ipcMain.handle('fiberfix:remote', async (event, args) => onu.configureRemoteService(serviceArgs(event, args)));
ipcMain.handle('fiberfix:ssid', async (event, args) => onu.setSsidService(serviceArgs(event, args)));
ipcMain.handle('fiberfix:field', async (event, args) => onu.fieldSetup(serviceArgs(event, args)));

ipcMain.handle('fiberfix:reboot', async (event, args) => {
  const { log, progress } = emitter(event);
  return onu.rebootOnu({
    host: args.host,
    adminPassword: args.adminPassword,
    profiles: profiles(),
    log,
    progress,
  });
});
