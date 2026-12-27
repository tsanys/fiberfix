'use strict';

const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('fiberfix', {
  info: () => ipcRenderer.invoke('fiberfix:info'),
  profiles: () => ipcRenderer.invoke('fiberfix:profiles'),
  check: (args) => ipcRenderer.invoke('fiberfix:check', args),
  install: (args) => ipcRenderer.invoke('fiberfix:install', args),
  verify: (args) => ipcRenderer.invoke('fiberfix:verify', args),
  rollback: (args) => ipcRenderer.invoke('fiberfix:rollback', args),
  reboot: (args) => ipcRenderer.invoke('fiberfix:reboot', args),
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
