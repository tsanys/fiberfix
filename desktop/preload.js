'use strict';

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('fiberfix', {
  info: () => ipcRenderer.invoke('fiberfix:info'),
  profiles: () => ipcRenderer.invoke('fiberfix:profiles'),
  connectionInfo: (args) => ipcRenderer.invoke('fiberfix:connectionInfo', args),
  check: (args) => ipcRenderer.invoke('fiberfix:check', args),
  install: (args) => ipcRenderer.invoke('fiberfix:install', args),
  verify: (args) => ipcRenderer.invoke('fiberfix:verify', args),
  rollback: (args) => ipcRenderer.invoke('fiberfix:rollback', args),
  reboot: (args) => ipcRenderer.invoke('fiberfix:reboot', args),
  inspect: (args) => ipcRenderer.invoke('fiberfix:inspect', args),
  addWan: (args) => ipcRenderer.invoke('fiberfix:addWan', args),
  editWan: (args) => ipcRenderer.invoke('fiberfix:editWan', args),
  deleteWan: (args) => ipcRenderer.invoke('fiberfix:deleteWan', args),
  testWan: (args) => ipcRenderer.invoke('fiberfix:testWan', args),
  remote: (args) => ipcRenderer.invoke('fiberfix:remote', args),
  ssid: (args) => ipcRenderer.invoke('fiberfix:ssid', args),
  field: (args) => ipcRenderer.invoke('fiberfix:field', args),
  updateCheck: () => ipcRenderer.invoke('fiberfix:updateCheck'),
  updateInstall: () => ipcRenderer.invoke('fiberfix:updateInstall'),
  onUpdateProgress: (cb) => {
    const listener = (_event, p) => cb(p);
    ipcRenderer.on('fiberfix:updateProgress', listener);
    return () => ipcRenderer.removeListener('fiberfix:updateProgress', listener);
  },
  onLog: (cb) => {
    const listener = (_event, msg) => cb(msg);
    ipcRenderer.on('fiberfix:log', listener);
    return () => ipcRenderer.removeListener('fiberfix:log', listener);
  },
  onProgress: (cb) => {
    const listener = (_event, p) => cb(p);
    ipcRenderer.on('fiberfix:progress', listener);
    return () => ipcRenderer.removeListener('fiberfix:progress', listener);
  },
});
