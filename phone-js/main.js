'use strict';
/* MultiWA on-phone entry - Android Agent bridge pattern (CJS main,
 * dynamic ESM import after tmpdir/crypto patches). Multi-account Baileys
 * + local API server inside embedded Node 18.20.4. No external server. */
const fs = require('fs'); const path = require('path');
const CONFIG_PATH = process.argv[2] || path.join(__dirname, 'config.json');
const DIR = path.dirname(path.resolve(CONFIG_PATH)); // filesDir/node-bridge
const DATA = process.env.DATA_DIR || path.join(DIR, 'wa-data');
try { fs.mkdirSync(path.join(DATA, 'auth'), { recursive: true }); } catch {}
process.env.DATA_DIR = DATA;
process.env.WORKER_URL = 'http://127.0.0.1:18765';
process.env.RELAY_KEY = 'local-relay';
process.env.AUTH_DIR = path.join(DATA, 'auth');
process.env.DEFAULT_CC = process.env.DEFAULT_CC || '91';
// Agent lesson: /tmp not writable on Android, setEnv alone may not reach libuv
const TMP_DIR = (() => {
  for (const c of [process.env.TMPDIR, process.env.TEMP, process.env.TMP, path.join(DIR, 'tmp')]) {
    if (!c || c === '/tmp' || c === '/tmp/') continue;
    try { fs.mkdirSync(c, { recursive: true });
      const p = path.join(c, '.tmp-probe-' + process.pid);
      fs.writeFileSync(p, 'ok'); fs.unlinkSync(p);
      process.env.TMPDIR = c; process.env.TEMP = c; process.env.TMP = c;
      try { require('os').tmpdir = () => c; } catch {}
      return c;
    } catch {}
  }
  return require('os').tmpdir();
})();
const STATUS = path.join(DIR, 'status.json');
const LOG = path.join(DIR, 'bridge.log');
let state = 'starting', lastErr = '';
function log(...a){ const l=new Date().toISOString()+' '+a.map(x=>x instanceof Error?x.message:String(x)).join(' ');
  try{console.log(l);}catch{} try{fs.appendFileSync(LOG,l+'\n');}catch{} }
function writeStatus(){ try{ const tmp=STATUS+'.tmp';
  fs.writeFileSync(tmp, JSON.stringify({state,error:lastErr,stage:'messenger',updatedAt:Date.now()}));
  fs.renameSync(tmp,STATUS);}catch{} }
process.on('unhandledRejection', e=>{ lastErr=String(e&&e.message||e); log('unhandled:',lastErr); writeStatus(); });
process.on('uncaughtException', e=>{ lastErr=String(e&&e.message||e); log('uncaught:',lastErr); writeStatus(); });
setInterval(writeStatus, 10000); writeStatus();
// control.json stop (NodeService.onDestroy) -> exit process for fresh restart
setInterval(()=>{ try{ const j=JSON.parse(fs.readFileSync(path.join(DIR,'control.json'),'utf8'));
  if(j.action==='stop'){ log('stop control, exiting'); process.exit(0);} }catch{} }, 2000);
(async () => {
  if (!globalThis.crypto) { try { globalThis.crypto = require('node:crypto').webcrypto; } catch {} }
  log('MultiWA phone Node starting', process.version, 'data', DATA, 'tmp', TMP_DIR);
  const srv = await import('./local-server.mjs');
  await srv.startLocalServer(18765);
  state = 'ready'; writeStatus(); log('local server ready 127.0.0.1:18765');
  await import('./relay.mjs');
  log('relay started (multi-account)');
})().catch(e=>{ state='error'; lastErr=String(e&&e.stack||e); log('fatal:',lastErr); writeStatus(); });
