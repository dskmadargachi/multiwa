// Baileys relay: runs one WhatsApp session per account listed in the Cloudflare Worker.
import makeWASocket, {
  useMultiFileAuthState,
  proto,
  messageSecretCrypto,
  getBinaryNodeChild,
  getBinaryNodeChildren,
  DisconnectReason,
  fetchLatestBaileysVersion,
  fetchLatestWaWebVersion,
  DEFAULT_CONNECTION_CONFIG,
  Browsers,
  downloadMediaMessage,
  normalizeMessageContent,
} from '@whiskeysockets/baileys'
import pino from 'pino'
import fs from 'node:fs'
import { spawn } from 'node:child_process'
import https from 'node:https'
import http from 'node:http'
// v1.45: dns.setDefaultResultOrder('ipv4first') in main.js does NOT bind
// undici fetch / ws / axios - owner Log phone-41 still hit IPv6
// ETIMEDOUT and version fetch fell back to bundled. Force family 4 at
// the agent level for socket, media fetch and version fetch.
const ipv4HttpsAgent = new https.Agent({ family: 4, keepAlive: false })
// v1.52: each account gets its OWN agent. Both accounts shared one
// https.Agent pool; when the phone froze/woke or the network flipped,
// both sockets died in the same millisecond (owner Log 05:04/05:12/
// 05:32 both 428/408 together) and then reconnected together.
const newAccountAgent = () => new https.Agent({ family: 4, keepAlive: false, maxSockets: 4 })
// Global socket-start gate: never create two WhatsApp sockets at once.
// After a freeze every overdue reconnect timer fires in the same tick;
// simultaneous starts collided and WhatsApp terminated both (428).
let lastSocketStartAt = 0
let startGateChain = Promise.resolve()
function acquireStartGate(id) {
  const run = async () => {
    const wait = Math.max(0, lastSocketStartAt + 5000 - Date.now())
    if (wait > 500) console.log(`[${id}] start gate: waiting ${Math.round(wait/1000)}s so accounts do not connect together`)
    if (wait) await sleep(wait)
    lastSocketStartAt = Date.now()
  }
  startGateChain = startGateChain.then(run, run)
  return startGateChain
}
const ipv4HttpAgent = new http.Agent({ family: 4, keepAlive: false })
// v1.57 persisted reconnect circuit breaker: Honor kills reset in-memory
// attempts, so backoff never survived. State file in DATA_DIR.
const RECONNECT_FILE = `${process.env.DATA_DIR || '.'}/reconnect-state.json`
let reconnectState = {}
try { reconnectState = JSON.parse(fs.readFileSync(RECONNECT_FILE, 'utf8')) || {} } catch {}
let reconnectSaveTimer = null
function saveReconnectState() {
  if (reconnectSaveTimer) return
  reconnectSaveTimer = setTimeout(() => { reconnectSaveTimer = null
    try { fs.writeFileSync(RECONNECT_FILE + '.tmp', JSON.stringify(reconnectState)); fs.renameSync(RECONNECT_FILE + '.tmp', RECONNECT_FILE) } catch {} }, 1000)
}
function loadReconnect(s, id) {
  const r = reconnectState[String(id)] || {}
  s.attempts = r.attempts || 0; s.consecutiveFail = r.consecutiveFail || 0
  s.lastCloseCode = r.lastCloseCode; s.lastCloseAt = r.lastCloseAt || 0
  s.breakerUntil = Math.min(r.breakerUntil || 0, Date.now() + 120000) // v1.59 cap persisted breaker
  s.breakerLevel = r.breakerLevel || 0 // v1.64: was inside the comment above, never loaded
  s.shortLives = r.shortLives || 0; s.lastGroupSync = r.lastGroupSync || 0
}
function persistReconnect(s, id) {
  reconnectState[String(id)] = { attempts: s.attempts || 0, consecutiveFail: s.consecutiveFail || 0,
    lastCloseCode: s.lastCloseCode, lastCloseAt: s.lastCloseAt || 0, breakerUntil: s.breakerUntil || 0,
    breakerLevel: s.breakerLevel || 0, shortLives: s.shortLives || 0, lastGroupSync: s.lastGroupSync || 0 }
  saveReconnectState()
}
let heavyChain = Promise.resolve()
function runHeavy(fn) { heavyChain = heavyChain.then(fn, fn); return heavyChain }

// Baileys can throw async errors (e.g. 428 "Connection Closed") while a
// socket is reconnecting. main.js already logs unhandled/uncaught once;
// registering a second handler here printed every such error twice.

const WORKER_URL = (process.env.WORKER_URL || 'http://127.0.0.1:18765').replace(/\/$/, '')
const RELAY_KEY = process.env.RELAY_KEY || '' // per-install secret from main.js, never a fixed key
const DEFAULT_CC = process.env.DEFAULT_CC || '91'

if (!WORKER_URL || !RELAY_KEY) {
  console.error('Set WORKER_URL and RELAY_KEY')
  process.exit(1)
}

// v1.45: every relay log line carries ISO time; account lines already
// carry [id], global lines get [relay]. No bodies/tokens ever logged.
if (!console.__mwTs) { console.__mwTs = true; const _log = console.log.bind(console)
  console.log = (...a) => (typeof a[0] === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}/.test(a[0]))
    ? _log(...a) : _log(new Date().toISOString(), ...a) }
const sessions = new Map() // id (string) -> { sock, status, qr, stopped }
const pairingCooldown = new Map() // account id -> next allowed pairing request ms (failure cooldown, anti-restriction)
// Recent messages by wa_id for Baileys getMessage (retry/decrypt requests).
// Without it, retry receipts and view-once re-downloads silently fail.
const recentMessages = new Map() // account:wa_id -> message (same wa_id on two accounts must not collide)
function rememberMessage(m, accountId = '') {
  if (!m?.key?.id || !m.message) return
  const k = accountId + ':' + m.key.id
  recentMessages.delete(k); recentMessages.set(k, m.message)
  while (recentMessages.size > 500) recentMessages.delete(recentMessages.keys().next().value)
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
// Rate-limited log: the same failure repeating every few seconds (sync
// error, QR rotation, version fetch) buried the useful lines in the
// owner's Log. First occurrence prints, repeats inside the window are
// counted and summarised once when the window passes.
const logOnceState = new Map()
function logOnce(key, msg, windowMs = 60000) {
  const nowMs = Date.now()
  const st = logOnceState.get(key)
  if (!st || nowMs - st.at >= windowMs) {
    if (st?.suppressed) console.log(`${msg} (repeated ${st.suppressed} more times)`)
    else console.log(msg)
    logOnceState.set(key, { at: nowMs, suppressed: 0 })
  } else st.suppressed++
}
const AUTH_ROOT = process.env.AUTH_DIR || 'auth'
const authDir = (id) => `${AUTH_ROOT}/${id}`

const toJid = (num) => {
  const raw = String(num)
  if (raw.startsWith('g:')) return `${raw.slice(2)}@g.us`      // group chat
  if (raw === 'status') return 'status@broadcast'             // status feed
  let n = raw.replace(/\D/g, '')
  if (n.length === 10) n = DEFAULT_CC + n
  return `${n}@s.whatsapp.net`
}

async function relay(path, body = {}, retried = false) {
  let r
  try {
    r = await fetch(WORKER_URL + path, {
      method: 'POST',
      // v1.44: undici pooled a keep-alive socket the local server had
      // already closed -> repeated ECONNRESET/UND_ERR_SOCKET sync errors
      // in the owner Log. One short local call every 3s does not need
      // pooling; a fresh socket cannot be stale.
      headers: { 'x-api-key': RELAY_KEY, 'content-type': 'application/json', connection: 'close' },
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(15000),
    })
  } catch (e) {
    // Bare "fetch failed" hid the real cause in the owner's Log. The
    // local server runs in this same Node process, so a failure here
    // means the event loop was blocked (timeout) or the server died
    // (ECONNREFUSED) - say which.
    const cause = e?.cause?.code || e?.cause?.message || ''
    // The 3s sync is a lease heartbeat: retrying it once after a reset
    // is safe (server dedupes jobs) and stops one stale socket from
    // looking like a dead local server in the Log.
    if (!retried && path === '/api/relay/sync' &&
        ['ECONNRESET', 'UND_ERR_SOCKET', 'EPIPE'].includes(cause)) {
      await sleep(300)
      return relay(path, body, true)
    }
    const msg = e?.name === 'TimeoutError' ? 'local server timed out (event loop busy?)'
      : (e?.message || String(e))
    throw new Error(cause && !msg.includes(cause) ? `${msg} (${cause})` : msg)
  }
  if (!r.ok) { const e = new Error(`Worker ${r.status}`); e.status = r.status; throw e }
  return r.json()
}

// Persistent retry queue for relay -> local-server reports. Before, a
// failed incoming/event/ack/contacts POST was swallowed (.catch(()=>{}))
// and the message was lost. Now it is written to disk (app-private) and
// retried with backoff until the local server accepts it; the server
// dedupes by wa_id, so a retry after a lost response is harmless.
const DATA_DIR = process.env.DATA_DIR || '.'
const RETRY_FILE = `${DATA_DIR}/relay-retry.json`
let retryQueue = []
try { retryQueue = JSON.parse(fs.readFileSync(RETRY_FILE, 'utf8')) || [] } catch {}
if (!Array.isArray(retryQueue)) retryQueue = []
let retrySaveTimer = null
function saveRetryQueue() {
  clearTimeout(retrySaveTimer)
  retrySaveTimer = setTimeout(() => {
    try { fs.writeFileSync(RETRY_FILE + '.tmp', JSON.stringify(retryQueue.slice(-1000)))
      fs.renameSync(RETRY_FILE + '.tmp', RETRY_FILE) } catch {}
  }, 200)
}
function relayQueued(path, body) {
  return relay(path, body).catch((e) => {
    // Permanent 4xx (bad/unknown account) will never succeed: queueing it
    // for 7 days only grows a plaintext store of message bodies/secrets.
    if (e.status && e.status >= 400 && e.status < 500 && ![401, 403, 408, 429].includes(e.status)) {
      logOnce('relay-drop-' + path + '-' + e.status, `relay report dropped (permanent ${e.status}): ${path}`)
      return null
    }
    retryQueue.push({ path, body, tries: 0, next_at: Date.now() + 5000, created_at: Date.now() })
    if (retryQueue.length > 1000) {
      const dropped = retryQueue.length - 1000
      retryQueue = retryQueue.slice(-1000)
      logOnce('relay-retry-cap', `relay retry queue full: dropped ${dropped} oldest report(s)`, 3600000)
    }
    saveRetryQueue()
    console.log('relay report queued for retry:', path, e.message)
    return null
  })
}
let retryBusy = false
async function flushRetryQueue() {
  if (retryBusy || !retryQueue.length) return
  retryBusy = true
  try {
    const nowMs = Date.now()
    const due = retryQueue.filter((q) => (q.next_at || 0) <= nowMs).slice(0, 20)
    for (const q of due) {
      try { await relay(q.path, q.body); retryQueue = retryQueue.filter((x) => x !== q) }
      catch (e) {
        if (e.status && e.status >= 400 && e.status < 500 && ![401, 403, 408, 429].includes(e.status)) {
          retryQueue = retryQueue.filter((x) => x !== q); continue
        }
        q.tries = (q.tries || 0) + 1
        q.next_at = Date.now() + Math.min(5 * 60 * 1000, 5000 * 2 ** Math.min(q.tries, 6))
        if (Date.now() - (q.created_at || 0) > 7 * 24 * 3600 * 1000) {
          console.log('relay retry dropped after 7 days:', q.path)
          retryQueue = retryQueue.filter((x) => x !== q)
        }
      }
    }
    if (due.length) saveRetryQueue()
  } finally { retryBusy = false }
}
setInterval(() => { flushRetryQueue().catch(() => {}) }, 10000)

// Dedupe store for claimed jobs/actions/commands: if the server ever
// hands the same uid again (lease expired while a slow send finished,
// status report lost), never send twice — re-report the stored result.
const DONE_FILE = `${DATA_DIR}/relay-done.json`
let doneJobs = {}
try { doneJobs = JSON.parse(fs.readFileSync(DONE_FILE, 'utf8')) || {} } catch {}
function rememberDone(uid, result) {
  if (!uid) return
  const clean = { ...result }
  if (clean.result && typeof clean.result === 'object') {
    clean.result = { ...clean.result }
    delete clean.result.link; delete clean.result.code // invite links / pairing codes never persist
  }
  doneJobs[uid] = { ...clean, at: Date.now() }
  const keys = Object.keys(doneJobs)
  if (keys.length > 5000) {
    const old = keys.sort((a, b) => (doneJobs[a].at || 0) - (doneJobs[b].at || 0)).slice(0, keys.length - 5000)
    for (const k of old) delete doneJobs[k]
    logOnce('done-prune', `relay done-store pruned ${old.length} oldest entr(ies)`, 3600000)
  }
  try { fs.writeFileSync(DONE_FILE + '.tmp', JSON.stringify(doneJobs)); fs.renameSync(DONE_FILE + '.tmp', DONE_FILE) } catch {}
}
// Uids currently being worked on, reported every sync as the heartbeat
// that keeps their server-side lease alive.
const activeJobs = new Set(), activeActions = new Set(), activeCommands = new Set()
const sentWaIds = new Set() // account:wa_id own sends, to skip their fromMe echo
const incomingInFlight = new Set() // account:wa_id currently processing (dedupe before media download)
// v1.56: bounded incoming pipeline. An offline/history burst spawned one
// async task per message, all posting to the local server at once; the
// resulting db-stringify/CPU storm froze the event loop, keepalive
// 408'd, and the next catch-up burst repeated it. Max 4 at a time.
let incomingActive = 0
const incomingWaiters = []
async function incomingSlot() {
  if (incomingActive < 4) { incomingActive++; return }
  await new Promise((res) => incomingWaiters.push(res)) // slot transferred by releaser
}
function incomingRelease() {
  const next = incomingWaiters.shift()
  if (next) next() // slot transfers directly, count unchanged
  else incomingActive--
}
const incomingDone = new Map() // account:wa_id -> at, completed (media saved or none needed)


const subscribed = new Map() // presence subscriptions we already made
let presenceEvents = 0, presenceOnline = 0, presenceLogAt = 0 // v1.63 diagnostics
const waExistsCache = new Map() // account:number -> { at, exists, jid }
const MAX_MEDIA = 25 * 1024 * 1024
const MEDIA_KINDS = {
  imageMessage: 'image', videoMessage: 'video', ptvMessage: 'video', audioMessage: 'audio',
  documentMessage: 'document', stickerMessage: 'sticker',
}

// Unwrap ephemeral / view-once wrappers so the real message is visible.
// v1.16: WhatsApp/Baileys 7 also wraps view-once media in
// viewOnceMessageV2Extension (and sometimes nests it inside ephemeral /
// deviceSent wrappers). The old fixed list missed those, so kindKey was
// null, the payload had no body and no media, and the message was dropped
// silently - the owner saw nothing at all. Unwrap generically: any
// single wrapper object carrying a nested .message is peeled.
const WRAPPERS = ['ephemeralMessage', 'viewOnceMessage', 'viewOnceMessageV2',
  'viewOnceMessageV2Extension', 'documentWithCaptionMessage', 'deviceSentMessage',
  'botInvokeMessage', 'editedMessage', 'associatedChildMessage', 'spoilerMessage',
  'groupStatusMessage', 'groupStatusMessageV2', 'pollCreationOptionImageMessage',
  'audioStickerMessage', 'groupMentionedMessage']
function unwrap(message) {
  let m = message
  for (let i = 0; i < 6; i++) {
    if (!m || typeof m !== 'object') break
    let inner = null
    for (const w of WRAPPERS) if (m[w]?.message) { inner = m[w].message; break }
    if (!inner) break
    m = inner
  }
  return m
}
// Some clients wrap view-once media beside senderKeyDistributionMessage /
// messageContextInfo, so the top level has no imageMessage/videoMessage and
// the message was dropped with no bubble at all. Search the whole object.
function deepFindMedia(obj, depth = 0) {
  if (!obj || typeof obj !== 'object' || depth > 8) return null
  for (const k of Object.keys(MEDIA_KINDS)) {
    const v = obj[k]
    if (v && typeof v === 'object' && (v.mediaKey || v.url || v.directPath)) return { kindKey: k, info: v, holder: obj }
  }
  for (const v of Object.values(obj)) {
    const hit = deepFindMedia(v, depth + 1)
    if (hit) return hit
  }
  return null
}
// Template/button/interactive media lives in a known holder
// (hydratedTemplate / header). A blind deep search also finds QUOTED
// media inside contextInfo and tries to download that as this message's
// file ("template media download fail"). Only actual holders count.
function findActualMedia(msg) {
  const holders = [msg, msg?.templateMessage?.hydratedTemplate,
    msg?.buttonsMessage, msg?.buttonsMessage?.header,
    msg?.interactiveMessage?.header,
    msg?.templateMessage?.hydratedTemplate?.hydratedContent,
    msg?.templateMessage?.fourRowTemplate?.content,
    msg?.documentWithCaptionMessage?.message]
  for (const h of holders) {
    if (!h || typeof h !== 'object') continue
    for (const k of Object.keys(MEDIA_KINDS)) {
      const v = h[k]
      if (v && typeof v === 'object' && (v.mediaKey || v.url || v.directPath))
        return { kindKey: k, info: v, holder: h }
    }
  }
  return null
}
function templateText(msg) {
  const t = msg?.templateMessage?.hydratedTemplate
  return msg?.buttonsMessage?.contentText || t?.hydratedContentText || t?.hydratedTitleText ||
    msg?.interactiveMessage?.body?.text || msg?.interactiveMessage?.header?.title || ''
}
// View-once can be signalled by the wrapper name at any nesting level or by
// viewOnce:true on the media itself.
function isViewOnce(message, unwrapped) {
  if (unwrapped?.imageMessage?.viewOnce || unwrapped?.videoMessage?.viewOnce ||
      unwrapped?.ptvMessage?.viewOnce || unwrapped?.audioMessage?.viewOnce) return true
  let m = message
  for (let i = 0; i < 6 && m && typeof m === 'object'; i++) {
    if (m.viewOnceMessage || m.viewOnceMessageV2 || m.viewOnceMessageV2Extension) return true
    let inner = null
    for (const w of WRAPPERS) if (m[w]?.message) { inner = m[w].message; break }
    if (!inner) break
    m = inner
  }
  return false
}

async function uploadMedia(buf, name, mime) {
  const r = await fetch(`${WORKER_URL}/api/relay/media?name=${encodeURIComponent(name)}&mime=${encodeURIComponent(mime)}`, {
    method: 'POST',
    headers: { 'x-api-key': RELAY_KEY, 'content-type': 'application/octet-stream' },
    body: buf,
    signal: AbortSignal.timeout(120000),
  })
  if (!r.ok) throw new Error(`media upload ${r.status}`)
  return (await r.json()).key
}

// Cap concurrent incoming-media downloads: a burst of big files used
// to download all at once and OOM / stall the phone.
let mediaInFlight = 0
const mediaWaiters = []
async function mediaSlot() {
  if (mediaInFlight < 3) { mediaInFlight++; return }
  await new Promise((r) => mediaWaiters.push(r))
  mediaInFlight++
}
function mediaRelease() {
  mediaInFlight = Math.max(0, mediaInFlight - 1)
  const next = mediaWaiters.shift()
  if (next) next()
}
// Global fetch (undici) ignores the IPv4 agent above and can stall on a
// broken IPv6 route; fetch external pictures over https family:4 with a
// hard size cap instead.
function fetchIPv4Buffer(url, maxBytes = 2 * 1024 * 1024, timeoutMs = 20000) {
  return new Promise((resolve, reject) => {
    let u; try { u = new URL(url) } catch { return reject(new Error('bad url')) }
    if (u.protocol !== 'https:') return reject(new Error('bad url'))
    const req = https.get(u, { agent: ipv4HttpsAgent, family: 4 }, (res) => {
      if (res.statusCode < 200 || res.statusCode >= 300) { res.resume(); return reject(new Error('http ' + res.statusCode)) }
      const chunks = []; let size = 0
      res.on('data', (c) => { size += c.length; if (size > maxBytes) { req.destroy(new Error('too large')); return } chunks.push(c) })
      res.on('end', () => resolve({ buf: Buffer.concat(chunks), mime: res.headers['content-type'] || '' }))
      res.on('error', reject)
    })
    req.setTimeout(timeoutMs, () => req.destroy(new Error('timed out')))
    req.on('error', reject)
  })
}
async function downloadFromWorker(key) {
  const r = await fetch(`${WORKER_URL}/api/relay/media/${key}`, { headers: { 'x-api-key': RELAY_KEY }, signal: AbortSignal.timeout(60000) })
  if (!r.ok) throw new Error(`media fetch ${r.status}`)
  return Buffer.from(await r.arrayBuffer())
}


const lidToPn = new Map()          // "1234@lid" -> "9198...": WhatsApp sometimes uses an internal id instead of the number
const groupNames = new Map()       // "account:groupId" -> { name, at }

async function pnOf(sock, jid) {
  if (!jid) return ''
  if (!jid.endsWith('@lid')) return jid.split('@')[0].split(':')[0]
  if (lidToPn.has(jid)) return lidToPn.get(jid)
  try {
    const pn = await sock.signalRepository?.lidMapping?.getPNForLID?.(jid)
    if (pn) { const n = pn.split('@')[0].split(':')[0]; lidToPn.set(jid, n)
      while (lidToPn.size > 5000) lidToPn.delete(lidToPn.keys().next().value); return n }
  } catch { /* not available in this Baileys version */ }
  return jid.split('@')[0].split(':')[0]
}

async function groupName(id, sock, groupJid) {
  const k = id + ':' + groupJid
  const c = groupNames.get(k)
  if (c && Date.now() - c.at < 6 * 3600 * 1000) return c.name
  try {
    const md = await sock.groupMetadata(groupJid)
    groupNames.set(k, { name: md.subject || '', at: Date.now() })
    while (groupNames.size > 1000) groupNames.delete(groupNames.keys().next().value)
    return md.subject || ''
  } catch { return c?.name || '' }
}

// WhatsApp plays voice notes only as OGG/Opus. The app records that directly on Android 10+; for anything else
// we convert with ffmpeg if it is installed (Termux: pkg install ffmpeg). Without ffmpeg the original is sent.
function toOpus(buf) {
  return new Promise((resolve) => {
    let done = false
    const fin = (v) => { if (!done) { done = true; resolve(v) } }
    try {
      const p = spawn('ffmpeg', ['-v', 'error', '-i', 'pipe:0', '-vn', '-c:a', 'libopus', '-b:a', '32k', '-ar', '16000', '-ac', '1', '-f', 'ogg', 'pipe:1'])
      const out = []
      p.stdout.on('data', (d) => out.push(d))
      p.on('error', () => fin(null))
      p.stdin.on('error', () => {})
      p.on('close', (code) => fin(code === 0 && out.length ? Buffer.concat(out) : null))
      p.stdin.end(buf)
      setTimeout(() => { try { p.kill() } catch {} ; fin(null) }, 30000)
    } catch { fin(null) }
  })
}
const isOpus = (mime) => /ogg|opus/i.test(mime || '')

async function syncGroups(id, sock) {
  const all = await sock.groupFetchAllParticipating()
  const groups = Object.values(all || {}).map((g) => ({ id: g.id, name: g.subject || '' }))
  // replace:true even when zero, so left/deleted groups reconcile away
  await relayQueued('/api/relay/groups', { account: Number(id), groups, replace: true })
}

function applyPresence(id, s, attempt = 0) {
  // Serialize per account: overlapping toggle writes could finish out of
  // order and leave the wrong privacy state / appliedHide.
  s.presenceChain = (s.presenceChain || Promise.resolve())
    .then(() => applyPresenceInner(id, s, attempt)).catch(() => {})
  return s.presenceChain
}
async function applyPresenceInner(id, s, attempt = 0) {
  if (!s?.sock || s.status !== 'online') return
  const sockAtStart = s.sock
  // Hide-double-tick uses the same presence mechanism Baileys itself uses:
  // presence 'unavailable' makes Baileys send 'inactive' receipts instead of
  // delivery receipts, so the sender keeps a single tick from THIS device.
  // (The owner's primary phone app can still deliver -> double tick.)
  try { await s.sock.sendPresenceUpdate((s.hideOnline || s.hideDoubleTick) ? 'unavailable' : 'available') } catch {}
  // Last-seen privacy follows the same toggle, but only push the WhatsApp
  // privacy setting when the toggle actually changed: re-writing it on
  // every reconnect is needless account churn (and overrides a last-seen
  // choice the owner made in WhatsApp itself).
  const hideKey = (s.hideOnline ? '1' : '0') + (s.hideLastSeen ? '1' : '0')
  // Never push 'all' just because we (re)connected or logged out: only
  // write the privacy setting when a hide toggle is/was actually on.
  const needPush = s.appliedHide !== hideKey &&
    (hideKey !== '00' || (s.appliedHide && s.appliedHide !== '00'))
  if (needPush) {
    // Baileys 7.2.2 has NO updatePrivacySettings() - the old call was
    // silently skipped by its own guard, so last-seen never hid. The real
    // API is updateLastSeenPrivacy(value) / updateOnlinePrivacy(value).
    try {
      await sockAtStart.updateLastSeenPrivacy(s.hideLastSeen ? 'none' : 'all')
      if (s.sock !== sockAtStart) return // replaced mid-write: new socket reapplies
      await sockAtStart.updateOnlinePrivacy(s.hideOnline ? 'match_last_seen' : 'all')
      if (s.sock !== sockAtStart) return
      s.appliedHide = hideKey; try { fs.writeFileSync(`${authDir(id)}/.applied-hide`, hideKey) } catch {}
      s.privacyError = ''
      console.log(`[${id}] (${s.name || 'account'}) last-seen privacy -> ${s.hideLastSeen ? 'none (hidden)' : 'all'}, online -> ${s.hideOnline ? 'match_last_seen' : 'all'}`)
    } catch (e) {
      // Surface the failure in the app (Privacy screen) and retry with
      // backoff instead of failing silently forever.
      s.privacyError = 'Privacy setting could not be applied: ' + e.message + ' (retrying)'
      console.log(`[${id}] last-seen privacy failed: ${e.message}`)
      if (attempt < 5) setTimeout(() => applyPresence(id, s, attempt + 1).catch(() => {}),
        Math.min(5 * 60 * 1000, 10000 * 2 ** attempt))
    }
  }
}
// ---- WhatsApp version handling (428 root cause) ----
// Old bug: fetchLatest* never throw on failure, they return
// {version: <bundled>, isLatest:false}. The old code cached that bundled
// version as if fresh for 6 hours, so one failed/timed-out fetch pinned
// every reconnect to a stale version and WhatsApp closed each connect
// with 428, with no refetch attempt for hours. Now: only a live
// isLatest version is cached (and persisted to disk so an app restart
// keeps it); a failed fetch falls back to the NEWER of last-known-good
// and bundled, and retries with its own backoff instead of blocking
// every start for 2x8s. Concurrent account starts share one fetch.
const BUNDLED_VERSION = Array.isArray(DEFAULT_CONNECTION_CONFIG?.version)
  ? DEFAULT_CONNECTION_CONFIG.version : undefined
const VERSION_FILE = `${DATA_DIR}/wa-version.json`
function cmpVersion(a, b) {
  if (!Array.isArray(a)) return -1
  if (!Array.isArray(b)) return 1
  for (let i = 0; i < 3; i++) { const d = (a[i] || 0) - (b[i] || 0); if (d) return d }
  return 0
}
const newerVersion = (a, b) => (cmpVersion(a, b) >= 0 ? a : b)
let versionCache = { at: 0, version: undefined, source: '' }
try {
  const j = JSON.parse(fs.readFileSync(VERSION_FILE, 'utf8'))
  if (Array.isArray(j.version)) versionCache = { at: Number(j.at) || 0, version: j.version, source: 'saved' }
} catch {}
let versionInFlight = null, versionNextTry = 0, versionFails = 0, versionInvalidatedAt = 0
function bestKnownVersion() { return newerVersion(versionCache.version, BUNDLED_VERSION) }
function invalidateVersionCache(why) {
  // A 428 close can mean the cached version went stale. Drop its
  // freshness (keep it as fallback) so the next start refetches, but
  // at most once per 10 minutes so a network-caused 428 loop cannot
  // turn into a version-fetch loop.
  if (Date.now() - versionInvalidatedAt < 10 * 60 * 1000) return
  versionInvalidatedAt = Date.now()
  versionCache = { ...versionCache, at: 0 }
  versionNextTry = 0
  logOnce('version-invalidate', `WA version cache invalidated (${why}) - will refetch`, 10 * 60 * 1000)
}
async function fetchVersion() {
  if (versionCache.version && Date.now() - versionCache.at < 6 * 3600 * 1000)
    return bestKnownVersion()
  if (Date.now() < versionNextTry) return bestKnownVersion()
  if (versionInFlight) return versionInFlight
  versionInFlight = (async () => {
    // Both sources in parallel with a hard cap each: sequential 8s+8s
    // stalls delayed every socket start (and every QR) on a bad network.
    // Baileys 7.2.4 fetchLatest* use undici fetch (dispatcher option,
    // no httpsAgent support) - IPv6 timeouts bypassed family 4. Fetch
    // both sources ourselves over https with family 4.
    const httpsGet = (url) => new Promise((resolve, reject) => {
      const req = https.get(url, { agent: ipv4HttpsAgent, family: 4,
        headers: { accept: '*/*', referer: 'https://web.whatsapp.com/', 'user-agent': 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36' } }, (res) => {
        if (res.statusCode !== 200) { res.resume(); return reject(new Error('HTTP ' + res.statusCode)) }
        let d = ''; res.setEncoding('utf8')
        res.on('data', (c) => { d += c; if (d.length > 2e6) req.destroy(new Error('response too large')) })
        res.on('end', () => resolve(d))
        res.on('aborted', () => reject(new Error('response aborted')))
        res.on('error', reject)
      })
      req.setTimeout(6000, () => req.destroy(new Error('timed out after 6s')))
      req.on('error', reject)
    })
    const attempt = async (label, fn) => {
      const version = await fn()
      if (Array.isArray(version)) return { label, version }
      throw new Error('not latest')
    }
    const results = await Promise.allSettled([
      attempt('WA Web', async () => {
        const t = await httpsGet('https://web.whatsapp.com/sw.js')
        const rev = t.match(/\\?"client_revision\\?":\s*(\d+)/)?.[1]
        return rev ? [2, 3000, +rev] : null }),
      attempt('Baileys', async () => {
        const t = await httpsGet('https://raw.githubusercontent.com/WhiskeySockets/Baileys/master/src/Defaults/index.ts')
        const m = t.match(/const version = \[(\d+),\s*(\d+),\s*(\d+)\]/)
        return m ? [+m[1], +m[2], +m[3]] : null }),
      // v1.53 mirrors: owner Log raw.githubusercontent ETIMEDOUT
      // (185.199.109.133) + web.whatsapp.com/sw.js HTTP 400 together,
      // so every start fell back and refetched. jsDelivr/statically
      // serve the same Baileys file from different networks.
      attempt('Baileys-mirror', async () => {
        const t = await httpsGet('https://cdn.jsdelivr.net/gh/WhiskeySockets/Baileys@master/src/Defaults/index.ts')
        const m = t.match(/const version = \[(\d+),\s*(\d+),\s*(\d+)\]/)
        return m ? [+m[1], +m[2], +m[3]] : null }),
      attempt('WA Web root', async () => {
        const t = await httpsGet('https://web.whatsapp.com/')
        const rev = t.match(/\\?"client_revision\\?":\s*(\d+)/)?.[1]
        return rev ? [2, 3000, +rev] : null }),
    ])
    // v1.45: fetchLatestBaileysVersion can return the stale bundled
    // version as 'latest' when WA Web fetch fails; accepting it
    // overwrote a newer saved cache and pinned the old version for 6h
    // (owner Log: WA version 2.3000.1060042243 (Baileys)). Never accept
    // a fetched version older than best known; treat as fetch failure.
    // A saved version can be corrupted/future and would pin forever if a
    // lower fetched version is always rejected. After the cache is a day
    // old, a sane fetched version above bundled may correct it downwards.
    const cacheStale = Date.now() - (versionCache.at || 0) > 24 * 3600 * 1000
    const sane = (v) => Array.isArray(v) && v[0] === 2 && v[1] === 3000 && v[2] > 0 && v[2] < 2000000000
    const good = results.filter((r) => r.status === 'fulfilled' && r.value && sane(r.value.version) &&
        (cmpVersion(r.value.version, bestKnownVersion()) >= 0 || cacheStale) &&
        cmpVersion(r.value.version, BUNDLED_VERSION) > 0)
      .map((r) => r.value).sort((x, y) => cmpVersion(y.version, x.version))[0]
    if (good) {
      const changed = cmpVersion(good.version, versionCache.version) !== 0
      versionCache = { at: Date.now(), version: good.version, source: good.label }
      versionFails = 0; versionNextTry = 0
      try { fs.writeFileSync(VERSION_FILE + '.tmp', JSON.stringify(versionCache))
        fs.renameSync(VERSION_FILE + '.tmp', VERSION_FILE) } catch {}
      if (changed) console.log(`WA version ${good.version.join('.')} (${good.label})`)
      return bestKnownVersion()
    }
    versionFails++
    versionNextTry = Date.now() + Math.min(10 * 60 * 1000, 60000 * 2 ** Math.min(versionFails - 1, 4))
    const why = results.map((r) => r.status === 'rejected' ? r.reason?.message : '').filter(Boolean).join('; ')
    const fallback = bestKnownVersion()
    logOnce('version-fetch-fail',
      `WA version fetch failed (${why || 'unknown'}) - using ${fallback ? fallback.join('.') : 'bundled'} ` +
      `(${versionCache.version ? 'last known good' : 'bundled'}), retry in ${Math.round((versionNextTry - Date.now()) / 1000)}s`,
      5 * 60 * 1000)
    return fallback
  })().finally(() => { versionInFlight = null })
  return versionInFlight
}
// v1.53 fast connect: never make the socket wait for a version
// fetch (up to 6s on owner network, every start after a 428
// invalidation). Connect NOW with best known/bundled; refresh in
// background for the next reconnect. Only with no version at all
// wait, capped 2.5s.
async function versionForConnect() {
  const known = bestKnownVersion()
  if (known) { fetchVersion().catch(() => {}); return known }
  return Promise.race([fetchVersion(), sleep(2500).then(() => bestKnownVersion())])
}
// Reconnect pacing: exponential backoff with jitter, capped at 5 minutes.
// A fixed 3-second retry forever hammers WhatsApp (ban risk), drains the
// battery, and fights any other session that replaced this one. Every
// code path grows with attempts: a repeated 515/428 must not retry at
// 800ms/3s forever just because the first one was harmless.
function reconnectDelay(s, code) {
  if (s.forceDelay) { const d = s.forceDelay; s.forceDelay = 0; return d }
  const att = Math.min(s.attempts || 0, 4)
  const jitter = (base) => Math.round(base * (0.75 + Math.random() * 0.5))
  if (s.manualRestart) { s.manualRestart = false; return 1000 }
  if (code === DisconnectReason.restartRequired && att < 2) return 800 // normal after QR scan
  if (code === DisconnectReason.forbidden) return jitter(Math.min(60 * 60 * 1000, 30 * 60 * 1000 * 2 ** Math.min(att, 1))) // restricted: back right off
  // 440 conflict: another copy of this session is connected. Never wipe
  // auth for this, and back off harder each time instead of fighting it.
  if (code === DisconnectReason.connectionReplaced)
    return jitter(Math.min(30 * 60 * 1000, 2 * 60 * 1000 * 2 ** Math.min(att, 4)))
  // 428 = WhatsApp terminated the connection. Retrying in 5s again and
  // again is exactly the churn that earns restrictions; start at 15s
  // and grow to 5 minutes. Messages are not lost meanwhile: WhatsApp
  // re-delivers offline messages on the next connect.
  if (code === 428) return jitter(Math.min(180000, 30000 * 2 ** att)) // v1.59 cap 3m // v1.54: don't hammer after termination
  if (code === 408) return jitter(Math.min(90000, 10000 * 2 ** att)) // v1.59 cap 90s: freeze/network, recover fast // simultaneous 408 = network/freeze, back off
  return jitter(Math.min(120000, 8000 * 2 ** att))
}
let closeClusterAt = 0, closeClusterIdx = 0
function scheduleReconnect(id, s, code, opts = {}) {
  if (s.stopped || s.paused) { if (s.stopped) s.status = 'offline'; return false }
  // v1.54 duplicate-socket root cause: app-opened/network force timers
  // fired while a socket was already connecting, then startSession
  // (fromTimer bypass) ended it and made a second socket, repeatedly.
  // A live/connecting/QR socket is NEVER replaced by a timer; only
  // paths that first end+null the socket may schedule.
  if (s.sock && ['online', 'connecting', 'qr'].includes(s.status)) return false
  if (s.starting) return false
  // One pending reconnect per account: watchdog + close handler + a
  // command racing each other used to clear/reschedule the timer and
  // inflate attempts, then start overlapping sockets.
  if (s.reconnectTimer && !opts.force) return false
  if (s.reconnectTimer) clearTimeout(s.reconnectTimer)
  let clusterExtra = 0
  if (code === 408 || code === 428) { const now = Date.now(); if (now - closeClusterAt < 3000) clusterExtra = (++closeClusterIdx) * 8000; else { closeClusterAt = now; closeClusterIdx = 0 } } // v1.55 spread 20s
  let delay = Math.min(180000, reconnectDelay(s, code) + ((Number(id) * 7) % 5) * 3000 + clusterExtra)
  if (s.breakerUntil && s.breakerUntil > Date.now() && !opts.probe && !opts.bypassBreaker) // v1.64 app-open/manual bypass
    delay = Math.max(delay, Math.min(120000, s.breakerUntil - Date.now()) + ((Number(id) * 13) % 5) * 5000)
  if (!opts.noAttempt) s.attempts = (s.attempts || 0) + 1
  s.status = 'waiting'; persistReconnect(s, id)
  s.error = (s.error ? s.error.replace(/ - auto-reconnect in \d+s$/, '') + ' - ' : '') +
    `auto-reconnect in ${Math.round(delay / 1000)}s`
  console.log(`[${id}] reconnect in ${Math.round(delay / 1000)}s (attempt ${s.attempts})`)
  s.reconnectAt = Date.now() + delay
  s.reconnectTimer = setTimeout(() => {
    s.reconnectTimer = null; s.reconnectAt = 0
    startSession(id, s.name, { fromTimer: true }).catch((e) => logOnce('start-' + id, `[${id}] start error: ${e.message}`))
  }, delay)
  return true
}

async function startSession(id, name, opts = {}) {
  let s = sessions.get(id)
  if (!s) {
    // appliedHide starts false (= last-seen visible, WhatsApp default) so
    // first connect does NOT push updateLastSeenPrivacy('all') and undo a
    // hide choice made in WhatsApp itself / before a restore.
    s = { sock: null, status: 'connecting', qr: null, stopped: false, name, hideOnline: false, hideLastSeen: false, keepViewOnce: true, readReceipts: true, hideDoubleTick: false, error: '', attempts: 0, appliedHide: (() => { try { return fs.readFileSync(`${authDir(id)}/.applied-hide`,'utf8').trim() || '00' } catch { return '00' } })(), logoutCount: 0 }
    loadReconnect(s, id); sessions.set(id, s)
  }
  // Apply the owner's toggles BEFORE connecting, so a hide-online account
  // is never briefly shown online at startup.
  if (opts.hideOnline !== undefined) s.hideOnline = !!opts.hideOnline
  if (opts.hideLastSeen !== undefined) s.hideLastSeen = !!opts.hideLastSeen
  if (opts.keepViewOnce !== undefined) s.keepViewOnce = opts.keepViewOnce !== false
  if (opts.readReceipts !== undefined) s.readReceipts = opts.readReceipts !== false
  if (opts.hideDoubleTick !== undefined) s.hideDoubleTick = !!opts.hideDoubleTick
  if (s.paused) { s.status = 'paused'; return } // restore in progress: do not touch auth folder
  if (s.starting) return
  // Single-socket guard (duplicate socket/QR root cause): `starting`
  // clears as soon as the socket object exists, so any later duplicate
  // start call (sync loop, watchdog, command, timer race) used to end
  // the live socket and create a second one - a fresh QR, a 440/428
  // fight, and creds churn. A live socket in online/qr/connecting is
  // left alone; only an explicit force (restart/logout paths end the
  // socket first) or the reconnect timer may start a new one. A
  // pending reconnect timer also means "already handled".
  if (!opts.force) {
    if (s.sock && ['online', 'qr', 'connecting'].includes(s.status)) return
    if (s.reconnectTimer && !opts.fromTimer) return
  }
  // Generation token: every start/stop/pause bumps it; handlers and
  // in-flight starts from an older generation must never touch state,
  // so two sockets for one account can never be live together.
  const gen = (s.generation = (s.generation || 0) + 1)
  const stale = () => s.generation !== gen || s.paused || s.stopped
  s.starting = true; s.startingGen = gen; s.status = 'connecting'; s.error = ''; s.connectingSince = Date.now()
  if (s.reconnectTimer) { clearTimeout(s.reconnectTimer); s.reconnectTimer = null }
  if (s.groupTimer) { clearInterval(s.groupTimer); s.groupTimer = null }
  // End the previous socket first: two live sockets for one account fight
  // each other (connectionReplaced flapping).
  if (s.sock) { const old = s.sock; s.sock = null; try { old.end(undefined) } catch {} }
  try {
  fs.mkdirSync(authDir(id), { recursive: true })
  const { state, saveCreds } = await useMultiFileAuthState(authDir(id))
  if (stale()) { console.log(`[${id}] start aborted (paused/replaced during auth load)`); return }
  const version = await versionForConnect()
  if (stale()) { console.log(`[${id}] start aborted (paused/replaced during version fetch)`); return }
  // ROOT CAUSE of incoming one-view never arriving (v1.25 log: no trace at
  // all): this session paired as a WEB-class companion (Browsers.ubuntu).
  // Since WhatsApp's Nov 2026 update, view-once media is withheld from
  // web-class linked devices server-side - only an empty envelope
  // (key.isViewOnce, no message) is fanned out, and Baileys ACKs/drops the
  // view_once_unavailable_fanout. No receive-side code can recover media
  // that never arrives. Android-class companions still get it.
  // Identity is decided at PAIRING time, so: new pairings use Android;
  // an existing web-paired session keeps its old identity (switching the
  // login payload under a web registration risks a 428/401 loop) and the
  // owner re-links once (menu: Log out and re-link) to gain one-view.
  const identityMarker = `${authDir(id)}/.identity-android`
  const webPairingMarker = `${authDir(id)}/.identity-web-pairing`
  const registered = !!state.creds?.registered
  // v1.46: WhatsApp rejects pairing-code (companion_hello) for Android
  // companions with 400 bad-request (Baileys 7.2.4 sends platform id 9 /
  // display "Android (13)"; owner Log account 6 refused 3x, upstream
  // issue 3210). QR linking as Android works and keeps one-view, so QR
  // stays Android. Only an explicit pairing-code request on an
  // UNREGISTERED account switches that account to web identity (marker
  // below); already-registered Android accounts are never touched.
  // v1.48 (owner's idea, proven on his Bijay Das account: paired as
  // Chrome Ubuntu, identity changed in code, reconnect became Android,
  // session survived, one-view works): a pairing-code account links as
  // web, then on the first REGISTERED reconnect we TRIAL Android
  // identity. Trial state lives in marker files so it survives restarts:
  //   .identity-android-trial  JSON {closes} while trialling
  //   .identity-web-fallback   trial failed -> stay web, never retry
  // Commit only after 90s stable online (write .identity-android,
  // drop web-pairing + trial). On 401, or 2x 428 before stable, revert
  // to web WITHOUT wiping auth (see close handler) - the session gets
  // its proven identity back. Already-Android accounts (marker, no
  // web-pairing) never enter this path and are never touched.
  const trialMarker = `${authDir(id)}/.identity-android-trial`
  const fallbackMarker = `${authDir(id)}/.identity-web-fallback`
  const readTrial = () => { try { return JSON.parse(fs.readFileSync(trialMarker, 'utf8')) } catch { return null } }
  let androidIdentity = fs.existsSync(identityMarker) && !fs.existsSync(webPairingMarker)
  s.identityTrial = false
  if (!registered && !androidIdentity && !fs.existsSync(webPairingMarker)) {
    androidIdentity = true
    try { fs.writeFileSync(identityMarker, 'android\n') } catch {}
  }
  if (registered && fs.existsSync(webPairingMarker) && !fs.existsSync(fallbackMarker)) {
    // Trial failure is counted ONLY on 401/428 closes (close handler).
    // Counting starts permanently gave up after ordinary kills/restarts/
    // updates before the 90s commit, with no WhatsApp rejection at all.
    const trial = readTrial() || { closes: 0 }
    if (!fs.existsSync(trialMarker)) { try { fs.writeFileSync(trialMarker, JSON.stringify({ closes: trial.closes || 0 })) } catch {} }
    androidIdentity = true; s.identityTrial = true
    console.log(`[${id}] pairing-linked account: trialling Android identity for one-view`)
  }
  s.androidIdentity = androidIdentity
  await acquireStartGate(id)
  if (stale()) { console.log(`[${id}] start aborted (replaced while waiting for start gate)`); return }
  logOnce(`identity-${id}-${androidIdentity}-${s.identityTrial}`, `[${id}] companion identity: ${s.identityTrial ? 'Android trial after pairing-code link' : androidIdentity ? 'Android (one-view delivered)' : 'Web (one-view withheld by WhatsApp - re-link to fix)'}`, 3600000)
  const sock = makeWASocket({
    ...(version ? { version } : {}),
    auth: state,
    logger: pino({ level: 'silent' }),
    // Standard tuple like Android Agent: custom OS name (account name) can
    // make WhatsApp reject/close before sending a QR.
    browser: androidIdentity
      ? (Browsers?.android ? Browsers.android('13') : ['13', 'Android', ''])
      : (Browsers && Browsers.ubuntu) ? Browsers.ubuntu('Chrome') : ['Ubuntu', 'Chrome', '22.04.4'],
    getMessage: async (key) => recentMessages.get(id + ':' + key?.id),
    markOnlineOnConnect: !(s.hideOnline || s.hideDoubleTick), // hide-online / hide-double-tick toggles
    printQRInTerminal: false, syncFullHistory: !registered, // v1.44: full-history/app-state flood on EVERY reconnect flap starved keepalive (428/408); new pairing still gets it, contacts resync is separately throttled
    generateHighQualityLinkPreview: false,
    agent: (s.agent = newAccountAgent()), fetchAgent: s.agent,
    connectTimeoutMs: 20000, keepAliveIntervalMs: 30000, retryRequestDelayMs: 2000, maxMsgRetryCount: 5, // v1.55 keepAlive Baileys default 30s (15s = 408 after 20s silence, all accounts together)
  })
  s.sock = sock; s.connectingSince = Date.now(); s.socketCreatedAt = Date.now()
  s.qrCount = 0; s.versionUsed = version || BUNDLED_VERSION
  console.log(`[${id}] socket created - ${registered ? 'reconnecting saved session (no QR needed)' : 'waiting for QR/pairing'}`)

  // creds.update -> save, then tell the local server (debounced) so the
  // encrypted session backup is refreshed within seconds, not up to
  // 5 minutes later. A stale snapshot restored after Signal keys have
  // advanced is exactly how a restored account gets logged out by
  // WhatsApp (401) after its first message.
  // Guard: a paused/replaced socket must never write its in-memory creds
  // over a just-restored auth folder.
  sock.ev.on('creds.update', () => {
    if (s.sock !== sock || s.paused || s.generation !== gen) return
    Promise.resolve(saveCreds()).catch((e) => logOnce('creds-save-' + id, `[${id}] creds save failed: ${e.message}`))
    if (!state.creds?.me?.id) return
    const nowMs = Date.now()
    if (nowMs - (s.lastCredsNotify || 0) < 15000) {
      if (!s.credsNotifyTimer) s.credsNotifyTimer = setTimeout(() => {
        s.credsNotifyTimer = null; s.lastCredsNotify = Date.now()
        relayQueued('/api/relay/creds-changed', { account: Number(id) })
      }, 15000)
      return
    }
    s.lastCredsNotify = nowMs
    relayQueued('/api/relay/creds-changed', { account: Number(id) })
  })

  sock.ev.on('connection.update', ({ connection, lastDisconnect, qr }) => {
    if (s.sock !== sock || s.generation !== gen) return // old socket
    if (qr) {
      s.status = 'qr'; s.qr = qr; s.lastQrAt = Date.now(); if (!s.qrSince) s.qrSince = Date.now(); if (!s.logoutNotice) s.error = ''
      s.qrCount = (s.qrCount || 0) + 1
      // QR rotates every ~20-60s while unscanned: log the first only,
      // and after ~12 rotations (several minutes, nobody scanning) stop
      // minting QRs and back off instead of churning forever.
      if (s.qrCount === 1) console.log(`[${id}] QR ready - scan it or use phone-number login`)
      if (s.qrCount >= 12) {
        console.log(`[${id}] QR not scanned after ${s.qrCount} rotations - pausing QR, will retry in 5 min (or tap restart)`)
        s.qrCount = 0; s.qr = null; s.status = 'connecting'
        s.error = 'QR code expired (not scanned). Tap restart on this account to get a fresh QR.'
        s.forceDelay = 5 * 60 * 1000
        const old = s.sock; s.sock = null
        s.generation = (s.generation || 0) + 1
        try { old?.end(undefined) } catch {}
        scheduleReconnect(id, s, undefined, { force: true })
      }
    }
    if (connection === 'open') {
      for (const k of [...subscribed.keys()]) if (k.startsWith(id + ':')) subscribed.delete(k) // new socket = old subscriptions gone; resubscribe now, not after 2min
      s.status = 'online'; s.qr = null; s.qrCount = 0; s.qrSince = 0; s.loggingOut = false // consecutive428 resets only after a stable >5min connection (below), not on a flap-open
      s.meId = sock.user?.id || s.meId || ''
      s.error = s.androidIdentity ? '' : 'One-view media is withheld from this web link. Menu: Log out and re-link by QR to receive one-view.'; s.logoutCount = 0; s.logoutNotice = false; s.onlineSince = Date.now(); s.attempts = 0; persistReconnect(s, id); console.log(`[${id}] connected`)
      // Do NOT reset the trial 428-close counter on open: a socket that
      // opens then 428s before the 90s commit is exactly the rejection
      // the 2x428 fallback exists for; resetting here looped it forever.
      // Identity trial commit: 90s stable online as Android = proven.
      if (s.identityTrial) {
        if (s.identityTrialTimer) clearTimeout(s.identityTrialTimer)
        s.identityTrialTimer = setTimeout(() => {
          s.identityTrialTimer = null
          if (s.sock !== sock || s.status !== 'online' || !s.identityTrial) return
          try {
            fs.writeFileSync(`${authDir(id)}/.identity-android`, 'android\n')
            fs.rmSync(`${authDir(id)}/.identity-web-pairing`, { force: true })
            fs.rmSync(`${authDir(id)}/.identity-android-trial`, { force: true })
            fs.rmSync(`${authDir(id)}/.contacts-resync-at`, { force: true }) // fresh identity: allow a full contacts resync
          } catch {}
          s.identityTrial = false; s.error = ''
          console.log(`[${id}] identity switch committed: Android (one-view delivered), session kept`)
        }, 90000)
      } else if (!s.androidIdentity && state.creds?.registered &&
          fs.existsSync(`${authDir(id)}/.identity-web-pairing`) &&
          !fs.existsSync(`${authDir(id)}/.identity-web-fallback`)) {
        // Just linked by pairing code and WhatsApp kept this web socket
        // open (no 515 restart): reconnect once so the Android trial
        // above runs. 60s delay lets creds/history/contacts settle first (15s cut contact sync short).
        if (s.identitySwitchTimer) clearTimeout(s.identitySwitchTimer)
        s.identitySwitchTimer = setTimeout(() => {
          s.identitySwitchTimer = null
          if (s.sock !== sock || s.status !== 'online' || s.paused || s.stopped) return
          console.log(`[${id}] pairing link done - reconnecting to trial Android identity`)
          try { fs.rmSync(`${authDir(id)}/.contacts-resync-at`, { force: true }) } catch {}
          startSession(id, s.name, { force: true }).catch(() => {})
        }, 60000)
      }
      // Restored session: upload a fresh batch of pre-keys so peers never
      // reuse pre-keys the pre-restore session may already have consumed.
      try {
        const marker = `${authDir(id)}/.restored`
        if (fs.existsSync(marker)) {
          fs.rmSync(marker, { force: true })
          ;(async () => {
            try { await sock.uploadPreKeys(30); console.log(`[${id}] fresh pre-keys uploaded after restore`) }
            catch (e) { console.log(`[${id}] pre-key upload after restore failed: ${e.message}`) }
          })()
        }
      } catch {}
      applyPresence(id, s)
      // v1.61: profile photos refresh soon after connect (own photo
      // first), staggered so accounts do not query together.
      setTimeout(() => refreshAvatars(true).catch(() => {}), 6000 + (Number(id) % 5) * 3000)
      // v1.55: heavy on-open work (app-state resync + group fetch for
      // EVERY account at once) ran immediately on connect and starved
      // keepalive / flooded WhatsApp in the first minute - exactly
      // when the Log shows all accounts dying together. Defer until
      // the socket has been stable 45s, staggered per account; a flap
      // before that skips it entirely (next stable connect retries).
      if (s.heavyTimer) clearTimeout(s.heavyTimer)
      s.heavyTimer = setTimeout(() => {
        s.heavyTimer = null
        if (s.sock !== sock || s.status !== 'online' || s.paused || s.stopped) return
        // Pull ALL saved contacts, not only incremental updates: WhatsApp
        // sends the full contact list in app-state sync, but after the
        // first pairing only 1-by-1 updates arrived ("contacts synced: 1"
        // dozens of times in the log). A throttled resyncAppState asks
        // WhatsApp for the regular collections again; Baileys emits the
        // contacts through contacts.upsert, handled above. At most once
        // per 6 hours per account (marker file survives restarts), never
        // on every reconnect flap.
        runHeavy(async () => { try {
          const marker = `${authDir(id)}/.contacts-resync-at`
          let last = 0; try { last = Number(fs.readFileSync(marker, 'utf8')) || 0 } catch {} // missing marker = never resynced, must run
          if (Date.now() - last > 6 * 3600 * 1000 && typeof sock.resyncAppState === 'function') {
            // Marker written ONLY after success: writing it first meant a
            // failed/interrupted resync blocked retry for 6 hours.
            await sock.resyncAppState(['critical_unblock_low', 'regular_high', 'regular_low', 'regular'], false)
              .then(() => { try { fs.writeFileSync(marker, String(Date.now())) } catch {}
                console.log(`[${id}] contacts resync requested from WhatsApp`) })
              .catch((e) => logOnce('contacts-resync-' + id,
                `[${id}] contacts resync failed: ${e.message}`, 3600000))
          }
        } catch {}
        // groupFetchAllParticipating is heavy: at most once per 30 minutes,
        // not on every reconnect flap.
        if (Date.now() - (s.lastGroupSync || 0) > 30 * 60 * 1000) {
          s.lastGroupSync = Date.now(); persistReconnect(s, id)
          await syncGroups(id, sock).catch(() => {})
        }
        s.groupTimer && clearInterval(s.groupTimer)
        s.groupTimer = setInterval(() => { s.lastGroupSync = Date.now(); persistReconnect(s, id); syncGroups(id, sock).catch(() => {}) }, 30 * 60 * 1000)
        })
      }, 180000 + (Number(id) % 5) * 20000)
    }
    if (connection === 'close') {
      const code = lastDisconnect?.error?.output?.statusCode
      s.lastCloseCode = code; s.lastCloseAt = Date.now()
      const detail = 'code ' + code + (lastDisconnect?.error?.message ? ': ' + lastDisconnect.error.message : '')
      console.log(`[${id}] connection closed - ${detail} (online ${s.onlineSince ? Math.round((Date.now()-s.onlineSince)/1000)+'s' : 'n/a'}, attempt ${s.attempts || 0})`) // v1.55: every close logged with lifetime, no suppression hiding the pattern
      // Drop the dead socket reference: leaving it set made the
      // single-socket guard (and status reporting) treat a closed
      // socket as live, and later starts ended/replaced it racily.
      if (s.sock === sock) s.sock = null
      try { s.agent?.destroy() } catch {} s.agent = null
      s.status = 'connecting'; s.qr = null; s.error = detail; s.connectingSince = Date.now()
      if (code === 428) {
        s.consecutive428 = (s.consecutive428 || 0) + 1
        if (s.consecutive428 >= 2) invalidateVersionCache('repeated 428')
      } else if (code !== undefined) s.consecutive428 = 0
      if (s.groupTimer) { clearInterval(s.groupTimer); s.groupTimer = null }
      if (s.heavyTimer) { clearTimeout(s.heavyTimer); s.heavyTimer = null }
      for (const k of [...subscribed.keys()]) if (k.startsWith(id + ':')) subscribed.delete(k)
      // Flap guard: only a truly stable (>5 min) connection resets
      // backoff fully. The old 60s rule meant a connection that lived
      // 61s then dropped reset attempts to 0 every time, so the log
      // showed "attempt 1" forever and reconnects never slowed down
      // (428 churn, battery, restriction risk). A 1-5 min connection
      // only earns one step back.
      // v1.53: 30-min reset inflated attempts when Honor froze the
      // process every few minutes (attempt 5, 136s wait in owner
      // Log) - the close was the freezer, not WhatsApp refusing.
      // >5m stable = full reset; >45s = back to at most attempt 1.
      // v1.55 root cause of the ~90s loop: connections living 60-90s
      // reset attempts to <=1 on EVERY close, so backoff never grew and
      // all accounts reconnected/died on the same ~90s cycle forever.
      // Only >10m stable resets; >3m earns one step back; a 1-2m flap
      // keeps its attempts so delay grows and the cycle breaks.
      const livedMs = s.onlineSince ? Date.now() - s.onlineSince : 0
      if (code === 408 || code === 428) s.consecutiveFail = (s.consecutiveFail || 0) + 1; else if (code !== undefined) s.consecutiveFail = 0
      if (livedMs > 0 && livedMs < 120000) s.shortLives = (s.shortLives || 0) + 1; else if (livedMs >= 180000) s.shortLives = 0
      if ((s.consecutiveFail || 0) >= 4 || (s.shortLives || 0) >= 3) {
        s.breakerLevel = Math.min((s.breakerLevel || 0) + 1, 4)
        const cool = Math.min(300000, 120000 * 2 ** (s.breakerLevel - 1)) // v1.59 breaker max 5m, was 60m
        s.breakerUntil = Date.now() + cool; s.consecutiveFail = 0; s.shortLives = 0
        console.log(`[${id}] circuit breaker open ${Math.round(cool/60000)}m (repeated short-lived 408/428)`)
      }
      if (livedMs > 10 * 60000) { s.attempts = 0; s.consecutive428 = 0; s.breakerLevel = 0; s.breakerUntil = 0 }
      else if (livedMs > 3 * 60000)
        s.attempts = Math.max(0, (s.attempts || 0) - 1)
      s.onlineSince = 0
      if (s.identityTrialTimer) { clearTimeout(s.identityTrialTimer); s.identityTrialTimer = null }
      if (s.identitySwitchTimer) { clearTimeout(s.identitySwitchTimer); s.identitySwitchTimer = null }
      if (s.stopped) { s.status = 'offline'; return }
      // Identity trial fallback: 401, or a second 428 before 90s stable,
      // means WhatsApp rejected the Android identity for this session.
      // Revert to the proven web identity and reconnect WITHOUT wiping
      // auth - never let a trial destroy a working pairing-code link.
      // If web then also 401s, the normal loggedOut path below wipes.
      if (s.identityTrial && (code === DisconnectReason.loggedOut || code === 428)) {
        let trial = { starts: 1, closes: 0 }
        try { trial = JSON.parse(fs.readFileSync(`${authDir(id)}/.identity-android-trial`, 'utf8')) } catch {}
        trial.closes = (trial.closes || 0) + 1
        if (code === DisconnectReason.loggedOut || trial.closes >= 2) {
          try {
            fs.writeFileSync(`${authDir(id)}/.identity-web-fallback`, 'web-fallback\n')
            fs.rmSync(`${authDir(id)}/.identity-android-trial`, { force: true })
            fs.rmSync(`${authDir(id)}/.identity-android`, { force: true })
          } catch {}
          s.identityTrial = false; s.androidIdentity = false
          s.error = 'One-view media is withheld from this web link. Menu: Log out and re-link by QR to receive one-view.'
          console.log(`[${id}] identity trial reverted to Web after code ${code} - session kept, one-view withheld`)
          s.forceDelay = 5000
          scheduleReconnect(id, s, undefined, { force: true })
          return
        }
        try { fs.writeFileSync(`${authDir(id)}/.identity-android-trial`, JSON.stringify(trial)) } catch {}
        console.log(`[${id}] identity trial close ${trial.closes} (code ${code}) - one more try before reverting`)
      }
      if (code === DisconnectReason.loggedOut) {
        // 401 loggedOut: WhatsApp has invalidated this device session
        // (unlinked from the phone, or a stale/duplicate session was
        // rejected). It can NEVER reconnect - wipe auth, tell the local
        // server to tombstone + delete the server session backup (else
        // the next backup sync resurrects the dead session in a loop),
        // and offer a fresh QR/pairing link.
        // (Normal disconnects 440/515/network never wipe auth.)
        console.log(`[${id}] logged out by WhatsApp (401) - session invalid, re-link required`)
        s.error = 'WhatsApp logged this device out. Scan the QR code or use phone-number login to link again.'
        if (!s.logoutNotice) relayQueued('/api/relay/logged-out', { account: Number(id) })
        s.logoutNotice = true; s.loggingOut = false
        fs.rmSync(authDir(id), { recursive: true, force: true })
        s.appliedHide = '00'
        // Clean re-link state, not a tight loop: first 401 -> fresh QR
        // soon; repeated 401s (pairing keeps failing) back off hard.
        s.logoutCount = (s.logoutCount || 0) + 1
        s.forceDelay = s.logoutCount <= 1 ? 1500 : Math.min(5 * 60 * 1000, 30000 * 2 ** (s.logoutCount - 2))
        if (s.logoutCount > 1) s.error = 'Linking failed (WhatsApp refused). Wait a minute, then scan the fresh QR code or use phone-number login.'
        scheduleReconnect(id, s, DisconnectReason.restartRequired)
      } else {
        if (code === DisconnectReason.connectionReplaced)
          s.error = 'Another copy of this session connected (conflict). This copy is waiting instead of fighting it.'
        scheduleReconnect(id, s, code)
      }
    }
  })

  // delivered / read ticks for messages we sent
  sock.ev.on('messages.update', (updates) => {
    // v1.56: no generation guard here or on upsert/history below. During
    // 408/428 churn the old socket receives the offline batch, a new
    // start bumps generation, and the guard dropped real messages that
    // WhatsApp had already delivered (never re-sent). Dedupe by wa_id
    // makes processing an old socket's batch safe.
    if (s.paused || s.stopped) return
    for (const u of updates) {
      // Poll votes (decrypted by Baileys): selectedOptions are SHA-256
      // hashes of option names; the local server maps them back.
      if (u.update?.pollUpdates?.length && u.key?.id) {
        for (const pu of u.update.pollUpdates) {
          const voterJid = pu.pollUpdateMessageKey?.participant || pu.pollUpdateMessageKey?.remoteJid || ''
          relayQueued('/api/relay/event', { account: Number(id), kind: 'poll_vote', wa_id: u.key.id,
            from_me: !!pu.pollUpdateMessageKey?.fromMe,
            voter: voterJid.split('@')[0].split(':')[0],
            options: (pu.vote?.selectedOptions || []).map((o) => Buffer.from(o).toString('hex')) })
        }
      }
      if (!u.key?.fromMe || !u.key.id || typeof u.update?.status !== 'number') continue
      const st = u.update.status // 3 = delivered, 4 = read, 5 = played
      if (st < 3) continue
      relayQueued('/api/relay/ack', { account: Number(id), wa_id: u.key.id, status: st >= 4 ? 'read' : 'delivered' })
    }
  })

  sock.ev.on('message-receipt.update', (updates) => {
    if (s.paused || s.stopped) return
    for (const u of updates || []) {
      if (!u.key?.id) continue
      const participant = (u.participant || '').split('@')[0].split(':')[0] || undefined
      if (u.receipt?.readTimestamp) relayQueued('/api/relay/ack', { account: Number(id), wa_id: u.key.id, status: 'read', participant })
      else if (u.receipt?.receiptTimestamp) relayQueued('/api/relay/ack', { account: Number(id), wa_id: u.key.id, status: 'delivered', participant })
    }
  })
  // online / typing of people we are watching
  sock.ev.on('presence.update', async ({ id: jid, presences }) => {
    if (s.sock !== sock || s.generation !== gen) return
    if (!jid || jid.endsWith('@g.us')) return
    // Baileys keys presences by the participant JID (often @lid), not
    // always by the chat JID - taking only the first entry dropped /
    // misattributed online state. Report every entry with its own JID.
    for (const [pj, p] of Object.entries(presences || {})) {
      if (!p?.lastKnownPresence) continue
      // v1.62 ROOT CAUSE: LID presences were dropped while the mapping
      // was fetched in background; the event never came again. Await it.
      let number = await pnOf(sock, pj.includes('@') ? pj : jid)
      if ((!number || number.length < 10) && jid.includes('@s.whatsapp.net'))
        number = jid.split('@')[0].split(':')[0]
      if (!number || number.length < 10) continue
      presenceEvents++; if (p.lastKnownPresence === 'available') presenceOnline++
      relay('/api/relay/presence', { account: Number(id), number, state: p.lastKnownPresence, last_seen: p.lastSeen || undefined }).catch(() => {})
    }
  })

  // Baileys synced contacts: WhatsApp itself syncs saved/notify names from
  // the primary phone to this linked device. No phone address-book access.
  // LID-only contacts whose phone number is not known yet: keep and
  // retry whenever a LID<->number mapping is learned (was: dropped).
  if (!s.pendingLidContacts) s.pendingLidContacts = new Map()
  const pushContacts = (list) => {
    // Serialize per account: history contacts+chats pushed concurrently
    // and name order could race; pending-LID retries also stampeded.
    s.contactsChain = (s.contactsChain || Promise.resolve())
      .then(() => pushContactsInner(list)).catch(() => {})
    return s.contactsChain
  }
  const pushContactsInner = async (list) => {
    const byNum = new Map()
    for (const c of list || []) {
      const saved = String(c?.name || '').trim()
      const notify = String(c?.notify || c?.verifiedName || '').trim()
      // Do NOT drop nameless contacts: WhatsApp syncs many contacts by
      // number first and the name in a later update. Dropping them here
      // (and again in the API) is why "all contacts" never arrived -
      // only the already-named few showed. Number-only rows display as
      // +number and gain their name when WhatsApp sends it.
      let num = ''
      const pnJid = c?.phoneNumber || (String(c?.id || '').endsWith('@s.whatsapp.net') ? c.id : '')
      const lidJid = c?.lid || (String(c?.id || '').endsWith('@lid') ? c.id : '')
      if (pnJid) num = String(pnJid).split('@')[0].split(':')[0].replace(/\D/g, '')
      if (lidJid && num) { lidToPn.set(lidJid, num)
        while (lidToPn.size > 5000) lidToPn.delete(lidToPn.keys().next().value) } // learn the pair
      if (!num && lidJid) {
        num = await pnOf(sock, lidJid)
        if (!/^\d{11,15}$/.test(num)) {
          if (s.pendingLidContacts.size < 5000 || s.pendingLidContacts.has(lidJid)) {
            const prev = s.pendingLidContacts.get(lidJid) || {}
            s.pendingLidContacts.set(lidJid, { saved_name: saved || prev.saved_name || '',
              notify_name: notify || prev.notify_name || '' })
          }
          continue
        }
      }
      if (num.length < 11 || num.length > 15) continue
      const prev = byNum.get(num) || {}
      byNum.set(num, { number: num, saved_name: saved || prev.saved_name || '',
        notify_name: notify || prev.notify_name || '' })
    }
    // Flush pending LID contacts that can now be resolved, at most once
    // a minute: every push used to sequentially retry every pending LID.
    const pendingDue = Date.now() - (s.pendingLidLastTry || 0) > 60000
    if (pendingDue && s.pendingLidContacts.size) s.pendingLidLastTry = Date.now()
    for (const [lidJid, names] of pendingDue ? [...s.pendingLidContacts].slice(0, 100) : []) { // v1.64 cap LID retries/min
      const num = lidToPn.get(lidJid) || await pnOf(sock, lidJid).catch(() => '')
      if (/^\d{11,15}$/.test(num)) {
        s.pendingLidContacts.delete(lidJid)
        const prev = byNum.get(num) || {}
        byNum.set(num, { number: num, saved_name: names.saved_name || prev.saved_name || '',
          notify_name: names.notify_name || prev.notify_name || '' })
      }
    }
    const out = [...byNum.values()]
    // v1.64: identical contact bursts re-posted every reconnect flap
    // (563 rows, full DB merge each time). Skip unchanged within 10m.
    const sig = out.map((c) => c.number + ':' + (c.saved_name || '') + ':' + (c.notify_name || '')).sort().join('|')
    if (sig && sig === s.contactsSig && Date.now() - (s.contactsSigAt || 0) < 600000) return
    s.contactsSig = sig; s.contactsSigAt = Date.now()
    let total = 0
    for (let i = 0; i < out.length; i += 500) {
      const r = await relay('/api/relay/contacts', { account: Number(id), contacts: out.slice(i, i + 500) })
        .catch((e) => { relayQueued('/api/relay/contacts', { account: Number(id), contacts: out.slice(i, i + 500) }); return null })
      if (r?.total) total = r.total
    }
    if (out.length || s.pendingLidContacts.size) logOnce('contacts-' + id,
      `[${id}] contacts synced: +${out.length} (total ${total || '?'})` +
      (s.pendingLidContacts.size ? `, ${s.pendingLidContacts.size} LID contact(s) pending number mapping` : ''), 300000)
  }
  // Chat list sync carries the saved name for DM chats and group
  // subjects; it was ignored, so contacts only came from the (partial)
  // contacts list. Use it too.
  const pushChats = async (chats) => {
    const contacts = [], groups = []
    for (const ch of chats || []) {
      const jid = String(ch?.id || '')
      const name = String(ch?.name || '').trim()
      if (!jid || !name) continue
      if (jid.endsWith('@g.us')) groups.push({ id: jid, name })
      else if (jid.endsWith('@s.whatsapp.net') || jid.endsWith('@lid'))
        contacts.push({ id: jid, lid: ch.lid, phoneNumber: ch.phoneNumber, name })
    }
    if (contacts.length) await pushContacts(contacts)
    if (groups.length) await relayQueued('/api/relay/groups', { account: Number(id), groups: groups.slice(0, 300) })
  }
  sock.ev.on('messaging-history.set', ({ contacts, chats, messages }) => {
    if (s.paused || s.stopped) return // v1.56 catch-up: see messages.update note
    pushContacts(contacts).catch(() => {})
    pushChats(chats).catch(() => {})
    // Missed while background/dead: WhatsApp re-delivers recent messages in
    // history sync. They were ignored (only contacts used), so anything
    // missed while the connection was down never came back. Run them
    // through the same incoming pipeline; local server dedupes by wa_id.
    if (messages?.length) {
      console.log(`[${id}] history sync: ${messages.length} messages`)
      processUpsert(messages, 'append', { history: true })
    }
  })
  sock.ev.on('contacts.upsert', (contacts) => { if (s.sock === sock && s.generation === gen) pushContacts(contacts).catch(() => {}) })
  sock.ev.on('contacts.update', (contacts) => { if (s.sock === sock && s.generation === gen) pushContacts(contacts).catch(() => {}) })
  sock.ev.on('chats.upsert', (chats) => { if (s.sock === sock && s.generation === gen) pushChats(chats).catch(() => {}) })
  sock.ev.on('chats.update', (chats) => { if (s.sock === sock && s.generation === gen) pushChats(chats).catch(() => {}) })

  // incoming call notice only (no calling support): show in chat
  sock.ev.on('call', async (calls) => {
    if (s.sock !== sock || s.generation !== gen) return
    for (const c of calls || []) {
      if (c.status !== 'offer') continue
      const from = c.from || ''
      const number = from.endsWith('@g.us') ? 'g:' + from.split('@')[0] : await pnOf(sock, from)
      if (!number) continue
      const kind = c.isVideo ? 'Video' : 'Voice'
      console.log(`[${id}] incoming ${kind.toLowerCase()} call from ${number} - answer on official WhatsApp/other phone (MultiWA cannot answer calls)`)
      relayQueued('/api/relay/incoming', { account: Number(id), number,
        body: `Incoming ${kind.toLowerCase()} call - answer on official WhatsApp/other phone`, media_type: 'call', wa_id: c.id || '' })
    }
  })

  const processUpsert = (messages, type, opts = {}) => {
    const batch = { total: (messages || []).length, empty: 0, viewOnce: 0, skippedOld: 0, duplicates: 0, oldestSkippedMin: 0 }
    // 'append' carries offline/retry deliveries. View-once media can arrive
    // this way (e.g. sent while this linked device was reconnecting) and
    // was silently dropped by the notify-only filter. Accept recent append
    // messages only, so history sync cannot flood the chat list; the local
    // server dedupes by wa_id.
    if (type !== 'notify' && type !== 'append') return
    for (const m of messages) {
      if (!m.message) batch.empty++
      if (m.key?.isViewOnce) batch.viewOnce++
      rememberMessage(m, id)
      if (!m.message) {
        // Empty view-once envelope: WhatsApp withheld the media from this
        // web-class link. Show a bubble instead of silently dropping it.
        if (m.key?.isViewOnce && !m.key.fromMe && m.key.remoteJid) {
          const jid0 = m.key.remoteJid
          const num0 = jid0 === 'status@broadcast' ? 'status' : jid0.endsWith('@g.us') ? 'g:' + jid0.split('@')[0]
            : (m.key.remoteJidAlt || jid0).split('@')[0].split(':')[0]
          relayQueued('/api/relay/incoming', { account: Number(id), number: num0, wa_id: m.key.id,
            history: !!opts.history, no_notify: !!opts.history || type === 'append',
            ts: Number(m.messageTimestamp || 0) * 1000 || undefined, view_once: true,
            body: 'View-once media (WhatsApp did not send it to this link - open WhatsApp, or Log out and re-link in MultiWA to receive one-view here)' })
        }
        else if (!m.key.fromMe && m.key.remoteJid && m.key.remoteJid !== 'status@broadcast' && m.key.id) { // v1.58: no false status placeholder
          // v1.56: empty envelope (decrypt pending/failed, placeholder
          // stub). Dropping it made the conversation silently miss a
          // message. Show an upgradeable placeholder; if WhatsApp
          // re-delivers the real message it replaces this row.
          const jid1 = m.key.remoteJid
          const num1 = jid1 === 'status@broadcast' ? 'status' : jid1.endsWith('@g.us') ? 'g:' + jid1.split('@')[0]
            : (m.key.remoteJidAlt || jid1).split('@')[0].split(':')[0]
          relayQueued('/api/relay/incoming', { account: Number(id), number: num1, wa_id: m.key.id,
            history: !!opts.history, no_notify: true,
            ts: Number(m.messageTimestamp || 0) * 1000 || undefined,
            sender_name: m.pushName || undefined,
            body: 'Message could not be loaded yet (waiting for WhatsApp to re-send it)' })
        }
        continue
      }
      if (type === 'append') {
        const ts = Number(m.messageTimestamp || 0) * 1000
        const age = Date.now() - ts
        // Background service may have been dead for hours (Honor killing it):
        // view-once/status/media arriving on reconnect must not be dropped
        // just for being over 30 minutes old. Local server dedupes by wa_id.
        if (ts && age > 30 * 24 * 3600 * 1000) { // v1.56: 7d window lost messages after long dead periods; missing ts is accepted
          batch.skippedOld++
          if (ts) batch.oldestSkippedMin = Math.max(batch.oldestSkippedMin, Math.round(age / 60000))
          continue
        }
      }
      // Reaction/edit/delete sync — from the other person AND from the
      // owner's other devices (fromMe), so MultiWA matches WhatsApp.
      const pm = m.message.protocolMessage || m.message.editedMessage?.message?.protocolMessage
      if (pm && (pm.type === 0 || pm.type === 14) && pm.key?.id) {
        const kind = pm.type === 0 ? 'revoke' : 'edit'
        const t = pm.editedMessage?.conversation || pm.editedMessage?.extendedTextMessage?.text || ''
        relayQueued('/api/relay/event', { account: Number(id), kind, wa_id: pm.key.id, text: t, from_me: !!m.key.fromMe })
        continue
      }
      if (m.message.reactionMessage?.key?.id) {
        relayQueued('/api/relay/event', { account: Number(id), kind: 'reaction', wa_id: m.message.reactionMessage.key.id, text: m.message.reactionMessage.text || '', from_me: !!m.key.fromMe })
        continue
      }
      // Own message sent from another device (main WhatsApp / web):
      // show it in the chat as outgoing. Echoes of messages THIS app
      // sent are skipped here and deduped again on the server by wa_id.
      const fromMe = !!m.key.fromMe
      if (fromMe && m.key.id && sentWaIds.has(id + ':' + m.key.id)) continue
      const jid = m.key.remoteJid
      const isStatus = jid === 'status@broadcast'
      const isGroup = jid.endsWith('@g.us')
      // Baileys 7 may give an internal LID; use the real phone-number JID when WhatsApp provides it
      const from = jid.endsWith('@lid') ? (m.key.remoteJidAlt || jid) : jid
      if (m.key.remoteJidAlt && jid.endsWith('@lid')) { lidToPn.set(jid, m.key.remoteJidAlt.split('@')[0].split(':')[0])
        while (lidToPn.size > 5000) lidToPn.delete(lidToPn.keys().next().value) }
      const msg = unwrap(normalizeMessageContent(m.message) || m.message)
      const text =
        msg.conversation ||
        msg.extendedTextMessage?.text ||
        msg.imageMessage?.caption ||
        msg.videoMessage?.caption ||
        msg.ptvMessage?.caption ||
        msg.documentMessage?.caption ||
        templateText(msg) ||
        ''
      // Only ACTUAL media of this message: known holders first; a blind
      // deep search finds quoted/template-context media and downloads the
      // wrong file. Deep search remains only for view-once wrappers.
      let deepMedia = findActualMedia(msg)
      if (!deepMedia && isViewOnce(m.message, msg)) deepMedia = deepFindMedia(m.message)
      let kindKey = deepMedia?.kindKey || null
      const number = isStatus ? 'status' : isGroup ? 'g:' + jid.split('@')[0] : from.split('@')[0]
      const partJid = m.key.participantAlt || m.key.participant
      const dedupeKey = m.key.id ? id + ':' + (m.key.remoteJid || '') + ':' + m.key.id : '' // v1.56 per-chat dedupe
      if (dedupeKey && (incomingInFlight.has(dedupeKey) || incomingDone.has(dedupeKey))) { batch.duplicates++; continue }
      if (dedupeKey) incomingInFlight.add(dedupeKey)

      ;(async () => {
        await incomingSlot()
        try {
        let chatNumber = number
        if (!isStatus && !isGroup && jid.endsWith('@lid') && !m.key.remoteJidAlt) {
          const pn = await pnOf(sock, jid).catch(() => '')
          if (pn) chatNumber = pn
        }
        const tsMs = Number(m.messageTimestamp || 0) * 1000 || undefined
        const payload = { account: Number(id), number: chatNumber, body: text, wa_id: m.key.id, ts: tsMs,
          direction: fromMe ? 'out' : 'in',
          // History sync is already-seen mail: no notification flood, not
          // fresh unread. Old append (missed while dead) stays unread so
          // it is not lost, but does not notify en masse either.
          history: !!opts.history,
          no_notify: !!opts.history || (type === 'append' && tsMs && Date.now() - tsMs > 2 * 3600 * 1000) } // v1.56 missed messages notify (coalesced per chat), not silent
        if (isStatus || isGroup) payload.sender = fromMe
          ? (sock.user?.id || '').split(':')[0].split('@')[0]
          : await pnOf(sock, partJid)
        if (m.pushName && !fromMe) payload.sender_name = m.pushName
        if (isGroup) payload.chat_name = await groupName(id, sock, jid)
        else if (!isStatus && !fromMe && m.pushName) payload.chat_name = m.pushName
        if (isStatus && !kindKey && text) payload.media_name = msg.extendedTextMessage?.backgroundArgb != null
          ? '#' + (msg.extendedTextMessage.backgroundArgb >>> 0).toString(16).padStart(8, '0').slice(2) : '#075E54'
        const ctx = msg.extendedTextMessage?.contextInfo || msg[kindKey]?.contextInfo
        if (ctx?.stanzaId) {
          const q = ctx.quotedMessage || {}
          payload.reply_wa_id = ctx.stanzaId
          payload.reply_text = q.conversation || q.extendedTextMessage?.text || q.imageMessage?.caption || q.videoMessage?.caption ||
            (q.imageMessage ? 'Photo' : q.videoMessage ? 'Video' : q.audioMessage ? 'Audio' : q.documentMessage ? 'File' : '')
        }
        if (msg.audioMessage?.ptt) payload.ptt = true
        // view-once: unwrap() already exposed media; it is downloaded + saved
        // locally below and never deleted after viewing (repeat viewing)
        if (isViewOnce(m.message, msg)) payload.view_once = true
        if (payload.view_once) console.log(`[${id}] view-once received: wrapper=${Object.keys(m.message).join(',')} inner=${Object.keys(msg).join(',')} kind=${kindKey || 'none'}`)
        const keepViewOnce = sessions.get(String(id))?.keepViewOnce !== false // default ON: kept permanently
        const lm = msg.locationMessage || msg.liveLocationMessage, cm = msg.contactMessage || msg.contactsArrayMessage?.contacts?.[0]
        const pc = msg.pollCreationMessage || msg.pollCreationMessageV2 || msg.pollCreationMessageV3 || msg.pollCreationMessageV5 || msg.pollCreationMessageV6
        if (pc) {
          const secret = m.message.messageContextInfo?.messageSecret || msg.messageContextInfo?.messageSecret
          if (secret) payload.poll_secret = Buffer.from(secret).toString('base64')
          payload.poll_creator = fromMe ? (sock.user?.id || '') : (partJid || from)
        }
        // Types we cannot render fully still get an honest placeholder
        // bubble instead of being silently dropped.
        const placeholder = !lm && !cm && !pc && !kindKey && !text ? (
          msg.groupInviteMessage ? `Group invite: ${msg.groupInviteMessage.groupName || 'a group'}`
          : msg.buttonsMessage || msg.templateMessage || msg.interactiveMessage ? (templateText(msg) || 'Button message')
          : msg.orderMessage ? `Order: ${msg.orderMessage.orderTitle || 'order'}`
          : msg.productMessage ? `Product: ${msg.productMessage.product?.title || 'product'}`
          : msg.eventMessage ? `Event: ${msg.eventMessage.name || 'event'}`
          : msg.invoiceMessage ? 'Invoice'
          : msg.requestPhoneNumberMessage ? 'Phone number request'
          : msg.stickerPackMessage ? 'Sticker pack'
          : msg.albumMessage ? 'Album'
          : '') : ''
        if (placeholder) payload.body = placeholder
        if (lm) {
          payload.media_type = 'location'
          payload.body = JSON.stringify({ lat: lm.degreesLatitude, lng: lm.degreesLongitude, name: lm.name || lm.address || '' })
        } else if (cm) {
          payload.media_type = 'contact'
          payload.body = JSON.stringify({ name: cm.displayName || '', vcard: cm.vcard || '' })
        } else if (pc) {
          payload.media_type = 'poll'
          payload.body = JSON.stringify({ q: pc.name || '', options: (pc.options || []).map((o) => o.optionName), multi: pc.selectableOptionsCount !== 1 })
        }
        if (kindKey && payload.view_once && !keepViewOnce) {
          payload.media_type = MEDIA_KINDS[kindKey]
          if (!payload.body) payload.body = 'View-once media (not kept)'
        } else if (kindKey) {
          const info = msg[kindKey] || deepMedia?.info || {}
          payload.media_type = MEDIA_KINDS[kindKey]
          payload.media_mime = info.mimetype || 'application/octet-stream'
          payload.media_name = info.fileName || `${MEDIA_KINDS[kindKey]}`
          // Keep the WhatsApp media reference so the file can be
          // re-downloaded later (media_refetch) if the local copy is lost
          // or this first download fails. Stored only on the phone.
          const b64 = (v) => { try { return v ? Buffer.from(v).toString('base64') : '' } catch { return '' } }
          payload.media_proto = { kind: kindKey, url: info.url || '', directPath: info.directPath || '',
            mediaKey: b64(info.mediaKey), fileEncSha256: b64(info.fileEncSha256), fileSha256: b64(info.fileSha256),
            fileLength: Number(info.fileLength || 0), mimetype: payload.media_mime, fileName: payload.media_name }
          // Text-first (v1.42): save + notify the message NOW, download
          // the file after. Before, a slow/failed media download (up to
          // 4x90s) held the whole message hostage - if Honor killed the
          // process meanwhile, the message never reached the chat at all.
          if (!payload.body) payload.body = ''
          const first = await relay('/api/relay/incoming', { ...payload }).catch((e) => {
            relayQueued('/api/relay/incoming', { ...payload }); return null })
          payload._posted = true
          if (first?.duplicate && !first.needs_media) {
            // Already saved with its file: do not download/upload again.
            if (dedupeKey) { incomingDone.set(dedupeKey, Date.now())
              while (incomingDone.size > 2000) incomingDone.delete(incomingDone.keys().next().value) }
            return
          }
          try {
            if (Number(info.fileLength || 0) > MAX_MEDIA) throw new Error('too large')
            // Download from the UNWRAPPED message: Baileys' media extractor
            // does not recognise every view-once wrapper (notably
            // viewOnceMessageV2Extension), so passing the raw wrapper made
            // view-once downloads fail / vanish. The unwrapped image/video
            // message carries the same mediaKey/url. Retry raw as fallback.
            // View-once/status media often fails the first download (expired
            // media URL, re-upload race, background reconnect). Retry with
            // backoff, alternating unwrapped/raw, before giving up: a single
            // failed try used to lose the file forever ("could not be loaded").
            let buf, lastErr
            await mediaSlot()
            try {
            // Download from the ACTUAL holder: template/button media is
            // nested, so {message: msg} / raw m may not contain the media
            // info Baileys extracts. Construct {[kindKey]: info} first.
            const holders = [{ key: m.key, message: { [kindKey]: info } },
              { key: m.key, message: msg }, m]
            for (let attempt = 0; attempt < 4 && !buf; attempt++) {
              if (attempt) await sleep(attempt * 3000)
              try {
                buf = await Promise.race([
                  downloadMediaMessage(
                    holders[attempt % holders.length], 'buffer', {},
                    { logger: pino({ level: 'silent' }), reuploadRequest: sock.updateMediaMessage }),
                  new Promise((_, rej) => setTimeout(() => rej(new Error('media download timed out')), 90000))])
                if (!buf?.length) throw new Error('empty media download')
                if (buf.length > MAX_MEDIA) throw new Error('too large')
              } catch (e) { lastErr = e; buf = null }
            }
            if (!buf) throw lastErr || new Error('media download failed')
            payload.media_key = await uploadMedia(buf, payload.media_name, payload.media_mime)
            } finally { mediaRelease() }
          } catch (e) {
            // Keep media_type + media_proto: the chat shows a tap-to-download
            // card and media_refetch can still fetch it from WhatsApp.
            logOnce(`media-fail-${id}-${payload.media_type}`, `[${id}] ${payload.view_once ? 'view-once ' : ''}${payload.media_type || 'media'} download failed (kept for re-download): ${e.message}`, 300000)
          }
        }
        if (!payload.body && !payload.media_key) {
          if (payload.view_once) payload.body = 'View-once media (could not be loaded)'
          else if (kindKey && !payload._posted) payload.body = `${MEDIA_KINDS[kindKey]} (could not be loaded)`
          else {
            console.log(`[${id}] incoming dropped (no body/media) keys=${Object.keys(m.message).join(',')} inner=${Object.keys(msg).join(',')}`)
            return
          }
        }
        logOnce(`incoming-${id}`, `[${id}] incoming ${isStatus ? 'status' : isGroup ? 'group' : 'chat'}${payload.media_type ? ' [' + payload.media_type + ']' : ''}${payload.view_once ? ' [view-once]' : ''}`, 300000)
        // Second report upgrades the text-first row with the file; a
        // media failure needs no second report (row already saved with
        // media_proto for tap-to-download).
        if (!payload._posted || payload.media_key) {
          const { _posted, ...clean } = payload
          await relayQueued('/api/relay/incoming', clean)
        }
        if (dedupeKey && (!kindKey || payload.media_key || (payload.view_once && !keepViewOnce))) {
          incomingDone.set(dedupeKey, Date.now())
          while (incomingDone.size > 2000) incomingDone.delete(incomingDone.keys().next().value)
        }
        } finally { incomingRelease() }
      })().catch((e) => console.log(`[${id}] incoming error:`, e.message))
        .finally(() => { if (dedupeKey) incomingInFlight.delete(dedupeKey) })
    }
    // One summary line per batch (Rajesh cleanup): append-skipped and
    // upsert shapes used to spam the Log message by message.
    if (batch.skippedOld || batch.duplicates || batch.empty || batch.viewOnce || opts.history)
      console.log(`[${id}] upsert ${opts.history ? 'history' : type}: ${batch.total} message(s)` +
        (batch.viewOnce ? `, ${batch.viewOnce} view-once` : '') +
        (batch.empty ? `, ${batch.empty} empty envelope(s)` : '') +
        (batch.duplicates ? `, ${batch.duplicates} duplicate(s) skipped` : '') +
        (batch.skippedOld ? `, append skipped ${batch.skippedOld} old` +
          (batch.oldestSkippedMin ? ` (oldest ${batch.oldestSkippedMin}m)` : '') : ''))
  }
  sock.ev.on('messages.upsert', ({ messages, type }) => {
    if (s.paused || s.stopped) return // v1.56 catch-up: see messages.update note
    processUpsert(messages, type)
  })
  } catch (e) {
    if (s.generation !== gen || s.paused) { s.status = s.paused ? 'paused' : s.status; return }
    // Never leave a dead session blocking retry: log, mark error, retry.
    s.sock = null; s.status = 'connecting'; s.error = e.message || String(e)
    console.log(`[${id}] start error: ${s.error}`)
    scheduleReconnect(id, s, undefined)
  } finally { if (s.startingGen === gen) { s.starting = false; s.startingGen = 0 } } // an old start must not clear a newer start's guard
}

// Fetch profile pictures for numbers the local server says are missing or
// stale (max 5 per run, one run at a time, at most once a minute: the sync
// loop ticks every 3s and overlapping runs used to duplicate requests).

// Fresh profile picture: full 'image' first, 'preview' thumbnail as
// fallback (privacy may hide the full one), download retried. WhatsApp
// picture URLs expire, so never store the URL - download the bytes now.
async function fetchAvatar(sock, number, own = false) {
  const jids = [toJid(number)]
  // v1.63: own photo also via the socket's own id/LID jids - the plain
  // number jid can return nothing for the account itself.
  if (own) for (const j of [sock.user?.id, sock.user?.lid]) {
    const clean = j && String(j).split(':')[0] + '@' + String(j).split('@')[1]
    if (clean && clean.includes('@') && !jids.includes(clean)) jids.push(clean)
  }
  try { const lid = await sock.signalRepository?.lidMapping?.getLIDForPN?.(toJid(number))
    if (lid && !jids.includes(lid)) jids.push(lid) } catch { /* no LID mapping */ }
  for (const jid of jids) for (const kind of ['image', 'preview']) {
    let url = null
    try { url = await sock.profilePictureUrl(jid, kind) } catch { /* hidden/none */ }
    if (!url) continue
    for (let attempt = 0; attempt < 3; attempt++) {
      try {
        const { buf, mime } = await fetchIPv4Buffer(url)
        if (buf.length) return await uploadMedia(buf, `avatar-${number}.jpg`, mime || 'image/jpeg')
        break
      } catch { await sleep(800 * (attempt + 1)) }
    }
  }
  return null
}

let avatarBusy = false, avatarLastRun = 0
async function refreshAvatars(force = false) {
  if (avatarBusy || Date.now() - avatarLastRun < (force ? 300000 : 600000)) return // v1.64: was 30s/2m - 24-photo cycles forever fed PowerGenie CPU kill + 408s
  avatarBusy = true; avatarLastRun = Date.now()
  try { await refreshAvatarsInner() } finally { avatarBusy = false }
}
async function refreshAvatarsInner() {
  // v1.64: no avatar queries while accounts are flapping/recently
  // dropped - extra WhatsApp queries in that window earn 428s.
  const stable = [...sessions.values()].some((s) => s.status === 'online' && s.onlineSince && Date.now() - s.onlineSince > 120000)
  if (!stable) return
  const { todo } = await relay('/api/relay/avatar-todo')
  let ok = 0, none = 0, skipped = 0
  for (const t of todo || []) {
    const s = sessions.get(String(t.account_id))
    if (!s || s.status !== 'online') { skipped++; continue }
    const mediaKey = await fetchAvatar(s.sock, t.number, !!t.own).catch(() => null)
    if (mediaKey) ok++; else none++
    let about = ''
    try { const st = await s.sock.fetchStatus(toJid(t.number))
      about = (Array.isArray(st) ? st[0]?.status?.status || st[0]?.status : st?.status?.status || st?.status) || ''
      if (typeof about !== 'string') about = '' } catch { /* about hidden */ }
    await relayQueued('/api/relay/avatar', { account: t.account_id, number: t.number, media_key: mediaKey, about })
    await sleep(1500) // v1.64 pace queries, yield loop
  }
  if ((todo || []).length) console.log(`[relay] profile photos: ${ok} fetched, ${none} none/hidden, ${skipped} skipped (account offline) of ${(todo || []).length}`)
}

async function stopSession(id) {
  const s = sessions.get(id)
  if (!s) return
  s.stopped = true
  s.generation = (s.generation || 0) + 1
  if (s.groupTimer) clearInterval(s.groupTimer)
  if (s.reconnectTimer) clearTimeout(s.reconnectTimer)
  // Never logout() a duplicate copy: if another live account holds the
  // same WhatsApp identity, logging this copy out unlinks the real
  // session too (the "2-5 removed" log, then the main account died).
  const myId = s.meId || s.sock?.user?.id || ''
  const dupLive = myId && [...sessions.entries()].some(([oid, os]) =>
    oid !== id && !os.stopped && (os.meId || os.sock?.user?.id || '') === myId)
  if (dupLive) { try { s.sock?.end(undefined) } catch {} }
  else { try { await s.sock?.logout() } catch {} } // unlinks the device from the phone
  fs.rmSync(authDir(id), { recursive: true, force: true })
  sessions.delete(id)
  console.log(`[${id}] removed${dupLive ? ' (duplicate copy - real session kept linked)' : ''}`)
}

async function doCommand(c) {
  const id = String(c.account_id) // v1.59: was only defined in pairing block (contact_about id not defined)
  const s = sessions.get(id)
  if (c.kind === 'pairing_code') {
    // Pairing-code login runs while the account is still unlinked
    // (status qr/connecting), so it must not require 'online'.
    if (!s) throw new Error('Account is still starting. Wait a few seconds and try again.')
    if (s.status === 'online' || s.sock?.authState?.creds?.registered) throw new Error('This account is already linked.')
    const id0 = String(c.account_id)
    // Digits only, 91+10 for India, no '+', no duplicated 91.
    let num = String(c.payload?.number || '').replace(/\D/g, '')
    if (num.length === 10) num = '91' + num
    if (num.startsWith('9191') && num.length === 14) num = num.slice(2)
    if (!/^91\d{10}$/.test(num) && (num.length < 11 || num.length > 15))
      throw new Error('Enter the 10-digit mobile number (91 is added automatically).')
    const coolUntil = pairingCooldown.get(id0) || 0
    if (Date.now() < coolUntil)
      throw new Error(`Too many pairing tries. Wait ${Math.ceil((coolUntil - Date.now()) / 1000)}s, then try once.`)
    // Android companion + pairing code = WhatsApp 400 (see startSession).
    // Switch this unregistered account to web identity and restart its
    // socket, then wait for the QR event (socket ready) before asking.
    if (s.paused) throw new Error('Account is paused (restore or duplicate copy). Wait for it to finish, then try again.')
    // QR-pause (5-min reconnect timer, no socket) must not strand pairing:
    // cancel the pause and start a fresh socket below.
    const qrPaused = !s.sock && !!s.reconnectTimer
    if (qrPaused) { clearTimeout(s.reconnectTimer); s.reconnectTimer = null; s.reconnectAt = 0 }
    if (s.androidIdentity || qrPaused || !s.sock) {
      if (s.androidIdentity) console.log(`[${id}] pairing code needs web identity - switching this unlinked account (QR link keeps Android/one-view)`)
      try {
        fs.mkdirSync(authDir(id), { recursive: true })
        fs.writeFileSync(`${authDir(id)}/.identity-web-pairing`, 'web-pairing\n')
        fs.rmSync(`${authDir(id)}/.identity-android`, { force: true })
        fs.rmSync(`${authDir(id)}/.identity-android-trial`, { force: true })
        fs.rmSync(`${authDir(id)}/.identity-web-fallback`, { force: true })
      } catch {}
      s.androidIdentity = false
      // Wait out an in-flight start first: force-start returns at once
      // while starting, and the code was then requested on the old
      // Android/dead socket.
      for (let i = 0; i < 60 && s.starting; i++) await sleep(500)
      await startSession(id, s.name, { force: true })
      if (s.androidIdentity) throw new Error('Account is still switching identity. Wait a few seconds and try once.')
    }
    // requestPairingCode before the socket is ready (no QR yet) also
    // fails; wait up to 30s for qr/connecting socket to be live.
    for (let i = 0; i < 60 && !(s.sock && s.status === 'qr'); i++) {
      if (s.status === 'online') throw new Error('This account is already linked.')
      await sleep(500)
    }
    if (!s.sock || s.status !== 'qr' || s.androidIdentity)
      throw new Error('Account is still starting. Wait a few seconds and try again.')
    try {
      const code = await s.sock.requestPairingCode(num)
      pairingCooldown.delete(id)
      console.log(`[${id}] pairing code requested (web identity for code; Android trial after link for one-view)`)
      return { code: String(code) }
    } catch (e) {
      const m = String(e?.message || e)
      const code2 = e?.output?.statusCode || e?.data?.statusCode || ''
      console.log(`[${id}] pairing code failed: ${m.replace(/\d{7,}/g, '***').slice(0, 160)}${code2 ? ' (code ' + code2 + ')' : ''}`)
      pairingCooldown.set(id, Date.now() + (/rate|overlimit|too many/i.test(m) ? 10 : 3) * 60 * 1000)
      if (/rate|overlimit|too many/i.test(m)) throw new Error('WhatsApp refused: too many tries. Wait a few minutes, then request a new code.')
      throw new Error('WhatsApp refused the pairing code. Wait a few minutes and try once, or link with the QR code tab instead.')
    }
  }
  if (c.kind === 'check_number') {
    if (!s || s.status !== 'online') throw new Error('Account is offline. Wait until it is online, then try again.')
    let num = String(c.payload?.number || '').replace(/\D/g, '')
    if (num.length === 10) num = '91' + num
    if (num.length < 11 || num.length > 15) throw new Error('Enter a valid mobile number.')
    const [r] = await s.sock.onWhatsApp(`${num}@s.whatsapp.net`)
    return { exists: !!r?.exists, number: r?.jid ? r.jid.split('@')[0] : num }
  }
  if (!s || s.status !== 'online') throw new Error('account offline')
  const sock = s.sock, p = c.payload || {}
  const meNum = (sock.user?.id || '').split(':')[0].split('@')[0]
  const meJid = `${meNum}@s.whatsapp.net`
  const gjid = (g) => { const j = toJid(g); if (!j.endsWith('@g.us')) throw new Error('not a group'); return j }
  const nums = (arr) => (Array.isArray(arr) ? arr : []).map((n) => String(n).replace(/\D/g, '')).filter((n) => n.length >= 10).map(toJid)
  const partUpdate = async (action) => {
    const list = nums(p.numbers)
    if (!list.length) throw new Error('no valid phone numbers')
    const res = await sock.groupParticipantsUpdate(gjid(p.group), list, action)
    const failed = res.filter((r) => String(r.status) !== '200').map((r) => String(r.jid || '').split('@')[0])
    if (failed.length === res.length) throw new Error(action === 'add' ? 'Could not add: not on WhatsApp, or their privacy settings do not allow it' : 'WhatsApp refused (are you an admin?)')
    return { ok: res.length - failed.length, failed }
  }
  switch (c.kind) {
    case 'group_create': {
      const name = String(p.name || '').trim().slice(0, 100)
      if (!name) throw new Error('group name required')
      const g = await sock.groupCreate(name, nums(p.numbers))
      syncGroups(String(c.account_id), sock).catch(() => {})
      return { id: 'g:' + String(g.id).split('@')[0], name: g.subject || name }
    }
    case 'group_info': {
      const md = await sock.groupMetadata(gjid(p.group))
      const participants = []
      for (const pt of md.participants || []) participants.push({ number: await pnOf(sock, pt.phoneNumber || pt.id), admin: !!pt.admin })
      let avatarKey = ''
      try {
        const url = await sock.profilePictureUrl(gjid(p.group), 'image')
        if (url) {
          const { buf } = await fetchIPv4Buffer(url)
          if (buf.length) avatarKey = await uploadMedia(buf, 'group.jpg', 'image/jpeg')
        }
      } catch { /* no group photo / hidden */ }
      return { name: md.subject || '', desc: md.desc || '', participants, me: meNum, avatar_key: avatarKey,
        me_admin: participants.some((x) => x.number === meNum && x.admin) }
    }
    case 'group_add': return partUpdate('add')
    case 'group_remove': return partUpdate('remove')
    case 'group_promote': return partUpdate('promote')
    case 'group_demote': return partUpdate('demote')
    case 'group_rename': {
      const name = String(p.name || '').trim().slice(0, 100)
      if (!name) throw new Error('name required')
      await sock.groupUpdateSubject(gjid(p.group), name)
      syncGroups(String(c.account_id), sock).catch(() => {})
      return {}
    }
    case 'group_leave': await sock.groupLeave(gjid(p.group)); syncGroups(String(c.account_id), sock).catch(() => {}); return {}
    case 'group_invite': {
      const code = await sock.groupInviteCode(gjid(p.group))
      if (!code) throw new Error('WhatsApp did not give an invite link (are you an admin?)')
      return { link: 'https://chat.whatsapp.com/' + code }
    }
    case 'contacts_resync': {
      if (typeof sock.resyncAppState !== 'function') throw new Error('Contacts resync not available')
      await sock.resyncAppState(['critical_unblock_low', 'regular_high', 'regular_low', 'regular'], false)
      try { fs.writeFileSync(`${authDir(id)}/.contacts-resync-at`, String(Date.now())) } catch {}
      console.log(`[${id}] contacts full resync requested (manual refresh)`)
      return { ok: true }
    }
    case 'blocklist': {
      const list = await sock.fetchBlocklist()
      const numbers = []
      for (const jid of list || []) numbers.push(await pnOf(sock, jid))
      return { numbers: numbers.filter((n) => /^\d{10,15}$/.test(n)) }
    }
    case 'privacy_get': return { settings: await sock.fetchPrivacySettings(true) }
    case 'community_list': {
      const all = await sock.communityFetchAllParticipating()
      return { communities: Object.values(all || {}).map((c) => ({ id: c.id || '', name: c.subject || 'Community', desc: c.desc || '' })) }
    }
    case 'channel_follow_invite': {
      const raw = String(p.link || '').trim()
      const code = raw.replace(/^https?:\/\/whatsapp\.com\/channel\//, '').replace(/\/$/, '')
      if (!code) throw new Error('Paste the channel link')
      const meta = await sock.newsletterMetadata('invite', code)
      const jid = meta?.id || meta?.jid
      if (!jid) throw new Error('Channel not found from that link')
      await sock.newsletterFollow(jid)
      return { id: jid, name: meta?.name || meta?.thread_metadata?.name?.text || 'Channel' }
    }
    case 'group_picture': {
      if (!p.media_key) throw new Error('no picture')
      await sock.updateProfilePicture(gjid(p.group), await downloadFromWorker(p.media_key))
      return {}
    }
    case 'block': await sock.updateBlockStatus(toJid(p.number), 'block'); return {}
    case 'unblock': await sock.updateBlockStatus(toJid(p.number), 'unblock'); return {}
    case 'profile_get': {
      let about = ''
      try {
        const st = await sock.fetchStatus(meJid)
        about = (Array.isArray(st) ? st[0]?.status?.status || st[0]?.status : st?.status?.status || st?.status) || ''
        if (typeof about !== 'string') about = ''
      } catch { /* about text not available */ }
      // Current profile picture for the My profile preview.
      const avatar = await fetchAvatar(sock, meNum, true).catch(() => null)
      return { number: meNum, name: sock.user?.name || '', about, avatar: avatar || '' }
    }
    case 'avatar_fetch': {
      // Tap-time fresh fetch so the full picture never opens a stale file.
      const mk = await fetchAvatar(sock, p.number)
      if (mk) await relayQueued('/api/relay/avatar', { account: c.account_id, number: p.number, media_key: mk })
      return { media_key: mk || '' }
    }
    case 'media_refetch': {
      // Re-download a message's media from WhatsApp using the stored media
      // reference; updateMediaMessage asks the sender to re-upload when the
      // original URL has expired. Returns the new local media key.
      const proto = p.proto || {}
      if (!proto.kind || !proto.mediaKey) throw new Error('no re-download info for this media')
      if (Number(proto.fileLength || 0) > MAX_MEDIA) throw new Error('file too large (max 25 MB)')
      const info = { url: proto.url || undefined, directPath: proto.directPath || undefined,
        mediaKey: Buffer.from(proto.mediaKey, 'base64'),
        fileEncSha256: proto.fileEncSha256 ? Buffer.from(proto.fileEncSha256, 'base64') : undefined,
        fileSha256: proto.fileSha256 ? Buffer.from(proto.fileSha256, 'base64') : undefined,
        fileLength: proto.fileLength || undefined, mimetype: proto.mimetype || undefined }
      const jid = toJid(p.number)
      const key = { remoteJid: jid, fromMe: p.direction === 'out', id: p.wa_id || '' }
      if ((jid.endsWith('@g.us') || jid === 'status@broadcast') && p.sender && p.direction !== 'out')
        key.participant = String(p.sender).replace(/\D/g, '') + '@s.whatsapp.net'
      let buf, lastErr
      for (let attempt = 0; attempt < 3 && !buf; attempt++) {
        if (attempt) await sleep(attempt * 3000)
        try {
          buf = await Promise.race([
            downloadMediaMessage({ key, message: { [proto.kind]: info } }, 'buffer', {},
              { logger: pino({ level: 'silent' }), reuploadRequest: sock.updateMediaMessage }),
            new Promise((_, rej) => setTimeout(() => rej(new Error('media re-download timed out')), 90000))])
          if (!buf?.length) throw new Error('empty media download')
          if (buf.length > MAX_MEDIA) throw new Error('file too large (max 25 MB)')
        } catch (e) { lastErr = e; buf = null }
      }
      if (!buf) throw lastErr || new Error('media re-download failed')
      const mk = await uploadMedia(buf, proto.fileName || 'media', proto.mimetype || 'application/octet-stream')
      return { media_key: mk }
    }
    case 'contact_about': {
      let about = ''
      try {
        const st = await sock.fetchStatus(toJid(p.number))
        about = (Array.isArray(st) ? st[0]?.status?.status || st[0]?.status : st?.status?.status || st?.status) || ''
        if (typeof about !== 'string') about = ''
      } catch (e) { return { about: '', error: 'About could not load: ' + (e.message || e) } }
      relay('/api/relay/about', { account: Number(id), number: p.number, about }).catch(() => {})
      return { about }
    }
    case 'profile_name': await sock.updateProfileName(String(p.name || '').trim().slice(0, 25)); return {}
    case 'profile_status': await sock.updateProfileStatus(String(p.text || '').slice(0, 139)); return {}
    case 'profile_picture': {
      if (!p.media_key) throw new Error('no picture')
      await sock.updateProfilePicture(meJid, await downloadFromWorker(p.media_key))
      // Refresh own avatar cache so the new photo shows everywhere.
      const mk = await fetchAvatar(sock, meNum, true).catch(() => null)
      if (mk) await relayQueued('/api/relay/avatar', { account: Number(id), number: meNum, media_key: mk })
      return {}
    }
    case 'community_create': { const r = await sock.communityCreate(String(p.name || 'Community').slice(0, 100), String(p.description || '').slice(0, 500)); return { id: r?.id || r?.jid || '' } }
    case 'channel_create': { const r = await sock.newsletterCreate(String(p.name || 'Channel').slice(0, 100), String(p.description || '').slice(0, 500)); return { id: r?.id || '' } }
    case 'channel_follow': await sock.newsletterFollow(String(p.channel || '')); return {}
    case 'disappearing': {
      const secs = Number(p.seconds) || 0
      if (String(p.number || '').startsWith('g:')) await sock.groupToggleEphemeral(toJid(p.number), secs)
      else if (sock.updateDisappearingMode) await sock.updateDisappearingMode(secs)
      else await sock.sendMessage(toJid(p.number), { disappearingMessagesInChat: secs })
      return {}
    }
    default: throw new Error('unknown command')
  }
}

async function doAction(a) {
  const s = sessions.get(String(a.account_id))
  if (!s || s.status !== 'online') throw new Error('account offline')
  if (a.kind === 'read') {
    if (s.readReceipts === false || s.hideDoubleTick) return // no blue ticks
    const jid0 = toJid(a.number)
    const keys = JSON.parse(a.text || '[]').map((k) => {
      const key = { remoteJid: jid0, fromMe: false, id: k.wa_id }
      if (jid0.endsWith('@g.us') && k.sender) key.participant = k.sender + '@s.whatsapp.net'
      return key
    })
    if (keys.length && s.sock.readMessages) await s.sock.readMessages(keys)
    return
  }
  if (!a.wa_id) throw new Error('message has no WhatsApp id (too old)')
  const jid = toJid(a.number)
  const key = { remoteJid: jid, fromMe: a.direction === 'out', id: a.wa_id }
  if (jid.endsWith('@g.us') && a.direction === 'in' && a.sender) key.participant = a.sender + '@s.whatsapp.net'
  if (a.kind === 'poll_vote') {
    if (!a.poll_secret) throw new Error('This poll was received before vote support; open WhatsApp to vote')
    const { createHash, randomBytes } = await import('node:crypto')
    const options = JSON.parse(a.text || '[]')
    const selected = options.map((o) => createHash('sha256').update(o).digest())
    const plaintext = proto.Message.PollVoteMessage.encode(
      proto.Message.PollVoteMessage.create({ selectedOptions: selected })).finish()
    const iv = randomBytes(12)
    const meJid = s.sock.user?.id || ''
    const encPayload = messageSecretCrypto.encryptAddon(plaintext,
      Buffer.from(a.poll_secret, 'base64'), iv, a.wa_id,
      { originalSender: a.poll_creator || jid, addonSender: meJid }, 'Poll Vote')
    return s.sock.relayMessage(jid, { pollUpdateMessage: {
      pollCreationMessageKey: key,
      vote: { encPayload: Buffer.from(encPayload), encIv: iv },
      senderTimestampMs: Date.now() } }, {})
  }
  if (a.kind === 'react') return s.sock.sendMessage(jid, { react: { text: a.text || '', key } })
  if (a.kind === 'edit') return s.sock.sendMessage(jid, { text: a.text, edit: key })
  if (a.kind === 'revoke') return s.sock.sendMessage(jid, { delete: key })
  throw new Error('unknown action')
}

async function send(id, job) {
  const s = sessions.get(String(id))
  if (!s || s.status !== 'online') { const e = new Error('account offline'); e.retryable = true; throw e }

  // ----- status post -----
  if (job.number === 'status') {
    const me = (s.sock.user?.id || '').split(':')[0].split('@')[0]
    let recipients = [...new Set([...(job.recipients || []), me].map((n) => String(n).replace(/\D/g, '')).filter((n) => /^\d{11,15}$/.test(n)))]
    // Respect the owner's WhatsApp status privacy (My contacts /
    // My contacts except… / Only share with…). Baileys'
    // fetchPrivacySettings drops the user list, so query raw.
    try {
      const reply = await s.sock.query({ tag: 'iq',
        attrs: { xmlns: 'privacy', to: 's.whatsapp.net', type: 'get' },
        content: [{ tag: 'privacy', attrs: {} }] })
      const privacy = getBinaryNodeChild(reply, 'privacy')
      const cat = getBinaryNodeChildren(privacy, 'category').find((c) => c.attrs?.name === 'status')
      const value = cat?.attrs?.value || 'contacts'
      const listed = getBinaryNodeChildren(cat, 'user')
        .map((u) => String(u.attrs?.jid || '').split('@')[0].split(':')[0]).filter(Boolean)
      if (value === 'contact_whitelist') recipients = [...new Set([...listed, me])]
      else if (value === 'contact_blacklist') recipients = recipients.filter((n) => n === me || !listed.includes(n))
      console.log(`[${id}] status privacy=${value}, sending to ${recipients.length} people`)
    } catch (e) {
      throw new Error('Could not check your WhatsApp status privacy, so the status was not posted: ' + e.message)
    }
    const list = recipients.map((n) => `${n}@s.whatsapp.net`)
    if (!job.media_key) {
      return s.sock.sendMessage('status@broadcast', { text: job.body },
        { backgroundColor: /^#[0-9a-f]{6}$/i.test(job.media_name || '') ? job.media_name : '#075E54', font: 1, statusJidList: list })
    }
    const sb = await downloadFromWorker(job.media_key)
    const sc = job.media_type === 'video' ? { video: sb, caption: job.body || undefined } : { image: sb, caption: job.body || undefined }
    return s.sock.sendMessage('status@broadcast', sc, { statusJidList: list })
  }

  const isGroup = job.number.startsWith('g:')
  let target = toJid(job.number)
  if (!isGroup) {
    // Cache the existence check for a day: querying WhatsApp before every
    // single message is needless account traffic.
    const ck = id + ':' + (s.meId || '') + ':' + target
    const hit = waExistsCache.get(ck)
    // Positive: a day. Negative: only 10 min, so a newly joined number
    // is not blocked for 24h.
    if (hit && Date.now() - hit.at < (hit.exists ? 24 * 3600 * 1000 : 10 * 60 * 1000)) {
      if (!hit.exists) throw new Error('Number is not on WhatsApp')
      target = hit.jid
    } else {
      const [r] = await s.sock.onWhatsApp(target)
      waExistsCache.set(ck, { at: Date.now(), exists: !!r?.exists, jid: r?.jid || target })
      while (waExistsCache.size > 5000) waExistsCache.delete(waExistsCache.keys().next().value)
      if (!r?.exists) throw new Error('Number is not on WhatsApp')
      target = r.jid
    }
  }
  const opts = {}
  if (job.reply_wa_id) {
    const qkey = { remoteJid: target, fromMe: job.reply_dir === 'out', id: job.reply_wa_id }
    if (isGroup && job.reply_dir === 'in' && job.reply_sender) qkey.participant = job.reply_sender + '@s.whatsapp.net'
    opts.quoted = { key: qkey, message: { conversation: job.reply_text || '' } }
  }
  if (job.media_type === 'location' || job.media_type === 'contact' || job.media_type === 'poll') {
    const d = JSON.parse(job.body)
    if (job.media_type === 'location') return s.sock.sendMessage(target, { location: { degreesLatitude: d.lat, degreesLongitude: d.lng, name: d.name || undefined } }, opts)
    if (job.media_type === 'contact') return s.sock.sendMessage(target, { contacts: { displayName: d.name, contacts: [{ displayName: d.name, vcard: d.vcard }] } }, opts)
    const { randomBytes } = await import('node:crypto')
    const secret = randomBytes(32)
    const res = await s.sock.sendMessage(target,
      { poll: { name: d.q, values: d.options, selectableCount: d.multi ? d.options.length : 1, messageSecret: secret } }, opts)
    if (res) { res.pollSecret = secret.toString('base64'); res.pollCreator = s.sock.user?.id || '' }
    return res
  }
  if (!job.media_key) return s.sock.sendMessage(target, { text: job.body }, opts)

  let buf = await downloadFromWorker(job.media_key)
  if (buf.length > MAX_MEDIA) throw new Error('file too large')
  const caption = job.body || undefined
  let mimetype = job.media_mime || 'application/octet-stream'
  let content
  // One-view: Baileys 7.2.4 wraps media in viewOnceMessage when the
  // content carries viewOnce:true (image/video/audio incl. voice notes).
  const vo = job.view_once ? { viewOnce: true } : {}
  if (job.media_type === 'sticker') content = { sticker: buf }
  else if (job.media_type === 'image') content = { image: buf, caption, mimetype, ...vo }
  else if (job.media_type === 'video') content = { video: buf, caption, mimetype, ...vo }
  else if (job.media_type === 'audio') {
    if (job.ptt) {
      if (!isOpus(mimetype)) {
        const conv = await toOpus(buf)
        if (conv) { buf = conv; mimetype = 'audio/ogg; codecs=opus' }
        else console.log(`[${id}] voice note is not OGG/Opus and ffmpeg is missing: WhatsApp may not play it (Termux: pkg install ffmpeg)`)
      } else mimetype = 'audio/ogg; codecs=opus'
      content = { audio: buf, mimetype, ptt: true, ...vo }
    } else content = { audio: buf, mimetype, ...vo }
  } else content = { document: buf, caption, mimetype, fileName: job.media_name || 'file' }
  return s.sock.sendMessage(target, content, opts)
}

let actionsBusy = false, commandsBusy = false
const actionsQueue = [], commandsQueue = [] // claimed work is queued here, never dropped while busy
const sendingAccounts = new Set()
// Transient = worth a bounded retry (network drop mid-send, offline,
// timeout, 408/428/5xx). Permanent (bad number, not admin, invalid)
// stays final. Pairing codes are never auto-retried.
function isTransient(e) {
  if (e?.retryable) return true
  const code = e?.output?.statusCode || e?.status || e?.cause?.code || e?.code || ''
  if ([408, 428, 429, 500, 502, 503, 504].includes(Number(code))) return true
  if (['ECONNRESET', 'ECONNREFUSED', 'ETIMEDOUT', 'EPIPE', 'ENOTFOUND', 'EAI_AGAIN', 'UND_ERR_SOCKET'].includes(String(code))) return true
  return /account offline|connection (closed|lost|terminated)|timed? ?out|fetch failed|socket|network|media fetch 5\d\d|local server/i.test(e?.message || '')
}
const sendQueues = new Map() // account -> ordered job queue

let lastNetworkAt = 0
let lastForegroundAt = 0
const relayStartedAt = Date.now()
let syncFails = 0
let lastLoopAt = Date.now()
while (true) {
  try {
    // v1.52 root cause: Honor froze this process screen-off despite
    // FGS+WakeLock. Evidence: reconnect timer said 13s but the socket
    // was created 5 minutes later; both accounts then reconnected in
    // the same tick and WhatsApp 428-terminated both. Detect the
    // freeze gap on wake and restart sockets ONE at a time (gate +
    // stagger), without counting it as a failed attempt.
    const loopGap = Date.now() - lastLoopAt
    lastLoopAt = Date.now()
    // v1.55 diagnostic: gaps 20-90s were invisible (threshold was 90s)
    // yet long enough to 408 every socket. Log them so the next owner
    // Log proves freeze vs network vs server termination.
    if (loopGap > 20000 && loopGap <= 90000)
      console.log(`[relay] event loop gap ${Math.round(loopGap/1000)}s (freeze/CPU stall - sockets may 408)`)
    if (loopGap > 90000) {
      console.log(`[relay] process woke after ${Math.round(loopGap/1000)}s freeze/gap - staggering account reconnects`)
      let idx = 0
      for (const [id, s] of sessions) {
        if (s.stopped || s.paused || s.reconnectTimer || !s.sock) continue
        if (!['online', 'connecting'].includes(s.status)) continue
        if (loopGap < 180000 && s.status === 'online') continue // short gap: socket may have survived
        const old = s.sock; s.sock = null
        s.generation = (s.generation || 0) + 1
        s.status = 'connecting'; s.connectingSince = Date.now()
        try { old?.end(undefined) } catch {}
        try { s.agent?.destroy() } catch {} s.agent = null
        s.forceDelay = 15000 + (idx++) * 20000; s.onlineSince = 0
        scheduleReconnect(id, s, undefined, { force: true, noAttempt: true })
      }
    }
    // v1.53 owner order: app khulte khulte connect. MainActivity
    // onResume writes foreground.json (via NodeService); any account
    // waiting out a reconnect backoff reconnects NOW (5s stagger),
    // attempts reset. Online accounts untouched.
    try {
      const fj = JSON.parse(fs.readFileSync(`${process.env.DATA_DIR || ''}/../foreground.json`, 'utf8'))
      if (fj.at && fj.at > lastForegroundAt) {
        const firstFg = lastForegroundAt === 0
        lastForegroundAt = fj.at
        if (!firstFg && Date.now() - fj.at < 120000) {
          let idx = 0
          for (const [id, s] of sessions) {
            if (s.stopped || s.paused || s.sock || s.starting) continue // v1.54: only accounts truly waiting (no socket); connecting socket left alone
            if (Date.now() - (s.lastForegroundForceAt || 0) < 60000) continue
            s.lastForegroundForceAt = Date.now()
            // v1.64 owner Log: "app opened - reconnecting now" then
            // "reconnect in 135s" - app-open must bypass breaker/backoff
            // at once (still 1/min/account + 5s stagger, attempts kept
            // so a fresh drop backs off again).
            s.breakerUntil = 0
            s.forceDelay = (idx++) * 5000 + 500
            console.log(`[${id}] app opened - reconnecting now`)
            scheduleReconnect(id, s, undefined, { force: true, noAttempt: true, bypassBreaker: true })
          }
        }
      }
    } catch {}
    // Network regain (Android NetworkCallback writes network.json):
    // a socket waiting out reconnect backoff retries at once.
    try {
      const nf = `${process.env.DATA_DIR || ''}/../network.json`
      const nj = JSON.parse(fs.readFileSync(nf, 'utf8'))
      if (nj.at && nj.at > lastNetworkAt) {
        const first = lastNetworkAt === 0
        lastNetworkAt = nj.at
        if (!first && Date.now() - nj.at < 120000) {
          for (const [id, s] of sessions) {
            if (s.stopped || s.paused || s.sock || s.starting) continue // v1.54 no-sock only
            // A flapping network fired this repeatedly and each time it
            // reset attempts to 1 and force-rescheduled, defeating the
            // backoff entirely (reconnect storm). Now: at most one
            // network-forced reconnect per 90s per account, attempts are
            // NOT reset, and if a reconnect is already due within 20s
            // the pending timer is left alone (no double-schedule).
            if (Date.now() - (s.lastNetworkForceAt || 0) < 90000) continue
            if (s.reconnectTimer && (s.reconnectAt || 0) - Date.now() < 20000) continue
            s.lastNetworkForceAt = Date.now()
            // v1.44: network-back used restartRequired (800ms), bypassing
            // the 428/408 backoff entirely - Log showed reconnect in 1s
            // right after a termination. Respect the last close code:
            // after 428/408 wait at least 30s/15s from that close.
            const floor = Math.max(s.lastCloseCode === 428 ? 60000 : s.lastCloseCode === 408 ? 30000 : 0, Math.min(90000, (s.breakerUntil || 0) - Date.now()))
            const waited = Date.now() - (s.lastCloseAt || 0)
            if (floor && waited < floor) {
              s.forceDelay = floor - waited
              console.log(`[${id}] network back - reconnecting in ${Math.round(s.forceDelay / 1000)}s (respecting ${s.lastCloseCode} backoff)`)
            } else console.log(`[${id}] network back - reconnecting now`)
            scheduleReconnect(id, s, s.lastCloseCode || DisconnectReason.restartRequired, { force: true })
          }
        }
      }
    } catch {}
    // Connecting watchdog: a half-open socket can sit in 'connecting'
    // forever with no connection.update (screen-off freeze, network
    // switch). After 90s, end it and reconnect - the saved session
    // re-links itself, no QR needed. QR state is left alone (waiting
    // for the owner to scan is not stuck).
    for (const [id, s] of sessions) {
      if (s.stopped || s.paused || s.starting || s.reconnectTimer) continue
      const stuckConnecting = s.status === 'connecting' && s.sock &&
        s.connectingSince && Date.now() - s.connectingSince > 45000
      const deadQr = s.status === 'qr' && s.lastQrAt && Date.now() - s.lastQrAt > 180000
      const onlineNoSock = s.status === 'online' && !s.sock
      const noSockNoTimer = !s.sock && ['connecting', 'offline'].includes(s.status) &&
        Date.now() - (s.connectingSince || 0) > 60000
      if (stuckConnecting || deadQr || onlineNoSock || noSockNoTimer) {
        console.log(`[${id}] watchdog: ${deadQr ? 'QR socket silent 3m' : onlineNoSock ? 'online with no socket' : 'connecting/no socket too long'} - restarting socket`)
        s.error = 'Connection timed out'; s.qr = null; s.qrSince = 0
        s.generation = (s.generation || 0) + 1
        const old = s.sock; s.sock = null
        try { old?.end(undefined) } catch {}
        scheduleReconnect(id, s, undefined, { force: true })
      }
    }
    const states = {}
    for (const [id, s] of sessions) states[id] = { status: s.status, qr: s.status === 'qr' ? s.qr : null, error: s.error || '', privacy_error: s.privacyError || '', me: s.sock?.user?.id || s.meId || null }

    const { accounts, jobs, watch, actions, commands } = await relay('/api/relay/sync', { states,
      active: { jobs: [...activeJobs], actions: [...activeActions], commands: [...activeCommands] } })
    const wanted = new Set(accounts.map((a) => String(a.id)))
    // Duplicate-identity guard: two account rows holding the same
    // WhatsApp session (restore/message-pull duplicates) must never
    // both connect - they fight (440), then WhatsApp logs the device
    // out (401). Only the first row gets a socket; the copy is held
    // paused with a clear error until the owner deletes it.
    const identityOwner = new Map()
    for (const a of accounts) if (a.me_id && !identityOwner.has(a.me_id)) identityOwner.set(a.me_id, String(a.id))

    for (const a of accounts) {
      const id = String(a.id)
      const s = sessions.get(id)
      if (s) s.missingSince = 0
      const dupOf = a.me_id && identityOwner.get(a.me_id) !== id ? identityOwner.get(a.me_id) : null
      if (dupOf && a.command !== 'pause') {
        if (!s) sessions.set(id, { sock: null, status: 'paused', qr: null, stopped: false, paused: true,
          duplicateOf: dupOf, name: a.name, hideOnline: !!a.hide_online, hideLastSeen: !!a.hide_last_seen,
          keepViewOnce: a.keep_view_once !== false, readReceipts: a.read_receipts !== false,
          hideDoubleTick: !!a.hide_double_tick, attempts: 0, appliedHide: (() => { try { return fs.readFileSync(`${authDir(id)}/.applied-hide`,'utf8').trim() || '00' } catch { return '00' } })(), logoutCount: 0,
          error: 'Duplicate copy of another account on this phone - delete this copy. The original stays linked.' })
        else if (!s.duplicateOf) {
          s.duplicateOf = dupOf; s.paused = true; s.status = 'paused'; s.qr = null
          s.error = 'Duplicate copy of another account on this phone - delete this copy. The original stays linked.'
          s.generation = (s.generation || 0) + 1
          if (s.reconnectTimer) { clearTimeout(s.reconnectTimer); s.reconnectTimer = null }
          if (s.sock) { const oldSock = s.sock; s.sock = null; try { oldSock.end(undefined) } catch {} }
        }
        logOnce('dup-account-' + id, `[${id}] duplicate of account ${dupOf} (same WhatsApp identity) - socket held, delete this copy`, 3600000)
        continue
      }
      if (s?.duplicateOf && !dupOf) {
        // The original was deleted: this copy is now the only holder
        // of the identity, so let it connect again.
        s.duplicateOf = null; s.paused = false; s.status = 'connecting'; s.error = ''
        scheduleReconnect(id, s, DisconnectReason.restartRequired, { force: true })
      }
      if (!s) {
        // A brand-new account may already carry a command (pause during
        // restore): create the session, then fall through to apply it
        // instead of dropping the command and starting a socket that
        // fights the restore.
        if (a.command === 'pause') {
          sessions.set(id, { sock: null, status: 'paused', qr: null, stopped: false, paused: true, name: a.name,
            hideOnline: !!a.hide_online, hideLastSeen: !!a.hide_last_seen, keepViewOnce: a.keep_view_once !== false, readReceipts: a.read_receipts !== false, hideDoubleTick: !!a.hide_double_tick,
            error: '', attempts: 0, appliedHide: (() => { try { return fs.readFileSync(`${authDir(id)}/.applied-hide`,'utf8').trim() || '00' } catch { return '00' } })(), logoutCount: 0 })
          continue
        }
        startSession(id, a.name, { hideOnline: a.hide_online, hideLastSeen: a.hide_last_seen, keepViewOnce: a.keep_view_once !== false, readReceipts: a.read_receipts, hideDoubleTick: a.hide_double_tick }).catch((e) => console.log(`[${id}] start error:`, e.message)); continue
      }
      s.name = a.name
      const hide = !!a.hide_online
      const hideSeen = !!a.hide_last_seen
      const hideTick = !!a.hide_double_tick
      s.keepViewOnce = a.keep_view_once !== false
      if (s.hideOnline !== hide || s.hideLastSeen !== hideSeen || s.hideDoubleTick !== hideTick) { s.hideOnline = hide; s.hideLastSeen = hideSeen; s.hideDoubleTick = hideTick; applyPresence(id, s) }
      s.readReceipts = a.read_receipts !== false
      if (a.command === 'logout' && !s.loggingOut) {
        // Do NOT bump generation here: the old code did, so the close
        // handler ignored the logout close, auth was never wiped and
        // no fresh QR ever came - the account sat dead "online".
        s.loggingOut = true
        if (s.status === 'online' && s.sock) {
          const sockAtLogout = s.sock
          sockAtLogout.logout().catch(() => {}) // close handler wipes auth, fresh QR
          // Fallback if WhatsApp never answers the logout:
          setTimeout(() => {
            if (s.sock !== sockAtLogout || !s.loggingOut) return
            s.loggingOut = false; s.generation = (s.generation || 0) + 1
            try { sockAtLogout.end(undefined) } catch {}
            s.sock = null
            fs.rmSync(authDir(id), { recursive: true, force: true })
            s.attempts = 0; s.appliedHide = '00'; s.manualRestart = true; s.status = 'connecting'
            scheduleReconnect(id, s, DisconnectReason.restartRequired, { force: true })
          }, 10000)
        } else {
          // Offline/QR state: logout() would silently do nothing and the
          // command would be lost. Wipe the dead session and re-link.
          s.loggingOut = false
          s.generation = (s.generation || 0) + 1
          try { s.sock?.end(undefined) } catch {}
          s.sock = null
          fs.rmSync(authDir(id), { recursive: true, force: true })
          s.attempts = 0; s.appliedHide = '00'; s.manualRestart = true; s.status = 'connecting'
          scheduleReconnect(id, s, DisconnectReason.restartRequired, { force: true })
        }
      }
      if (a.command === 'pause') {
        // Restore is about to swap the auth folder: end the socket and
        // stay down (no reconnect, no creds writes) until 'restart'.
        s.paused = true; s.status = 'paused'; s.qr = null
        s.generation = (s.generation || 0) + 1 // invalidate in-flight start/handlers
        if (s.reconnectTimer) { clearTimeout(s.reconnectTimer); s.reconnectTimer = null }
        if (s.groupTimer) { clearInterval(s.groupTimer); s.groupTimer = null }
        if (s.sock) { const old = s.sock; s.sock = null; try { old.end(undefined) } catch {} }
        console.log(`[${id}] paused for session restore`)
      }
      if (a.command === 'restart') {
        const wasPaused = s.paused
        s.paused = false
        s.manualRestart = true; s.attempts = 0; s.qrCount = 0
        if (wasPaused || !s.sock) scheduleReconnect(id, s, DisconnectReason.restartRequired, { force: true })
        else {
          const sockAtRestart = s.sock
          s.status = 'connecting'; s.connectingSince = Date.now()
          try { sockAtRestart.end(new Error('restart')) } catch {} // close handler reconnects fast
          setTimeout(() => { // no close event came: force the reconnect
            if (s.sock !== sockAtRestart) return
            s.sock = null; s.generation = (s.generation || 0) + 1
            scheduleReconnect(id, s, DisconnectReason.restartRequired, { force: true })
          }, 10000)
        }
      }
    }
    // Grace period before removing a session: one sync response with a
    // missing/empty account list (db save race, restore swap) must not
    // logout+wipe live sessions. Only an account missing for >15s of
    // consecutive syncs is really deleted.
    for (const id of [...sessions.keys()]) {
      if (wanted.has(id)) continue
      const s = sessions.get(id)
      if (!s.missingSince) { s.missingSince = Date.now(); continue }
      if (Date.now() - s.missingSince > 15000) await stopSession(id)
    }

    // Presence subscriptions (chat header, profile, contacts screen).
    // Throttled: at most 12 subscribes per 3s sync cycle, stalest first,
    // re-subscribe every 2 minutes (WhatsApp answers each subscribe with
    // the current presence, which keeps "online" fresh and honest).
    // Subscribing never changes OUR visibility: hide-online / hide-last-
    // seen privacy is applied separately and stays exactly as set.
    let subBudget = 6 // v1.64 CPU: was 12/4s
    const watchSorted = [...(watch || [])].sort((a, b) =>
      ((b.priority || 1) - (a.priority || 1)) ||
      (subscribed.get(a.account_id + ':' + a.number) || 0) -
      (subscribed.get(b.account_id + ':' + b.number) || 0))
    for (const w of watchSorted) {
      if (subBudget <= 0) break
      const s = sessions.get(String(w.account_id))
      const k = w.account_id + ':' + w.number
      if (!s || s.status !== 'online' || Date.now() - (subscribed.get(k) || 0) < ((w.priority||1) >= 2 ? 90000 : 180000)) continue // v1.55 resubscribe 5m
      subBudget--; const kk=k; subscribed.set(kk,Date.now()); s.sock.presenceSubscribe(toJid(w.number)).catch(() => { subscribed.set(kk, Date.now() - 240000) })
    }

    if (Date.now() - presenceLogAt > 300000) { presenceLogAt = Date.now()
      console.log(`[relay] presence: watching ${(watch || []).length}, subscribed ${subscribed.size}, events ${presenceEvents}, online-seen ${presenceOnline}`) }
    refreshAvatars().catch((e) => logOnce('avatar-error', 'avatar error: ' + e.message, 300000))

    // Claimed actions/commands queue inside the relay (like jobs): a
    // batch claimed while busy used to be discarded from that sync
    // response, its lease expired, and it could fail unexecuted - or
    // execute after being marked failed. Queued UIDs stay in
    // activeActions/activeCommands, so the lease heartbeat covers them.
    for (const a of actions || []) {
      const uid = a.uid || `${a.account_id}:${a.id}`
      if (activeActions.has(uid)) continue
      activeActions.add(uid); actionsQueue.push(a)
    }
    if (!actionsBusy && actionsQueue.length) {
      actionsBusy = true
      ;(async () => {
        while (actionsQueue.length) {
          const a = actionsQueue[0]
          const uid = a.uid || `${a.account_id}:${a.id}`
          try {
            if (doneJobs['action:' + uid]) {
              await relayQueued('/api/relay/action-done', { id: a.id, ok: doneJobs['action:' + uid].ok, error: doneJobs['action:' + uid].error })
            } else {
              await doAction(a); rememberDone('action:' + uid, { ok: true })
              await relayQueued('/api/relay/action-done', { id: a.id, ok: true })
            }
          } catch (e) {
            const retry = isTransient(e)
            if (!retry) rememberDone('action:' + uid, { ok: false, error: e.message })
            await relayQueued('/api/relay/action-done', { id: a.id, ok: false, error: e.message, retry })
          } finally { activeActions.delete(uid); actionsQueue.shift() }
          await sleep(700)
        }
      })().catch(() => {}).finally(() => { actionsBusy = false })
    }
    for (const c of commands || []) {
      const uid = c.uid || `${c.account_id}:${c.id}`
      if (activeCommands.has(uid)) continue
      activeCommands.add(uid)
      // Pairing first: it must not wait behind a long command queue.
      // Pairing jumps the queue but never ahead of the command currently
      // executing (queue[0]); unshift there would make the worker's
      // shift() drop the pairing command instead of the finished one.
      if (c.kind === 'pairing_code') commandsQueue.splice(commandsBusy ? 1 : 0, 0, c)
      else commandsQueue.push(c)
    }
    if (!commandsBusy && commandsQueue.length) {
      commandsBusy = true
      ;(async () => {
        while (commandsQueue.length) {
          const c = commandsQueue[0]
          const uid = c.uid || `${c.account_id}:${c.id}`
          try {
            if (c.kind !== 'pairing_code' && doneJobs['command:' + uid]) {
              const d = doneJobs['command:' + uid]
              await relayQueued('/api/relay/command-done', { id: c.id, ok: d.ok, result: d.result || null, error: d.error })
            } else {
              const result = await doCommand(c)
              if (c.kind !== 'pairing_code') rememberDone('command:' + uid, { ok: true, result })
              await relayQueued('/api/relay/command-done', { id: c.id, ok: true, result })
            }
          } catch (e) {
            console.log(`[${c.account_id}] command ${c.kind} failed:`, e.message)
            const retry = c.kind !== 'pairing_code' && isTransient(e)
            if (c.kind !== 'pairing_code' && !retry) rememberDone('command:' + uid, { ok: false, error: e.message })
            await relayQueued('/api/relay/command-done', { id: c.id, ok: false, error: e.message, retry })
          } finally { activeCommands.delete(uid); commandsQueue.shift() }
          await sleep(500)
        }
      })().catch(() => {}).finally(() => { commandsBusy = false })
    }

    // Each account sends its own queue in order, with a human-like random
    // gap. Bigger queues (broadcast) go slower: bulk bursts are exactly
    // the pattern WhatsApp bans numbers for.
    const byAcc = {}
    for (const j of jobs) {
      const uid = j.uid || `${j.account_id}:${j.id}`
      if (activeJobs.has(uid)) continue // already queued/sending here
      if (doneJobs['job:' + uid]) {
        const d = doneJobs['job:' + uid]
        relayQueued('/api/relay/status', { id: j.id, status: d.ok ? 'sent' : 'failed', wa_id: d.wa_id, error: d.error, retry: false })
        continue
      }
      activeJobs.add(uid)
      ;(byAcc[j.account_id] ||= []).push(j)
    }
    for (const [accId, list] of Object.entries(byAcc)) {
      const queue = sendQueues.get(accId) || []
      queue.push(...list)
      sendQueues.set(accId, queue)
      if (sendingAccounts.has(accId)) continue // worker below drains the queue in order
      sendingAccounts.add(accId)
      ;(async () => {
        while (queue.length) {
          const j = queue[0]
          const uid = j.uid || `${j.account_id}:${j.id}`
          try {
            const res = await send(j.account_id, j)
            if (res?.key?.id) { sentWaIds.add(j.account_id + ':' + res.key.id)
              while (sentWaIds.size > 1000) sentWaIds.delete(sentWaIds.keys().next().value)
              rememberMessage(res, String(j.account_id)) }
            rememberDone('job:' + uid, { ok: true, wa_id: res?.key?.id || null })
            await relayQueued('/api/relay/status', { id: j.id, status: 'sent', wa_id: res?.key?.id, poll_secret: res?.pollSecret || undefined, poll_creator: res?.pollCreator || undefined })
          } catch (e) {
            // Retryable failures go back to pending on the server, so do
            // NOT remember them as done; final failures are deduped.
            const retry = isTransient(e)
            if (!retry) rememberDone('job:' + uid, { ok: false, error: e.message })
            await relayQueued('/api/relay/status', { id: j.id, status: 'failed', error: e.message, retry })
          } finally { activeJobs.delete(uid) }
          queue.shift()
          await sleep(queue.length > 10 ? 5000 + Math.random() * 5000 : 2000 + Math.random() * 3000)
        }
      })().catch(() => {}).finally(() => sendingAccounts.delete(accId))
    }
    syncFails = 0
  } catch (e) {
    syncFails++
    logOnce('relay-sync-error', 'sync error: ' + e.message)
  }
  // If the local server is unreachable, polling it every 3s forever
  // only burns battery and fills the Log; back off to 15s. Jobs wait
  // safely in the local DB meanwhile.
  await sleep(syncFails ? Math.min(20000, 4000 * 2 ** Math.min(syncFails, 3)) : Date.now() - relayStartedAt < 60000 ? 1500 : 6000) // v1.64 CPU; v1.54 CPU: 700ms/3s sync loop starved event loop (PowerGenie kill)
}
