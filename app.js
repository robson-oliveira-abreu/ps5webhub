#!/usr/bin/env node
'use strict';

// Lightweight launcher: starts the local server and opens the UI in the
// user's default browser. Bundled into a single executable per OS (no Node,
// no Chromium). For a headless box (Raspberry Pi) use `node server.js` instead.

const path = require('path');
const fs = require('fs');
const { spawn } = require('child_process');

// When packaged by pkg, config lives next to the executable (writable) and is
// seeded from the files bundled in the snapshot on first run.
const isPkg = typeof process.pkg !== 'undefined';
const baseDir = isPkg ? path.dirname(process.execPath) : __dirname;
for (const name of ['panels.json', 'oui.json']) {
  const dest = path.join(baseDir, name);
  if (!fs.existsSync(dest)) {
    try { fs.copyFileSync(path.join(__dirname, name), dest); } catch (_) { /* defaults */ }
  }
}
process.env.PS5HUB_CONFIG_DIR = baseDir;

const { start } = require('./server');

function openBrowser(url) {
  const p = process.platform;
  try {
    if (p === 'darwin') spawn('open', [url], { stdio: 'ignore', detached: true }).unref();
    else if (p === 'win32') spawn('cmd', ['/c', 'start', '', url], { stdio: 'ignore', detached: true }).unref();
    else spawn('xdg-open', [url], { stdio: 'ignore', detached: true }).unref();
  } catch (_) { /* headless: just print the URL below */ }
}

(async () => {
  const { port } = await start(Number(process.env.PORT) || 0); // 0 = free port
  const url = `http://127.0.0.1:${port}/`;
  console.log(`\n  PS5 Web Hub aberto em ${url}\n  (feche esta janela para encerrar)\n`);
  openBrowser(url);
})();
