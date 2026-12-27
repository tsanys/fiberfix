'use strict';

const { execFileSync } = require('child_process');
const fs = require('fs');

function detectConnection(host) {
  const target = host || '192.168.1.1';
  try {
    if (process.platform === 'darwin') {
      const route = execFileSync('/sbin/route', ['-n', 'get', target], { encoding: 'utf8', timeout: 2500 });
      const iface = (route.match(/interface:\s*(\S+)/) || [])[1] || '';
      let type = 'unknown';
      if (iface) {
        try {
          const ports = execFileSync('/usr/sbin/networksetup', ['-listallhardwareports'], { encoding: 'utf8', timeout: 2500 });
          const blocks = ports.split(/\n(?=Hardware Port:)/);
          for (const block of blocks) {
            const port = (block.match(/Hardware Port:\s*(.+)/) || [])[1] || '';
            const dev = (block.match(/Device:\s*(\S+)/) || [])[1] || '';
            if (dev !== iface) continue;
            if (/wi-?fi|airport/i.test(port)) type = 'wifi';
            else if (/ethernet|lan|usb/i.test(port)) type = 'lan';
            else type = 'other';
            break;
          }
        } catch (_) {
          /* fall through to iface prefix */
        }
        if (type === 'unknown' && /^en\d+$/.test(iface)) type = 'lan';
      }
      return { ok: true, type, interface: iface };
    }
    if (process.platform === 'linux') {
      let iface = '';
      try {
        const out = execFileSync('ip', ['route', 'get', target], { encoding: 'utf8', timeout: 2500 });
        iface = (out.match(/\bdev\s+(\S+)/) || [])[1] || '';
      } catch (_) {
        try {
          const out = execFileSync('/sbin/route', ['-n', 'get', target], { encoding: 'utf8', timeout: 2500 });
          iface = (out.match(/interface:\s*(\S+)/) || [])[1] || '';
        } catch (_) {}
      }
      let type = 'unknown';
      if (iface) {
        if (/^(wl|wlan)/i.test(iface) || fs.existsSync(`/sys/class/net/${iface}/wireless`)) type = 'wifi';
        else if (/^(eth|en)/i.test(iface)) type = 'lan';
      }
      return { ok: true, type, interface: iface };
    }
    return { ok: false, type: 'unknown', interface: '', error: 'Deteksi koneksi belum didukung di OS ini.' };
  } catch (e) {
    return { ok: false, type: 'unknown', interface: '', error: e.message };
  }
}

module.exports = { detectConnection };
