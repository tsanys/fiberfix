'use strict';

// WAN / route / HTTPS / remote-control / SSID helpers for the HG6243C web UI.
// Talks to the same goform handlers the Indonesia admin pages use.

const SERVICE_NAMES = {
  0: 'TR069',
  1: 'INTERNET',
  2: 'TR069_INTERNET',
  3: 'Other',
  4: 'VOIP',
  5: 'VOIP_INTERNET',
  16: 'TR069_VOIP',
  17: 'TR069_VOIP_INTERNET',
};

const IP_MODES = { 0: 'DHCP', 1: 'Static', 2: 'PPPoE' };
const CONN_TYPES = { 0: 'Bridge', 1: 'Route' };

function decodeOnuText(s) {
  return String(s || '')
    .replace(/axs@o/g, '.')
    .replace(/&#32;/g, ' ')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"');
}

function jsAssign(html, name) {
  const re = new RegExp(`(?:var\\s+)?${name}\\s*=\\s*(['"])([\\s\\S]*?)\\1`);
  const m = String(html || '').match(re);
  return m ? decodeOnuText(m[2]) : '';
}

function splitPipe(s) {
  const parts = String(s || '').split('|');
  if (parts.length && parts[parts.length - 1] === '') parts.pop();
  return parts;
}

function parseToken(html) {
  const m = String(html || '').match(/var\s+token\s*=\s*["']?([A-Za-z0-9_-]+)/);
  return m ? m[1] : '';
}

function isIpv4(s) {
  return /^(?:\d{1,3}\.){3}\d{1,3}$/.test(String(s || '')) && String(s) !== '0.0.0.0';
}

function stripCells(rowHtml) {
  return [...String(rowHtml).matchAll(/<td\b[^>]*>([\s\S]*?)<\/td>/gi)].map((m) =>
    decodeOnuText(m[1].replace(/<[^>]+>/g, '')).replace(/\s+/g, ' ').trim()
  );
}

function parseWanConfig(html) {
  const size = parseInt(jsAssign(html, 'wan_size'), 10) || 0;
  const indexes = splitPipe(jsAssign(html, 'wan_Index'));
  const enables = splitPipe(jsAssign(html, 'wan_enable_all'));
  const users = splitPipe(jsAssign(html, 'wan_pp_n'));
  const pwds = splitPipe(jsAssign(html, 'wan_pp_p'));
  const vids = splitPipe(jsAssign(html, 'wanVIDDate'));
  const pris = splitPipe(jsAssign(html, 'wanPriorityDate'));
  const types = splitPipe(jsAssign(html, 'wanTypeDate'));
  const modes = splitPipe(jsAssign(html, 'wanmodeDate'));
  const addrs = splitPipe(jsAssign(html, 'wanaddress_modeDate'));
  const nats = splitPipe(jsAssign(html, 'wanNatDate'));
  const mtus = splitPipe(jsAssign(html, 'MTUArrayDate'));
  const pppStates = splitPipe(jsAssign(html, 'wan_pppoe_state'));
  const fe = splitPipe(jsAssign(html, 'feData'));
  const ssid = splitPipe(jsAssign(html, 'ssidData'));
  const names = [...String(html).matchAll(/id=['"]wan_name_(\d+)['"][^>]*>([^<]*)</gi)];
  const nameByIndex = {};
  for (const m of names) nameByIndex[m[1]] = decodeOnuText(m[2]).trim();

  const wans = [];
  for (let i = 0; i < size; i += 1) {
    const index = indexes[i] !== undefined && indexes[i] !== '' ? String(indexes[i]) : String(i);
    const mode = parseInt(modes[i], 10);
    const conn = parseInt(types[i], 10);
    const ipMode = parseInt(addrs[i], 10);
    const vlan = vids[i] || '';
    const priority = pris[i] || '';
    const displayName = nameByIndex[index] || nameByIndex[String(i)] || '';
    const routeName = displayName.replace(/^\d+_/, '') || (vlan ? `${SERVICE_NAMES[mode] || 'WAN'}_${conn === 0 ? 'B' : 'R'}_VID_${vlan}` : '');
    wans.push({
      index,
      name: displayName,
      routeName,
      enabled: enables[i] !== '0',
      serviceType: Number.isFinite(mode) ? mode : null,
      serviceName: SERVICE_NAMES[mode] || String(modes[i] || ''),
      connectionType: Number.isFinite(conn) ? conn : null,
      connectionName: CONN_TYPES[conn] || String(types[i] || ''),
      ipMode: Number.isFinite(ipMode) ? ipMode : null,
      ipModeName: IP_MODES[ipMode] || String(addrs[i] || ''),
      vlan,
      priority,
      nat: nats[i] === '1',
      mtu: mtus[i] || '',
      username: users[i] || '',
      passwordMasked: pwds[i] || '',
      pppoeState: pppStates[i] || '',
      lanBind: fe[i] || '',
      ssidBind: ssid[i] || '',
      lanBoxes: String(fe[i] || '').split(',').map((v) => v.trim()).filter((v) => v && v !== '0'),
      ssidBoxes: String(ssid[i] || '').split(',').map((v) => v.trim()).filter((v) => v && v !== '0'),
      ip: '',
      mask: '',
      dns: '',
      gateway: '',
      linkState: '',
      connected: false,
    });
  }
  return wans;
}

function parseWanState(html) {
  const table = String(html).match(/id=["']tb_wanstate["'][\s\S]*?<\/table>/i);
  if (!table) return [];
  const rows = [...table[0].matchAll(/<tr\b[^>]*id=['"]record_\d+['"][\s\S]*?<\/tr>/gi)];
  return rows.map((m) => {
    const cells = stripCells(m[0]);
    const vlanPri = (cells[7] || '').split('/');
    return {
      displayIndex: cells[0] || '',
      linkState: cells[1] || '',
      serviceName: cells[2] || '',
      ipModeName: cells[3] || '',
      ip: cells[4] || '',
      mask: cells[5] || '',
      dns: cells[6] || '',
      vlan: vlanPri[0] || '',
      priority: vlanPri[1] || '',
      connectionName: cells[8] || '',
    };
  });
}

function mergeWan(config, state, gateways, uptimes) {
  const gw = splitPipe(gateways || '');
  const up = splitPipe(uptimes || '');
  return config.map((wan, i) => {
    const st =
      state.find((s) => s.vlan && wan.vlan && s.vlan === wan.vlan && s.ipModeName === wan.ipModeName) ||
      state[i] ||
      {};
    const ip = st.ip || '';
    const isUp = /up/i.test(st.linkState || '') && isIpv4(ip);
    return {
      ...wan,
      linkState: st.linkState || (wan.pppoeState === '1' ? 'Up' : ''),
      ip,
      mask: st.mask || '',
      dns: st.dns || '',
      gateway: gw[i] || '',
      uptime: up[i] || '',
      connectionName: wan.connectionName || st.connectionName || '',
      connected: isUp,
    };
  });
}

function parseRoute(html) {
  const enable = jsAssign(html, 'v4_dr_enable');
  const names = splitPipe(jsAssign(html, 'wanname_all'));
  const textMatch = String(html).match(/tr069_wan_name_all"\);\s*%>'([^']*)'/);
  const text = textMatch ? decodeOnuText(textMatch[1]) : '';
  const texts = text ? splitPipe(text) : names.slice();
  const selected = (String(html).match(/showSelectNodeByValue\(\s*v4_dr_wanNode\s*,\s*'([^']*)'/) || [])[1] || '';
  const options = [];
  for (let i = 0; i < names.length; i += 1) {
    if (String(names[i]).includes('_R') || String(texts[i] || '').includes('_R')) {
      options.push({ value: names[i], label: texts[i] || names[i] });
    }
  }
  return {
    enabled: enable === '1',
    wan: selected,
    options,
  };
}

function parseHttps(html) {
  return jsAssign(html, 'https_enalbe_value') === '1' || jsAssign(html, 'https_enable') === '1';
}

function parseRemote(html) {
  const m = String(html).match(/recontrol_check[\s\S]{0,180}?value\s*==\s*'([01])'/);
  if (m) return m[1] === '1';
  const m2 = String(html).match(/rcenable"\);\s*%>'?\s*([01])/);
  return m2 ? m2[1] === '1' : false;
}

function cipherFromEncryp(enc) {
  const e = String(enc || '').toUpperCase();
  if (e.includes('TKIP') && e.includes('AES')) return '2';
  if (e === 'TKIP') return '0';
  if (e === 'AES' || e === 'CCMP') return '1';
  return '1';
}

function parseWifiBody(body) {
  const text = String(body || '').replace(/\r\n/g, '\n');
  const lines = text.split('\n').filter((l) => l.length);
  if (!lines.length) return [];
  const records = [];
  for (let i = 1; i < lines.length; i += 1) {
    const fields = lines[i].split('\r');
    if (fields.length < 2 && !fields[0]) continue;
    const name = fields[24] || fields[0] || '';
    if (!name && !fields[2]) continue;
    records.push({
      index: records.length + 1,
      ssid: name,
      hidden: fields[25] === '1',
      authMode: fields[2] || '',
      encrypType: fields[3] || '',
      passphraseSet: Boolean(fields[13]),
      enabled: true,
    });
  }
  return records;
}

function internetRoute(wans) {
  return (wans || []).filter(
    (w) => w.connectionType === 1 && (w.serviceType === 1 || w.serviceType === 2 || w.serviceType === 5 || w.serviceType === 17)
  );
}

function summarize(snapshot) {
  const internet = internetRoute(snapshot.wans);
  const up = internet.find((w) => w.connected) || null;
  const ready =
    Boolean(up) &&
    snapshot.route.enabled &&
    snapshot.httpsEnabled &&
    snapshot.remoteEnabled &&
    (!snapshot.route.wan || !up.routeName || snapshot.route.wan === up.routeName || snapshot.route.wan === up.name);
  return {
    hasInternetWan: internet.length > 0,
    pppoeUp: Boolean(up),
    activeWan: up,
    remoteReady: ready && snapshot.route.enabled && snapshot.httpsEnabled && snapshot.remoteEnabled,
    routePointsAtActive: !up || !snapshot.route.wan || snapshot.route.wan === up.routeName || snapshot.route.wan === up.name,
  };
}

async function postGoform(web, path, fields, referer, token, extraPairs) {
  const params = new URLSearchParams();
  for (const [k, v] of Object.entries(fields || {})) {
    if (Array.isArray(v)) {
      for (const item of v) params.append(k, item == null ? '' : String(item));
    } else if (v !== undefined && v !== null) {
      params.append(k, String(v));
    }
  }
  if (extraPairs) {
    for (const [k, v] of extraPairs) params.append(k, String(v));
  }
  if (token) params.append('csrftoken', token);
  const body = params.toString();
  if (typeof web.rawPost === 'function') return web.rawPost(path, body, referer);
  return web.request('POST', path, {
    body,
    headers: {
      'Content-Type': 'application/x-www-form-urlencoded',
      Referer: referer,
    },
    timeout: 20000,
  });
}

async function postForm(web, path, fields, referer, token, extraPairs) {
  const params = new URLSearchParams();
  const entries = Object.entries(fields || {});
  for (const [k, v] of entries) {
    if (Array.isArray(v)) {
      for (const item of v) params.append(k, item == null ? '' : String(item));
    } else if (v !== undefined && v !== null) {
      params.append(k, String(v));
    }
  }
  if (extraPairs) {
    for (const [k, v] of extraPairs) params.append(k, String(v));
  }
  if (token) params.append('csrftoken', token);
  return web.request('POST', path, {
    body: params.toString(),
    headers: {
      'Content-Type': 'application/x-www-form-urlencoded',
      Referer: referer,
    },
    timeout: 20000,
  });
}

async function postAjax(web, path, token, content = 'n/a') {
  const body = `${content}&x-csrftoken=${encodeURIComponent(token)}`;
  if (typeof web.rawPost === 'function') {
    return web.rawPost(path, body, `http://${web.host}/wireless/security.asp`);
  }
  return web.request('POST', path, {
    body,
    headers: {
      'Content-Type': 'application/x-www-form-urlencoded',
      Referer: `http://${web.host}/wireless/security.asp`,
    },
    timeout: 12000,
  });
}

async function readSnapshot(web) {
  const wanPage = await web.getPage('/internet/wan_new.asp', `http://${web.host}/tomenu.html`);
  const statePage = await web.getPage('/state/wan_state.asp', `http://${web.host}/tomenu.html`);
  const routePage = await web.getPage('/internet/ipv4_def_route.asp', `http://${web.host}/tomenu.html`);
  const httpsPage = await web.getPage('/security/https_enable.asp', `http://${web.host}/tomenu.html`);
  const rcPage = await web.getPage('/security/remote_control.asp', `http://${web.host}/tomenu.html`);
  const token = parseToken(wanPage.body) || parseToken(httpsPage.body) || parseToken(rcPage.body);
  if (!token) throw new Error('Token CSRF tidak ditemukan. Sesi admin mungkin sudah habis.');
  const config = parseWanConfig(wanPage.body);
  const state = parseWanState(statePage.body);
  const wans = mergeWan(
    config,
    state,
    jsAssign(statePage.body, 'wan_gateway_bufftemp'),
    jsAssign(statePage.body, 'uptime_buff')
  );
  let wifi = [];
  let wifiError = '';
  let wifiMax = 1;
  try {
    const wifiRes = await postAjax(web, '/goform/wirelessGetSecurity', token);
    if (wifiRes.status === 200) wifi = parseWifiBody(wifiRes.body);
    else wifiError = `HTTP ${wifiRes.status}`;
  } catch (e) {
    wifiError = e.message;
  }
  try {
    const secPage = await web.getPage('/wireless/security.asp', `http://${web.host}/tomenu.html`);
    const max = parseInt(jsAssign(secPage.body, 'MBSSID_MAX'), 10);
    if (Number.isFinite(max) && max >= 1) wifiMax = Math.min(8, max);
  } catch (_) {
    /* older pages: assume primary SSID only */
  }
  const snapshot = {
    wans,
    route: parseRoute(routePage.body),
    httpsEnabled: parseHttps(httpsPage.body),
    remoteEnabled: parseRemote(rcPage.body),
    wifi,
    wifiMax,
    wifiError,
    token,
  };
  snapshot.summary = summarize(snapshot);
  return snapshot;
}

function validateWanInput(input, options = {}) {
  const editing = Boolean(options.editing);
  const username = String(input.username || '').trim();
  const password = String(input.password || '');
  const vlan = parseInt(input.vlan, 10);
  const priority = parseInt(input.priority, 10);
  const mtuRaw = input.mtu == null || String(input.mtu).trim() === '' ? 1492 : parseInt(input.mtu, 10);
  const nat = input.nat === undefined || input.nat === null ? true : Boolean(input.nat);
  if (!username) throw new Error('Username PPPoE wajib diisi.');
  if (username.length > 64) throw new Error('Username PPPoE terlalu panjang (maks 64).');
  if (!editing && !password) throw new Error('Password PPPoE wajib diisi.');
  if (password && password.length > 64) throw new Error('Password PPPoE terlalu panjang (maks 64).');
  if (!Number.isInteger(vlan) || vlan < 1 || vlan > 4094) throw new Error('VLAN harus angka 1–4094.');
  if (!Number.isInteger(priority) || priority < 0 || priority > 7) throw new Error('Priority harus angka 0–7.');
  if (!Number.isInteger(mtuRaw) || mtuRaw < 1280 || mtuRaw > 1500) throw new Error('MTU harus angka 1280–1500.');
  return { username, password, vlan, priority, mtu: mtuRaw, nat };
}

function validateSsid(input) {
  const ssid = String(input.ssid || '').trim();
  const password = input.wifiPassword == null ? '' : String(input.wifiPassword);
  const index = parseInt(input.ssidIndex || 1, 10);
  if (!ssid) throw new Error('Nama SSID wajib diisi.');
  if (ssid.length > 32) throw new Error('SSID maksimal 32 karakter.');
  if (/[\r\n\0]/.test(ssid)) throw new Error('SSID berisi karakter yang tidak diizinkan.');
  if (!password || password.length < 8 || password.length > 63) {
    throw new Error('Password Wi-Fi wajib diisi (8–63). ONU tidak mengembalikan password lama, jadi harus dikirim ulang.');
  }
  if (!Number.isInteger(index) || index < 1 || index > 8) throw new Error('Index SSID tidak valid.');
  return { ssid, password, index };
}

function assertNoDuplicateVlan(wans, vlan, excludeIndex) {
  const hit = (wans || []).find(
    (w) => String(w.vlan) === String(vlan) && (excludeIndex === undefined || String(w.index) !== String(excludeIndex))
  );
  if (hit) {
    throw new Error(`VLAN ${vlan} sudah dipakai WAN ${hit.name || hit.routeName || hit.index}. Hapus WAN itu dulu, atau pakai VLAN lain.`);
  }
  const routes = (wans || []).filter((w) => w.connectionType === 1);
  if (routes.length >= 4) throw new Error('ONU sudah punya 4 WAN route. Hapus salah satu sebelum menambah.');
  if ((wans || []).length >= 8) throw new Error('Daftar WAN sudah penuh (8). Hapus salah satu sebelum menambah.');
}

async function addWan(web, token, input) {
  const spec = validateWanInput(input);
  const binds = ['1', '2', '4', '8'];
  const fields = {
    wan_enable: '1',
    vlan_enable: '1',
    wan_connectionmode: '1',
    wan_connectionType: '1',
    vlan_mode: '1',
    wan_vid: String(spec.vlan),
    wan_priority: String(spec.priority),
    nat_enable: spec.nat ? '1' : '0',
    dns_enable: '1',
    wan_mtu: String(spec.mtu),
    ipv6_enable: '1',
    ipModel: '2',
    pppoeUser: spec.username,
    pppoePass: spec.password,
    pppoeOPMode: '0',
    pppoeRetryPeriod: '20',
    fw_curIndex: 'new',
  };
  const extra = binds.map((b) => ['wan_feBox', b]).concat([['wan_ssidBox', '1']]);
  const referer = `http://${web.host}/internet/wan_new.asp`;
  const res = await postGoform(web, '/goform/WanTr069Cfg', fields, referer, token, extra);
  return { status: res.status, body: String(res.body || '').slice(0, 180), spec: { ...spec, password: undefined } };
}

async function updateWan(web, token, target, input) {
  if (!target) throw new Error('WAN yang akan diedit tidak ditemukan.');
  if (target.connectionType !== 1 || target.ipMode !== 2) {
    throw new Error('Dialog edit hanya untuk WAN Route PPPoE.');
  }
  const spec = validateWanInput(input, { editing: true });
  const password = spec.password || target.passwordMasked;
  if (!password) {
    throw new Error('Password PPPoE lama tidak tersedia. Isi password baru untuk menyimpan perubahan.');
  }
  const fields = {
    wan_enable: '1',
    vlan_enable: '1',
    wan_connectionmode: String(target.serviceType == null ? 1 : target.serviceType),
    wan_connectionType: '1',
    vlan_mode: '1',
    wan_vid: String(spec.vlan),
    wan_priority: String(spec.priority),
    nat_enable: spec.nat ? '1' : '0',
    dns_enable: '1',
    wan_mtu: String(spec.mtu),
    ipv6_enable: '1',
    ipModel: '2',
    pppoeUser: spec.username,
    pppoePass: password,
    pppoeOPMode: '0',
    pppoeRetryPeriod: '20',
    fw_curIndex: String(target.index),
  };
  const lanBoxes = target.lanBoxes && target.lanBoxes.length ? target.lanBoxes : ['1', '2', '4', '8'];
  const ssidBoxes = target.ssidBoxes && target.ssidBoxes.length ? target.ssidBoxes : ['1'];
  const extra = lanBoxes.map((b) => ['wan_feBox', b]).concat(ssidBoxes.map((b) => ['wan_ssidBox', b]));
  const referer = `http://${web.host}/internet/wan_new.asp`;
  const res = await postGoform(web, '/goform/WanTr069Cfg', fields, referer, token, extra);
  return { status: res.status, body: String(res.body || '').slice(0, 180), spec: { ...spec, password: undefined } };
}

async function deleteWan(web, token, index) {
  const idx = String(index);
  if (!/^\d+$/.test(idx)) throw new Error('Index WAN tidak valid.');
  const referer = `http://${web.host}/internet/wan_new.asp`;
  const res = await postGoform(
    web,
    '/goform/WanTr069Delete',
    { [`pf_ID_${idx}`]: idx },
    referer,
    token,
    [['pf_removeFlag', idx]]
  );
  return { status: res.status, body: String(res.body || '').slice(0, 180) };
}

async function setDefaultRoute(web, token, wanValue) {
  if (!wanValue || wanValue === '0') throw new Error('Nama WAN untuk default route kosong.');
  const referer = `http://${web.host}/internet/ipv4_def_route.asp`;
  return postGoform(
    web,
    '/goform/set_v4_def_route',
    { v4_dr_enable: '1', v4_dr_enableFlag: '1', v4_dr_wan: wanValue },
    referer,
    token
  );
}

async function setHttps(web, token, enable) {
  const referer = `http://${web.host}/security/https_enable.asp`;
  return postGoform(web, '/goform/setHttpsEnable', { https_check: enable ? '1' : '0' }, referer, token);
}

async function setRemote(web, token, enable) {
  const referer = `http://${web.host}/security/remote_control.asp`;
  return postGoform(web, '/goform/setRemoteControl', { recontrol_check: enable ? '1' : '0' }, referer, token);
}

async function setSsid(web, token, currentWifi, input) {
  const spec = validateSsid(input);
  const current = (currentWifi || []).find((w) => w.index === spec.index) || (currentWifi || [])[0] || {};
  const auth = spec.password ? 'WPAPSKWPA2PSK' : current.authMode || 'WPAPSKWPA2PSK';
  const enc = spec.password ? 'AES' : current.encrypType || 'AES';
  const fields = {
    ssidIndex: String(spec.index),
    SSIDEnable: 'enable',
    ssidName: spec.ssid,
    bssid_num: '1',
    security_mode: auth,
    security_shared_mode: enc === 'NONE' || enc === 'None' ? 'None' : enc,
    cipher: cipherFromEncryp(enc),
  };
  if (spec.password) fields.passphrase = spec.password;
  else if (current.passphraseSet) {
    // Password is not returned in clear text. Omitting it keeps the ONU value
    // when the handler treats an empty passphrase as "unchanged" only if we
    // don't switch mode. Refuse a mode change without a password.
    if (spec.password === '' && current.authMode && current.authMode !== auth) {
      throw new Error('Password Wi-Fi tidak terbaca dari ONU. Isi password baru bila ingin mengganti mode keamanan.');
    }
  }
  if (current.hidden) fields.hssid = '1';
  const referer = `http://${web.host}/wireless/security.asp`;
  const res = await postGoform(web, '/goform/APSecurity', fields, referer, token);
  return { status: res.status, ssid: spec.ssid, index: spec.index };
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

async function pingFromOnu(web, wan, pingHost = '8.8.8.8', times = 3) {
  const wanValue = wan.routeName || wan.name;
  if (!wanValue) throw new Error('Nama WAN untuk tes ping tidak ditemukan.');
  let output = '';
  for (let n = 1; n <= 12; n += 1) {
    const path =
      `/goform/ping_diagnosis?ping_ip=${encodeURIComponent(pingHost)}&ping_times=${times}` +
      `&ping_wan=${encodeURIComponent(wanValue)}&requestNum=${n}&diagtype=1&r=${Math.random()}`;
    const res = await web.rawGet(path, `http://${web.host}/application/ping_diagnosis_new.asp`);
    const text = decodeOnuText(String(res.body || ''));
    const parts = text.split('|');
    const state = String(parts[0] || '').trim();
    if (parts[1]) output += parts[1];
    if (state === '2' || state === '0') {
      const ok = /ttl[=\s]|bytes from|icmp_seq/i.test(output) && !/100% packet loss|unreachable|timeout/i.test(output);
      return { ok, output: output.trim(), raw: text.slice(0, 2000) };
    }
    if (state !== '1') {
      const ok = /ttl[=\s]|bytes from|icmp_seq/i.test(text) && !/100% packet loss|unreachable|timeout/i.test(text);
      return { ok, output: text.trim(), raw: text.slice(0, 2000) };
    }
    await sleep(700);
  }
  return { ok: /ttl[=\s]|bytes from|icmp_seq/i.test(output), output: output.trim(), raw: output.slice(0, 2000), timeout: true };
}

async function waitForInternet(web, timeoutMs, log) {
  const start = Date.now();
  let last = null;
  while (Date.now() - start < timeoutMs) {
    last = await readSnapshot(web);
    const up = internetRoute(last.wans).find((w) => w.connected);
    if (up) return { snapshot: last, wan: up };
    if (log) log('PPPoE belum dapat IP. Menunggu...');
    await sleep(4000);
  }
  return { snapshot: last, wan: null };
}

module.exports = {
  SERVICE_NAMES,
  decodeOnuText,
  parseWanConfig,
  parseWanState,
  parseRoute,
  parseWifiBody,
  internetRoute,
  summarize,
  readSnapshot,
  validateWanInput,
  validateSsid,
  assertNoDuplicateVlan,
  addWan,
  updateWan,
  pingFromOnu,
  deleteWan,
  setDefaultRoute,
  setHttps,
  setRemote,
  setSsid,
  waitForInternet,
  parseToken,
};
