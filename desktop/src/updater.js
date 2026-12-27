'use strict';

const https = require('https');
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { spawn, execFileSync } = require('child_process');

const OWNER = 'tsanys';
const REPO = 'fiberfix';
const API_LATEST = `https://api.github.com/repos/${OWNER}/${REPO}/releases/latest`;

function normalizeVersion(v) {
  return String(v || '').trim().replace(/^v/i, '');
}

function compareVersions(a, b) {
  const pa = normalizeVersion(a).split('.').map((x) => parseInt(x, 10) || 0);
  const pb = normalizeVersion(b).split('.').map((x) => parseInt(x, 10) || 0);
  for (let i = 0; i < Math.max(pa.length, pb.length); i += 1) {
    const d = (pa[i] || 0) - (pb[i] || 0);
    if (d !== 0) return d > 0 ? 1 : -1;
  }
  return 0;
}

function httpsGet(url, redirects = 5) {
  return new Promise((resolve, reject) => {
    const req = https.get(
      url,
      {
        headers: {
          'User-Agent': `FiberFix-Desktop/${normalizeVersion(process.env.FIBERFIX_VERSION || '0.3.0')}`,
          Accept: 'application/vnd.github+json, application/octet-stream',
        },
      },
      (res) => {
        if ([301, 302, 303, 307, 308].includes(res.statusCode) && res.headers.location && redirects > 0) {
          res.resume();
          const next = new URL(res.headers.location, url).toString();
          httpsGet(next, redirects - 1).then(resolve, reject);
          return;
        }
        resolve(res);
      }
    );
    req.setTimeout(20000, () => req.destroy(new Error('Koneksi ke GitHub timeout.')));
    req.on('error', reject);
  });
}

function httpsText(url) {
  return httpsGet(url).then(
    (res) =>
      new Promise((resolve, reject) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => {
          const text = Buffer.concat(chunks).toString('utf8');
          if (res.statusCode < 200 || res.statusCode >= 300) {
            reject(new Error(`GitHub HTTP ${res.statusCode}: ${text.slice(0, 160)}`));
          } else resolve(text);
        });
        res.on('error', reject);
      })
  );
}

function pickAsset(assets) {
  const list = assets || [];
  const zip = list.find((a) => /^FiberFix-Desktop-.*\.zip$/i.test(a.name || ''));
  const sums = list.find((a) => /^SHA256SUMS\.txt$/i.test(a.name || ''));
  return { zip, sums };
}

async function checkForUpdate(currentVersion) {
  try {
    const release = JSON.parse(await httpsText(API_LATEST));
    const latestVersion = normalizeVersion(release.tag_name || release.name || '');
    if (!latestVersion) throw new Error('Tag rilis GitHub tidak terbaca.');
    const { zip, sums } = pickAsset(release.assets);
    const hasUpdate = compareVersions(latestVersion, currentVersion) > 0 && Boolean(zip);
    return {
      ok: true,
      currentVersion: normalizeVersion(currentVersion),
      latestVersion,
      hasUpdate,
      releaseUrl: release.html_url || `https://github.com/${OWNER}/${REPO}/releases`,
      notes: String(release.body || '').slice(0, 1200),
      asset: zip
        ? { name: zip.name, url: zip.browser_download_url, size: zip.size || 0 }
        : null,
      checksumsUrl: sums ? sums.browser_download_url : '',
      canInstall: process.platform === 'darwin',
    };
  } catch (e) {
    return { ok: false, hasUpdate: false, error: e.message };
  }
}

function sha256File(file) {
  const hash = crypto.createHash('sha256');
  hash.update(fs.readFileSync(file));
  return hash.digest('hex');
}

function checksumFor(sumsText, assetName) {
  for (const line of String(sumsText || '').split(/\r?\n/)) {
    const m = line.trim().match(/^([a-f0-9]{64})\s+\*?(.+)$/i);
    if (m && path.basename(m[2].trim()) === assetName) return m[1].toLowerCase();
  }
  return '';
}

function downloadFile(url, dest, onProgress) {
  return new Promise((resolve, reject) => {
    const run = (target, redirects) => {
      const req = https.get(
        target,
        { headers: { 'User-Agent': 'FiberFix-Desktop-Updater', Accept: 'application/octet-stream' } },
        (res) => {
          if ([301, 302, 303, 307, 308].includes(res.statusCode) && res.headers.location && redirects > 0) {
            res.resume();
            run(new URL(res.headers.location, target).toString(), redirects - 1);
            return;
          }
          if (res.statusCode < 200 || res.statusCode >= 300) {
            res.resume();
            reject(new Error(`Download update gagal (HTTP ${res.statusCode}).`));
            return;
          }
          const total = parseInt(res.headers['content-length'] || '0', 10) || 0;
          let received = 0;
          let lastEmit = 0;
          const out = fs.createWriteStream(dest);
          res.on('data', (chunk) => {
            received += chunk.length;
            if (onProgress && Date.now() - lastEmit > 250) {
              lastEmit = Date.now();
              onProgress({ received, total, percent: total ? Math.round((received / total) * 100) : 0 });
            }
          });
          res.pipe(out);
          out.on('finish', () => {
            out.close(() => {
              if (onProgress) onProgress({ received, total, percent: 100 });
              resolve({ received, total });
            });
          });
          out.on('error', reject);
          res.on('error', reject);
        }
      );
      req.setTimeout(30000, () => req.destroy(new Error('Download update timeout.')));
      req.on('error', reject);
    };
    run(url, 5);
  });
}

async function downloadVerified(asset, checksumsUrl, onProgress) {
  if (!asset || !asset.url) throw new Error('Aset update tidak ditemukan.');
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'fiberfix-update-'));
  const zipPath = path.join(tmpDir, asset.name);
  if (onProgress) onProgress({ phase: 'download', percent: 0 });
  await downloadFile(asset.url, zipPath, (p) => {
    if (onProgress) onProgress({ phase: 'download', ...p });
  });
  if (checksumsUrl) {
    if (onProgress) onProgress({ phase: 'verify', percent: 100 });
    const sums = await httpsText(checksumsUrl);
    const expected = checksumFor(sums, asset.name);
    if (!expected) {
      fs.rmSync(tmpDir, { recursive: true, force: true });
      throw new Error('Checksum SHA-256 untuk aset update tidak ditemukan.');
    }
    const actual = sha256File(zipPath);
    if (actual !== expected) {
      fs.rmSync(tmpDir, { recursive: true, force: true });
      throw new Error('Checksum update tidak cocok. Update dibatalkan.');
    }
  }
  return { tmpDir, zipPath };
}

function shQuote(s) {
  return `'${String(s).replace(/'/g, `'\\''`)}'`;
}

function macBundlePath() {
  const exe = process.execPath;
  const marker = '.app/Contents/MacOS/';
  const idx = exe.indexOf(marker);
  if (idx >= 0) return exe.slice(0, idx + 4);
  return null;
}

function installMacBundle(tmpDir, zipPath, onProgress) {
  const bundle = macBundlePath();
  if (!bundle) throw new Error('Update otomatis hanya untuk aplikasi .app yang sudah dipaketkan.');
  const extractDir = path.join(tmpDir, 'extract');
  fs.mkdirSync(extractDir, { recursive: true });
  if (onProgress) onProgress({ phase: 'extract', percent: 100 });
  execFileSync('/usr/bin/ditto', ['-x', '-k', zipPath, extractDir], { stdio: 'ignore' });
  const appName = fs.readdirSync(extractDir).find((n) => n.endsWith('.app'));
  if (!appName) throw new Error('Isi zip update tidak memuat aplikasi .app.');
  const newApp = path.join(extractDir, appName);

  let target = bundle;
  try {
    fs.accessSync(path.dirname(target), fs.constants.W_OK);
  } catch (_) {
    target = path.join(os.homedir(), 'Applications', appName);
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.accessSync(path.dirname(target), fs.constants.W_OK);
  }

  const pid = process.pid;
  const scriptPath = path.join(tmpDir, 'install-update.sh');
  const script = `#!/bin/sh
while kill -0 ${pid} 2>/dev/null; do sleep 0.3; done
rm -rf ${shQuote(target)}
ditto ${shQuote(newApp)} ${shQuote(target)}
xattr -dr com.apple.quarantine ${shQuote(target)} 2>/dev/null || true
rm -rf ${shQuote(tmpDir)}
open -n ${shQuote(target)}
`;
  fs.writeFileSync(scriptPath, script, { mode: 0o755 });
  spawn('/bin/sh', [scriptPath], { detached: true, stdio: 'ignore' }).unref();
  return { targetApp: target, willRestart: true };
}

async function installUpdate(info, onProgress) {
  if (!info || !info.asset) throw new Error('Info update tidak lengkap.');
  if (process.platform !== 'darwin') throw new Error('Update otomatis saat ini baru tersedia untuk macOS.');
  const staged = await downloadVerified(info.asset, info.checksumsUrl, onProgress);
  return installMacBundle(staged.tmpDir, staged.zipPath, onProgress);
}

module.exports = {
  checkForUpdate,
  compareVersions,
  downloadVerified,
  installUpdate,
  installMacBundle,
  checksumFor,
  normalizeVersion,
  pickAsset,
};
