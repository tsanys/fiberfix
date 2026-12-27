'use strict';

const $ = (id) => document.getElementById(id);

const state = {
  profiles: [],
  profileId: null,
  device: null,
  checkOk: false,
  busy: false,
  modalResolve: null,
  service: null,
  selectedWan: null,
  updateInfo: null,
  updateBusy: false,
  lastUpdateLog: 0,
  connType: 'unknown',
  connIface: '',
  wanModalMode: 'add',
  wanModalIndex: null,
};

function connLabel(type) {
  if (type === 'lan') return 'LAN (stabil)';
  if (type === 'wifi') return 'Wi-Fi (bisa putus saat reboot)';
  if (type === 'cellular') return 'Data seluler';
  if (type === 'other') return 'Jaringan lain';
  return 'Tidak terdeteksi';
}

async function refreshConnectionInfo() {
  const host = $('hostInput').value.trim() || '192.168.1.1';
  try {
    const info = await window.fiberfix.connectionInfo({ host });
    state.connType = (info && info.type) || 'unknown';
    state.connIface = (info && info.interface) || '';
  } catch (_) {
    state.connType = 'unknown';
  }
  const chip = $('connChip');
  const advice = $('connAdvice');
  if (!chip || !advice) return;
  const type = state.connType;
  if (type === 'lan') setChip(chip, `Koneksi: ${connLabel(type)}`, 'ok');
  else if (type === 'wifi' || type === 'cellular') setChip(chip, `Koneksi: ${connLabel(type)}`, 'warn');
  else setChip(chip, `Koneksi: ${connLabel(type)}`, 'neutral');
  if (type === 'wifi') {
    showNote(
      advice,
      'Terhubung lewat Wi-Fi. Saat ONU reboot, SSID ONU hilang dan proses bisa gagal jika laptop tidak tersambung kembali. Untuk Cek WAN / Siapkan Remote tidak masalah; untuk Patch/Restart/Rollback/Set SSID sebaiknya pakai kabel LAN ke port ONU.',
      'warn'
    );
  } else if (type === 'cellular') {
    showNote(advice, 'Terhubung lewat data seluler. Sambungkan ke LAN atau Wi-Fi ONU agar 192.168.1.1 bisa dijangkau.', 'bad');
  } else if (type === 'other') {
    showNote(advice, 'Koneksi ke ONU lewat jaringan lain. Pastikan tidak ada VPN yang mengganggu akses ke 192.168.1.1.', 'warn');
  } else {
    advice.classList.add('hidden');
  }
}

async function wifiWarning() {
  await refreshConnectionInfo();
  if (state.connType === 'wifi') {
    return '\n\nPERINGATAN: Laptop terhubung lewat Wi-Fi. Saat ONU reboot, Wi-Fi ONU hilang; jika tidak tersambung kembali, proses akan tertahan. Pakai kabel LAN ke port ONU untuk hasil paling stabil, atau tetap di dekat ONU dan sambungkan kembali ke SSID ONU saat diminta.';
  }
  if (state.connType === 'cellular') {
    return '\n\nPERINGATAN: Laptop tidak terhubung ke jaringan ONU (data seluler). Sambungkan ke LAN/Wi-Fi ONU dulu.';
  }
  return '';
}

function nowTime() {
  const d = new Date();
  return [d.getHours(), d.getMinutes(), d.getSeconds()].map((x) => String(x).padStart(2, '0')).join(':');
}

function appendLog(msg) {
  const box = $('logBox');
  box.textContent += `[${nowTime()}] ${msg}\n`;
  box.scrollTop = box.scrollHeight;
}

function setStatus(text, kind = '') {
  $('statusText').textContent = text;
  const dot = $('statusDot');
  dot.className = 'dot' + (kind ? ` ${kind}` : '');
}

function setBusy(busy, label) {
  state.busy = busy;
  const disableAll = busy;
  $('btnCheck').disabled = disableAll;
  $('btnDefaultPass').disabled = disableAll;
  $('hostInput').disabled = disableAll;
  $('passInput').disabled = disableAll;
  $('btnInstall').disabled = disableAll || !canInstall();
  $('btnVerify').disabled = disableAll || !canOperate();
  $('btnRestart').disabled = disableAll || !canOperate();
  $('btnRollback').disabled = disableAll || !canOperate();
  for (const id of ['btnInspect', 'btnAddWan', 'btnRemote', 'btnSsid', 'btnField']) {
    $(id).disabled = disableAll || !canOperate();
  }
  if ($('btnTestWan')) $('btnTestWan').disabled = disableAll || !canOperate() || !state.selectedWan;
  if (busy) setStatus(label || 'Sedang bekerja…', 'busy');
}

function canOperate() {
  return state.checkOk && !!state.profileId && !!state.device;
}

function canInstall() {
  return canOperate();
}

function activeProfile() {
  return state.profiles.find((p) => p.id === state.profileId) || state.profiles[0] || null;
}

function updateProfileBadge() {
  const p = activeProfile();
  const badge = $('profileBadge');
  if (p) {
    badge.textContent = `Profil: ${p.displayName}`;
    badge.className = 'chip chip-ok';
  } else {
    badge.textContent = 'Profil: —';
    badge.className = 'chip chip-neutral';
  }
}

function setChip(el, text, kind) {
  el.textContent = text;
  el.className = `chip chip-${kind}`;
}

function showNote(el, text, kind = '') {
  el.classList.remove('hidden', 'warn', 'bad');
  if (kind === 'warn') el.classList.add('warn');
  if (kind === 'bad') el.classList.add('bad');
  el.textContent = text;
}

function hideNote(el) {
  el.classList.add('hidden');
}

function updateActionButtons() {
  const busy = state.busy;
  $('btnInstall').disabled = busy || !canInstall();
  $('btnVerify').disabled = busy || !canOperate();
  $('btnRestart').disabled = busy || !canOperate();
  $('btnRollback').disabled = busy || !canOperate();
  const op = !busy && canOperate();
  for (const id of ['btnInspect', 'btnAddWan', 'btnRemote', 'btnSsid', 'btnField']) {
    $(id).disabled = !op;
  }
  if ($('btnTestWan')) $('btnTestWan').disabled = !op || !state.selectedWan;
}

function renderDevice(device, profileId, profileName) {
  state.device = device || null;
  state.profileId = profileId || null;
  $('infoModel').textContent = (device && device.model) || '—';
  $('infoSoftware').textContent = (device && device.software) || '—';
  $('infoHardware').textContent = (device && device.hardware) || '—';
  $('infoSerial').textContent = (device && device.serial) || '—';
  $('infoPon').textContent = (device && device.ponType) || '—';
  $('infoState').textContent = (device && device.onuState) || '—';

  const chip = $('compatChip');
  const note = $('compatNote');
  if (profileId) {
    setChip(chip, 'Didukung', 'ok');
    showNote(note, `Profil cocok: ${profileName}. Patch siap dipasang.`);
  } else {
    setChip(chip, 'Belum didukung', 'fail');
    showNote(
      note,
      'Build ini belum ada di daftar profil FiberFix. Jangan pasang patch; catat model/software lalu tambahkan profil setelah diuji.',
      'bad'
    );
  }
  updateProfileBadge();
  updateActionButtons();
}

function renderVerify(verify, warnings) {
  const card = $('verifyCard');
  if (!verify) {
    card.classList.add('hidden');
    return;
  }
  card.classList.remove('hidden');
  const chip = $('verifyChip');
  setChip(chip, verify.ok ? 'Semua OK' : 'Perlu perhatian', verify.ok ? 'ok' : 'fail');
  const list = $('verifyList');
  list.innerHTML = '';
  for (const c of verify.checks || []) {
    const li = document.createElement('li');
    li.className = c.ok ? 'ok' : 'fail';
    const mark = document.createElement('span');
    mark.className = `mark ${c.ok ? 'ok' : 'fail'}`;
    mark.textContent = c.ok ? '✓' : '!';
    const box = document.createElement('div');
    box.className = 'check-text';
    const label = document.createElement('div');
    label.className = 'label';
    label.textContent = c.label;
    const detail = document.createElement('div');
    detail.className = 'detail';
    detail.textContent = c.detail;
    box.append(label, detail);
    li.append(mark, box);
    list.appendChild(li);
  }
  const warnBox = $('warningBox');
  if (warnings && warnings.length) {
    showNote(warnBox, warnings.join('\n'), 'warn');
  } else {
    warnBox.classList.add('hidden');
  }
}

function askConfirm(title, body, okLabel = 'Lanjutkan') {
  return new Promise((resolve) => {
    $('modalTitle').textContent = title;
    $('modalBody').textContent = body;
    $('modalOk').textContent = okLabel;
    $('modal').classList.remove('hidden');
    state.modalResolve = (val) => {
      $('modal').classList.add('hidden');
      state.modalResolve = null;
      resolve(val);
    };
  });
}

function currentConnection() {
  const host = $('hostInput').value.trim() || '192.168.1.1';
  const adminPassword = $('passInput').value;
  return { host, adminPassword };
}

async function runCheck() {
  if (state.busy) return;
  const { host, adminPassword } = currentConnection();
  if (!adminPassword) {
    showNote($('checkMsg'), 'Isi password admin ONU terlebih dahulu.', 'bad');
    return;
  }
  hideNote($('checkMsg'));
  state.checkOk = false;
  state.profileId = null;
  state.device = null;
  renderVerify(null);
  setBusy(true, 'Menghubungi ONU…');
  appendLog(`=== Mulai Cek Modem ${host} ===`);
  try {
    const res = await window.fiberfix.check({ host, adminPassword });
    if (res.ok) {
      renderDevice(res.device, res.profileId, res.profileName);
      if (res.profileId) {
        state.checkOk = true;
        showNote(
          $('checkMsg'),
          `Terhubung. ${res.device.model || 'ONU'} terdeteksi dengan profil ${res.profileName}.`,
          ''
        );
        setStatus('Modem siap. Lanjut ke Cek WAN.', 'ok');
      } else {
        showNote(
          $('checkMsg'),
          'Terhubung, tetapi build ONU belum dikenali profil FiberFix. Patch tidak diizinkan.',
          'bad'
        );
        setStatus('Build belum didukung.', 'fail');
      }
    } else {
      showNote($('checkMsg'), res.error || 'Gagal mengecek modem.', 'bad');
      setStatus('Cek modem gagal.', 'fail');
    }
  } catch (e) {
    showNote($('checkMsg'), `Error: ${e.message}`, 'bad');
    setStatus('Cek modem gagal.', 'fail');
    appendLog(`ERROR: ${e.message}`);
  } finally {
    setBusy(false);
    updateActionButtons();
  }
}

function wanModalFields() {
  return {
    username: $('wmUser').value.trim(),
    password: $('wmPass').value,
    vlan: $('wmVlan').value.trim(),
    priority: $('wmPri').value.trim() || '0',
    mtu: $('wmMtu').value.trim() || '1492',
    nat: $('wmNat').checked,
  };
}

function openWanModal(mode, w) {
  state.wanModalMode = mode;
  state.wanModalIndex = w ? String(w.index) : null;
  $('wanModalTitle').textContent = mode === 'edit' ? `Edit WAN — ${w.name || 'WAN ' + w.index}` : 'Tambah WAN PPPoE';
  $('wanModalBody').textContent =
    mode === 'edit'
      ? 'Ubah username, password, VLAN, priority, MTU, atau NAT. Kosongkan password jika tidak ingin mengganti password PPPoE.'
      : 'WAN baru memakai INTERNET / Route / PPPoE, NAT + DNS aktif, bind LAN 1–4 + SSID 1.';
  $('wmUser').value = w ? w.username || '' : '';
  $('wmPass').value = '';
  $('wmPass').placeholder = mode === 'edit' ? 'Kosongkan = tidak diubah' : 'Password PPPoE';
  $('wmVlan').value = w ? w.vlan || '' : '';
  $('wmPri').value = w ? w.priority || '0' : '0';
  $('wmMtu').value = w && w.mtu ? w.mtu : '1492';
  $('wmNat').checked = w ? Boolean(w.nat) : true;
  $('wanModalMsg').classList.add('hidden');
  $('wanModal').classList.remove('hidden');
  setTimeout(() => $('wmUser').focus(), 50);
}

function closeWanModal() {
  $('wanModal').classList.add('hidden');
}

async function submitWanModal() {
  if (state.busy) return;
  const wan = wanModalFields();
  if (!wan.username || !wan.vlan) {
    showNote($('wanModalMsg'), 'Username dan VLAN wajib diisi.', 'bad');
    return;
  }
  if (state.wanModalMode === 'add' && !wan.password) {
    showNote($('wanModalMsg'), 'Password PPPoE wajib diisi untuk WAN baru.', 'bad');
    return;
  }
  const mode = state.wanModalMode;
  const index = state.wanModalIndex;
  closeWanModal();
  const res =
    mode === 'edit'
      ? await runService('Edit WAN', (args) => window.fiberfix.editWan({ ...args, index, wan }))
      : await runService('Tambah WAN', (args) => window.fiberfix.addWan({ ...args, wan }));
  if (res && res.ok && res.service) {
    if (mode === 'add') {
      const created = (res.service.wans || []).find((w) => String(w.vlan) === String(wan.vlan));
      if (created) state.selectedWan = created.index;
    }
    renderService(res.service);
  } else if (res && !res.ok) {
    showNote($('checkMsg'), res.error || 'Gagal menyimpan WAN.', 'bad');
  }
}

function wanDetailEntries(w) {
  return [
    ['Status', w.connected ? 'Terhubung' : w.linkState || 'Belum terhubung'],
    ['PPPoE', w.ipModeName === 'PPPoE' ? (w.connected ? `Terhubung — IP ${w.ip}` : 'Belum dapat IP') : '—'],
    ['IP Address', w.ip || '—'],
    ['Netmask', w.mask || '—'],
    ['Gateway', w.gateway || '—'],
    ['DNS', w.dns || '—'],
    ['Tipe', `${w.serviceName || '-'} · ${w.connectionName || '-'} · ${w.ipModeName || '-'}`],
    ['VLAN / Priority', `${w.vlan || '-'} / ${w.priority || '-'}`],
    ['Username PPPoE', w.username || '—'],
    ['MTU', w.mtu || '—'],
    ['NAT', w.nat ? 'Aktif' : 'Mati'],
    ['Uptime', w.uptime || '—'],
    ['Bind LAN', w.lanBind || '—'],
    ['Bind SSID', w.ssidBind || '—'],
  ];
}

function renderWanDetail(w) {
  const detail = $('wanDetail');
  if (!w) {
    detail.classList.add('hidden');
    return;
  }
  detail.classList.remove('hidden');
  $('wanDetailTitle').textContent = `Detail WAN — ${w.name || 'WAN ' + w.index}`;
  const chip = $('wanDetailChip');
  if (w.connected) setChip(chip, `Up · ${w.ip}`, 'ok');
  else setChip(chip, w.linkState || 'Belum terhubung', 'warn');
  const grid = $('wanDetailGrid');
  grid.innerHTML = '';
  for (const [label, value] of wanDetailEntries(w)) {
    const div = document.createElement('div');
    const dt = document.createElement('dt');
    dt.textContent = label;
    const dd = document.createElement('dd');
    dd.textContent = value;
    div.append(dt, dd);
    grid.appendChild(div);
  }
  $('wanTestResult').classList.add('hidden');
  if ($('btnTestWan')) $('btnTestWan').disabled = state.busy || !state.checkOk || !w;
}

function fillSsidSelection() {
  const service = state.service;
  if (!service) return;
  const index = Number($('ssidIndex').value || 1);
  const current = (service.wifi || []).find((w) => w.index === index);
  $('ssidInput').value = (current && current.ssid) || '';
  $('ssidPass').value = '';
}

function renderSsidOptions(service) {
  const sel = $('ssidIndex');
  const previous = sel.value || '1';
  sel.innerHTML = '';
  const count = Math.max(1, Math.min(8, (service && service.wifiMax) || 1));
  for (let i = 1; i <= count; i += 1) {
    const wifi = ((service && service.wifi) || []).find((w) => w.index === i);
    const opt = document.createElement('option');
    opt.value = String(i);
    opt.textContent = `SSID ${i}${wifi && wifi.ssid ? ` — ${wifi.ssid}` : ''}`;
    sel.appendChild(opt);
  }
  sel.value = [...sel.options].some((o) => o.value === previous) ? previous : '1';
  if (![...sel.options].some((o) => o.value === sel.value)) sel.value = '1';
  fillSsidSelection();
  const hint = $('ssidHint');
  if (service) {
    hint.textContent = `ONU ini mendukung ${count} SSID yang bisa diubah. Password Wi-Fi wajib diisi ulang karena ONU tidak mengembalikan password lama.`;
  } else {
    hint.textContent = 'Password Wi-Fi wajib diisi ulang karena ONU tidak mengembalikan password lama.';
  }
}

function renderService(service) {
  state.service = service || null;
  const wanBox = $('wanSummary');
  const remoteBox = $('remoteSummary');
  const ssidBox = $('ssidSummary');
  const wanChip = $('wanChip');
  const chip = $('remoteChip');
  const ssidChip = $('ssidChip');
  const list = $('wanList');
  list.innerHTML = '';
  if (!service) {
    wanBox.textContent = 'Belum dibaca. Klik Cek WAN setelah Cek Modem.';
    remoteBox.textContent = 'Belum dibaca. Klik Cek WAN dulu.';
    ssidBox.textContent = 'Belum dibaca.';
    setChip(wanChip, 'Belum dicek', 'neutral');
    setChip(chip, 'Belum dicek', 'neutral');
    setChip(ssidChip, 'Belum dicek', 'neutral');
    $('wanDetail').classList.add('hidden');
    return;
  }
  const s = service.summary || {};
  wanBox.textContent = [
    `WAN internet: ${s.hasInternetWan ? 'ada' : 'belum ada'}`,
    `PPPoE: ${s.pppoeUp ? `terhubung ${s.activeWan.ip}` : 'belum dapat IP'}`,
  ].join('\n');
  remoteBox.textContent = [
    `Route: ${service.route && service.route.enabled ? `aktif → ${service.route.wan || '-'}` : 'mati'}`,
    `HTTPS: ${service.httpsEnabled ? 'aktif' : 'mati'}`,
    `Remote control: ${service.remoteEnabled ? 'aktif' : 'mati'}`,
  ].join('\n');
  const ssids = (service.wifi || []).map((w) => w.ssid).filter(Boolean);
  ssidBox.textContent = ssids.length ? `SSID terpasang: ${ssids.join(', ')}` : 'SSID belum terbaca.';

  if (s.pppoeUp) setChip(wanChip, 'PPPoE up', 'ok');
  else if (s.hasInternetWan) setChip(wanChip, 'PPPoE turun', 'warn');
  else setChip(wanChip, 'Belum ada WAN', 'fail');

  if (s.remoteReady) setChip(chip, 'Siap patch', 'ok');
  else if (s.pppoeUp) setChip(chip, 'Remote belum', 'warn');
  else setChip(chip, 'PPPoE turun', 'fail');

  if (ssids.length) setChip(ssidChip, 'Terbaca', 'ok');
  else setChip(ssidChip, 'Belum terbaca', 'neutral');
  renderSsidOptions(service);
  const wans = service.wans || [];
  if (!wans.some((w) => String(w.index) === String(state.selectedWan))) {
    const preferred = (service.summary && service.summary.activeWan) || wans[0] || null;
    state.selectedWan = preferred ? preferred.index : null;
  }
  for (const w of wans) {
    const item = document.createElement('div');
    item.className = 'wan-item' + (String(state.selectedWan) === String(w.index) ? ' selected' : '');
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'wan-row';
    const title = document.createElement('strong');
    title.textContent = `${w.name || 'WAN ' + w.index} · ${w.connected ? w.ip : w.linkState || 'down'}`;
    const sub = document.createElement('span');
    sub.textContent = `${w.serviceName} ${w.connectionName} ${w.ipModeName} VLAN ${w.vlan}/${w.priority}` + (w.username ? ` · ${w.username}` : '');
    btn.append(title, sub);
    btn.addEventListener('click', () => {
      state.selectedWan = w.index;
      renderService(state.service);
    });
    const actions = document.createElement('div');
    actions.className = 'wan-row-actions';
    const editBtn = document.createElement('button');
    editBtn.type = 'button';
    editBtn.className = 'btn ghost small';
    editBtn.textContent = 'Edit';
    editBtn.addEventListener('click', (e) => {
      e.stopPropagation();
      openWanModal('edit', w);
    });
    const delBtn = document.createElement('button');
    delBtn.type = 'button';
    delBtn.className = 'btn ghost small';
    delBtn.textContent = 'Hapus';
    delBtn.addEventListener('click', async (e) => {
      e.stopPropagation();
      const ok = await askConfirm(
        'Hapus WAN?',
        `WAN ${w.name || 'index ' + w.index} (VLAN ${w.vlan || '-'}) akan dihapus. Internet pada VLAN itu terputus.`,
        'Hapus'
      );
      if (!ok) return;
      const res = await runService('Hapus WAN', (args) => window.fiberfix.deleteWan({ ...args, index: w.index }));
      if (res && res.ok) {
        state.selectedWan = null;
        if (res.service) renderService(res.service);
      }
    });
    actions.append(editBtn, delBtn);
    item.append(btn, actions);
    list.appendChild(item);
  }
  const selected = wans.find((w) => String(w.index) === String(state.selectedWan)) || null;
  renderWanDetail(selected);
}

async function runService(label, fn) {
  if (state.busy || !canOperate()) return null;
  const { host, adminPassword } = currentConnection();
  setBusy(true, label);
  appendLog(`=== ${label} ===`);
  try {
    const res = await fn({ host, adminPassword, profileId: state.profileId });
    if (res && res.service) renderService(res.service);
    if (res && res.ok) setStatus(`${label} selesai.`, 'ok');
    else {
      setStatus(`${label} gagal.`, 'fail');
      showNote($('checkMsg'), (res && res.error) || 'Gagal. Lihat log.', 'bad');
    }
    return res;
  } catch (e) {
    setStatus(`${label} gagal.`, 'fail');
    appendLog(`ERROR: ${e.message}`);
    showNote($('checkMsg'), e.message, 'bad');
    return null;
  } finally {
    setBusy(false);
    updateActionButtons();
  }
}

async function runTestWan() {
  if (state.busy || !canOperate()) return;
  const wan = ((state.service && state.service.wans) || []).find(
    (w) => String(w.index) === String(state.selectedWan)
  );
  if (!wan) return;
  const resultBox = $('wanTestResult');
  resultBox.classList.remove('hidden');
  resultBox.textContent = `Menguji ping 8.8.8.8 lewat ${wan.name || 'WAN ' + wan.index}...`;
  setBusy(true, 'Tes internet WAN…');
  appendLog(`=== Tes Internet WAN ${wan.name || wan.index} ===`);
  try {
    const { host, adminPassword } = currentConnection();
    const res = await window.fiberfix.testWan({ host, adminPassword, profileId: state.profileId, index: wan.index });
    if (res && res.ok) {
      resultBox.textContent = (res.ping && res.ping.output) || 'Ping berhasil.';
      setStatus('Tes internet berhasil: WAN merespons ping 8.8.8.8.', 'ok');
    } else {
      resultBox.textContent = (res && res.ping && res.ping.output) || (res && res.error) || 'Tes internet gagal.';
      setStatus('Tes internet gagal.', 'fail');
      showNote($('checkMsg'), (res && res.error) || 'Tes internet gagal.', 'bad');
    }
    return res;
  } catch (e) {
    resultBox.textContent = `ERROR: ${e.message}`;
    setStatus('Tes internet gagal.', 'fail');
    appendLog(`ERROR: ${e.message}`);
    return null;
  } finally {
    setBusy(false);
    updateActionButtons();
  }
}

async function runInstall() {
  if (state.busy || !canInstall()) return;
  const { host, adminPassword } = currentConnection();
  const profile = activeProfile();
  const device = state.device;
  if (!state.service || !state.service.summary || !state.service.summary.remoteReady) {
    const looked = await runService('Cek kesiapan remote', (args) => window.fiberfix.inspect(args));
    if (!looked || !looked.ok || !looked.service || !looked.service.summary || !looked.service.summary.remoteReady) {
      showNote(
        $('checkMsg'),
        'Patch ditahan. PPPoE harus sudah dapat IP, dan route, HTTPS, serta remote control harus aktif. Jalankan Siapkan Remote dulu.',
        'bad'
      );
      setStatus('Patch ditahan: akses remote belum siap.', 'fail');
      return;
    }
  }
  const ok = await askConfirm(
    'Pasang Patch FiberFix?',
    `Perangkat: ${device.model || '?'} / ${device.software || '?'}\nSerial: ${device.serial || '?'}\nProfil: ${profile.displayName}\n\n` +
      'Akses remote sudah siap. Aplikasi akan login admin, mengunggah bootstrap, dan ONU akan REBOOT otomatis (±1–2 menit). Setelah online kembali, hook final dipasang supaya pengaturan remote tidak hilang.' +
      (await wifiWarning()),
    'Pasang Patch'
  );
  if (!ok) return;
  state.checkOk = true;
  renderVerify(null);
  setBusy(true, 'Memasang patch…');
  appendLog('=== Mulai Pasang Patch ===');
  try {
    const res = await window.fiberfix.install({ host, adminPassword, profileId: profile.id });
    if (res.warnings && res.warnings.length) {
      showNote($('warningBox'), res.warnings.join('\n'), 'warn');
      $('verifyCard').classList.remove('hidden');
    }
    if (res.verify) renderVerify(res.verify, res.warnings);
    if (res.ok) {
      setStatus('Patch terpasang dan semua rule terverifikasi.', 'ok');
      showNote($('checkMsg'), 'Patch berhasil dipasang. Disarankan reboot ONU sekali untuk uji persistensi.', '');
      appendLog('=== Pemasangan selesai: SUKSES ===');
    } else {
      setStatus('Pemasangan gagal. Periksa log.', 'fail');
      showNote($('checkMsg'), `Pemasangan gagal: ${res.error || 'lihat log'}`, 'bad');
      appendLog('=== Pemasangan selesai: GAGAL ===');
    }
    if (res.warnings && res.warnings.length) {
      appendLog(`Peringatan cleanup: ${res.warnings.join(' | ')}`);
    }
  } catch (e) {
    setStatus('Pemasangan gagal.', 'fail');
    showNote($('checkMsg'), `Error: ${e.message}`, 'bad');
    appendLog(`ERROR: ${e.message}`);
  } finally {
    setBusy(false);
    updateActionButtons();
  }
}

async function runVerify() {
  if (state.busy || !canOperate()) return;
  const { host, adminPassword } = currentConnection();
  const profile = activeProfile();
  const ok = await askConfirm(
    'Verifikasi Rule?',
    `Verifikasi akan memasang ulang hook final lewat bootstrap sementara dan ONU akan REBOOT otomatis (±1–2 menit).\n\nProfil: ${profile.displayName}\nLanjutkan?` +
      (await wifiWarning()),
    'Verifikasi'
  );
  if (!ok) return;
  setBusy(true, 'Memverifikasi rule…');
  appendLog('=== Mulai Verifikasi Rule ===');
  try {
    const res = await window.fiberfix.verify({ host, adminPassword, profileId: profile.id });
    if (res.verify) renderVerify(res.verify, res.warnings);
    if (res.ok) {
      setStatus('Verifikasi selesai: semua rule OK.', 'ok');
      showNote($('checkMsg'), 'Semua rule firewall dan hook terverifikasi.', '');
    } else {
      setStatus('Verifikasi menemukan masalah.', 'fail');
      showNote($('checkMsg'), res.error || 'Ada rule yang belum sesuai. Lihat Hasil Verifikasi.', 'bad');
    }
  } catch (e) {
    setStatus('Verifikasi gagal.', 'fail');
    appendLog(`ERROR: ${e.message}`);
  } finally {
    setBusy(false);
    updateActionButtons();
  }
}

async function runRestart() {
  if (state.busy || !canOperate()) return;
  const { host, adminPassword } = currentConnection();
  const ok = await askConfirm(
    'Restart ONU?',
    `ONU di ${host} akan di-reboot lewat web admin.\nKoneksi internet & Wi-Fi akan terputus sementara (±1–2 menit).\n\nLanjutkan?` +
      (await wifiWarning()),
    'Restart'
  );
  if (!ok) return;
  setBusy(true, 'Mengirim perintah restart…');
  appendLog('=== Mulai Restart ONU ===');
  try {
    const res = await window.fiberfix.reboot({ host, adminPassword });
    if (res.ok) {
      setStatus('ONU berhasil di-restart dan sudah online kembali.', 'ok');
      showNote($('checkMsg'), 'Restart selesai. Web ONU sudah tersedia kembali.', '');
      appendLog('=== Restart ONU selesai: SUKSES ===');
    } else {
      setStatus('Restart ONU gagal.', 'fail');
      showNote($('checkMsg'), res.error || 'Restart gagal, lihat log.', 'bad');
      appendLog('=== Restart ONU: GAGAL ===');
    }
  } catch (e) {
    setStatus('Restart ONU gagal.', 'fail');
    appendLog(`ERROR: ${e.message}`);
  } finally {
    setBusy(false);
    updateActionButtons();
  }
}

async function runRollback() {
  if (state.busy || !canOperate()) return;
  const { host, adminPassword } = currentConnection();
  const profile = activeProfile();
  const ok = await askConfirm(
    'Rollback ke hook bawaan?',
    `Hook /fhconf/ppp/ip-up akan dikembalikan ke bawaan pabrik (${profile.displayName}) dan ONU akan REBOOT otomatis (±1–2 menit).\nRule firewall yang sudah terpasang akan hilang setelah reboot.\n\nLanjutkan?` +
      (await wifiWarning()),
    'Rollback'
  );
  if (!ok) return;
  setBusy(true, 'Melakukan rollback…');
  appendLog('=== Mulai Rollback ===');
  try {
    const res = await window.fiberfix.rollback({ host, adminPassword, profileId: profile.id });
    if (res.ok) {
      renderVerify(null);
      setStatus('Rollback selesai. Reboot ONU untuk reset rule.', 'ok');
      showNote($('checkMsg'), 'Hook bawaan sudah dikembalikan. Reboot ONU sekali agar rule lama bersih.', '');
    } else {
      setStatus('Rollback gagal.', 'fail');
      showNote($('checkMsg'), res.error || 'Rollback gagal, lihat log.', 'bad');
    }
  } catch (e) {
    setStatus('Rollback gagal.', 'fail');
    appendLog(`ERROR: ${e.message}`);
  } finally {
    setBusy(false);
    updateActionButtons();
  }
}

function renderUpdateButton() {
  const btn = $('btnUpdate');
  if (!btn) return;
  btn.classList.remove('available');
  btn.disabled = state.updateBusy;
  if (state.updateBusy) {
    btn.textContent = 'Mengupdate…';
  } else if (state.updateInfo && state.updateInfo.hasUpdate) {
    btn.textContent = `Update v${state.updateInfo.latestVersion}`;
    btn.classList.add('available');
  } else {
    btn.textContent = 'Cek Update';
  }
}

async function checkUpdate(manual = false) {
  if (state.updateBusy) return;
  const btn = $('btnUpdate');
  if (btn) {
    btn.disabled = true;
    btn.textContent = 'Cek Update…';
  }
  try {
    const info = await window.fiberfix.updateCheck();
    state.updateInfo = info;
    if (!info.ok) {
      if (manual) appendLog(`Cek update gagal: ${info.error || 'tidak diketahui'}`);
      else appendLog('Cek update otomatis gagal (offline/rate limit).');
    } else if (info.hasUpdate) {
      appendLog(`Update tersedia: v${info.latestVersion} (terpasang v${info.currentVersion}). Klik tombol Update di kanan atas.`);
      if (manual) showNote($('checkMsg'), `Update v${info.latestVersion} tersedia. Klik Update di kanan atas untuk memasang otomatis.`, '');
    } else if (manual) {
      appendLog(`Aplikasi sudah versi terbaru (v${info.currentVersion}).`);
      showNote($('checkMsg'), `Aplikasi sudah versi terbaru (v${info.currentVersion}).`, '');
    }
  } catch (e) {
    if (manual) appendLog(`Cek update gagal: ${e.message}`);
  } finally {
    renderUpdateButton();
  }
}

async function runUpdate() {
  if (state.updateBusy) return;
  if (!state.updateInfo || !state.updateInfo.hasUpdate) {
    await checkUpdate(true);
    if (!state.updateInfo || !state.updateInfo.hasUpdate) return;
  }
  const info = state.updateInfo;
  if (!info.canInstall) {
    showNote($('checkMsg'), 'Update otomatis saat ini hanya untuk macOS.', 'warn');
    return;
  }
  const ok = await askConfirm(
    `Update ke v${info.latestVersion}?`,
    `Aplikasi akan mengunduh update, memverifikasi SHA-256, lalu menutup dan membuka ulang dirinya dengan versi baru.\n\nUkuran: ${info.asset ? Math.round((info.asset.size || 0) / 1048576) + ' MB' : '-'}.\nSambungan internet ONU tidak terganggu.`,
    'Update Sekarang'
  );
  if (!ok) return;
  state.updateBusy = true;
  state.lastUpdateLog = 0;
  renderUpdateButton();
  appendLog(`=== Mulai update ke v${info.latestVersion} ===`);
  try {
    const res = await window.fiberfix.updateInstall();
    if (res && res.ok) {
      appendLog(`Update v${res.latestVersion} siap dipasang di ${res.targetApp}. Aplikasi akan dibuka ulang otomatis.`);
      setStatus('Update terpasang. Membuka ulang aplikasi…', 'ok');
    } else {
      appendLog(`Update gagal: ${(res && res.error) || 'lihat log'}`);
      setStatus('Update gagal.', 'fail');
      showNote($('checkMsg'), `Update gagal: ${(res && res.error) || 'lihat log'}`, 'bad');
    }
  } catch (e) {
    appendLog(`ERROR update: ${e.message}`);
    setStatus('Update gagal.', 'fail');
  } finally {
    state.updateBusy = false;
    renderUpdateButton();
  }
}

async function init() {
  window.fiberfix.onLog((msg) => appendLog(msg));
  window.fiberfix.onUpdateProgress((p) => {
    if (!p) return;
    if (p.phase === 'download') {
      const now = Date.now();
      if (now - state.lastUpdateLog > 1500 || p.percent === 100) {
        state.lastUpdateLog = now;
        appendLog(`Mengunduh update… ${p.percent || 0}%`);
      }
    } else if (p.phase === 'verify') appendLog('Memverifikasi checksum SHA-256…');
    else if (p.phase === 'extract') appendLog('Mengekstrak aplikasi baru…');
  });
  window.fiberfix.onProgress((p) => {
    if (!p) return;
    if (p.status === 'running') setStatus(`${p.detail || p.step}…`, 'busy');
    else if (p.status === 'ok') setStatus(p.detail || 'OK', 'ok');
    else if (p.status === 'fail') setStatus(p.detail || 'Gagal', 'fail');
  });

  $('btnCheck').addEventListener('click', runCheck);
  $('btnUpdate').addEventListener('click', runUpdate);
  $('btnInstall').addEventListener('click', runInstall);
  $('btnVerify').addEventListener('click', runVerify);
  $('btnRestart').addEventListener('click', runRestart);
  $('btnRollback').addEventListener('click', runRollback);
  $('ssidIndex').addEventListener('change', fillSsidSelection);
  $('btnInspect').addEventListener('click', () => runService('Cek WAN', (args) => window.fiberfix.inspect(args)));
  $('btnAddWan').addEventListener('click', () => openWanModal('add', null));
  $('wanModalCancel').addEventListener('click', closeWanModal);
  $('wanModalSave').addEventListener('click', submitWanModal);
  $('btnTestWan').addEventListener('click', runTestWan);
  $('btnRemote').addEventListener('click', async () => {
    const ok = await askConfirm('Siapkan akses remote?', 'Default route diarahkan ke WAN PPPoE yang sedang dapat IP, lalu HTTPS dan remote control diaktifkan. Tidak me-reboot ONU.', 'Siapkan');
    if (!ok) return;
    await runService('Siapkan Remote', (args) => window.fiberfix.remote(args));
  });
  $('btnSsid').addEventListener('click', async () => {
    const ssid = $('ssidInput').value.trim();
    const wifiPassword = $('ssidPass').value;
    const ssidIndex = Number($('ssidIndex').value || 1);
    if (!ssid || wifiPassword.length < 8) {
      showNote($('checkMsg'), `Isi nama SSID ${ssidIndex} dan password Wi-Fi (8–63).`, 'bad');
      return;
    }
    const ok = await askConfirm(
      'Ubah SSID?',
      `SSID ${ssidIndex} menjadi "${ssid}". Wi-Fi bisa putus sebentar.` +
        (await wifiWarning()) +
        '\nSetelah SSID diganti, sambungkan ke SSID baru dengan password baru untuk melanjutkan.',
      'Set SSID'
    );
    if (!ok) return;
    await runService('Set SSID', (args) => window.fiberfix.ssid({ ...args, ssid, wifiPassword, ssidIndex }));
  });
  $('btnField').addEventListener('click', async () => {
    const ssid = $('ssidInput').value.trim();
    if (ssid && $('ssidPass').value.length < 8) {
      showNote($('checkMsg'), 'SSID diisi, tetapi password Wi-Fi belum 8–63 karakter.', 'bad');
      return;
    }
    const ok = await askConfirm(
      'Siapkan lalu pasang patch?',
      'Pastikan WAN PPPoE sudah ada dan dapat IP. Route, HTTPS, dan remote control diaktifkan. ONU REBOOT saat patch dipasang, baru SSID diubah terakhir.' +
        (await wifiWarning()),
      'Lanjutkan'
    );
    if (!ok) return;
    const res = await runService('Siapkan & Patch', (args) => window.fiberfix.field({
      ...args,
      ssid,
      wifiPassword: $('ssidPass').value,
      ssidIndex: Number($('ssidIndex').value || 1),
      patch: true,
    }));
    if (res && res.patch && res.patch.verify) renderVerify(res.patch.verify, res.patch.warnings);
  });
  $('btnDefaultPass').addEventListener('click', () => {
    const p = activeProfile();
    if (p && p.defaultAdminPassword) {
      $('passInput').value = p.defaultAdminPassword;
      showNote($('checkMsg'), `Password default ${p.displayName} diisi.`, '');
    }
  });
  $('passInput').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') runCheck();
  });
  $('hostInput').addEventListener('keydown', (e) => {
    if (e.key === 'Enter') runCheck();
  });
  $('btnCopyLog').addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText($('logBox').textContent);
      setStatus('Log disalin ke clipboard.', 'ok');
    } catch (_) {
      setStatus('Gagal menyalin log.', 'fail');
    }
  });
  $('btnClearLog').addEventListener('click', () => {
    $('logBox').textContent = '';
  });
  $('modalCancel').addEventListener('click', () => {
    if (state.modalResolve) state.modalResolve(false);
  });
  $('modalOk').addEventListener('click', () => {
    if (state.modalResolve) state.modalResolve(true);
  });
  window.addEventListener('keydown', (e) => {
    if (e.key !== 'Escape') return;
    if (state.modalResolve) state.modalResolve(false);
    else if (!$('wanModal').classList.contains('hidden')) closeWanModal();
  });

  try {
    const info = await window.fiberfix.info();
    $('versionBadge').textContent = `v${info.version}`;
    state.profiles = await window.fiberfix.profiles();
    if (state.profiles.length) {
      state.profileId = state.profiles[0].id;
      $('passInput').value = state.profiles[0].defaultAdminPassword || '';
      updateProfileBadge();
      appendLog(`FiberFix Desktop v${info.version} siap. Profil tersedia: ${state.profiles.map((p) => p.displayName).join(', ')}`);
      appendLog('Hubungkan laptop ke LAN/Wi-Fi ONU, pastikan password admin benar, lalu klik Cek Modem.');
    } else {
      appendLog('Tidak ada profil build yang ditemukan.');
    }
  } catch (e) {
    appendLog(`ERROR inisialisasi: ${e.message}`);
  }
  updateActionButtons();
  renderUpdateButton();
  refreshConnectionInfo();
  setInterval(refreshConnectionInfo, 5000);
  $('hostInput').addEventListener('change', refreshConnectionInfo);
  setTimeout(() => checkUpdate(false), 1200);
}

document.addEventListener('DOMContentLoaded', init);
