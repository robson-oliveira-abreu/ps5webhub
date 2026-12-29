#!/usr/bin/env node
'use strict';

const http = require('http');
const net = require('net');
const os = require('os');
const fs = require('fs');
const path = require('path');
const { URL } = require('url');
const { execFile } = require('child_process');
const zlib = require('zlib');

const PORT = Number(process.env.PORT) || 7000;
const CONNECT_TIMEOUT = Number(process.env.TIMEOUT) || 600; // ms per TCP probe
const HOST_CONCURRENCY = Number(process.env.CONCURRENCY) || 64;
// Deep per-PS5 port sweep to auto-find web panels (editable via env).
const DEEP_FROM = Number(process.env.DEEP_FROM) || 1;
const DEEP_TO = Number(process.env.DEEP_TO) || 10240;
// Where panels.json / oui.json live. The desktop app points this at a writable
// user-data folder so config stays editable; CLI uses the project folder.
const CONFIG_DIR = process.env.PS5HUB_CONFIG_DIR || __dirname;

// ---- Panels config (editable: panels.json) --------------------------------
const DEFAULT_PANELS = [
  { port: 9090, label: 'etaHEN Toolbox', type: 'web', signature: true },
  { port: 8080, label: 'payload websrv / Web UI', type: 'web', signature: true },
  { port: 3000, label: 'itemzflow / Web UI', type: 'web', signature: true },
  { port: 80, label: 'HTTP (80)', type: 'web', signature: false },
  { port: 1337, label: 'FTP (etaHEN)', type: 'ftp', signature: true },
  { port: 2121, label: 'FTP', type: 'ftp', signature: true },
  { port: 3232, label: 'klog (kernel log)', type: 'tcp', signature: true },
  { port: 9021, label: 'elfldr / payload injector', type: 'tcp', signature: true },
  { port: 9020, label: 'payload port', type: 'tcp', signature: true },
  { port: 9295, label: 'Remote Play', type: 'tcp', signature: false }
];

function loadPanels() {
  try {
    const raw = fs.readFileSync(path.join(CONFIG_DIR, 'panels.json'), 'utf8');
    const parsed = JSON.parse(raw);
    if (Array.isArray(parsed) && parsed.length) return parsed;
  } catch (_) { /* fall back to defaults */ }
  return DEFAULT_PANELS;
}

// ---- OUI / MAC vendor (editable: oui.json) --------------------------------
function loadOui() {
  try {
    const raw = fs.readFileSync(path.join(CONFIG_DIR, 'oui.json'), 'utf8');
    const parsed = JSON.parse(raw);
    if (parsed && parsed.vendors) return parsed.vendors;
  } catch (_) { /* none */ }
  return {};
}

function normalizeMac(mac) {
  if (!mac) return null;
  const parts = mac.split(/[:-]/); // Windows arp uses dashes, Unix uses colons
  if (parts.length !== 6) return null;
  return parts.map((p) => p.padStart(2, '0').toUpperCase()).join(':');
}

const MAC_RE = /([0-9a-fA-F]{1,2}(?:[:-][0-9a-fA-F]{1,2}){5})/;

function vendorForMac(mac, oui) {
  if (!mac) return null;
  const prefix = mac.split(':').slice(0, 3).join(':');
  return oui[prefix] || null;
}

// Look up a single host's MAC from the OS ARP cache (populated by our probes).
function getMac(ip) {
  return new Promise((resolve) => {
    execFile('arp', ['-a', ip], { timeout: 1500 }, (err, stdout) => {
      if (err || !stdout) return resolve(null);
      const m = stdout.match(MAC_RE);
      resolve(m ? normalizeMac(m[1]) : null);
    });
  });
}

// Decompress a response body per Content-Encoding (many homebrew servers gzip).
function decodeBody(buf, encoding) {
  try {
    if (encoding === 'gzip') return zlib.gunzipSync(buf);
    if (encoding === 'deflate') return zlib.inflateSync(buf);
    if (encoding === 'br') return zlib.brotliDecompressSync(buf);
  } catch (_) { /* fall back to raw */ }
  return buf;
}

// Pull a human title out of an HTML document.
function extractTitle(html) {
  let m = html.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
  if (!m) m = html.match(/<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']/i);
  if (!m) m = html.match(/<meta[^>]+name=["']application-name["'][^>]+content=["']([^"']+)["']/i);
  if (!m) m = html.match(/<h1[^>]*>([\s\S]*?)<\/h1>/i);
  if (!m) return null;
  const t = m[1].replace(/<[^>]+>/g, '').replace(/\s+/g, ' ').trim();
  return t ? t.slice(0, 120) : null;
}

// GET / on a port: returns ok=true if it speaks HTTP (so it's a web panel),
// plus Server header and page title to identify it.
function httpFingerprint(ip, port, timeout = 1500) {
  return new Promise((resolve) => {
    let done = false;
    const fail = () => { if (!done) { done = true; resolve({ ok: false, status: 0, server: null, title: null, bytes: 0, rp: false }); } };
    const req = http.get(
      { host: ip, port, path: '/', timeout, headers: { 'Accept-Encoding': 'gzip, deflate, br' } },
      (res) => {
        const server = res.headers['server'] || null;
        const status = res.statusCode || 0;
        const rp = res.headers['rp-version'] != null; // Remote Play marker
        const enc = (res.headers['content-encoding'] || '').toLowerCase();
        const chunks = [];
        let size = 0;
        res.on('data', (c) => { chunks.push(c); size += c.length; if (size > 262144) req.destroy(); });
        res.on('end', () => finish(server, enc, status));
        res.on('close', () => finish(server, enc, status));
        function finish(srv, encoding, st) {
          if (done) return; done = true;
          const html = decodeBody(Buffer.concat(chunks), encoding).toString('utf8');
          resolve({ ok: true, status: st, server: srv, title: extractTitle(html), bytes: html.trim().length, rp });
        }
      }
    );
    req.on('timeout', () => req.destroy());
    req.on('error', fail);
  });
}

// Read the whole ARP cache (ip -> normalized MAC) in one shot.
function getArpTable() {
  return new Promise((resolve) => {
    execFile('arp', ['-a'], { timeout: 3000 }, (err, stdout) => {
      const map = new Map();
      if (!err && stdout) {
        for (const line of stdout.split('\n')) {
          // Unix: "? (192.168.0.5) at aa:bb:...".  Windows: "192.168.0.5  aa-bb-..".
          const ipm = line.match(/\((\d{1,3}(?:\.\d{1,3}){3})\)/) ||
                      line.match(/(\d{1,3}(?:\.\d{1,3}){3})/);
          const macm = line.match(MAC_RE);
          if (ipm && macm) map.set(ipm[1], normalizeMac(macm[1]));
        }
      }
      resolve(map);
    });
  });
}

// ---- Network helpers -------------------------------------------------------
function checkPort(ip, port, timeout = CONNECT_TIMEOUT) {
  return new Promise((resolve) => {
    const socket = new net.Socket();
    let done = false;
    const finish = (open) => {
      if (done) return;
      done = true;
      socket.destroy();
      resolve(open);
    };
    socket.setTimeout(timeout);
    socket.once('connect', () => finish(true));
    socket.once('timeout', () => finish(false));
    socket.once('error', () => finish(false));
    socket.connect(port, ip);
  });
}

async function scanHost(ip, panels) {
  const checks = await Promise.all(
    panels.map(async (p) => ({ ...p, open: await checkPort(ip, p.port) }))
  );
  return checks.filter((c) => c.open);
}

// Build the full host record: MAC vendor + per-service HTTP fingerprint + score.
async function enrichHost(ip, open, oui) {
  const mac = await getMac(ip);
  const vendor = vendorForMac(mac, oui);
  const services = await Promise.all(open.map(async (o) => {
    const svc = {
      port: o.port, label: o.label, kind: o.type, signature: !!o.signature,
      url: o.type === 'web' ? `http://${ip}:${o.port}/` : null,
      server: null, title: null
    };
    if (o.type === 'web') {
      const fp = await httpFingerprint(ip, o.port);
      svc.server = fp.server; svc.title = fp.title;
    }
    return svc;
  }));
  const hasSig = open.some((p) => p.signature);
  const confidence = (vendor || hasSig) ? 'high' : 'low';
  return { type: 'host', ip, mac, vendor, confidence, services };
}

// List usable IPv4 /24 subnets from this machine's interfaces.
function listSubnets() {
  const out = [];
  const ifaces = os.networkInterfaces();
  for (const [name, addrs] of Object.entries(ifaces)) {
    for (const a of addrs || []) {
      if (a.family === 'IPv4' && !a.internal) {
        const base = a.address.split('.').slice(0, 3).join('.');
        out.push({ iface: name, address: a.address, subnet: base });
      }
    }
  }
  return out;
}

// Sweep a port range on ONE host, returning the open ports.
async function collectOpenPorts(ip, from, to, signal, timeout = 350, conc = 600) {
  const ports = [];
  for (let p = from; p <= to; p++) ports.push(p);
  const found = [];
  let idx = 0;
  async function worker() {
    while (idx < ports.length) {
      if (signal.aborted) return;
      const port = ports[idx++];
      if (await checkPort(ip, port, timeout)) found.push(port);
    }
  }
  await Promise.all(Array.from({ length: Math.min(conc, ports.length) }, worker));
  return found.sort((a, b) => a - b);
}

// Deep-scan one confirmed PS5: find every open port, HTTP-probe each, and
// return a full record where web ports become clickable "páginas rodando".
async function buildPs5Record(ip, mac, vendor, panelsMap, signal) {
  let ports = await collectOpenPorts(ip, DEEP_FROM, DEEP_TO, signal);
  // Include known panel ports that fall outside the swept range.
  for (const p of panelsMap.keys()) {
    if ((p < DEEP_FROM || p > DEEP_TO) && !ports.includes(p)) {
      if (await checkPort(ip, p)) ports.push(p);
    }
  }
  ports.sort((a, b) => a - b);

  const services = await Promise.all(ports.map(async (port) => {
    const known = panelsMap.get(port);
    // Known non-web service (payload loader, FTP, klog): NEVER HTTP-probe it.
    // A GET to e.g. elfldr (9021) makes it read the request as an ELF payload
    // and fail ("[elfldr.elf] Error reading HTTP payload").
    if (known && known.type !== 'web') {
      return {
        port, kind: known.type, signature: known.signature,
        label: known.label, url: null, server: null, title: null
      };
    }
    const fp = await httpFingerprint(ip, port);
    // Navigable panel = HTTP that actually serves something. A 400/403 with an
    // empty body (e.g. Remote Play on 9295) is not a panel.
    const isPanel = fp.ok && (fp.status < 400 || !!fp.title || fp.bytes >= 32);
    if (isPanel) {
      return {
        port, kind: 'web', signature: known ? known.signature : false,
        label: known ? known.label : 'Painel web',
        url: `http://${ip}:${port}/`, server: fp.server, title: fp.title
      };
    }
    const fallbackLabel = known ? known.label : (fp.rp ? 'Remote Play' : `Porta ${port}`);
    return {
      port, kind: known ? known.type : 'tcp', signature: known ? known.signature : false,
      label: fallbackLabel, url: null, server: null, title: null
    };
  }));

  return { type: 'host', ip, mac, vendor, confidence: 'high', deep: true, services };
}

// ---- Scan (streamed via Server-Sent Events) --------------------------------
// Phase 1: probe known ports on the whole /24 (also populates ARP).
// Phase 2: for each confirmed PS5, deep-scan its ports and list web panels.
async function runScan(subnet, panels, onHost, signal) {
  const oui = loadOui();
  const panelsMap = new Map(
    panels.map((p) => [p.port, { label: p.label, type: p.type, signature: !!p.signature }])
  );
  const ips = [];
  for (let i = 1; i <= 254; i++) ips.push(`${subnet}.${i}`);

  // Phase 1 ---------------------------------------------------------------
  const liveOpen = new Map();
  let idx = 0;
  let scanned = 0;
  async function worker() {
    while (idx < ips.length) {
      if (signal.aborted) return;
      const ip = ips[idx++];
      const open = await scanHost(ip, panels);
      scanned++;
      if (open.length) liveOpen.set(ip, open);
      onHost({ type: 'progress', phase: 'scan', scanned, total: ips.length });
    }
  }
  await Promise.all(Array.from({ length: Math.min(HOST_CONCURRENCY, ips.length) }, worker));
  if (signal.aborted) return;

  // Identify PS5s: signature port open, OR Sony MAC in the ARP cache.
  const arp = await getArpTable();
  const ps5 = new Set();
  for (const [ip, open] of liveOpen) if (open.some((o) => o.signature)) ps5.add(ip);
  for (const [ip, mac] of arp) {
    if (ip.startsWith(subnet + '.') && vendorForMac(mac, oui)) ps5.add(ip);
  }

  // Phase 2 ---------------------------------------------------------------
  onHost({ type: 'phase', phase: 'deep', count: ps5.size });
  for (const ip of ps5) {
    if (signal.aborted) return;
    const mac = arp.get(ip) || await getMac(ip);
    const vendor = vendorForMac(mac, oui);
    // Emit immediately from phase-1 data so the card shows up right away…
    const prelim = (liveOpen.get(ip) || []).map((o) => ({
      port: o.port, label: o.label, kind: o.type, signature: !!o.signature,
      url: o.type === 'web' ? `http://${ip}:${o.port}/` : null, server: null, title: null
    }));
    onHost({ type: 'host', ip, mac, vendor, confidence: 'high', deep: false, services: prelim });
    // …then replace it with the full deep-scanned record (all web panels).
    onHost(await buildPs5Record(ip, mac, vendor, panelsMap, signal));
  }
}

// ---- HTTP server -----------------------------------------------------------
function sendJson(res, code, obj) {
  const body = JSON.stringify(obj);
  res.writeHead(code, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(body);
}

const server = http.createServer(async (req, res) => {
  const u = new URL(req.url, `http://${req.headers.host}`);

  if (u.pathname === '/' || u.pathname === '/index.html') {
    const file = path.join(__dirname, 'public', 'index.html');
    fs.readFile(file, (err, data) => {
      if (err) { res.writeHead(500); res.end('index.html not found'); return; }
      res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
      res.end(data);
    });
    return;
  }

  if (u.pathname === '/api/interfaces') {
    sendJson(res, 200, { subnets: listSubnets() });
    return;
  }

  if (u.pathname === '/api/panels') {
    sendJson(res, 200, { panels: loadPanels() });
    return;
  }

  // Probe a single IP on demand.
  if (u.pathname === '/api/probe') {
    const ip = u.searchParams.get('ip');
    if (!ip || !/^\d{1,3}(\.\d{1,3}){3}$/.test(ip)) {
      sendJson(res, 400, { error: 'invalid ip' });
      return;
    }
    const open = await scanHost(ip, loadPanels());
    if (!open.length) {
      sendJson(res, 200, { ip, confidence: 'none', services: [] });
      return;
    }
    sendJson(res, 200, await enrichHost(ip, open, loadOui()));
    return;
  }

  // Full subnet scan, streamed.
  if (u.pathname === '/api/scan') {
    const subnet = u.searchParams.get('subnet');
    if (!subnet || !/^\d{1,3}\.\d{1,3}\.\d{1,3}$/.test(subnet)) {
      sendJson(res, 400, { error: 'invalid subnet (expected like 192.168.1)' });
      return;
    }
    res.writeHead(200, {
      'Content-Type': 'text/event-stream',
      'Cache-Control': 'no-cache',
      Connection: 'keep-alive'
    });
    const signal = { aborted: false };
    req.on('close', () => { signal.aborted = true; });
    const send = (obj) => res.write(`data: ${JSON.stringify(obj)}\n\n`);
    send({ type: 'start', subnet, total: 254 });
    try {
      await runScan(subnet, loadPanels(), send, signal);
      send({ type: 'done' });
    } catch (e) {
      send({ type: 'error', message: String(e && e.message || e) });
    }
    res.end();
    return;
  }

  res.writeHead(404);
  res.end('not found');
});

// Start listening. port 0 = let the OS pick a free port (used by the desktop
// app to avoid conflicts). Resolves with the actual port.
function start(port = PORT) {
  return new Promise((resolve) => {
    server.listen(port, () => {
      const actual = server.address().port;
      const subs = listSubnets();
      console.log(`\n  PS5 Web Hub  →  http://localhost:${actual}\n`);
      if (subs.length) {
        console.log('  Detected subnets:');
        for (const s of subs) console.log(`    ${s.iface}: ${s.address}  (scan ${s.subnet}.0/24)`);
      } else {
        console.log('  No external IPv4 interface detected.');
      }
      console.log('');
      resolve({ server, port: actual });
    });
  });
}

module.exports = { start, server };

// Run directly from the CLI (node server.js); the launcher app.js calls start().
if (require.main === module) start();
