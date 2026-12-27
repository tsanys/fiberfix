'use strict';

const http = require('http');
const net = require('net');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const zlib = require('zlib');
const provision = require('./provision');

// ---------------------------------------------------------------------------
// Utilities
// ---------------------------------------------------------------------------

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function md5File(file) {
  return crypto.createHash('md5').update(fs.readFileSync(file)).digest('hex');
}

function stripHtml(s) {
  return String(s || '')
    .replace(/<script[\s\S]*?<\/script>/gi, '')
    .replace(/<[^>]+>/g, '')
    .replace(/&nbsp;/gi, ' ')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&quot;/gi, '"')
    .replace(/&#39;/gi, "'")
    .replace(/\r/g, '')
    .replace(/[ \t]+/g, ' ')
    .trim();
}

function cellValue(html, id) {
  const re = new RegExp(
    `id=["']${id}["'][^>]*>[\\s\\S]*?<\\/td>\\s*<td[^>]*>([\\s\\S]*?)<\\/td>`,
    'i'
  );
  const m = html.match(re);
  return m ? stripHtml(m[1]) : '';
}

function parseToken(html) {
  const m = String(html || '').match(/var\s+token\s*=\s*["']?([A-Za-z0-9_-]+)/);
  return m ? m[1] : '';
}

function parseLoginError(html) {
  const m = String(html || '').match(/var\s+login_error\s*=\s*['"]([^'"]*)['"]/);
  return m ? m[1] : '';
}

const LOGIN_ERRORS = {
  '1': 'Nama pengguna atau password admin salah.',
  '2': 'Akun admin tidak tersedia.',
  '3': 'Terjadi kesalahan di server ONU.',
  '4': 'Gagal logout dari sesi sebelumnya.',
  '5': 'Masih ada pengguna yang login.',
  '6': 'Login dikunci karena 3 kali percobaan gagal. Tunggu beberapa menit.',
  '7': 'IP ini tidak diizinkan login.',
  '8': 'Sesi admin masih aktif di browser/perangkat lain. Logout dulu atau tunggu ±5 menit, lalu coba lagi.',
  '9': 'Error login umum.',
};

function loginErrorText(code) {
  if (!code) return 'Login gagal (tanpa kode error).';
  return LOGIN_ERRORS[code] || `Login gagal (kode ${code}).`;
}

// ---------------------------------------------------------------------------
// Profile / resource loading
// ---------------------------------------------------------------------------

function resolveResourceDirs(appRoot) {
  const candidates = [];
  if (process.resourcesPath) {
    candidates.push({
      profiles: path.join(process.resourcesPath, 'profiles'),
      hooks: path.join(process.resourcesPath, 'hooks'),
    });
  }
  candidates.push({
    profiles: path.join(appRoot, '..', 'profiles'),
    hooks: path.join(appRoot, '..', 'hooks'),
  });
  candidates.push({
    profiles: path.join(appRoot, 'resources', 'profiles'),
    hooks: path.join(appRoot, 'resources'),
  });
  for (const c of candidates) {
    if (fs.existsSync(c.profiles) && fs.existsSync(c.hooks)) return c;
  }
  throw new Error('Folder profiles/hooks FiberFix tidak ditemukan.');
}

function loadProfiles(appRoot) {
  const dirs = resolveResourceDirs(appRoot);
  const profiles = [];
  for (const name of fs.readdirSync(dirs.profiles)) {
    if (!name.endsWith('.json')) continue;
    const p = JSON.parse(fs.readFileSync(path.join(dirs.profiles, name), 'utf8'));
    p._dir = dirs;
    profiles.push(p);
  }
  return profiles;
}

function findProfile(profiles, profileId) {
  if (profileId) {
    const found = profiles.find((p) => p.id === profileId);
    if (!found) throw new Error(`Profil ${profileId} tidak ditemukan.`);
    return found;
  }
  if (!profiles.length) throw new Error('Tidak ada profil build yang didukung.');
  return profiles[0];
}

function hookPathFor(profile) {
  return path.join(profile._dir.hooks, profile.hookFile);
}

function factoryHookPathFor(profile) {
  return path.join(profile._dir.hooks, profile.factoryHookFile || profile.hookFile);
}

function matchProfile(profiles, device) {
  const model = String(device.model || '').toLowerCase();
  const sw = String(device.software || '').toLowerCase();
  const hay = `${model} ${sw}`;
  for (const p of profiles) {
    const models = (p.models || []).map((x) => String(x).toLowerCase());
    const patterns = (p.softwarePatterns || []).map((x) => String(x).toLowerCase());
    const modelOk = model && models.some((m) => model.includes(m) || m.includes(model));
    const swOk = patterns.some((pat) => hay.includes(pat));
    if (modelOk && (swOk || !patterns.length)) return p;
    if (swOk) return p;
  }
  return null;
}

// ---------------------------------------------------------------------------
// Config-restore upload (tar.gz + raw CRC32 trailer)
// ---------------------------------------------------------------------------

/** Raw CRC32 table algorithm used by libtr069_config_handler.cal_crc_value()
 *  (init 0xffffffff, no final XOR). */
function rawCrc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i];
    for (let k = 0; k < 8; k++) {
      c = (c >>> 1) ^ (c & 1 ? 0xedb88320 : 0);
    }
  }
  return c >>> 0;
}

function tarHeader(name, size, mode) {
  const h = Buffer.alloc(512, 0);
  h.write(name.slice(0, 100), 0, 'utf8');
  h.write(mode.toString(8).padStart(7, '0') + '\0', 100, 'ascii');
  h.write('0000000\0', 108, 'ascii'); // uid
  h.write('0000000\0', 116, 'ascii'); // gid
  h.write(size.toString(8).padStart(11, '0') + '\0', 124, 'ascii');
  h.write('00000000000\0', 136, 'ascii'); // mtime
  h.write('        ', 148, 'ascii'); // checksum placeholder
  h.write('0', 156, 'ascii'); // regular file
  h.write('ustar\0', 257, 'ascii');
  h.write('00', 263, 'ascii');
  h.write('root', 265, 'ascii');
  h.write('root', 297, 'ascii');
  let sum = 0;
  for (let i = 0; i < 512; i++) sum += h[i];
  h.write(sum.toString(8).padStart(6, '0') + '\0 ', 148, 'ascii');
  return h;
}

function makeTarGz(files) {
  const chunks = [];
  for (const f of files) {
    const data = Buffer.isBuffer(f.content) ? f.content : Buffer.from(String(f.content), 'utf8');
    chunks.push(tarHeader(f.name, data.length, f.mode || 0o644));
    chunks.push(data);
    const pad = (512 - (data.length % 512)) % 512;
    if (pad) chunks.push(Buffer.alloc(pad, 0));
  }
  chunks.push(Buffer.alloc(1024, 0));
  return zlib.gzipSync(Buffer.concat(chunks), { level: 9 });
}

function makeConfigUpload(files) {
  const gz = makeTarGz(files);
  const crc = rawCrc32(gz);
  const trailer = Buffer.alloc(4);
  trailer.writeUInt32LE(crc >>> 0, 0);
  return { data: Buffer.concat([gz, trailer]), crc, gzLength: gz.length };
}

function buildDebugHook(finalHook, profile) {
  const bs = profile.bootstrap || {};
  const port = bs.debugPort || 27;
  const iface = bs.debugIface || 'br+';
  const marker = bs.markerFile || 'root_debug';
  const block = `
# --- FiberFix temporary bootstrap debug (removed after install) ---
if [ -f /fhconf/${marker} ]; then
    iptables -C INPUT -i ${iface} -p tcp --dport ${port} -j ACCEPT 2>/dev/null || \\
        iptables -I INPUT -i ${iface} -p tcp --dport ${port} -j ACCEPT
    if ! pidof telnetd >/dev/null 2>&1; then
        /bin/busybox telnetd -p ${port} -l /bin/sh >/dev/null 2>&1 &
    fi
fi
`;
  const lines = String(finalHook).replace(/\r\n/g, '\n').split('\n');
  const idx = lines.findIndex((l) => l.startsWith('export PATH'));
  const pos = idx >= 0 ? idx + 1 : 1;
  return lines.slice(0, pos).join('\n') + '\n' + block + lines.slice(pos).join('\n');
}

// ---------------------------------------------------------------------------
// Raw HTTP request (tolerant of malformed response lines from cfg_upload)
// ---------------------------------------------------------------------------

function rawHttpRequest({ host, port, method, reqPath, headers, body, timeout = 15000 }) {
  return new Promise((resolve, reject) => {
    const payload = Buffer.isBuffer(body) ? body : body ? Buffer.from(String(body), 'utf8') : Buffer.alloc(0);
    const h = {
      Host: host,
      'User-Agent': 'FiberFix-Desktop/0.1',
      Connection: 'close',
      'Content-Length': payload.length,
      ...headers,
    };
    const lines = [`${method} ${reqPath} HTTP/1.1`];
    for (const [k, v] of Object.entries(h)) lines.push(`${k}: ${v}`);
    const head = Buffer.from(lines.join('\r\n') + '\r\n\r\n', 'utf8');
    const sock = net.createConnection({ host, port });
    const chunks = [];
    let done = false;
    const finish = (err, val) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      try {
        sock.destroy();
      } catch (_) {
        /* ignore */
      }
      if (err) reject(err);
      else resolve(val);
    };
    const timer = setTimeout(() => finish(new Error('Upload timeout.')), timeout);
    sock.on('connect', () => {
      sock.write(head);
      if (payload.length) sock.write(payload);
    });
    sock.on('data', (c) => chunks.push(c));
    sock.on('end', () => {
      const raw = Buffer.concat(chunks).toString('latin1');
      const statusMatch = raw.match(/^HTTP\/\d\.\d\s+(\d{3})/i);
      const status = statusMatch ? parseInt(statusMatch[1], 10) : 200;
      // Split headers/body tolerantly (some firmware replies use malformed CRLF).
      let bodyText = raw;
      const sep = raw.indexOf('\r\n\r\n');
      const sep2 = raw.indexOf('\n\n');
      if (sep >= 0) bodyText = raw.slice(sep + 4);
      else if (sep2 >= 0) bodyText = raw.slice(sep2 + 2);
      finish(null, { status, body: bodyText, raw });
    });
    sock.on('error', (err) => finish(err));
    sock.on('close', () => {
      if (!done) {
        const raw = Buffer.concat(chunks).toString('latin1');
        if (!raw) return finish(new Error('Koneksi ditutup tanpa respon upload.'));
        const statusMatch = raw.match(/^HTTP\/\d\.\d\s+(\d{3})/i);
        finish(null, {
          status: statusMatch ? parseInt(statusMatch[1], 10) : 200,
          body: raw,
          raw,
        });
      }
    });
  });
}

// ---------------------------------------------------------------------------
// HTTP client for the ONU web UI
// ---------------------------------------------------------------------------

class OnuWeb {
  constructor(host, port = 80) {
    this.host = host;
    this.port = port;
    this.cookies = new Map();
    this.loggedIn = false;
  }

  cookieHeader() {
    return [...this.cookies.entries()].map(([k, v]) => `${k}=${v}`).join('; ');
  }

  request(method, reqPath, opts = {}) {
    const { body = null, headers = {}, timeout = 8000 } = opts;
    return new Promise((resolve, reject) => {
      const h = {
        'User-Agent': 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36',
        Accept: '*/*',
        Connection: 'close',
        ...headers,
      };
      if (this.cookies.size) h.Cookie = this.cookieHeader();
      let payload = null;
      if (body !== null && body !== undefined) {
        payload = Buffer.isBuffer(body) ? body : Buffer.from(String(body), 'utf8');
        if (!h['Content-Length']) h['Content-Length'] = payload.length;
      }
      const req = http.request(
        {
          host: this.host,
          port: this.port,
          path: reqPath,
          method,
          headers: h,
          timeout,
        },
        (res) => {
          const chunks = [];
          res.on('data', (c) => chunks.push(c));
          res.on('end', () => {
            const setCookies = res.headers['set-cookie'] || [];
            for (const sc of setCookies) {
              const m = String(sc).match(/^\s*([^=]+)=([^;]*)/);
              if (m) this.cookies.set(m[1], m[2]);
            }
            const text = Buffer.concat(chunks).toString('utf8');
            const loc = res.headers.location || '';
            resolve({
              status: res.statusCode,
              headers: res.headers,
              location: loc,
              body: text,
            });
          });
        }
      );
      req.on('timeout', () => {
        req.destroy(new Error('Koneksi ke ONU timeout.'));
      });
      req.on('error', (err) => {
        if (err && err.code === 'ECONNREFUSED') {
          reject(new Error(`Tidak bisa terhubung ke http://${this.host}:${this.port} (koneksi ditolak). Pastikan perangkat terhubung ke LAN/Wi-Fi ONU.`));
        } else if (err && err.code === 'EHOSTUNREACH') {
          reject(new Error(`Host ${this.host} tidak bisa dijangkau. Periksa kabel LAN / Wi-Fi ONU.`));
        } else {
          reject(new Error(`Gagal menghubungi ONU: ${err.message}`));
        }
      });
      if (payload) req.write(payload);
      req.end();
    });
  }

  get(reqPath, opts = {}) {
    return this.request('GET', reqPath, opts);
  }

  postForm(reqPath, fields, referer) {
    const body = new URLSearchParams(fields).toString();
    const headers = {
      'Content-Type': 'application/x-www-form-urlencoded',
      Referer: referer || `http://${this.host}/`,
    };
    return this.request('POST', reqPath, { body, headers });
  }

  rawGet(reqPath, referer, extraHeaders = {}) {
    const headers = {
      Referer: referer || `http://${this.host}/`,
      ...extraHeaders,
    };
    if (this.cookies.size) headers.Cookie = this.cookieHeader();
    return rawHttpRequest({
      host: this.host,
      port: this.port,
      method: 'GET',
      reqPath,
      headers,
      body: null,
      timeout: 12000,
    }).then((res) => ({ status: res.status || 200, body: res.body || '', raw: res.raw || '' }));
  }

  rawPost(reqPath, body, referer, extraHeaders = {}) {
    const payload = Buffer.isBuffer(body) ? body : Buffer.from(String(body || ''), 'utf8');
    const headers = {
      'Content-Type': 'application/x-www-form-urlencoded',
      Referer: referer || `http://${this.host}/`,
      ...extraHeaders,
    };
    if (this.cookies.size) headers.Cookie = this.cookieHeader();
    return rawHttpRequest({
      host: this.host,
      port: this.port,
      method: 'POST',
      reqPath,
      headers,
      body: payload,
      timeout: 15000,
    }).then((res) => {
      const setCookie = String(res.raw || '').match(/^set-cookie:\s*([^\r\n]+)/im);
      if (setCookie) {
        const m = setCookie[1].match(/^\s*([^=]+)=([^;]*)/);
        if (m) this.cookies.set(m[1], m[2]);
      }
      return { status: res.status || 200, body: res.body || '', raw: res.raw || '' };
    });
  }

  async login(user, password) {
    const pre = await this.get('/login_inter.asp', { timeout: 6000 });
    if (pre.status !== 200) {
      throw new Error(`Halaman login ONU tidak bisa dibuka (HTTP ${pre.status}).`);
    }
    const res = await this.postForm(
      '/goform/webLogin',
      { User: user, Passwd: password },
      `http://${this.host}/login_inter.asp`
    );
    if (res.status === 302 && /tomenu\.html/.test(res.location) && this.cookies.has('fhstamp')) {
      this.loggedIn = true;
      return { ok: true };
    }
    let errCode = '';
    try {
      const page = await this.get('/login_inter.asp');
      errCode = parseLoginError(page.body);
    } catch (_) {
      /* ignore */
    }
    const e = new Error(loginErrorText(errCode));
    e.code = errCode === '8' ? 'USER_IN_USE' : 'LOGIN_FAILED';
    e.loginError = errCode;
    throw e;
  }

  async getPage(reqPath, referer) {
    const res = await this.get(reqPath, {
      headers: { Referer: referer || `http://${this.host}/tomenu.html` },
    });
    if (res.status === 302) {
      const target = res.location || '';
      if (/return2login\.asp/i.test(target)) {
        const e = new Error('Sesi admin ditolak/timeout oleh ONU. Coba login ulang.');
        e.code = 'SESSION_DENIED';
        throw e;
      }
      const e = new Error(`Halaman ${reqPath} diarahkan ke ${target}`);
      e.code = 'REDIRECT';
      throw e;
    }
    return res;
  }

  async logout() {
    if (!this.loggedIn && !this.cookies.has('fhstamp')) return;
    try {
      await this.get('/goform/webLogout', {
        headers: { Referer: `http://${this.host}/tomenu.html` },
        timeout: 4000,
      });
    } catch (_) {
      /* best effort */
    }
    this.cookies.clear();
    this.loggedIn = false;
  }

  async uploadConfig(uploadData, filename, profile, refererPath) {
    const info = await this.getPage('/state/deviceInfor.asp');
    const token = parseToken(info.body);
    if (!token) throw new Error('Token CSRF tidak ditemukan di halaman ONU.');
    const bs = profile.bootstrap || {};
    const field = bs.configUploadField || 'userfile';
    const boundary = `----FiberFixBoundary${crypto.randomBytes(8).toString('hex')}`;
    const head = Buffer.from(
      `--${boundary}\r\nContent-Disposition: form-data; name="${field}"; filename="${filename}"\r\nContent-Type: application/octet-stream\r\n\r\n`,
      'utf8'
    );
    const tail = Buffer.from(`\r\n--${boundary}--\r\n`, 'utf8');
    const body = Buffer.concat([head, uploadData, tail]);
    const headers = {
      'Content-Type': `multipart/form-data; boundary=${boundary}`,
      Referer: `http://${this.host}${refererPath || bs.configReferer || '/management/cfg_updown.asp'}`,
      'x-csrftoken': token,
    };
    if (this.cookies.size) headers.Cookie = this.cookieHeader();
    return rawHttpRequest({
      host: this.host,
      port: this.port,
      method: 'POST',
      reqPath: bs.configUploadPath || '/goform/cfg_upload',
      headers,
      body,
      timeout: 20000,
    });
  }
}

// ---------------------------------------------------------------------------
// TCP / telnet / root shell
// ---------------------------------------------------------------------------

async function portOpen(host, port, timeout = 1200) {
  return new Promise((resolve) => {
    const sock = net.createConnection({ host, port });
    let done = false;
    const finish = (v) => {
      if (done) return;
      done = true;
      try {
        sock.destroy();
      } catch (_) {
        /* ignore */
      }
      resolve(v);
    };
    sock.setTimeout(timeout, () => finish(false));
    sock.on('connect', () => finish(true));
    sock.on('error', () => finish(false));
  });
}

async function waitPort(host, port, wantOpen, timeoutMs = 8000, onTick) {
  const start = Date.now();
  let lastTick = 0;
  while (Date.now() - start < timeoutMs) {
    const isOpen = await portOpen(host, port, 900);
    if (isOpen === wantOpen) return true;
    if (onTick && Date.now() - lastTick > 8000) {
      lastTick = Date.now();
      onTick(Math.floor((Date.now() - start) / 1000));
    }
    await sleep(500);
  }
  return false;
}

class TelnetClient {
  constructor(host, port, connectTimeout = 5000) {
    this.host = host;
    this.port = port;
    this.connectTimeout = connectTimeout;
    this.socket = null;
    this.buffer = '';
    this.cursor = 0;
    this.closed = false;
    this.waiters = [];
  }

  connect() {
    return new Promise((resolve, reject) => {
      const sock = net.createConnection({ host: this.host, port: this.port });
      this.socket = sock;
      let settled = false;
      const timer = setTimeout(() => {
        if (!settled) {
          settled = true;
          sock.destroy();
          reject(new Error(`Timeout koneksi ${this.host}:${this.port}`));
        }
      }, this.connectTimeout);
      sock.setNoDelay(true);
      sock.on('connect', () => {
        if (!settled) {
          settled = true;
          clearTimeout(timer);
          resolve();
        }
      });
      sock.on('data', (chunk) => {
        this.buffer += chunk.toString('latin1');
        this._notify();
      });
      sock.on('close', () => {
        this.closed = true;
        this._notify();
      });
      sock.on('error', (err) => {
        if (!settled) {
          settled = true;
          clearTimeout(timer);
          reject(new Error(`Koneksi ${this.host}:${this.port} gagal: ${err.message}`));
        }
      });
    });
  }

  _notify() {
    // Keep waiters registered until they resolve/reject; a waiter may need
    // multiple data chunks (e.g. marker line split across TCP packets).
    for (const w of [...this.waiters]) w();
  }

  _take(re, fromIndex) {
    const slice = this.buffer.slice(fromIndex);
    const m = slice.match(re);
    if (!m) return null;
    const idx = fromIndex + m.index;
    const end = idx + m[0].length;
    const before = this.buffer.slice(fromIndex, idx);
    return { idx, end, before, text: m[0] };
  }

  waitFor(pattern, timeoutMs = 6000, opts = {}) {
    const regexes = Array.isArray(pattern) ? pattern : [pattern];
    const from = opts.from !== undefined ? opts.from : this.cursor;
    return new Promise((resolve, reject) => {
      let done = false;
      const finish = (fn, val) => {
        if (done) return;
        done = true;
        clearTimeout(timer);
        const i = this.waiters.indexOf(check);
        if (i >= 0) this.waiters.splice(i, 1);
        fn(val);
      };
      const check = () => {
        for (const re of regexes) {
          const m = this._take(re, from);
          if (m) {
            this.cursor = m.end;
            finish(resolve, { ...m, buffer: this.buffer });
            return;
          }
        }
        if (this.closed) finish(reject, new Error('Koneksi ditutup oleh ONU.'));
      };
      const timer = setTimeout(() => {
        const tail = this.buffer.slice(Math.max(from, this.buffer.length - 400));
        finish(reject, new Error(`Timeout menunggu respon root shell. Output: ${tail.trim().slice(-200)}`));
      }, timeoutMs);
      this.waiters.push(check);
      check();
    });
  }

  /** Wait for an exact marker token on its own output line (not the echoed command). */
  waitForToken(token, fromIndex, timeoutMs = 8000) {
    const from = fromIndex !== undefined ? fromIndex : this.cursor;
    return new Promise((resolve, reject) => {
      let done = false;
      const finish = (fn, val) => {
        if (done) return;
        done = true;
        clearTimeout(timer);
        const i = this.waiters.indexOf(check);
        if (i >= 0) this.waiters.splice(i, 1);
        fn(val);
      };
      const check = () => {
        let idx = this.buffer.indexOf(token, from);
        while (idx >= 0) {
          const lineStart = this.buffer.lastIndexOf('\n', idx - 1) + 1;
          const prefix = this.buffer.slice(lineStart, idx);
          const echoed = /echo\s+$/.test(prefix);
          const nl = this.buffer.indexOf('\n', idx + token.length);
          if (!echoed && nl >= 0) {
            // Include anything on the same line before the token (some commands
            // do not print a trailing newline, e.g. hexdump custom format).
            const before = this.buffer.slice(from, idx);
            const end = nl + 1;
            this.cursor = end;
            finish(resolve, { before, text: this.buffer.slice(lineStart, end), idx, end });
            return;
          }
          idx = this.buffer.indexOf(token, idx + token.length);
        }
        if (this.closed) finish(reject, new Error('Koneksi ditutup oleh ONU.'));
      };
      const timer = setTimeout(() => {
        const tail = this.buffer.slice(Math.max(from, this.buffer.length - 400));
        const found = this.buffer.indexOf(token, from);
        finish(
          reject,
          new Error(
            `Timeout menunggu respon root shell. token=${token} from=${from} len=${this.buffer.length} found=${found} Output: ${tail.trim().slice(-220)}`
          )
        );
      }, timeoutMs);
      this.waiters.push(check);
      check();
    });
  }

  writeRaw(data) {
    if (!this.socket || this.closed) throw new Error('Koneksi root shell sudah tertutup.');
    this.socket.write(data);
  }

  writeLine(line) {
    this.writeRaw(`${line}\n`);
  }

  destroy() {
    try {
      if (this.socket) this.socket.destroy();
    } catch (_) {
      /* ignore */
    }
    this.closed = true;
  }
}

class RootShell {
  constructor(client) {
    this.client = client;
    this.counter = 0;
  }

  static async open(host, port) {
    const client = new TelnetClient(host, port, 6000);
    await client.connect();
    try {
      await client.waitFor(/[#\$]\s*$/, 8000);
    } catch (_) {
      client.writeRaw('\n');
      await client.waitFor(/[#\$]\s*$/, 6000);
    }
    const shell = new RootShell(client);
    client.writeLine('stty -echo 2>/dev/null');
    await sleep(450);
    client.cursor = client.buffer.length;
    await shell.exec('echo __FF_READY__', 5000);
    return shell;
  }

  async exec(cmd, timeoutMs = 8000) {
    const marker = `__FF_${++this.counter}_${Date.now()}__`;
    const start = this.client.buffer.length;
    this.client.writeRaw(`${cmd}\necho ${marker}\n`);
    const res = await this.client.waitForToken(marker, start, timeoutMs);
    return res.before
      .replace(/\r/g, '')
      .split('\n')
      .filter((l) => !/^__FF_(READY|\d+_\d+__)/.test(l.trim()))
      .map((l) => l.replace(/^.*?[~\/]\s*#\s*/, ''))
      .join('\n')
      .trim();
  }

  async execRaw(raw, timeoutMs = 8000) {
    const marker = `__FF_${++this.counter}_${Date.now()}__`;
    const start = this.client.buffer.length;
    this.client.writeRaw(`${raw}\necho ${marker}\n`);
    const res = await this.client.waitForToken(marker, start, timeoutMs);
    return res.before.replace(/\r/g, '').trim();
  }

  async uploadFile(remotePath, content, timeoutMs = 10000) {
    const delim = `FF_EOF_${Date.now()}`;
    const clean = String(content).replace(/\r\n/g, '\n');
    if (clean.includes(delim)) throw new Error('Delimiter upload bentrok.');
    const script = `cat > ${remotePath} <<'${delim}'\n${clean}${clean.endsWith('\n') ? '' : '\n'}${delim}`;
    return this.execRaw(script, timeoutMs);
  }

  close() {
    this.client.destroy();
  }
}

// ---------------------------------------------------------------------------
// Verification parsing
// ---------------------------------------------------------------------------

function parseVerifyOutputs(out, profile) {
  const hookMd5Out = out.hookMd5 || '';
  const hookMd5Match = hookMd5Out.match(/\b([a-f0-9]{32})\b/i);
  const hookMd5 = hookMd5Match ? hookMd5Match[1].toLowerCase() : '';
  const hookOk = hookMd5 === String(profile.hookMd5 || '').toLowerCase();

  const lac = out.localAccessCtrl || '';
  const webAniEnable = (lac.match(/web_ani_enable\s*=\s*(\d+)/) || [])[1];
  const webPort = (lac.match(/web_service_port\s*=\s*(\d+)/) || [])[1] || '80';

  const webAni = out.webAni || '';
  const hasWebAccept = (port) =>
    new RegExp(`--dport\\s+${port}\\b[^\\n]*-j\\s+ACCEPT`).test(webAni);
  const webAniExpected = webAniEnable === '1' || webAniEnable === undefined;
  const webAniOk = !webAniExpected || (hasWebAccept(webPort) && hasWebAccept('443'));

  const wanAcl = out.wanAcl || '';
  const aclHdr = String(out.aclHeader || '')
    .trim()
    .split(/\s+/)
    .map((x) => parseInt(x, 10));
  const aclCtl = Number.isFinite(aclHdr[0]) ? aclHdr[0] : 0;
  const aclActive = aclCtl === 1;
  const wanAclOk = /input_ext_ds_acl/.test(wanAcl) && (!aclActive || /-j\s+DROP/.test(wanAcl));

  const tr069 = out.tr069 || '';
  const ifaceRaw = (out.tr069Iface || '').replace(/\0/g, '').trim();
  const ifaceMatch = ifaceRaw.match(/tr069_wan\s*=\s*([A-Za-z0-9_.-]+)/);
  const iface = ifaceMatch ? ifaceMatch[1] : 'ppp0';
  const trPort = String((profile.verify && profile.verify.tr069Port) || 7547);
  const tr069Ok = new RegExp(
    `-i\\s+${iface.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}\\b[^\\n]*--dport\\s+${trPort}\\b[^\\n]*-j\\s+ACCEPT`
  ).test(tr069);
  const ifaceOk = ifaceRaw.includes(`tr069_wan=${iface}`);

  const executableOut = out.ls || '';
  const executableOk = /^-rwx/m.test(executableOut);

  const checks = [
    {
      id: 'hook',
      label: 'File hook /fhconf/ppp/ip-up',
      ok: hookOk,
      detail: hookOk ? `MD5 cocok (${hookMd5})` : `MD5 ${hookMd5 || 'tidak terbaca'} ≠ ${profile.hookMd5}`,
    },
    {
      id: 'executable',
      label: 'Izin eksekusi hook',
      ok: executableOk,
      detail: executableOk ? 'chmod 755 OK' : 'File belum executable',
    },
    {
      id: 'webAni',
      label: 'Remote web WAN (web ANI)',
      ok: webAniOk,
      detail: webAniOk
        ? webAniEnable === '0'
          ? 'Nonaktif di konfigurasi (sesuai setelan)'
          : `ACCEPT port ${webPort} & 443 terpasang`
        : `Rule ACCEPT web ANI belum lengkap (port ${webPort}/443)`,
    },
    {
      id: 'wanAcl',
      label: 'WAN ACL (input_ext_ds_acl)',
      ok: wanAclOk,
      detail: wanAclOk
        ? aclActive
          ? 'Chain dan final DROP terpasang'
          : 'Chain tersedia; tidak ada entri ACL aktif (sesuai konfigurasi)'
        : 'Chain/rule WAN ACL belum lengkap',
    },
    {
      id: 'tr069',
      label: 'TR-069 ACS connection request',
      ok: tr069Ok,
      detail: tr069Ok ? `ACCEPT -i ${iface} port ${trPort} terpasang` : `Rule ACCEPT -i ${iface} port ${trPort} belum ada`,
    },
    {
      id: 'tr069Iface',
      label: 'File /fhconf/l3_TR069_ifname',
      ok: ifaceOk,
      detail: ifaceOk ? `Berisi tr069_wan=${iface}` : `Isi tidak sesuai: ${ifaceRaw || '(kosong)'}`,
    },
  ];
  return { ok: checks.every((c) => c.ok), checks, raw: out };
}

async function runVerifyCommands(root) {
  const out = {};
  out.hookMd5 = await root.exec('md5sum /fhconf/ppp/ip-up 2>&1');
  out.ls = await root.exec('ls -l /fhconf/ppp/ip-up 2>&1');
  out.localAccessCtrl = await root.exec('cat /fhconf/local_access_ctrl 2>&1');
  out.webAni = await root.exec('iptables -S input_ext_access_web_ani 2>&1');
  out.wanAcl = await root.exec('iptables -S input_ext_ds_acl 2>&1');
  out.l3Info = await root.exec('ls -l /fhconf/l3_advance.dat 2>&1; wc -c /fhconf/l3_advance.dat 2>&1');
  out.aclHeader = await root.exec("dd if=/fhconf/l3_advance.dat bs=1 skip=16022 count=3 2>/dev/null | hexdump -v -e '1/1 \"%u \"' 2>&1; echo");
  out.tr069 = await root.exec('iptables -S input_tr069_access 2>&1');
  out.tr069Iface = await root.exec('cat /fhconf/l3_TR069_ifname 2>&1');
  out.ipupLog = await root.exec('tail -n 5 /fhconf/ipup_hook.log 2>&1');
  return out;
}

// ---------------------------------------------------------------------------
// Operations
// ---------------------------------------------------------------------------

function readDeviceInfoFromHtml(html) {
  const ontStateScript = html.match(/onu_state_node\.innerHTML\s*=\s*['"]([^'"]*)['"]/i);
  const ontStateVar = html.match(/var\s+ONT_state\s*=\s*['"]([^'"]*)['"]/i);
  return {
    software: cellValue(html, 'softver'),
    hardware: cellValue(html, 'hardver'),
    model: cellValue(html, 'device_model'),
    ponType: cellValue(html, 'device_descrip'),
    serial: cellValue(html, 'serial_number'),
    loid: cellValue(html, 'ONU_LOID'),
    onuState: ontStateScript ? stripHtml(ontStateScript[1]) : ontStateVar ? ontStateVar[1] : '',
  };
}

async function checkModem({ host, adminPassword, profiles, log }) {
  const logs = [];
  const emit = (m) => {
    logs.push(m);
    if (log) log(m);
  };
  const web = new OnuWeb(host);
  try {
    emit(`Menghubungi ONU di ${host} ...`);
    const defaultProfile = profiles[0];
    const adminUser = (defaultProfile.web && defaultProfile.web.loginUser) || 'admin';
    const pw = adminPassword || (defaultProfile.web && defaultProfile.web.defaultAdminPassword) || '';
    await web.login(adminUser, pw);
    emit('Login berhasil. Membaca informasi perangkat ...');
    const page = await web.getPage('/state/deviceInfor.asp');
    const device = readDeviceInfoFromHtml(page.body);
    const profile = matchProfile(profiles, device);
    emit(profile ? `Profil cocok: ${profile.displayName}.` : 'Build ini belum ada di daftar profil yang didukung. Jangan pasang patch.');
    await web.logout();
    return {
      ok: true,
      device,
      profileId: profile ? profile.id : null,
      profileName: profile ? profile.displayName : null,
      logs,
    };
  } catch (e) {
    await web.logout().catch(() => {});
    return { ok: false, error: e.message, code: e.code || '', logs };
  }
}

async function waitDownThenUp(host, profile, expectDebugPort, onWait) {
  const bs = profile.bootstrap || {};
  const debugPort = bs.debugPort || 27;
  const timeoutMs = bs.rebootTimeoutMs || 240000;
  const start = Date.now();
  const notify = () => {
    if (onWait) onWait(Math.floor((Date.now() - start) / 1000));
  };
  // Fase 1: tunggu ONU turun (port 80 & debug port tertutup) karena reboot.
  let sawDown = false;
  while (Date.now() - start < Math.min(timeoutMs, 30000)) {
    const p80 = await portOpen(host, 80, 700);
    const p27 = expectDebugPort ? await portOpen(host, debugPort, 700) : false;
    if (!p80 && (!expectDebugPort || !p27)) {
      sawDown = true;
      break;
    }
    await sleep(500);
  }
  if (!sawDown) {
    // Mungkin ONU sudah sempat reboot sangat cepat; lanjutkan menunggu target.
  }
  if (expectDebugPort) {
    const rem = Math.max(10000, timeoutMs - (Date.now() - start));
    const opened = await waitPort(host, debugPort, true, rem, () => notify());
    if (!opened) {
      throw new Error(
        `Root shell debug (port ${debugPort}) tidak terbuka setelah reboot. ` +
          'Jika memakai Wi-Fi, pastikan laptop sudah tersambung kembali ke SSID ONU; jika tetap gagal, pakai kabel LAN lalu ulangi.'
      );
    }
    return;
  }
  // Untuk rollback: tunggu web hidup lagi.
  const deadline = Date.now() + Math.max(10000, timeoutMs - (Date.now() - start));
  let lastNotify = Date.now();
  while (Date.now() < deadline) {
    const p80 = await portOpen(host, 80, 900);
    if (p80) {
      try {
        const w = new OnuWeb(host);
        const r = await w.get('/login_inter.asp', { timeout: 3000 });
        if (r.status === 200) return;
      } catch (_) {
        /* coba lagi */
      }
    }
    if (Date.now() - lastNotify > 8000) {
      lastNotify = Date.now();
      notify();
    }
    await sleep(1000);
  }
  throw new Error(
    'Web ONU tidak kembali tersedia setelah reboot. ' +
      'Jika memakai Wi-Fi, sambungkan kembali ke SSID ONU; jika tetap gagal, pakai kabel LAN lalu ulangi.'
  );
}

async function bootstrapDebugShell(session, profile, emitProgress) {
  const finalHook = fs.readFileSync(hookPathFor(profile), 'utf8');
  const debugHook = buildDebugHook(finalHook, profile);
  const bs = profile.bootstrap || {};
  const marker = bs.markerFile || 'root_debug';
  const cfg = makeConfigUpload([
    { name: 'ppp/ip-up', content: debugHook, mode: 0o755 },
    { name: marker, content: '1\n', mode: 0o644 },
  ]);
  session.log(`Menyiapkan bootstrap debug (tar.gz ${cfg.gzLength} B, CRC ${cfg.crc.toString(16)}).`);
  emitProgress('bootstrap', 'running', 'Upload konfigurasi bootstrap');
  const res = await session.web.uploadConfig(cfg.data, bs.configFile || 'fiberfix.config', profile);
  const ok = res.status === 200 && /success/i.test(res.body || '');
  if (!ok) {
    throw new Error(`Upload konfigurasi bootstrap gagal (HTTP ${res.status}): ${String(res.body || '').slice(0, 160)}`);
  }
  session.log('Upload bootstrap diterima. ONU akan reboot otomatis ...');
  emitProgress('bootstrap', 'ok', 'Bootstrap terkirim, menunggu reboot');
  emitProgress('reboot', 'running', 'Menunggu ONU reboot & root shell — jika Wi-Fi putus, sambungkan kembali ke SSID ONU');
  let nextRebootLog = 0;
  await waitDownThenUp(session.host, profile, true, (sec) => {
    emitProgress('reboot', 'running', `Menunggu ONU restart (${sec}s) — sambungkan kembali Wi-Fi ONU bila terputus`);
    if (sec >= nextRebootLog) {
      nextRebootLog = sec + 24;
      session.log(`Masih menunggu ONU... (${sec}s). Jika memakai Wi-Fi, sambungkan kembali ke SSID ONU bila terputus.`);
    }
  });
  emitProgress('reboot', 'ok', 'ONU kembali online, root shell siap');
  session.log('Menghubungkan root shell sementara ...');
  const port = bs.debugPort || 27;
  session.root = await RootShell.open(session.host, port);
  const uid = await session.root.exec('id 2>&1');
  session.log(`Root shell: ${uid.replace(/\s+/g, ' ').trim()}`);
  if (!/uid=0/.test(uid)) throw new Error('Root shell terbuka tetapi bukan uid 0.');
  emitProgress('debug', 'ok', 'Root shell sementara aktif');
}

async function installFinalHookAndVerify(session, profile, emitProgress) {
  emitProgress('upload', 'running', 'Upload hook final');
  const hookFile = hookPathFor(profile);
  const hookContent = fs.readFileSync(hookFile, 'utf8');
  const expectedMd5 = md5File(hookFile);
  await session.root.uploadFile('/tmp/fiberfix_ip-up.hook', hookContent);
  const upMd5 = await session.root.exec('md5sum /tmp/fiberfix_ip-up.hook 2>&1');
  if (!upMd5.toLowerCase().includes(expectedMd5)) {
    throw new Error('Checksum hook hasil upload tidak cocok.');
  }
  session.log(`Upload hook OK (md5 ${expectedMd5}).`);
  emitProgress('upload', 'ok', 'Checksum cocok');

  emitProgress('install', 'running', 'Memasang hook final & menjalankan');
  const installOut = await session.root.exec(
    [
      'mkdir -p /fhconf/ppp',
      'cp -f /tmp/fiberfix_ip-up.hook /fhconf/ppp/ip-up.fftmp',
      'chmod 755 /fhconf/ppp/ip-up.fftmp',
      'mv -f /fhconf/ppp/ip-up.fftmp /fhconf/ppp/ip-up',
      'sync',
      'sh /fhconf/ppp/ip-up ppp0 2>&1',
      'echo __INSTALL_RC=$?',
    ].join('; '),
    12000
  );
  session.log(`Install output: ${installOut.replace(/\s+/g, ' ').trim().slice(0, 240)}`);
  if (/__INSTALL_RC=[^0]/.test(installOut)) {
    throw new Error('Hook dijalankan tetapi mengembalikan exit code non-zero.');
  }
  emitProgress('install', 'ok', 'Hook final terpasang');

  emitProgress('verify', 'running', 'Memverifikasi rule');
  const raw = await runVerifyCommands(session.root);
  const verify = parseVerifyOutputs(raw, profile);
  for (const c of verify.checks) {
    session.log(`${c.ok ? 'OK' : 'GAGAL'} - ${c.label}: ${c.detail}`);
  }
  if (!verify.ok) {
    session.log('RAW VERIFY: ' + JSON.stringify(raw).slice(0, 2000));
    throw new Error('Verifikasi pasca-install gagal: ' + verify.checks.filter((c) => !c.ok).map((c) => c.label).join(', '));
  }
  emitProgress('verify', 'ok', 'Semua rule terverifikasi');
  return verify;
}

async function cleanupDebug(session, profile, warnings) {
  const bs = profile.bootstrap || {};
  const marker = bs.markerFile || 'root_debug';
  const port = bs.debugPort || 27;
  const iface = bs.debugIface || 'br+';
  if (!session.root) return;
  try {
    const cleanupCmd = [
      `rm -f /fhconf/${marker} /fhconf/fiberfix.config /fhconf/cfg_tmp.config /tmp/fiberfix_* /fhconf/root_debug 2>/dev/null`,
      `i=0; while iptables -C INPUT -i ${iface} -p tcp --dport ${port} -j ACCEPT 2>/dev/null && [ $i -lt 5 ]; do iptables -D INPUT -i ${iface} -p tcp --dport ${port} -j ACCEPT; i=$((i+1)); done`,
    ].join('; ');
    const out = await session.root.exec(cleanupCmd, 6000);
    session.log(`Cleanup file/rule debug: ${out.replace(/\s+/g, ' ').trim() || 'ok'}`);
  } catch (e) {
    session.log(`Cleanup warning: ${e.message}`);
  }
  // Matikan telnetd debug tanpa menunggu marker (koneksi akan ikut terputus).
  // Catatan: busybox pidof tidak menemukan "telnetd" karena prosesnya "busybox",
  // jadi cari PID lewat ps + awk.
  const killCmd = `kill -9 $(ps | grep 'busybox telnetd -p ${port}' | grep -v grep | awk '{print $1}') 2>/dev/null`;
  try {
    session.root.client.writeRaw(`${killCmd}\n`);
    await sleep(450);
  } catch (_) {
    /* ignore */
  }
  session.root.close();
  session.root = null;
  await sleep(700);
  const still = await portOpen(session.host, port, 900);
  if (still) {
    // coba sekali lagi dengan koneksi baru
    try {
      const s = await RootShell.open(session.host, port);
      s.client.writeRaw(`${killCmd}\n`);
      await sleep(350);
      s.close();
      await sleep(700);
    } catch (_) {
      /* ignore */
    }
    if (await portOpen(session.host, port, 900)) {
      warnings.push(`Port debug ${port} masih terbuka setelah cleanup.`);
      session.log(`PERINGATAN: port debug ${port} masih terbuka.`);
    }
  }
}

async function bootstrapOperation({ host, adminPassword, profiles, profileId, log, progress, mode }) {
  const emitLog = (m) => {
    if (log) log(m);
  };
  const emitProgress = (step, status, detail) => {
    if (progress) progress({ step, status, detail });
  };
  const profile = findProfile(profiles, profileId);
  const session = { host, profile, appRoot: null, log: emitLog, web: new OnuWeb(host), root: null };
  const result = { ok: false, warnings: [], mode };
  try {
    emitProgress('login', 'running', 'Login admin');
    await session.web.login(profile.web.loginUser || 'admin', adminPassword);
    session.log('Login web berhasil.');
    const page = await session.web.getPage('/state/deviceInfor.asp');
    const device = readDeviceInfoFromHtml(page.body);
    result.device = device;
    const matched = matchProfile(profiles, device);
    if (!matched || matched.id !== profile.id) {
      throw new Error(`Build perangkat tidak cocok dengan profil ${profile.displayName}. Terdeteksi: ${device.model || '?'} / ${device.software || '?'}`);
    }
    session.log(`Perangkat: ${device.model} / ${device.software} (serial ${device.serial || '?'})`);
    emitProgress('login', 'ok', 'Login berhasil');
    emitProgress('device', 'ok', `${device.model} ${device.software}`);

    await bootstrapDebugShell(session, profile, emitProgress);
    const verify = await installFinalHookAndVerify(session, profile, emitProgress);
    result.verify = verify;
    result.steps = verify.checks;
    result.ok = true;
    return result;
  } catch (e) {
    result.error = e.message;
    if (e.verify) result.verify = e.verify;
    emitLog(`ERROR: ${e.message}`);
    return result;
  } finally {
    emitProgress('cleanup', 'running', 'Membersihkan akses debug');
    try {
      await cleanupDebug(session, profile, result.warnings);
      emitProgress('cleanup', 'ok', result.warnings.length ? 'Selesai dengan peringatan' : 'Akses debug ditutup');
    } catch (e) {
      result.warnings.push(`Cleanup error: ${e.message}`);
      emitLog(`Cleanup error: ${e.message}`);
      emitProgress('cleanup', 'fail', 'Cleanup bermasalah');
    }
    try {
      await session.web.logout();
    } catch (_) {
      /* ignore */
    }
    session.log('Selesai.');
  }
}

async function installPatch(args) {
  return bootstrapOperation({ ...args, mode: 'install' });
}

async function verifyPatch(args) {
  return bootstrapOperation({ ...args, mode: 'verify' });
}

async function rollbackPatch({ host, adminPassword, profiles, profileId, log, progress }) {
  const emitLog = (m) => {
    if (log) log(m);
  };
  const emitProgress = (step, status, detail) => {
    if (progress) progress({ step, status, detail });
  };
  const profile = findProfile(profiles, profileId);
  const web = new OnuWeb(host);
  const result = { ok: false, warnings: [] };
  try {
    emitProgress('login', 'running', 'Login admin');
    await web.login(profile.web.loginUser || 'admin', adminPassword);
    emitLog('Login web berhasil.');
    const page = await web.getPage('/state/deviceInfor.asp');
    const device = readDeviceInfoFromHtml(page.body);
    result.device = device;
    const matched = matchProfile(profiles, device);
    if (!matched || matched.id !== profile.id) {
      throw new Error('Build perangkat tidak cocok dengan profil.');
    }
    emitProgress('login', 'ok', 'Login berhasil');
    const factoryHook = fs.readFileSync(factoryHookPathFor(profile), 'utf8');
    const cfg = makeConfigUpload([{ name: 'ppp/ip-up', content: factoryHook, mode: 0o755 }]);
    emitProgress('rollback', 'running', 'Upload hook bawaan');
    const res = await web.uploadConfig(cfg.data, (profile.bootstrap && profile.bootstrap.configFile) || 'fiberfix.config', profile);
    if (!(res.status === 200 && /success/i.test(res.body || ''))) {
      throw new Error(`Upload rollback gagal (HTTP ${res.status}): ${String(res.body || '').slice(0, 160)}`);
    }
    emitLog('Rollback diterima. ONU reboot otomatis ...');
    emitProgress('rollback', 'ok', 'Hook bawaan dikirim');
    emitProgress('reboot', 'running', 'Menunggu ONU kembali online — jika Wi-Fi putus, sambungkan kembali ke SSID ONU');
    let nextRbLog = 0;
    await waitDownThenUp(host, profile, false, (sec) => {
      emitProgress('reboot', 'running', `Menunggu ONU online (${sec}s) — sambungkan kembali Wi-Fi ONU bila terputus`);
      if (sec >= nextRbLog) {
        nextRbLog = sec + 24;
        emitLog(`Masih menunggu ONU... (${sec}s). Jika memakai Wi-Fi, sambungkan kembali ke SSID ONU bila terputus.`);
      }
    });
    emitProgress('reboot', 'ok', 'ONU kembali online');
    result.ok = true;
    emitLog('Rollback selesai. Hook /fhconf/ppp/ip-up sudah kembali ke bawaan pabrik.');
    return result;
  } catch (e) {
    result.error = e.message;
    emitLog(`ERROR: ${e.message}`);
    return result;
  } finally {
    try {
      await web.logout();
    } catch (_) {
      /* ignore */
    }
  }
}

async function rebootOnu({ host, adminPassword, profiles, log, progress }) {
  const emitLog = (m) => {
    if (log) log(m);
  };
  const emitProgress = (step, status, detail) => {
    if (progress) progress({ step, status, detail });
  };
  const profile = profiles[0];
  const web = new OnuWeb(host);
  const result = { ok: false };
  try {
    emitProgress('login', 'running', 'Login admin');
    await web.login((profile.web && profile.web.loginUser) || 'admin', adminPassword);
    emitLog('Login web berhasil.');
    emitProgress('login', 'ok', 'Login berhasil');
    const page = await web.get('/management/reboot.asp', {
      headers: { Referer: `http://${host}/tomenu.html` },
    });
    if (page.status !== 200) {
      throw new Error(`Halaman reboot tidak bisa dibuka (HTTP ${page.status}).`);
    }
    const token = parseToken(page.body);
    if (!token) throw new Error('Token CSRF reboot tidak ditemukan.');
    emitProgress('reboot', 'running', 'Mengirim perintah restart');
    const rbHeaders = {
      'Content-Type': 'application/x-www-form-urlencoded',
      Referer: `http://${host}/management/reboot.asp`,
    };
    if (web.cookies.size) rbHeaders.Cookie = web.cookieHeader();
    const res = await rawHttpRequest({
      host,
      port: web.port,
      method: 'POST',
      reqPath: '/goform/reboot',
      headers: rbHeaders,
      body: `n/a&x-csrftoken=${encodeURIComponent(token)}`,
      timeout: 8000,
    });
    if (!(res.status === 200 && /0/.test(res.body))) {
      throw new Error(`Perintah reboot ditolak ONU (HTTP ${res.status}, body: ${String(res.body).slice(0, 80)}).`);
    }
    emitLog('Perintah reboot diterima. Menunggu ONU restart ...');
    emitProgress('reboot', 'ok', 'ONU sedang restart');
    emitProgress('wait', 'running', 'Menunggu ONU online kembali — jika Wi-Fi putus, sambungkan kembali ke SSID ONU');
    let nextWaitLog = 0;
    await waitDownThenUp(host, profile, false, (sec) => {
      emitProgress('wait', 'running', `Menunggu ONU online (${sec}s) — sambungkan kembali Wi-Fi ONU bila terputus`);
      if (sec >= nextWaitLog) {
        nextWaitLog = sec + 24;
        emitLog(`Masih menunggu ONU... (${sec}s). Jika memakai Wi-Fi, sambungkan kembali ke SSID ONU bila terputus.`);
      }
    });
    emitProgress('wait', 'ok', 'ONU kembali online');
    result.ok = true;
    emitLog('Restart ONU selesai. Web ONU sudah tersedia kembali.');
    return result;
  } catch (e) {
    result.error = e.message;
    emitLog(`ERROR: ${e.message}`);
    return result;
  } finally {
    try {
      await web.logout();
    } catch (_) {
      /* ignore */
    }
  }
}

function publicWan(w) {
  return {
    index: w.index,
    name: w.name,
    routeName: w.routeName,
    serviceName: w.serviceName,
    connectionName: w.connectionName,
    ipModeName: w.ipModeName,
    vlan: w.vlan,
    priority: w.priority,
    username: w.username,
    nat: w.nat,
    mtu: w.mtu,
    linkState: w.linkState,
    connected: w.connected,
    ip: w.ip,
    mask: w.mask,
    gateway: w.gateway,
    dns: w.dns,
    uptime: w.uptime || '',
    lanBind: w.lanBind || '',
    ssidBind: w.ssidBind || '',
  };
}

function publicSnapshot(snap) {
  return {
    wans: (snap.wans || []).map(publicWan),
    route: snap.route,
    httpsEnabled: snap.httpsEnabled,
    remoteEnabled: snap.remoteEnabled,
    wifi: (snap.wifi || []).map((w) => ({
      index: w.index,
      ssid: w.ssid,
      hidden: w.hidden,
      authMode: w.authMode,
      enabled: w.enabled,
    })),
    wifiMax: snap.wifiMax || 1,
    wifiError: snap.wifiError || '',
    summary: snap.summary,
  };
}

async function withAdmin(host, adminPassword, profile, log, fn) {
  const web = new OnuWeb(host);
  const emit = (m) => {
    if (log) log(m);
  };
  try {
    await web.login((profile.web && profile.web.loginUser) || 'admin', adminPassword);
    emit('Login web berhasil.');
    return await fn(web, emit);
  } finally {
    try {
      await web.logout();
    } catch (_) {
      /* ignore */
    }
  }
}

function requireMatchedProfile(profiles, profileId) {
  const profile = findProfile(profiles, profileId);
  if (!profile) throw new Error('Profil perangkat tidak ditemukan.');
  return profile;
}

async function inspectService({ host, adminPassword, profiles, profileId, log }) {
  const result = { ok: false, logs: [] };
  const emit = (m) => {
    result.logs.push(m);
    if (log) log(m);
  };
  try {
    const profile = requireMatchedProfile(profiles, profileId);
    const data = await withAdmin(host, adminPassword, profile, emit, async (web) => {
      emit('Membaca WAN, route, HTTPS, remote control, dan SSID...');
      return provision.readSnapshot(web);
    });
    result.ok = true;
    result.service = publicSnapshot(data);
    const s = data.summary;
    if (!data.wans.length) emit('Belum ada WAN.');
    for (const w of data.wans) {
      emit(
        `WAN ${w.name || w.index}: ${w.serviceName} ${w.connectionName} ${w.ipModeName} VLAN ${w.vlan}/${w.priority}` +
          (w.username ? ` user ${w.username}` : '') +
          (w.connected ? ` terhubung ${w.ip}` : ` belum terhubung (${w.linkState || 'down'})`)
      );
    }
    emit(
      `Route default: ${data.route.enabled ? 'aktif' : 'mati'}` +
        (data.route.wan ? ` → ${data.route.wan}` : '') +
        `. HTTPS: ${data.httpsEnabled ? 'aktif' : 'mati'}. Remote control: ${data.remoteEnabled ? 'aktif' : 'mati'}.`
    );
    if (data.wifi.length) emit(`SSID: ${data.wifi.map((w) => w.ssid).filter(Boolean).join(', ')}`);
    if (s.remoteReady) emit('Akses remote sudah siap. Patch boleh dipasang.');
    else if (!s.pppoeUp) emit('PPPoE belum terhubung. Jangan pasang patch dulu.');
    else emit('PPPoE sudah naik, tetapi route/HTTPS/remote control belum lengkap.');
    return result;
  } catch (e) {
    result.error = e.message;
    emit(`ERROR: ${e.message}`);
    return result;
  }
}

async function addWanService({ host, adminPassword, profiles, profileId, wan, log }) {
  const result = { ok: false, logs: [] };
  const emit = (m) => {
    result.logs.push(m);
    if (log) log(m);
  };
  try {
    const spec = provision.validateWanInput(wan || {});
    const profile = requireMatchedProfile(profiles, profileId);
    const service = await withAdmin(host, adminPassword, profile, emit, async (web) => {
      const before = await provision.readSnapshot(web);
      provision.assertNoDuplicateVlan(before.wans, spec.vlan);
      emit(`Menambah WAN INTERNET route PPPoE VLAN ${spec.vlan} priority ${spec.priority}.`);
      const posted = await provision.addWan(web, before.token, spec);
      if (posted.status && posted.status >= 400) {
        throw new Error(`ONU menolak penambahan WAN (HTTP ${posted.status}).`);
      }
      emit('Perintah tambah WAN terkirim. Menunggu PPPoE...');
      const waited = await provision.waitForInternet(web, 90000, emit);
      return waited.snapshot || (await provision.readSnapshot(web));
    });
    result.ok = true;
    result.service = publicSnapshot(service);
    const created = (service.wans || []).find((w) => String(w.vlan) === String(spec.vlan));
    if (!created) throw new Error('WAN tidak muncul setelah disimpan. Periksa VLAN/username di web admin.');
    emit(created.connected ? `WAN ${created.name} terhubung, IP ${created.ip}.` : `WAN ${created.name} tersimpan, PPPoE belum dapat IP.`);
    result.connected = created.connected;
    return result;
  } catch (e) {
    result.error = e.message;
    emit(`ERROR: ${e.message}`);
    return result;
  }
}

async function editWanService({ host, adminPassword, profiles, profileId, index, wan, log }) {
  const result = { ok: false, logs: [], warnings: [] };
  const emit = (m) => {
    result.logs.push(m);
    if (log) log(m);
  };
  try {
    if (index === undefined || index === null || String(index) === '') throw new Error('WAN yang akan diedit tidak dipilih.');
    const spec = provision.validateWanInput(wan || {}, { editing: true });
    const profile = requireMatchedProfile(profiles, profileId);
    const service = await withAdmin(host, adminPassword, profile, emit, async (web) => {
      const before = await provision.readSnapshot(web);
      const target = before.wans.find((w) => String(w.index) === String(index));
      if (!target) throw new Error(`WAN index ${index} tidak ditemukan.`);
      provision.assertNoDuplicateVlan(before.wans, spec.vlan, target.index);
      emit(`Mengubah WAN ${target.name || target.index}: VLAN ${spec.vlan}, priority ${spec.priority}, MTU ${spec.mtu}.`);
      const posted = await provision.updateWan(web, before.token, target, spec);
      if (posted.status && posted.status >= 400) throw new Error(`ONU menolak perubahan WAN (HTTP ${posted.status}).`);
      emit('Perubahan WAN tersimpan. Menunggu PPPoE tersambung kembali...');
      await sleep(1500);
      const waited = await provision.waitForInternet(web, 45000, emit);
      return waited.snapshot || (await provision.readSnapshot(web));
    });
    result.service = publicSnapshot(service);
    const updated = (service.wans || []).find((w) => String(w.index) === String(index));
    if (!updated) throw new Error('WAN tidak ditemukan setelah perubahan disimpan.');
    if (updated.username !== spec.username || String(updated.vlan) !== String(spec.vlan)) {
      throw new Error('Perubahan WAN belum terlihat di ONU. Periksa kembali daftar WAN.');
    }
    result.ok = true;
    emit(
      updated.connected
        ? `WAN ${updated.name || updated.index} tersimpan dan PPPoE terhubung, IP ${updated.ip}.`
        : `WAN ${updated.name || updated.index} tersimpan, tetapi PPPoE belum terhubung.`
    );
    if (!updated.connected) {
      result.warnings.push('WAN tersimpan tetapi PPPoE belum mendapat IP. Cek username/password/VLAN.');
    }
    return result;
  } catch (e) {
    result.error = e.message;
    emit(`ERROR: ${e.message}`);
    return result;
  }
}

async function testWanService({ host, adminPassword, profiles, profileId, index, log, progress }) {
  const result = { ok: false, logs: [] };
  const emit = (m) => {
    result.logs.push(m);
    if (log) log(m);
  };
  const step = (name, status, detail) => {
    if (progress) progress({ step: name, status, detail });
  };
  try {
    const profile = requireMatchedProfile(profiles, profileId);
    const tested = await withAdmin(host, adminPassword, profile, emit, async (web) => {
      const snap = await provision.readSnapshot(web);
      let target = index === undefined || index === null ? null : snap.wans.find((w) => String(w.index) === String(index));
      if (!target) target = provision.internetRoute(snap.wans).find((w) => w.connected) || provision.internetRoute(snap.wans)[0];
      if (!target) throw new Error('Tidak ada WAN INTERNET yang bisa dites.');
      if (!target.connected) throw new Error(`WAN ${target.name || target.index} belum terhubung / belum dapat IP PPPoE.`);
      emit(`WAN ${target.name || target.index} terhubung, IP ${target.ip}. Tes ping 8.8.8.8 lewat WAN...`);
      step('ping', 'running', `Ping 8.8.8.8 via ${target.name || target.index}`);
      const ping = await provision.pingFromOnu(web, target, '8.8.8.8', 3);
      return { target, ping };
    });
    result.wan = publicWan(tested.target);
    result.ping = tested.ping;
    result.ok = Boolean(tested.ping && tested.ping.ok);
    if (result.ok) {
      emit('Tes internet berhasil: 8.8.8.8 merespons lewat WAN.');
      step('ping', 'ok', 'Internet terhubung');
    } else {
      result.error = 'Ping 8.8.8.8 lewat WAN tidak mendapat balasan.';
      emit(`Tes internet gagal. Output: ${(tested.ping && tested.ping.output) || '-'}`);
      step('ping', 'fail', 'Ping gagal');
    }
    return result;
  } catch (e) {
    result.error = e.message;
    emit(`ERROR: ${e.message}`);
    step('ping', 'fail', e.message);
    return result;
  }
}

async function deleteWanService({ host, adminPassword, profiles, profileId, index, log }) {
  const result = { ok: false, logs: [] };
  const emit = (m) => {
    result.logs.push(m);
    if (log) log(m);
  };
  try {
    if (index === undefined || index === null || String(index) === '') {
      throw new Error('Pilih WAN yang akan dihapus.');
    }
    const profile = requireMatchedProfile(profiles, profileId);
    const service = await withAdmin(host, adminPassword, profile, emit, async (web) => {
      const before = await provision.readSnapshot(web);
      const target = before.wans.find((w) => String(w.index) === String(index));
      if (!target) throw new Error(`WAN index ${index} tidak ditemukan.`);
      emit(`Menghapus WAN ${target.name || target.index} (VLAN ${target.vlan || '-'}).`);
      const posted = await provision.deleteWan(web, before.token, target.index);
      if (posted.status && posted.status >= 400) throw new Error(`ONU menolak penghapusan WAN (HTTP ${posted.status}).`);
      await sleep(1500);
      return provision.readSnapshot(web);
    });
    if ((service.wans || []).some((w) => String(w.index) === String(index) && w.vlan)) {
      // index may be reused; compare by absence of previous name is weaker. Re-read is enough if count dropped.
    }
    result.ok = true;
    result.service = publicSnapshot(service);
    emit('Penghapusan WAN selesai.');
    return result;
  } catch (e) {
    result.error = e.message;
    emit(`ERROR: ${e.message}`);
    return result;
  }
}

async function configureRemoteService({ host, adminPassword, profiles, profileId, log, progress }) {
  const result = { ok: false, logs: [], warnings: [] };
  const emit = (m) => {
    result.logs.push(m);
    if (log) log(m);
  };
  const step = (name, status, detail) => {
    if (progress) progress({ step: name, status, detail });
  };
  try {
    const profile = requireMatchedProfile(profiles, profileId);
    const service = await withAdmin(host, adminPassword, profile, emit, async (web) => {
      step('wan', 'running', 'Cek WAN');
      let snap = await provision.readSnapshot(web);
      const up = provision.internetRoute(snap.wans).find((w) => w.connected);
      if (!up) {
        throw new Error('Tidak ada WAN INTERNET route yang PPPoE-nya sudah dapat IP. Tambah/cek WAN dulu, jangan lanjut remote.');
      }
      step('wan', 'ok', `${up.name} ${up.ip}`);
      emit(`WAN aktif: ${up.name} IP ${up.ip}.`);
      const wanValue = up.routeName || up.name;
      step('route', 'running', 'Default route');
      if (!snap.route.enabled || (snap.route.wan && snap.route.wan !== wanValue && snap.route.wan !== up.name)) {
        emit(`Mengaktifkan default route ke ${wanValue}.`);
        await provision.setDefaultRoute(web, snap.token, wanValue);
      } else {
        emit('Default route sudah mengarah ke WAN ini.');
      }
      step('route', 'ok', wanValue);
      snap = await provision.readSnapshot(web);
      step('https', 'running', 'HTTPS');
      if (!snap.httpsEnabled) {
        emit('Mengaktifkan HTTPS.');
        await provision.setHttps(web, snap.token, true);
      } else emit('HTTPS sudah aktif.');
      step('https', 'ok', 'HTTPS aktif');
      snap = await provision.readSnapshot(web);
      step('remote', 'running', 'Remote control');
      if (!snap.remoteEnabled) {
        emit('Mengaktifkan remote control.');
        await provision.setRemote(web, snap.token, true);
      } else emit('Remote control sudah aktif.');
      step('remote', 'ok', 'Remote control aktif');
      await sleep(800);
      return provision.readSnapshot(web);
    });
    result.service = publicSnapshot(service);
    const missing = [];
    if (!service.route.enabled) missing.push('default route');
    if (!service.httpsEnabled) missing.push('HTTPS');
    if (!service.remoteEnabled) missing.push('remote control');
    if (missing.length) {
      throw new Error(`ONU belum menerapkan: ${missing.join(', ')}.`);
    }
    result.ok = true;
    emit('Akses remote siap: route, HTTPS, dan remote control aktif.');
    return result;
  } catch (e) {
    result.error = e.message;
    emit(`ERROR: ${e.message}`);
    return result;
  }
}

async function fieldSetup({ host, adminPassword, profiles, profileId, appRoot, wan, ssid, wifiPassword, ssidIndex, patch, log, progress }) {
  const result = { ok: false, logs: [], warnings: [] };
  const emit = (m) => {
    result.logs.push(m);
    if (log) log(m);
  };
  const step = (name, status, detail) => {
    if (progress) progress({ step: name, status, detail });
  };
  try {
    const profile = requireMatchedProfile(profiles, profileId);
    const prepared = await withAdmin(host, adminPassword, profile, emit, async (web) => {
      step('wan', 'running', 'Cek WAN');
      let snap = await provision.readSnapshot(web);
      let up = provision.internetRoute(snap.wans).find((w) => w.connected);
      if (!up) {
        const hasCreds = wan && String(wan.username || '').trim() && String(wan.password || '');
        if (!hasCreds) {
          throw new Error('PPPoE belum terhubung. Isi username, password, VLAN, dan priority, lalu ulangi.');
        }
        const spec = provision.validateWanInput(wan);
        provision.assertNoDuplicateVlan(snap.wans, spec.vlan);
        emit(`Belum ada PPPoE aktif. Menambah WAN VLAN ${spec.vlan}.`);
        const posted = await provision.addWan(web, snap.token, spec);
        if (posted.status && posted.status >= 400) throw new Error(`ONU menolak penambahan WAN (HTTP ${posted.status}).`);
        const waited = await provision.waitForInternet(web, 90000, emit);
        snap = waited.snapshot || (await provision.readSnapshot(web));
        up = waited.wan || provision.internetRoute(snap.wans).find((w) => w.connected);
        if (!up) throw new Error('WAN tersimpan, tetapi PPPoE belum dapat IP. Jangan lanjut remote/patch.');
      }
      step('wan', 'ok', `${up.name} ${up.ip}`);
      const wanValue = up.routeName || up.name;
      if (!snap.route.enabled || (snap.route.wan && snap.route.wan !== wanValue && snap.route.wan !== up.name)) {
        step('route', 'running', 'Default route');
        emit(`Mengaktifkan default route ke ${wanValue}.`);
        await provision.setDefaultRoute(web, snap.token, wanValue);
        step('route', 'ok', wanValue);
        snap = await provision.readSnapshot(web);
      }
      if (!snap.httpsEnabled) {
        step('https', 'running', 'HTTPS');
        emit('Mengaktifkan HTTPS.');
        await provision.setHttps(web, snap.token, true);
        step('https', 'ok', 'HTTPS aktif');
        snap = await provision.readSnapshot(web);
      }
      if (!snap.remoteEnabled) {
        step('remote', 'running', 'Remote control');
        emit('Mengaktifkan remote control.');
        await provision.setRemote(web, snap.token, true);
        step('remote', 'ok', 'Remote control aktif');
        snap = await provision.readSnapshot(web);
      }
      const missing = [];
      if (!snap.route.enabled) missing.push('default route');
      if (!snap.httpsEnabled) missing.push('HTTPS');
      if (!snap.remoteEnabled) missing.push('remote control');
      if (missing.length) throw new Error(`Pengaturan belum diterapkan: ${missing.join(', ')}.`);
      const stillUp = provision.internetRoute(snap.wans).find((w) => w.connected);
      if (!stillUp) throw new Error('PPPoE terputus setelah pengaturan. Patch tidak dijalankan.');
      return snap;
    });
    result.service = publicSnapshot(prepared);
    emit('WAN dan akses remote siap.');
    if (patch) {
      emit('Melanjutkan pemasangan patch agar pengaturan tidak hilang setelah reboot.');
      const installed = await installPatch({ host, adminPassword, profiles, profileId, appRoot, log: emit, progress });
      result.patch = installed;
      result.ok = Boolean(installed && installed.ok);
      if (!result.ok) {
        result.error = (installed && installed.error) || 'Patch gagal.';
        return result;
      }
      if (ssid && String(ssid).trim()) {
        step('ssid', 'running', 'SSID (terakhir)');
        emit(`Patch selesai. Mengatur SSID ${ssidIndex || 1} sebagai langkah terakhir.`);
        const ssidRes = await setSsidService({ host, adminPassword, profiles, profileId, ssid, wifiPassword, ssidIndex, log: emit });
        result.ssid = ssidRes;
        if (!ssidRes.ok) {
          result.ok = false;
          result.error = ssidRes.error || 'Patch selesai, tetapi pengaturan SSID gagal.';
          return result;
        }
        if (ssidRes.service) result.service = ssidRes.service;
        step('ssid', 'ok', String(ssid).trim());
      }
      return result;
    }
    result.ok = true;
    return result;
  } catch (e) {
    result.error = e.message;
    emit(`ERROR: ${e.message}`);
    return result;
  }
}

async function setSsidService({ host, adminPassword, profiles, profileId, ssid, wifiPassword, ssidIndex, log }) {
  const result = { ok: false, logs: [] };
  const emit = (m) => {
    result.logs.push(m);
    if (log) log(m);
  };
  try {
    const spec = provision.validateSsid({ ssid, wifiPassword, ssidIndex });
    const profile = requireMatchedProfile(profiles, profileId);
    const service = await withAdmin(host, adminPassword, profile, emit, async (web) => {
      const before = await provision.readSnapshot(web);
      if (!before.wifi.length && before.wifiError) {
        throw new Error(`SSID tidak terbaca (${before.wifiError}).`);
      }
      if (spec.index > (before.wifiMax || 1)) {
        throw new Error(`ONU ini hanya mendukung ${before.wifiMax || 1} SSID yang bisa diubah.`);
      }
      emit(`Mengatur SSID ${spec.index} menjadi "${spec.ssid}".`);
      const posted = await provision.setSsid(web, before.token, before.wifi, spec);
      if (posted.status && posted.status >= 400) throw new Error(`ONU menolak pengaturan SSID (HTTP ${posted.status}).`);
      await sleep(1200);
      try {
        return await provision.readSnapshot(web);
      } catch (e) {
        emit(`Perubahan SSID sudah terkirim, tetapi verifikasi ulang gagal (${e.message}). Ini normal bila perangkat terhubung lewat Wi-Fi yang baru diganti. Sambungkan ke SSID "${spec.ssid}" dengan password baru, lalu Cek WAN.`);
        return null;
      }
    });
    if (!service) {
      result.ok = true;
      result.verifyDeferred = true;
      return result;
    }
    result.ok = true;
    result.service = publicSnapshot(service);
    const now = (service.wifi || []).find((w) => w.index === spec.index);
    if (now && now.ssid && now.ssid !== spec.ssid) {
      result.ok = false;
      result.error = `SSID tersimpan sebagai "${now.ssid}", bukan "${spec.ssid}".`;
      emit(`ERROR: ${result.error}`);
    } else {
      emit(`SSID ${spec.index} sekarang: ${(now && now.ssid) || spec.ssid}.`);
    }
    return result;
  } catch (e) {
    result.error = e.message;
    emit(`ERROR: ${e.message}`);
    return result;
  }
}

module.exports = {
  OnuWeb,
  TelnetClient,
  RootShell,
  loadProfiles,
  matchProfile,
  checkModem,
  installPatch,
  verifyPatch,
  rollbackPatch,
  rebootOnu,
  inspectService,
  addWanService,
  editWanService,
  deleteWanService,
  testWanService,
  configureRemoteService,
  setSsidService,
  fieldSetup,
  parseVerifyOutputs,
  hookPathFor,
  md5File,
  rawCrc32,
  makeConfigUpload,
};
