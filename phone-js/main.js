'use strict';
/* MultiWA on-phone entry - Android Agent bridge pattern (CJS main,
 * dynamic ESM import after tmpdir/crypto patches). Multi-account Baileys
 * + local API server inside embedded Node 18.20.4. No external server. */
const fs = require('fs'); const path = require('path');
// v1.44: owner Log showed WhatsApp connects dying on IPv6 ETIMEDOUT
// (408) while IPv4 worked. Prefer IPv4 and race families so a broken
// IPv6 route on the phone network cannot stall every reconnect.
try { require('dns').setDefaultResultOrder('ipv4first'); } catch {}
try { require('net').setDefaultAutoSelectFamily(true); } catch {}
const CONFIG_PATH = process.argv[2] || path.join(__dirname, 'config.json');
const DIR = path.dirname(path.resolve(CONFIG_PATH)); // filesDir/node-bridge
const DATA = process.env.DATA_DIR || path.join(DIR, 'wa-data');
try { fs.mkdirSync(path.join(DATA, 'auth'), { recursive: true }); } catch {}
process.env.DATA_DIR = DATA;
process.env.WORKER_URL = 'http://127.0.0.1:18765';
// Per-install random local secret (app-private wa-data/local-secret.json),
// shared with the Android UI and local-server. Whoever starts first
// creates it atomically; the fixed 'local-relay' key is gone. Never logged.
process.env.RELAY_KEY = (() => {
  const crypto = require('crypto');
  const file = path.join(DATA, 'local-secret.json');
  for (let i = 0; i < 50; i++) {
    try { const j = JSON.parse(fs.readFileSync(file, 'utf8'));
      if (/^[0-9a-f]{64}$/.test(j.app || '') && /^[0-9a-f]{64}$/.test(j.relay || '')) return j.relay;
      throw new Error('bad secret shape'); } catch {
      // Crash between 'wx' create and write bricked every start: repair
      // an invalid file older than the grace period.
      try { const st = fs.statSync(file);
        if (Date.now() - st.mtimeMs > 10000) fs.renameSync(file, file + '.corrupt-' + Date.now()); } catch {}
    }
    try { const fresh = { app: crypto.randomBytes(32).toString('hex'), relay: crypto.randomBytes(32).toString('hex') };
      const fd = fs.openSync(file, 'wx', 0o600); fs.writeSync(fd, JSON.stringify(fresh)); fs.closeSync(fd);
      return fresh.relay; } catch (e) { if (e.code !== 'EEXIST') throw e; }
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 100);
  }
  throw new Error('local secret file unreadable');
})();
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
function log(...a){ const msg=a.map(x=>x instanceof Error?x.message:String(x)).join(' ');
  const l=new Date().toISOString()+' '+msg;
  // Console wrapper adds its own timestamp; passing the stamped line
  // printed the time twice. File keeps the stamp, console gets plain.
  try{console.log(msg);}catch{} try{fs.appendFileSync(LOG,l+'\n');}catch{} }
function writeStatus(){ try{ const tmp=STATUS+'.tmp';
  fs.writeFileSync(tmp, JSON.stringify({state,error:lastErr,stage:'messenger',updatedAt:Date.now()}));
  fs.renameSync(tmp,STATUS);}catch{} }
process.on('unhandledRejection', e=>{ lastErr=String(e&&e.message||e); log('unhandled:',lastErr); writeStatus(); });
process.on('uncaughtException', e=>{ lastErr=String(e&&e.message||e); log('uncaught (exiting for clean restart):',lastErr); state='error'; writeStatus(); setTimeout(()=>process.exit(1),500); });
setInterval(writeStatus, 20000); writeStatus();
// Keep bridge.log bounded (it grew forever): trim to the last 256 KB
// whenever it passes 2 MB, checked hourly and once at startup.
function trimLog(){ try{ const st=fs.statSync(LOG); if(st.size>2*1024*1024){
  const fd=fs.openSync(LOG,'r'); const buf=Buffer.alloc(256*1024);
  fs.readSync(fd,buf,0,buf.length,st.size-buf.length); fs.closeSync(fd);
  fs.writeFileSync(LOG,buf); } }catch{} }
trimLog(); setInterval(trimLog, 3600000);
// control.json stop (NodeService.onDestroy) -> exit process for fresh restart
setInterval(()=>{ try{ const j=JSON.parse(fs.readFileSync(path.join(DIR,'control.json'),'utf8'));
  if(j.action==='stop'){ log('stop control, exiting'); process.exit(0);} }catch{} }, 5000);

// Android Agent lesson (wa-baileys.js): embedded Node 18.20.4 without ICU.
// whatsapp-rust-bridge does new TextDecoder('utf-8',{fatal:true}) at import
// and throws on the phone, killing Baileys import before any QR, while the
// local server still runs -> account forever "offline", no QR. Install the
// same polyfills BEFORE importing relay/Baileys.
function installNode18Polyfills(){
  try{ const NativeTD=globalThis.TextDecoder; let ok=false;
    try{ new NativeTD('utf-8',{ignoreBOM:true,fatal:true}); ok=true; }catch{}
    if(!ok){
      const validUtf8=(b,allowIncomplete)=>{ for(let i=0;i<b.length;){ const c=b[i];
        if(c<0x80){i++;continue;} let need,min;
        if((c&0xe0)===0xc0){need=1;min=0x80;} else if((c&0xf0)===0xe0){need=2;min=0x800;}
        else if((c&0xf8)===0xf0){need=3;min=0x10000;} else return -1;
        if(i+need>=b.length) return allowIncomplete?i:-1;
        let cp=c&(0x7f>>(need+1));
        for(let j=1;j<=need;j++){ if((b[i+j]&0xc0)!==0x80) return -1; cp=(cp<<6)|(b[i+j]&0x3f); }
        if(cp<min||cp>0x10ffff||(cp>=0xd800&&cp<=0xdfff)) return -1; i+=need+1; } return b.length; };
      class TextDecoderNoICU{ constructor(label='utf-8',opts={}){ this.encoding=String(label).toLowerCase();
          this.fatal=!!(opts&&opts.fatal); this.ignoreBOM=!!(opts&&opts.ignoreBOM); this._pending=new Uint8Array(0);
          try{ this._inner=new NativeTD(label,{ignoreBOM:this.ignoreBOM}); }catch{ this._inner=new NativeTD('utf-8'); } }
        decode(input,opts={}){ if(input===undefined){ this._pending=new Uint8Array(0); return ''; }
          let bytes=input instanceof Uint8Array?input:ArrayBuffer.isView(input)?new Uint8Array(input.buffer,input.byteOffset,input.byteLength):new Uint8Array(input);
          if(this._pending.length){ const m=new Uint8Array(this._pending.length+bytes.length); m.set(this._pending); m.set(bytes,this._pending.length); bytes=m; this._pending=new Uint8Array(0); }
          const stream=!!(opts&&opts.stream);
          if(this.fatal&&/utf-?8/.test(this.encoding)){ const ok2=validUtf8(bytes,stream);
            if(ok2<0) throw new TypeError('The encoded data was not valid for encoding utf-8');
            if(stream&&ok2<bytes.length){ this._pending=bytes.slice(ok2); bytes=bytes.slice(0,ok2); } }
          let out=this._inner.decode(bytes);
          if(!this.ignoreBOM&&out.charCodeAt(0)===0xfeff) out=out.slice(1); return out; } }
      Object.defineProperty(globalThis,'TextDecoder',{value:TextDecoderNoICU,configurable:true,writable:true});
    }
  }catch(e){ log('TextDecoder polyfill failed:',e.message); }
  try{ const wc=require('node:crypto').webcrypto;
    if(wc&&wc.subtle&&globalThis.crypto!==wc) Object.defineProperty(globalThis,'crypto',{value:wc,configurable:true,writable:true}); }catch{}
  try{
    if(typeof globalThis.atob!=='function') globalThis.atob=(x)=>Buffer.from(String(x),'base64').toString('binary');
    if(typeof globalThis.btoa!=='function') globalThis.btoa=(x)=>Buffer.from(String(x),'binary').toString('base64');
    if(typeof URL.canParse!=='function') URL.canParse=(u,b)=>{ try{ new URL(u,b); return true; }catch{ return false; } };
    const A=Array.prototype;
    if(!A.toSorted) A.toSorted=function(f){ return [...this].sort(f); };
    if(!A.toReversed) A.toReversed=function(){ return [...this].reverse(); };
    if(!A.toSpliced) A.toSpliced=function(...a){ const c=[...this]; c.splice(...a); return c; };
    if(!A.findLast) A.findLast=function(f,t){ for(let i=this.length-1;i>=0;i--) if(f.call(t,this[i],i,this)) return this[i]; return undefined; };
    if(!A.findLastIndex) A.findLastIndex=function(f,t){ for(let i=this.length-1;i>=0;i--) if(f.call(t,this[i],i,this)) return i; return -1; };
    if(!Promise.withResolvers) Promise.withResolvers=function(){ let resolve,reject; const promise=new Promise((res,rej)=>{resolve=res;reject=rej;}); return {promise,resolve,reject}; };
    if(!Object.groupBy) Object.groupBy=function(items,cb){ const o=Object.create(null); let i=0; for(const v of items){ const k=cb(v,i++); (o[k]||(o[k]=[])).push(v); } return o; };
    if(typeof Symbol!=='undefined'&&typeof Symbol.dispose!=='symbol') Symbol.dispose=Symbol.for('Symbol.dispose');
    if(typeof Symbol!=='undefined'&&typeof Symbol.asyncDispose!=='symbol') Symbol.asyncDispose=Symbol.for('Symbol.asyncDispose');
  }catch{}
  // WASM SIMD probe (Agent): if SIMD validates but cannot compile, force
  // whatsapp-rust-bridge non-SIMD build before Baileys import.
  try{ const simd=new Uint8Array([0,97,115,109,1,0,0,0,1,5,1,96,0,1,123,3,2,1,0,10,10,1,8,0,65,0,253,15,253,98,11]);
    if(WebAssembly.validate(simd)){ try{ new WebAssembly.Module(simd); }catch{ process.env.WHATSAPP_RUST_BRIDGE_FORCE_NOSIMD='1'; log('WASM SIMD compile failed, forcing no-SIMD'); } }
  }catch{}
}

(async () => {
  installNode18Polyfills();
  log('MultiWA phone Node starting', process.version, 'data', DATA, 'tmp', TMP_DIR);
  const srv = await import('./local-server.mjs');
  await srv.startLocalServer(18765);
  log('local server ready 127.0.0.1:18765');
  // v1.64 ROOT CAUSE status stuck "starting": relay.mjs top level is a
  // while(true) sync loop, so await import() NEVER resolves and state
  // never became ready. Mark ready and run relay without awaiting it.
  state = 'ready'; writeStatus(); log('relay starting (multi-account)');
  (async () => {
    for (let attempt = 1; ; attempt++) {
      try { await import('./relay.mjs'); break; }
      catch (e) {
        if (attempt >= 3) { state = 'error'; lastErr = String(e && e.message || e); writeStatus(); log('relay import failed:', lastErr); break; }
        log('relay import failed (attempt ' + attempt + '), retrying:', e && e.message || e);
        await new Promise(r => setTimeout(r, 5000 * attempt));
      }
    }
  })();
})().catch(e=>{ state='error'; lastErr=String(e&&e.stack||e); log('fatal:',lastErr); writeStatus(); });
