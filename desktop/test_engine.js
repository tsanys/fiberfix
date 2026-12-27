#!/usr/bin/env node
'use strict';

/* Dev/test harness for the FiberFix engine (no Electron needed).
 * Usage:
 *   node test_engine.js check [host] [password]
 *   node test_engine.js install [host] [password]
 *   node test_engine.js verify [host] [password]
 *   node test_engine.js rollback [host] [password]
 */

const path = require('path');
const onu = require('./src/onu');

const APP_ROOT = __dirname;
const cmd = process.argv[2] || 'check';
const host = process.argv[3] || '192.168.1.1';
const profiles = onu.loadProfiles(APP_ROOT);
const password = process.argv[4] || (profiles[0].web && profiles[0].web.defaultAdminPassword) || '';
const log = (m) => console.log(`[log] ${m}`);
const progress = (p) => console.log(`[progress] ${p.step} ${p.status}: ${p.detail || ''}`);

(async () => {
  let res;
  if (cmd === 'check') {
    res = await onu.checkModem({ host, adminPassword: password, profiles, appRoot: APP_ROOT, log });
  } else if (cmd === 'install') {
    res = await onu.installPatch({ host, adminPassword: password, profiles, profileId: profiles[0].id, appRoot: APP_ROOT, log, progress });
  } else if (cmd === 'verify') {
    res = await onu.verifyPatch({ host, adminPassword: password, profiles, profileId: profiles[0].id, appRoot: APP_ROOT, log, progress });
  } else if (cmd === 'rollback') {
    res = await onu.rollbackPatch({ host, adminPassword: password, profiles, profileId: profiles[0].id, appRoot: APP_ROOT, log, progress });
  } else if (cmd === 'reboot') {
    res = await onu.rebootOnu({ host, adminPassword: password, profiles, appRoot: APP_ROOT, log, progress });
  } else if (cmd === 'inspect') {
    res = await onu.inspectService({ host, adminPassword: password, profiles, profileId: profiles[0].id, log });
  } else if (cmd === 'remote') {
    res = await onu.configureRemoteService({ host, adminPassword: password, profiles, profileId: profiles[0].id, log, progress });
  } else if (cmd === 'testwan') {
    res = await onu.testWanService({ host, adminPassword: password, profiles, profileId: profiles[0].id, log, progress });
  } else {
    console.error('unknown command');
    process.exit(2);
  }
  console.log(JSON.stringify(res, null, 2));
  process.exit(res.ok ? 0 : 1);
})().catch((e) => {
  console.error('FATAL', e);
  process.exit(1);
});
