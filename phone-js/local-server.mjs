// Local replacement for the Cloudflare Worker: same HTTP API, but runs
// INSIDE the phone (embedded Node) and stores everything in app-private
// files. No Cloudflare, no external server. Bound to 127.0.0.1 only.
import http from 'node:http'
import https from 'node:https'
import fs from 'node:fs'
import path from 'node:path'
import crypto from 'node:crypto'

const DATA = process.env.DATA_DIR || path.join(process.cwd(), 'data')
const MEDIA_DIR = path.join(DATA, 'media')
fs.mkdirSync(MEDIA_DIR, { recursive: true })
const DB_FILE = path.join(DATA, 'db.json')

let db = { seq: {}, accounts: [], messages: [], avatars: [], chat_meta: [], contacts: [], presence: [], presence_watch: [], actions: [], commands: [], backup: null }
const loadDb = (f) => { const j = JSON.parse(fs.readFileSync(f, 'utf8')); if (!j || !Array.isArray(j.accounts)) throw new Error('bad db shape'); return j }
try { db = { ...db, ...loadDb(DB_FILE) } }
catch {
  // A corrupt db.json must not silently wipe every account/chat: fall back
  // to the last backup snapshot.
  try { db = { ...db, ...loadDb(DB_FILE + '.bak') }; console.log('db.json unreadable, restored from backup') } catch {}
}
// Stable per-account UUID: display names are NOT unique, so backup,
// session blobs and the web outbox key on this instead of the name.
const newAccountUuid = () => crypto.randomUUID()
// Orphan-session recovery (v1.15): if the account list was lost (corrupt
// db + backup, crash mid-save) but Baileys auth folders still exist on the
// phone, re-create the account rows with their ORIGINAL ids so the relay
// reconnects the existing session - no QR re-link, no new account. Only
// folders whose creds.json holds a linked identity (me.id) are revived;
// a half-linked QR folder is left alone.
try {
  const authRoot = process.env.AUTH_DIR || path.join(DATA, 'auth')
  for (const entry of fs.readdirSync(authRoot)) {
    if (!/^\d+$/.test(entry)) continue
    const id = Number(entry)
    if (db.accounts.some((a) => a.id === id)) continue
    let creds = null
    try { creds = JSON.parse(fs.readFileSync(path.join(authRoot, entry, 'creds.json'), 'utf8')) } catch {}
    if (!creds?.me?.id) continue
    // A folder left behind by a deleted account must not resurrect it
    // (delete -> orphan recovery -> delete -> logout loop).
    if ((db.deleted_accounts || []).some((d) => d.id === id || (d.me_id && d.me_id === creds.me.id))) {
      try { fs.rmSync(path.join(authRoot, entry), { recursive: true, force: true }) } catch {}
      continue
    }
    db.accounts.push({ id, uuid: newAccountUuid(), name: String(creds.me.name || ('MultiWA ' + id)).slice(0, 40),
      status: 'offline', qr: null, relay_seen: 0, command: null, created_at: Date.now(),
      hide_online: false, hide_last_seen: false, read_receipts: true, hide_double_tick: false,
      keep_deleted: true, keep_view_once: true, last_me_id: creds.me.id })
    db.seq.accounts = Math.max(db.seq.accounts || 0, id)
    console.log('recovered orphan account row id', id, 'from existing session (no re-link)')
  }
} catch {}
let saveTimer = null, lastBak = 0, lastSaveWrite = 0
let _idx = null, _idxStamp = '' // v1.60 db indexes
// v1.44: db writes are async and coalesced. The old save()/saveNow()
// JSON-stringified + writeFileSync + copyFileSync the WHOLE db on the
// single Node event loop that also runs the WhatsApp keepalive and
// this API - with 262 contacts and growing history that blocked the
// loop, producing "sync error ECONNRESET", watchdog "local server
// not answering" and missed keepalives (428/408). Snapshot is taken
// at write time (latest state), writes never overlap, and a trailing
// write always persists the newest state.
let saveWriting = false, saveDirty = false
function dbSnapshot() {
  // QR strings and pairing codes are NEVER written to disk.
  return JSON.stringify({ ...db,
    accounts: db.accounts.map((a) => ({ ...a, qr: null })),
    commands: db.commands.map((c) => c.kind === 'pairing_code' ? { ...c, result: null, payload: {} } : c) })
}
async function writeDb() {
  if (saveWriting) { saveDirty = true; return }
  saveWriting = true
  try {
    do {
      saveDirty = false
      lastSaveWrite = Date.now()
      await fs.promises.writeFile(DB_FILE + '.tmp', dbSnapshot())
      await fs.promises.rename(DB_FILE + '.tmp', DB_FILE)
      if (Date.now() - lastBak > 60000) {
        lastBak = Date.now()
        await fs.promises.copyFile(DB_FILE, DB_FILE + '.bak').catch(() => {})
      }
    } while (saveDirty)
  } catch (e) { console.log('db save error:', e.message) }
  finally { saveWriting = false }
}
function save() {
  _idx = null // v1.60 index invalidate on any mutation
  clearTimeout(saveTimer)
  const wait = Math.max(150, lastSaveWrite + 8000 - Date.now()) // v1.64 full-DB stringify max 1/8s (CPU)
  saveTimer = setTimeout(() => { writeDb() }, wait)
}
// Immediate flush for incoming messages (async write starts now, does
// not block the loop; coalesces if a write is already in flight).
function saveNow() { save() } // v1.51: per-message full-DB stringify stalled loop; coalesced save max ~1/1.5s
// Awaitable durable flush (web outbox must not report done before the
// row it created survives a kill).
async function flushDb() {
  clearTimeout(saveTimer)
  await writeDb()
  while (saveWriting || saveDirty) { await new Promise((r) => setTimeout(r, 25)); await writeDb() }
}
const MAX_TEXT = 16384
// Deletion tombstones: a chat/message deleted here must stay deleted
// after a server-backup restore on this or another phone.
if (!Array.isArray(db.tombstones)) db.tombstones = []
if (!Array.isArray(db.pending_events)) db.pending_events = []
if (!Array.isArray(db.broadcast_lists)) db.broadcast_lists = []
if (!Array.isArray(db.deleted_account_uuids)) db.deleted_account_uuids = []
const msgUid = (m) => m.backup_uid || `${backupCfg().device_id}:${m.account_id}:${m.id}`
function addTombstone(m) {
  const acc = accById(m.account_id)
  db.tombstones.push({ uid: msgUid(m), wa_id: m.wa_id || null,
    account_uid: acc?.uuid || '', account_name: acc?.name || '', at: Date.now(), pushed: 0 })
  if (db.tombstones.length > 5000) db.tombstones = db.tombstones.slice(-5000)
}
const isTombstoned = (uid, waId, accUid) => db.tombstones.some((t) =>
  (uid && t.uid === uid) || (waId && t.wa_id === waId && (!accUid || !t.account_uid || t.account_uid === accUid)))
const nextId = (t) => (db.seq[t] = (db.seq[t] || 0) + 1)
for (const a of db.accounts) if (!/^[0-9a-f-]{36}$/i.test(a.uuid || '')) a.uuid = newAccountUuid()
// Wipe any QR / pairing code an older version left in db.json.
for (const a of db.accounts) a.qr = null
for (const c of db.commands || []) if (c.kind === 'pairing_code') { c.result = null; c.payload = {} }
if (db.accounts.length) save() // persist any orphan recovery above

// Per-install random local secret: the old fixed 'local-app'/'local-relay'
// keys were the same on every phone, so any other app on the phone could
// call this 127.0.0.1 server. The secret lives only in app-private
// storage (wa-data/local-secret.json); the Android UI and the relay read
// the same file. Whoever starts first creates it atomically ('wx'), the
// other side reads it. It is never logged or sent anywhere.
const SECRET_FILE = path.join(DATA, 'local-secret.json')
function loadLocalSecret() {
  for (let i = 0; i < 50; i++) {
    try {
      const j = JSON.parse(fs.readFileSync(SECRET_FILE, 'utf8'))
      if (/^[0-9a-f]{64}$/.test(j.app || '') && /^[0-9a-f]{64}$/.test(j.relay || '')) return j
      throw new Error('bad secret shape')
    } catch {
      // Crash between 'wx' create and write left an empty/invalid file
      // that bricked every start. Repair only a file older than the
      // grace period (a fresh one may still be being written).
      try {
        const st = fs.statSync(SECRET_FILE)
        if (Date.now() - st.mtimeMs > 10000) {
          fs.renameSync(SECRET_FILE, SECRET_FILE + '.corrupt-' + Date.now())
          console.log('local secret file was invalid; moved aside and recreated')
        }
      } catch {}
    }
    try {
      const fresh = { app: crypto.randomBytes(32).toString('hex'), relay: crypto.randomBytes(32).toString('hex') }
      const fd = fs.openSync(SECRET_FILE, 'wx', 0o600)
      fs.writeSync(fd, JSON.stringify(fresh)); fs.closeSync(fd)
      return fresh
    } catch (e) { if (e.code !== 'EEXIST') throw e }
    // Another process created it first and may still be writing: wait.
    Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 100)
  }
  throw new Error('local secret file unreadable')
}
const LOCAL_SECRET = loadLocalSecret()
export const APP_KEY = LOCAL_SECRET.app
export const RELAY_KEY = LOCAL_SECRET.relay
const LIVE_MS = 30000
// v1.57 shared presence truth: one expiry rule for header/contacts/chat list.
function presenceView(acc, num, nowMs) {
  const r = db.presence.find((x) => x.account_id === acc && x.number === num)
  if (!r) return { state: 'unknown', last_seen: null }
  const age = nowMs - r.updated_at
  const accRow = db.accounts.find((a) => a.id === acc)
  const relayAlive = accRow && nowMs - (accRow.relay_seen || 0) < 30000
  if (r.state === 'composing' || r.state === 'recording') {
    if (age < 15000) return { state: r.state, last_seen: r.last_seen || null }
    if (age < 90000) return { state: 'available', last_seen: r.last_seen || null }
    return { state: 'offline', last_seen: r.last_seen || r.updated_at }
  }
  if (r.state === 'available' || r.state === 'paused') {
    if (age < 360000 && relayAlive) return { state: 'available', last_seen: r.last_seen || null }
    return { state: 'offline', last_seen: r.last_seen || r.updated_at }
  }
  if (r.state === 'unavailable') {
    // Offline/last-seen expires too: a frozen value must not show forever
    // after subscription lapse / account disconnect / privacy change.
    if (age < 12 * 3600000 && r.last_seen) return { state: 'offline', last_seen: r.last_seen }
    return { state: 'unknown', last_seen: null }
  }
  return { state: 'unknown', last_seen: null }
}

function watchPresence(acc, nums, priority = 1) {
  let changed = false
  for (const num of nums) {
    if (!num || num.startsWith('g:') || num === 'status') continue
    const w = db.presence_watch.find((x) => x.account_id === acc && x.number === num)
    if (w) { if ((w.priority || 1) < priority) { w.priority = priority; changed = true }
      if (w.until - Date.now() < 90000) { w.until = Date.now() + 180000; changed = true } }
    else { db.presence_watch.push({ account_id: acc, number: num, until: Date.now() + 180000, priority }); changed = true }
  }
  if (changed) save()
}
const SPECIAL = { location: 'Location', contact: 'Contact', poll: 'Poll' }
const COMMANDS = ['pairing_code', 'check_number', 'group_create', 'group_info', 'group_add', 'group_remove', 'group_promote', 'group_demote', 'group_rename', 'group_leave', 'group_invite', 'block', 'unblock', 'profile_get', 'profile_name', 'profile_status', 'profile_picture', 'community_create', 'channel_create', 'channel_follow', 'disappearing', 'contact_about', 'avatar_fetch', 'media_refetch', 'blocklist', 'community_list', 'channel_follow_invite', 'group_picture', 'privacy_get']
const DEFAULT_CC = process.env.DEFAULT_CC || '91'
const norm = (s) => {
  s = String(s || '').trim()
  if (s.startsWith('g:')) return 'g:' + s.slice(2).replace(/[^0-9-]/g, '')
  if (s === 'status') return 'status'
  const n = s.replace(/\D/g, '')
  return n.length === 10 ? DEFAULT_CC + n : n
}
// Rate-limited log (same reason as relay): repeated identical failures
// must not bury the owner's Log.
if (!console.__mwTs) { console.__mwTs = true; const _log = console.log.bind(console)
  console.log = (...a) => (typeof a[0] === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}/.test(a[0]))
    ? _log(...a) : _log(new Date().toISOString(), ...a) }
const logOnceState = new Map()
function logOnce(key, msg, windowMs = 300000) {
  const nowMs = Date.now()
  const st = logOnceState.get(key)
  if (!st || nowMs - st.at >= windowMs) {
    console.log(st?.suppressed ? `${msg} (repeated ${st.suppressed} more times)` : msg)
    logOnceState.set(key, { at: nowMs, suppressed: 0 })
  } else st.suppressed++
}
const MAX_MEDIA = 25 * 1024 * 1024
// media_key must be a real UUID and the resolved path must stay inside
// the media folder: a crafted key like ../../db.json must never reach
// read/delete (path traversal).
const validMediaKey = (k) => /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(String(k || ''))
const mediaPath = (k) => {
  if (!validMediaKey(k)) return null
  const resolved = path.resolve(MEDIA_DIR, String(k))
  return resolved.startsWith(path.resolve(MEDIA_DIR) + path.sep) ? resolved : null
}
const mediaMeta = (k) => { const f = mediaPath(k); if (!f) return null; try { return JSON.parse(fs.readFileSync(f + '.json', 'utf8')) } catch { return null } }
function putMedia(buf, name, mime) {
  const key = crypto.randomUUID()
  fs.writeFileSync(mediaPath(key), buf)
  fs.writeFileSync(mediaPath(key) + '.json', JSON.stringify({ mime, name }))
  return key
}
async function putMediaAsync(buf, name, mime) {
  if (buf.length > MAX_MEDIA) throw new Error('file too large (max 25 MB)')
  const key = crypto.randomUUID()
  await fs.promises.writeFile(mediaPath(key), buf)
  await fs.promises.writeFile(mediaPath(key) + '.json', JSON.stringify({ mime, name }))
  return key
}
function delMedia(k) { const f = mediaPath(k); if (!f) return; try { fs.unlinkSync(f) } catch {} try { fs.unlinkSync(f + '.json') } catch {} }
const mediaExists = (k) => { const f = mediaPath(k); return !!f && fs.existsSync(f) }

const MSG_FIELDS = ['id', 'account_id', 'direction', 'number', 'body', 'status', 'error', 'created_at', 'media_key', 'media_type', 'media_name', 'media_mime', 'reply_text', 'reaction', 'my_reaction', 'edited', 'deleted', 'ptt', 'view_once', 'starred', 'sender', 'sender_name', 'poll_votes', 'my_poll_vote', 'read_at', 'sent_at', 'delivered_at', 'read_at_receipt', 'receipts']
const pubMsg = (m) => { const o = {}; for (const f of MSG_FIELDS) o[f] = m[f] ?? null; return o }
const accById = (id) => db.accounts.find((a) => a.id === Number(id))
// v1.60 database indexes (in-memory, rebuilt lazily, no data migration):
// byId / byAccount+number (thread+status) / unread per account+chat /
// contacts+chat_meta+avatars by account+number. save() invalidates, and
// a length stamp catches pushes that have not saved yet. Queries that
// scanned every message on every 3s poll now hit these maps.
function indexes() {
  const stamp = db.messages.length + ':' + (db.messages[db.messages.length - 1]?.id || 0) + ':' +
    db.contacts.length + ':' + db.chat_meta.length + ':' + db.avatars.length
  if (_idx && stamp === _idxStamp) return _idx
  const byId = new Map(), byThread = new Map(), unreadAcc = new Map(), unreadChat = new Map()
  for (const m of db.messages) {
    byId.set(m.id, m)
    const k = m.account_id + ':' + m.number
    const arr = byThread.get(k); if (arr) arr.push(m); else byThread.set(k, [m])
    if (m.direction === 'in' && !m.read_at) {
      if (m.number !== 'status') unreadAcc.set(m.account_id, (unreadAcc.get(m.account_id) || 0) + 1)
      unreadChat.set(k, (unreadChat.get(k) || 0) + 1)
    }
  }
  const byAccNum = (rows) => { const mp = new Map(); for (const r of rows) mp.set(r.account_id + ':' + r.number, r); return mp }
  _idx = { byId, byThread, unreadAcc, unreadChat,
    contacts: byAccNum(db.contacts), meta: byAccNum(db.chat_meta), avatars: byAccNum(db.avatars) }
  _idxStamp = stamp
  return _idx
}
const msgById = (id) => indexes().byId.get(Number(id))
const threadMsgs = (acc, num) => indexes().byThread.get(acc + ':' + num) || []

// Baileys synced contacts (from the primary phone via WhatsApp itself:
// messaging-history.set / contacts.upsert / contacts.update). No phone
// address-book permission anywhere. Name priority for display:
// saved contact name > push/notify name > chat_meta (push/group) > number.
if (!Array.isArray(db.contacts)) db.contacts = []
const contactOf = (acc, num) => indexes().contacts.get(acc + ':' + num)
// Merge one contact without ever wiping a saved name with an empty one.
// Returns true when something changed. Used by relay sync, server-backup
// restore and local-file restore alike.
function mergeContact(accId, num, saved, notify) {
  saved = String(saved || '').trim().slice(0, 80)
  notify = String(notify || '').trim().slice(0, 80)
  let row = db.contacts.find((x) => x.account_id === accId && x.number === num)
  let changed = false
  // Nameless contacts are kept (number-only): dropping them here made
  // server/local restore lose contacts relay sync had kept.
  if (!row) { row = { account_id: accId, number: num, saved_name: '', notify_name: '' }; db.contacts.push(row); changed = true }
  if (saved && row.saved_name !== saved) { row.saved_name = saved; changed = true }
  if (notify && row.notify_name !== notify) { row.notify_name = notify; changed = true }
  row.updated_at = Date.now()
  return changed
}
const newMsgTs = (body, now) => (body.ts && body.ts < now && body.ts > now - 30 * 86400000) ? body.ts : now
const displayName = (acc, num) => {
  const c = contactOf(acc, num)
  if (c?.saved_name) return c.saved_name
  if (c?.notify_name) return c.notify_name
  return indexes().meta.get(acc + ':' + num)?.name || null
}

async function handle(req, res, url, raw) {
  const p = url.pathname, now = Date.now()
  const json = (o, s = 200) => { res.writeHead(s, { 'content-type': 'application/json' }); res.end(JSON.stringify(o)) }
  if (req.method === 'GET' && (p === '/' || p === '/index.html'))
    return json({ ok: true, service: 'MultiWA on-phone local server' })
  const key = req.headers['x-api-key'] || ''
  const expected = p.startsWith('/api/relay/') ? RELAY_KEY : APP_KEY
  const kb = Buffer.from(String(key)), eb = Buffer.from(expected)
  if (kb.length !== eb.length || !crypto.timingSafeEqual(kb, eb)) return json({ error: 'unauthorized' }, 401)

  // media upload/download
  if (req.method === 'POST' && (p === '/api/relay/media' || p === '/api/media')) {
    if (!raw.length) return json({ error: 'empty' }, 400)
    if (raw.length > MAX_MEDIA) return json({ error: 'file too large (max 25 MB)' }, 413)
    const k = await putMediaAsync(raw, (url.searchParams.get('name') || 'file').slice(0, 120), url.searchParams.get('mime') || 'application/octet-stream')
    return json({ ok: true, key: k })
  }
  const mm = p.match(/^\/api\/(?:relay\/)?media\/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$/i)
  if (req.method === 'GET' && mm) {
    if (!mediaExists(mm[1])) return json({ error: 'expired or not found' }, 404)
    const meta = mediaMeta(mm[1]) || {}
    res.writeHead(200, { 'content-type': meta.mime || 'application/octet-stream', 'cache-control': 'private, max-age=86400' })
    return fs.createReadStream(mediaPath(mm[1])).pipe(res)
  }

  let body = {}
  if (raw.length && req.method !== 'GET' && req.method !== 'DELETE') { try { body = JSON.parse(raw.toString()) } catch {} }

  // accounts
  if (req.method === 'GET' && p === '/api/accounts') {
    return json({ accounts: db.accounts.slice().sort((a, b) => a.id - b.id).map((a) => {
      const state = a.relay_seen && now - a.relay_seen < LIVE_MS ? a.status : 'offline'
      const meId = localCreds(a)?.me?.id || a.last_me_id || ''
      return { id: a.id, name: a.name, state, qr: state === 'qr' ? a.qr : null, error: a.error || '', linked: localLinked(a),
        number: String(meId).split('@')[0].split(':')[0].replace(/\D/g, ''),
        avatar: (() => { const n = String(meId).split('@')[0].split(':')[0].replace(/\D/g, '')
          const av = n && indexes().avatars.get(a.id + ':' + n)
          return av?.media_key && mediaExists(av.media_key) ? av.media_key : null })(),
        unread: indexes().unreadAcc.get(a.id) || 0,
        hide_online: !!a.hide_online, hide_last_seen: a.hide_last_seen !== undefined ? !!a.hide_last_seen : !!a.hide_online,
        read_receipts: a.read_receipts !== false, hide_double_tick: !!a.hide_double_tick,
        keep_deleted: a.keep_deleted !== false, keep_view_once: a.keep_view_once !== false, privacy_error: a.privacy_error || '' }
    }) })
  }
  if (req.method === 'POST' && p === '/api/accounts') {
    const name = String(body.name || '').trim().slice(0, 40)
    if (!name) return json({ error: 'name required' }, 400)
    const a = { id: nextId('accounts'), uuid: newAccountUuid(), name, status: 'offline', qr: null, relay_seen: 0, command: null, created_at: now, hide_online: false, hide_last_seen: false, read_receipts: true, hide_double_tick: false, keep_deleted: true, keep_view_once: true }
    db.accounts.push(a); save()
    return json({ ok: true, id: a.id })
  }
  const am = p.match(/^\/api\/accounts\/(\d+)(\/command)?$/)
  if (am) {
    const id = Number(am[1])
    if (req.method === 'DELETE' && !am[2]) {
      const gone = accById(id)
      if (gone) {
        deleteSessionBackup(gone).catch(() => {})
        if (gone.uuid) db.deleted_account_uuids = [...db.deleted_account_uuids.slice(-100), gone.uuid]
        deleteAccountBackup(gone).catch(() => {})
        // Remember the deletion and wipe the auth folder HERE, not only
        // via the relay: if the app died before the relay stopped the
        // session, orphan recovery resurrected the deleted account on
        // next start and its removal then logged the real session out.
        db.deleted_accounts = [...(db.deleted_accounts || []).slice(-50),
          { id, me_id: localCreds(gone)?.me?.id || gone.last_me_id || '', at: now }]
        try { fs.rmSync(path.join(AUTH_ROOT, String(id)), { recursive: true, force: true }) } catch {}
      }
      for (const m of db.messages.filter((x) => x.account_id === id)) delMedia(m.media_key)
      db.messages = db.messages.filter((x) => x.account_id !== id)
      db.avatars = db.avatars.filter((x) => x.account_id !== id)
      db.actions = db.actions.filter((x) => x.account_id !== id)
      db.commands = db.commands.filter((x) => x.account_id !== id)
      db.presence = db.presence.filter((x) => x.account_id !== id)
      db.presence_watch = db.presence_watch.filter((x) => x.account_id !== id)
      db.chat_meta = db.chat_meta.filter((x) => x.account_id !== id)
      db.contacts = db.contacts.filter((x) => x.account_id !== id)
      db.broadcast_lists = db.broadcast_lists.filter((x) => x.account_id !== id)
      db.accounts = db.accounts.filter((x) => x.id !== id); save()
      return json({ ok: true })
    }
    if ((req.method === 'PATCH' || req.method === 'POST') && !am[2]) {
      const a = accById(id); if (!a) return json({ error: 'account not found' }, 404)
      if (body.name !== undefined) { const nm = String(body.name || '').trim().slice(0, 40); if (!nm) return json({ error: 'name required' }, 400); a.name = nm }
      if (body.hide_online !== undefined) a.hide_online = !!body.hide_online
      if (body.read_receipts !== undefined) a.read_receipts = !!body.read_receipts
      if (body.hide_double_tick !== undefined) a.hide_double_tick = !!body.hide_double_tick
      if (body.hide_last_seen !== undefined) { a.hide_last_seen = !!body.hide_last_seen; if (a.hide_last_seen) a.hide_online = true } // v1.63: do not wipe known presence
      if (body.keep_deleted !== undefined) a.keep_deleted = !!body.keep_deleted
      if (body.keep_view_once !== undefined) a.keep_view_once = !!body.keep_view_once
      save(); return json({ ok: true, hide_online: !!a.hide_online, hide_last_seen: a.hide_last_seen !== undefined ? !!a.hide_last_seen : !!a.hide_online, read_receipts: a.read_receipts !== false, hide_double_tick: !!a.hide_double_tick, keep_deleted: a.keep_deleted !== false, keep_view_once: a.keep_view_once !== false })
    }
    if (req.method === 'POST' && am[2]) {
      if (!['logout', 'restart'].includes(body.command)) return json({ error: 'bad command' }, 400)
      const a = accById(id); if (a) a.command = body.command
      if (a && body.command === 'logout') deleteSessionBackup(a).catch(() => {})
      save()
      return json({ ok: true })
    }
  }

  if (req.method === 'GET' && p === '/api/messages') {
    const limit = Math.min(Number(url.searchParams.get('limit')) || 50, 200)
    const acc = Number(url.searchParams.get('account')) || 0
    const rows = db.messages.filter((m) => !acc || m.account_id === acc).sort((a, b) => b.id - a.id).slice(0, limit)
    return json({ messages: rows.map(pubMsg) })
  }
  if (req.method === 'GET' && p === '/api/conversations') {
    const acc = Number(url.searchParams.get('account')) || 0
    if (!acc) return json({ error: 'account required' }, 400)
    const ix = indexes()
    const latest = new Map()
    for (const [k, arr] of ix.byThread) {
      if (!k.startsWith(acc + ':')) continue
      const num = k.slice(String(acc).length + 1)
      if (num === 'status') continue
      for (const m of arr) {
        const cur = latest.get(num)
        if (!cur || m.created_at > cur.created_at || (m.created_at === cur.created_at && m.id > cur.id)) latest.set(num, m)
      }
    }
    const unreadBy = new Map()
    for (const [k, n] of ix.unreadChat) if (k.startsWith(acc + ':')) unreadBy.set(k.slice(String(acc).length + 1), n)
    const convs = [...latest.values()].sort((a, b) => b.id - a.id).map((m) => ({
      number: m.number, body: m.body, direction: m.direction, media_type: m.media_type, ts: m.created_at,
      unread: unreadBy.get(m.number) || 0,
      pinned: !!ix.meta.get(acc + ':' + m.number)?.pinned,
      archived: !!ix.meta.get(acc + ':' + m.number)?.archived,
      muted: !!ix.meta.get(acc + ':' + m.number)?.muted,
      avatar: ix.avatars.get(acc + ':' + m.number)?.media_key || null,
      name: displayName(acc, m.number),
      sender: m.sender ?? null, sender_name: m.sender_name ?? null, status: m.status,
      presence: m.number.startsWith('g:') ? 'unknown' : presenceView(acc, m.number, Date.now()).state,
      last_seen: m.number.startsWith('g:') ? null : presenceView(acc, m.number, Date.now()).last_seen,
      disappearing: ix.meta.get(acc + ':' + m.number)?.disappearing || 0,
    }))
    // v1.62: chat list itself watches presence (it never did, so online
    // dots stayed unknown until a chat/contacts screen was opened).
    watchPresence(acc, convs.slice(0, 60).map((c) => c.number), 1)
    return json({ conversations: convs })
  }
  if (req.method === 'GET' && p === '/api/thread') {
    const acc = Number(url.searchParams.get('account')) || 0
    const num = norm(url.searchParams.get('number'))
    const limit = Math.min(Number(url.searchParams.get('limit')) || 100, 300)
    const beforeId = Number(url.searchParams.get('before_id')) || 0
    if (!acc || !num) return json({ error: 'account and number required' }, 400)
    const all = threadMsgs(acc, num).slice().sort((a, b) => b.created_at - a.created_at || b.id - a.id)
    const older = beforeId ? all.filter((m) => {
      const anchor = all.find((x) => x.id === beforeId)
      return anchor ? (m.created_at < anchor.created_at || (m.created_at === anchor.created_at && m.id < anchor.id)) : m.id < beforeId
    }) : all
    const rows = older.slice(0, limit)
    return json({ messages: rows.map(pubMsg), total: all.length, has_more: older.length > rows.length,
      avatar: indexes().avatars.get(acc + ':' + num)?.media_key || null,
      name: displayName(acc, num) })
  }
  if (req.method === 'GET' && (p === '/api/search' || p === '/api/starred')) {
    const acc = Number(url.searchParams.get('account')) || 0
    if (!acc) return json({ error: 'account required' }, 400)
    const q = String(url.searchParams.get('q') || '').trim().toLowerCase()
    const rows = db.messages.filter((m) => m.account_id === acc && m.number !== 'status' &&
      (p === '/api/starred' ? m.starred : q && (m.body || '').toLowerCase().includes(q)))
      .sort((a, b) => b.created_at - a.created_at || b.id - a.id).slice(0, 200)
    return json({ messages: rows.map((m) => ({ ...pubMsg(m), chat_name: displayName(acc, m.number) })) })
  }
  if (req.method === 'GET' && p === '/api/chat/media') {
    const acc = Number(url.searchParams.get('account')) || 0
    const num = norm(url.searchParams.get('number'))
    if (!acc || !num) return json({ error: 'account and number required' }, 400)
    const rows = threadMsgs(acc, num).filter((m) => m.media_key)
      .sort((a, b) => b.created_at - a.created_at || b.id - a.id)
    return json({ count: rows.length, messages: rows.slice(0, 200).map(pubMsg) })
  }
  if (req.method === 'POST' && p === '/api/thread/read') {
    const num = norm(body.number)
    if (!num || !Number(body.account)) return json({ error: 'account and number required' }, 400)
    const acc = accById(body.account)
    const unread = threadMsgs(Number(body.account), num).filter((m) => m.direction === 'in' && !m.read_at)
    if (!unread.length) return json({ ok: true })
    for (const m of unread) { m.read_at = now; m.updated_at = now }
    // blue ticks only if this account's read-receipts toggle is ON;
    // ALL unread receipts go out, chunked (was: only the last 50)
    if (acc && acc.read_receipts !== false && !acc.hide_double_tick) {
      const keys = unread.filter((m) => m.wa_id).map((m) => ({ wa_id: m.wa_id, sender: m.sender || null }))
      for (let i = 0; i < keys.length; i += 50)
        db.actions.push({ id: nextId('actions'), account_id: acc.id, number: num, kind: 'read', target_id: unread[unread.length-1].id, text: JSON.stringify(keys.slice(i, i + 50)), status: 'pending', created_at: now })
    }
    save(); return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/thread/delete') {
    const num = norm(body.number), acc = Number(body.account)
    if (!num || !acc) return json({ error: 'account and number required' }, 400)
    const files = db.messages.filter((m) => m.account_id === acc && m.number === num && m.media_key)
    db.messages.filter((m) => m.account_id === acc && m.number === num).forEach(addTombstone)
    files.forEach((m) => delMedia(m.media_key))
    db.messages = db.messages.filter((m) => !(m.account_id === acc && m.number === num))
    db.actions = db.actions.filter((a) => !(a.account_id === acc && a.number === num))
    db.presence = db.presence.filter((a) => !(a.account_id === acc && a.number === num))
    db.presence_watch = db.presence_watch.filter((a) => !(a.account_id === acc && a.number === num))
    db.chat_meta = db.chat_meta.filter((a) => !(a.account_id === acc && a.number === num)) // recreated chat must not inherit mute/pin/archive/name
    save(); return json({ ok: true, deleted: files.length })
  }
  if (req.method === 'POST' && p === '/api/messages/react') {
    const m = msgById(body.id)
    if (!m) return json({ error: 'message not found' }, 404)
    const emoji = String(body.emoji || '').slice(0, 8)
    const undo = { my_reaction: m.my_reaction ?? null }
    m.my_reaction = emoji || null; m.updated_at = now
    db.actions.push({ id: nextId('actions'), account_id: m.account_id, number: m.number, kind: 'react', target_id: m.id, text: emoji, status: 'pending', created_at: now, undo })
    save(); return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/messages/edit') {
    const m = msgById(body.id)
    const text = String(body.text || '').trim()
    if (!m || m.direction !== 'out') return json({ error: 'only your own messages can be edited' }, 400)
    if (['pending', 'sending', 'failed'].includes(m.status)) return json({ error: 'message is not sent yet' }, 400)
    if (!text || text.length > MAX_TEXT) return json({ error: 'Message too long (max ' + MAX_TEXT + ' characters)' }, 400)
    if (now - m.created_at > 14 * 60 * 1000) return json({ error: 'WhatsApp only allows editing for 15 minutes' }, 400)
    const undo = { body: m.body, edited: m.edited || 0 }
    m.body = text; m.edited = 1; m.updated_at = now
    db.actions.push({ id: nextId('actions'), account_id: m.account_id, number: m.number, kind: 'edit', target_id: m.id, text, status: 'pending', created_at: now, undo })
    save(); return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/messages/revoke') {
    // Delete for everyone ANYTIME, any age (Rajesh, 2026-12-22): no app-side
    // time or status limit. WhatsApp's server may still refuse very old
    // messages; then action-done restores the message with the reason
    // (undo snapshot below) instead of faking success.
    const m = msgById(body.id)
    if (!m || m.direction !== 'out') return json({ error: 'only your own messages can be deleted for everyone' }, 400)
    if (m.deleted) return json({ ok: true, already: true })
    if (!m.wa_id) {
      // Never reached WhatsApp (pending/failed) or no WhatsApp id stored:
      // removing it here is the whole job, nothing to revoke remotely.
      if (['pending', 'sending', 'failed'].includes(m.status)) {
        delMedia(m.media_key)
        Object.assign(m, { deleted: 1, body: '', media_key: null, media_type: null, reply_text: null, status: 'failed', error: '', updated_at: now })
        save(); return json({ ok: true, local_only: true })
      }
      return json({ error: 'This old message has no WhatsApp id stored, so WhatsApp cannot be asked to delete it for everyone. Delete for me still works.' }, 400)
    }
    const undo = { body: m.body, media_key: m.media_key, media_type: m.media_type, reply_text: m.reply_text }
    Object.assign(m, { deleted: 1, body: '', media_key: null, media_type: null, reply_text: null, updated_at: now })
    db.actions.push({ id: nextId('actions'), account_id: m.account_id, number: m.number, kind: 'revoke', target_id: m.id, text: null, status: 'pending', created_at: now, undo })
    save(); return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/messages/delete') {
    const id = Number(body.id)
    if (!id) return json({ error: 'id required' }, 400)
    const m = msgById(id)
    if (m) addTombstone(m)
    if (m?.media_key) delMedia(m.media_key)
    db.messages = db.messages.filter((x) => x.id !== id); save()
    return json({ ok: true })
  }
  if (req.method === 'GET' && p === '/api/contact/about') {
    const acc = Number(url.searchParams.get('account')) || 0, num = norm(url.searchParams.get('number'))
    const c = db.contacts.find((x) => x.account_id === acc && x.number === num)
    const av = db.avatars.find((x) => x.account_id === acc && x.number === num)
    return json({ about: c?.about || av?.about || '', about_at: c?.about_at || 0 })
  }
  if (req.method === 'POST' && p === '/api/relay/about') {
    const acc = Number(body.account) || 0, num = norm(body.number)
    if (!acc || !num) return json({ error: 'account and number required' }, 400)
    let c = db.contacts.find((x) => x.account_id === acc && x.number === num)
    if (!c) { c = { account_id: acc, number: num, saved_name: '', notify_name: '' }; db.contacts.push(c) }
    c.about = String(body.about || '').slice(0, 300); c.about_at = now; save(); return json({ ok: true })
  }
  if (req.method === 'GET' && p === '/api/presence') {
    const acc = Number(url.searchParams.get('account')) || 0
    // Single number (chat header / profile) or batch numbers=a,b,c
    // (contacts screen: online contacts sorted to the top with a dot).
    const nums = [...new Set(String(url.searchParams.get('numbers') || url.searchParams.get('number') || '')
      .split(',').map((s) => norm(s)).filter(Boolean))].slice(0, 400)
    if (!acc || !nums.length) return json({ error: 'account and number required' }, 400)
    let changed = false
    for (const num of nums) {
      const watch = db.presence_watch.find((w) => w.account_id === acc && w.number === num)
      if (watch) { const pr = url.searchParams.get('numbers') ? 1 : 2; if ((watch.priority||1) < pr) { watch.priority = pr; changed = true } if (watch.until - now < 60000) { watch.until = now + 90000; changed = true } }
      else { db.presence_watch.push({ account_id: acc, number: num, until: now + 90000, priority: url.searchParams.get('numbers') ? 1 : 2 }); changed = true }
    }
    if (changed) save()
    const one = (num) => presenceView(acc, num, now)
    if (url.searchParams.get('numbers')) {
      const presence = {}
      for (const num of nums) presence[num] = one(num)
      return json({ presence })
    }
    return json(one(nums[0]))
  }
  if (req.method === 'GET' && p === '/api/groups') {
    const acc = Number(url.searchParams.get('account')) || 0
    return json({ groups: db.chat_meta.filter((c) => c.account_id === acc && c.number.startsWith('g:'))
      .sort((a, b) => String(a.name).localeCompare(String(b.name))).map((c) => ({ number: c.number, name: c.name })) })
  }
  if (req.method === 'GET' && p === '/api/contacts') {
    // Baileys synced contacts for this account (saved/notify names from
    // WhatsApp itself, no phone address-book access).
    const acc = Number(url.searchParams.get('account')) || 0
    if (!acc) return json({ error: 'account required' }, 400)
    // Synced contacts PLUS anyone with a known chat name, so a person
    // is not missing just because contacts sync has not covered them.
    const byNum = new Map()
    for (const c of db.contacts.filter((c) => c.account_id === acc))
      byNum.set(c.number, { number: c.number, name: c.saved_name || c.notify_name || null,
        saved_name: c.saved_name || null, notify_name: c.notify_name || null })
    for (const c of db.chat_meta.filter((c) => c.account_id === acc && c.name &&
        !c.number.startsWith('g:') && c.number !== 'status')) {
      const prev = byNum.get(c.number)
      if (!prev) byNum.set(c.number, { number: c.number, name: c.name, saved_name: null, notify_name: c.name })
      else if (!prev.name) { prev.name = c.name; prev.notify_name = prev.notify_name || c.name }
    }
    // Nameless contacts stay (UI shows +number): filtering them out hid
    // every contact whose name WhatsApp had not synced yet.
    const contacts = [...byNum.values()]
      .map((c) => {
        const pv = presenceView(acc, c.number, now)
        return { ...c, avatar: db.avatars.find((a) => a.account_id === acc && a.number === c.number)?.media_key || null,
          presence: pv.state, last_seen: pv.last_seen }
      })
      .sort((a, b) => (a.name ? 0 : 1) - (b.name ? 0 : 1) ||
        String(a.name || a.number).localeCompare(String(b.name || b.number)))
    watchPresence(acc, contacts.slice(0, 400).map((c) => c.number), 1)
    return json({ contacts })
  }
  if (req.method === 'GET' && p === '/api/statuses') {
    const acc = Number(url.searchParams.get('account')) || 0
    if (!acc) return json({ error: 'account required' }, 400)
    const old = threadMsgs(acc, 'status').filter((m) => m.created_at < now - 24 * 3600 * 1000)
    old.forEach((m) => delMedia(m.media_key))
    if (old.length) { const ids = new Set(old.map((m) => m.id)); db.messages = db.messages.filter((m) => !ids.has(m.id)); save() }
    const keptStatus = []
    const rows = threadMsgs(acc, 'status').filter((m) => !m.deleted &&
      m.body !== 'Message could not be loaded yet (waiting for WhatsApp to re-send it)' &&
      // v1.59: never show an empty/black placeholder status - a status
      // needs text or media that actually exists on this phone.
      ((m.body || '').trim() || (m.media_key && mediaExists(m.media_key))))
      .sort((a, b) => a.id - b.id)
      .filter((m) => { // one status once: local post + WhatsApp echo 3-4s
        // later have different ids/wa_id/media_key, so also dedupe by
        // content within a short window (same body + media type).
        const dup = keptStatus.some((k) =>
          (m.wa_id && k.wa_id === m.wa_id) ||
          ((k.body || '') === (m.body || '') && (k.media_type || null) === (m.media_type || null) &&
           Math.abs(k.created_at - m.created_at) < 180000 &&
           (k.direction === m.direction || k.direction === 'out' || m.direction === 'out')))
        if (dup) return false; keptStatus.push(m); return true })
      .map((m) => ({ ...pubMsg(m),
        name: displayName(acc, m.sender),
        avatar: indexes().avatars.get(acc + ':' + m.sender)?.media_key || null }))
    return json({ statuses: rows })
  }
  if (req.method === 'POST' && p === '/api/status/post') {
    const acc = accById(body.account)
    if (!acc) return json({ error: 'unknown account' }, 400)
    const text = typeof body.text === 'string' ? body.text.slice(0, 700) : ''
    const mkey = body.media_key ? String(body.media_key) : null
    if (!mkey && !text.trim()) return json({ error: 'empty status' }, 400)
    let mtype = null, mname = null
    if (mkey) {
      if (!validMediaKey(mkey) || !mediaExists(mkey)) return json({ error: 'media expired or not found' }, 400)
      mtype = body.media_type === 'video' ? 'video' : 'image'
      mname = body.media_name ? String(body.media_name).slice(0, 120) : null
    } else mname = /^#[0-9a-fA-F]{6}$/.test(body.bg || '') ? body.bg : '#075E54'
    const dupPost = db.messages.find((x) => x.account_id === acc.id && x.number === 'status' && x.direction === 'out' &&
      !x.deleted && x.body === text && (x.media_key || null) === mkey && now - x.created_at < 90000 &&
      ['pending', 'sending', 'sent'].includes(x.status))
    if (dupPost) return json({ ok: true, id: dupPost.id, duplicate: true }) // v1.58 double-tap guard
    const m = { id: nextId('messages'), account_id: acc.id, direction: 'out', number: 'status', body: text, status: 'pending',
      created_at: now, updated_at: now, media_key: mkey, media_type: mtype, media_name: mname,
      media_mime: body.media_mime ? String(body.media_mime).slice(0, 100) : null }
    db.messages.push(m); save()
    return json({ ok: true, id: m.id })
  }
  if (req.method === 'POST' && p === '/api/messages/special') {
    const n = norm(body.number), kind = String(body.kind || '')
    if (!SPECIAL[kind]) return json({ error: 'unknown message kind' }, 400)
    if (n === 'status' || !(n.startsWith('g:') ? n.length >= 8 && n.length <= 40 : n.length >= 10 && n.length <= 15)) return json({ error: 'invalid number' }, 400)
    const acc = accById(body.account)
    if (!acc) return json({ error: 'unknown account' }, 400)
    let data
    if (kind === 'location') {
      const lat = Number(body.lat), lng = Number(body.lng)
      if (!Number.isFinite(lat) || !Number.isFinite(lng) || Math.abs(lat) > 90 || Math.abs(lng) > 180) return json({ error: 'invalid location' }, 400)
      data = { lat, lng, name: String(body.name || '').slice(0, 100) }
    } else if (kind === 'contact') {
      const name = String(body.name || '').trim().slice(0, 80), vcard = String(body.vcard || '').slice(0, 2000)
      if (!name || !vcard.includes('BEGIN:VCARD')) return json({ error: 'invalid contact' }, 400)
      data = { name, vcard }
    } else {
      const q = String(body.q || '').trim().slice(0, 200)
      const options = (Array.isArray(body.options) ? body.options : []).map((o) => String(o).trim().slice(0, 80)).filter(Boolean).slice(0, 12)
      if (!q || options.length < 2) return json({ error: 'a poll needs a question and at least 2 options' }, 400)
      data = { q, options, multi: !!body.multi }
    }
    const m = { id: nextId('messages'), account_id: acc.id, direction: 'out', number: n, body: JSON.stringify(data),
      status: 'pending', created_at: now, updated_at: now, media_type: kind }
    db.messages.push(m); save()
    return json({ ok: true, id: m.id })
  }
  // Re-download a message's media from WhatsApp (file missing locally).
  if (req.method === 'POST' && p === '/api/media/refetch') {
    const m = db.messages.find((x) => x.id === Number(body.message_id))
    if (!m) return json({ error: 'message not found' }, 404)
    if (m.media_key && mediaExists(m.media_key)) return json({ ok: true, media_key: m.media_key })
    if (!m.media_proto?.mediaKey) return json({ error: 'no re-download info for this media' }, 400)
    const acc = accById(m.account_id)
    if (!acc) return json({ error: 'unknown account' }, 400)
    const c = { id: nextId('commands'), account_id: acc.id, kind: 'media_refetch',
      payload: { proto: m.media_proto, number: m.number, wa_id: m.wa_id || '', sender: m.sender || null, direction: m.direction, message_id: m.id },
      status: 'pending', result: null, error: null, created_at: now }
    db.commands.push(c); save()
    return json({ ok: true, command_id: c.id })
  }
  if (req.method === 'POST' && p === '/api/commands') {
    const kind = String(body.kind || '')
    if (!COMMANDS.includes(kind)) return json({ error: 'unknown command' }, 400)
    const acc = accById(body.account)
    if (!acc) return json({ error: 'unknown account' }, 400)
    const payload = body.payload && typeof body.payload === 'object' ? body.payload : {}
    if (JSON.stringify(payload).length > 4000) return json({ error: 'payload too large' }, 400)
    db.commands = db.commands.filter((c) => c.created_at >= now - 24 * 3600 * 1000)
    const c = { id: nextId('commands'), account_id: acc.id, kind, payload, status: 'pending', result: null, error: null, created_at: now }
    db.commands.push(c); save()
    return json({ ok: true, id: c.id })
  }
  const cm = p.match(/^\/api\/commands\/(\d+)$/)
  if (req.method === 'GET' && cm) {
    const c = db.commands.find((x) => x.id === Number(cm[1]))
    if (!c) return json({ error: 'not found' }, 404)
    if ((c.status === 'sending' || c.status === 'pending') && now - c.created_at > 90000) {
      c.status = 'failed'; c.error = c.error || 'The account is offline'; save()
    }
    const result = c.result ? JSON.parse(JSON.stringify(c.result)) : null
    if (c.kind === 'pairing_code' && (c.status === 'done' || c.status === 'failed')) {
      c.result = null; c.payload = {}; save() // code is shown once, never kept
    }
    if (c.kind === 'group_info' && result?.participants) {
      for (const pt of result.participants) {
        pt.name = displayName(c.account_id, pt.number) ||
          db.chat_meta.find((x) => x.account_id === c.account_id && x.number === pt.number)?.name ||
          db.messages.filter((m) => m.account_id === c.account_id && m.sender === pt.number && m.sender_name)
            .sort((a, b) => b.id - a.id)[0]?.sender_name || pt.name
      }
    }
    return json({ status: c.status, result, error: c.error || null })
  }
  if (req.method === 'POST' && p === '/api/messages') {
    const n = norm(body.number)
    const msg = typeof body.message === 'string' ? body.message : ''
    const mkey = body.media_key ? String(body.media_key) : null
    if (n === 'status') return json({ error: 'use /api/status/post' }, 400)
    if (n.startsWith('g:') ? n.length < 8 || n.length > 40 : n.length < 10 || n.length > 15) return json({ error: 'invalid number' }, 400)
    if (msg.length > MAX_TEXT) return json({ error: 'Message too long (max ' + MAX_TEXT + ' characters)' }, 400)
    if (!mkey && !msg.trim()) return json({ error: 'invalid message' }, 400)
    const acc = accById(body.account)
    if (!acc) return json({ error: 'unknown account' }, 400)
    if (mkey && (!validMediaKey(mkey) || !mediaExists(mkey))) return json({ error: 'media expired or not found' }, 400)
    let replyId = null, replyWa = null, replyText = null
    if (body.reply_id) {
      const rm = db.messages.find((m) => m.id === Number(body.reply_id) && m.account_id === acc.id && m.number === n)
      if (rm) { replyId = rm.id; replyWa = rm.wa_id || null
        replyText = (SPECIAL[rm.media_type] || rm.body || ({ image: 'Photo', video: 'Video', audio: 'Audio' }[rm.media_type] || 'File')).slice(0, 120) }
    }
    const mtype = mkey ? (['image', 'video', 'audio', 'document', 'sticker'].includes(body.media_type) ? body.media_type : 'document') : null
    // WhatsApp one-view supports photo, video and voice/audio only (no text).
    const viewOnce = body.view_once && ['image', 'video', 'audio'].includes(mtype) ? 1 : 0
    const m = { id: nextId('messages'), account_id: acc.id, direction: 'out', number: n, body: msg, status: 'pending',
      created_at: now, updated_at: now, media_key: mkey, media_type: mtype,
      media_name: body.media_name ? String(body.media_name).slice(0, 120) : null,
      media_mime: body.media_mime ? String(body.media_mime).slice(0, 100) : null,
      reply_id: replyId, reply_wa_id: replyWa, reply_text: replyText, ptt: mtype === 'audio' && body.ptt ? 1 : 0,
      view_once: viewOnce }
    db.messages.push(m); save()
    return json({ ok: true, id: m.id })
  }

  if (req.method === 'POST' && p === '/api/messages/star') {
    const m = msgById(body.id); if (!m) return json({ error: 'not found' }, 404)
    m.starred = m.starred ? 0 : 1; m.updated_at = now; save(); return json({ ok: true, starred: !!m.starred })
  }
  if (req.method === 'POST' && p === '/api/messages/poll-vote') {
    const m = msgById(body.id)
    if (!m || m.media_type !== 'poll') return json({ error: 'poll not found' }, 404)
    const options = (Array.isArray(body.options) ? body.options : []).map((o) => String(o).slice(0, 80)).slice(0, 12)
    const undo = { my_poll_vote: m.my_poll_vote ?? null, poll_votes_me: m.poll_votes?.me ?? null }
    m.my_poll_vote = options; m.updated_at = now
    db.actions.push({ id: nextId('actions'), account_id: m.account_id, number: m.number, kind: 'poll_vote',
      target_id: m.id, text: JSON.stringify(options), status: 'pending', created_at: now, undo })
    save(); return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/messages/forward') {
    const m = msgById(body.id); const n = norm(body.number)
    if (!m || !n || n === 'status' || (n.startsWith('g:') ? n.length < 8 || n.length > 40 : n.length < 10 || n.length > 15))
      return json({ error: 'message and a valid number/group required' }, 400)
    if (m.deleted || (!m.body && !m.media_key) || (m.media_type && !m.media_key && !m.body))
      return json({ error: 'This message has no content/file left to forward' }, 400)
    let mk = null
    if (m.media_key && mediaExists(m.media_key)) mk = await putMediaAsync(await fs.promises.readFile(mediaPath(m.media_key)), m.media_name || 'file', m.media_mime || 'application/octet-stream')
    else if (m.media_key) return json({ error: 'The file for this message is missing on this phone' }, 400)
    const f = { id: nextId('messages'), account_id: m.account_id, direction: 'out', number: n, body: m.body || '',
      status: 'pending', created_at: now, updated_at: now, media_key: mk, media_type: m.media_type || null,
      media_name: m.media_name || null, media_mime: m.media_mime || null, forwarded: 1, forwarded_view_once: m.view_once ? 1 : 0 }
    db.messages.push(f); save(); return json({ ok: true, id: f.id })
  }
  if (req.method === 'POST' && p === '/api/broadcast') {
    const acc = accById(body.account)
    const nums = [...new Set((Array.isArray(body.numbers) ? body.numbers : []).map(norm)
      .filter((n) => /^(\d{10,15})$/.test(n)))].slice(0, 100) // no groups/status/duplicates in broadcast
    const msg = String(body.message || '')
    if (!acc || !nums.length || !msg || msg.length > MAX_TEXT) return json({ error: 'account, numbers and a message (max ' + MAX_TEXT + ' chars) required' }, 400)
    for (const n of nums) db.messages.push({ id: nextId('messages'), account_id: acc.id, direction: 'out', number: n,
      body: msg, status: 'pending', created_at: now, updated_at: now })
    save(); return json({ ok: true, sent_to: nums.length })
  }
  if (req.method === 'GET' && p === '/api/broadcast-lists') {
    const acc = Number(url.searchParams.get('account')) || 0
    return json({ lists: db.broadcast_lists.filter((l) => !acc || l.account_id === acc) })
  }
  if (req.method === 'POST' && p === '/api/broadcast-lists') {
    const acc = accById(body.account); if (!acc) return json({ error: 'unknown account' }, 400)
    const name = String(body.name || '').trim().slice(0, 60)
    const nums = [...new Set((Array.isArray(body.numbers) ? body.numbers : []).map(norm).filter((n) => n.length >= 10 && n.length <= 15))].slice(0, 256)
    if (!name || !nums.length) return json({ error: 'name and at least one number required' }, 400)
    if (body.id) {
      const l = db.broadcast_lists.find((x) => x.id === Number(body.id) && x.account_id === acc.id)
      if (!l) return json({ error: 'list not found' }, 404)
      l.name = name; l.numbers = nums; save(); return json({ ok: true, id: l.id })
    }
    const l = { id: nextId('broadcast_lists'), account_id: acc.id, name, numbers: nums }
    db.broadcast_lists.push(l); save(); return json({ ok: true, id: l.id })
  }
  if (req.method === 'DELETE' && p === '/api/broadcast-lists') {
    const id = Number(url.searchParams.get('id'))
    db.broadcast_lists = db.broadcast_lists.filter((l) => l.id !== id); save(); return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/chat/meta') {
    const acc = Number(body.account), num = norm(body.number)
    if (!acc || !num) return json({ error: 'account and number required' }, 400)
    let c = db.chat_meta.find((x) => x.account_id === acc && x.number === num)
    if (!c) { c = { account_id: acc, number: num }; db.chat_meta.push(c) }
    if (body.pinned !== undefined) c.pinned = !!body.pinned
    if (body.archived !== undefined) c.archived = !!body.archived
    if (body.muted !== undefined) c.muted = !!body.muted
    if (body.disappearing !== undefined) c.disappearing = Number(body.disappearing) || 0
    c.updated_at = now
    save(); return json({ ok: true, pinned: !!c.pinned, archived: !!c.archived, muted: !!c.muted, disappearing: c.disappearing || 0 })
  }
  // ---------- server backup (auto default ON, needs saved key) ----------
  if (req.method === 'GET' && p === '/api/backup/settings') {
    const b = backupCfg()
    return json({ enabled: b.enabled !== false, url: b.url, has_key: !!b.key, backup_messages: b.backup_messages !== false, backup_photos: b.backup_photos !== false, backup_videos: b.backup_videos === true, backup_contacts: b.backup_contacts !== false,
      contacts_total: db.contacts.length,
      last_ok: b.last_ok || 0, last_error: b.last_error || '', restore_note: b.restore_note || '', last_push: b.last_push || 0, last_pull: b.last_pull || 0,
      sessions_backed_up: Object.keys(b.session_state || {}).length, sessions_restored: b.sessions_restored || 0,
      last_media_backup: b.last_media_backup || 0,
      pending_media: db.messages.filter((m) => m.media_key && !m.backup_media_key && mediaExists(m.media_key)).length,
      messages_total: db.messages.length,
      media_total: db.messages.filter((m) => m.media_key).length,
      server: b.server_status || null,
      accounts: db.accounts.map((a) => ({ name: a.name,
        server_setup: !!(b.session_state && (b.session_state[a.uuid] || b.session_state[a.name])),
        last_session_backup: (b.session_state && ((b.session_state[a.uuid] || b.session_state[a.name])?.at)) || 0 })) })
  }
  if (req.method === 'POST' && p === '/api/backup/settings') {
    const b = backupCfg()
    if (body.enabled !== undefined) b.enabled = !!body.enabled
    for (const k of ['backup_messages','backup_photos','backup_videos','backup_contacts']) if (body[k] !== undefined) b[k] = !!body[k]
    const newKey = typeof body.key === 'string' && body.key.trim() ? body.key.trim() : ''
    if (typeof body.url === 'string' && body.url.trim()) {
      const u = body.url.trim().replace(/\/$/, '')
      if (!/^https:\/\/[^\s]+$/.test(u) && !/^http:\/\/127\.0\.0\.1(:\d+)?$/.test(u)) return json({ ok: false, error: 'Worker address must start with https://' }, 400)
      if (u !== b.url) {
        // Server changed: the saved key belongs to the OLD server and
        // must never be sent to the new one. Keep a key only if the
        // owner typed one in this same save (for the new server).
        b.key = newKey
        b.session_state = {}; b.last_push = 0; b.last_pull = 0; b.server_status = null
        b.pending_deletes = [] // queued deletes were for the OLD server; never send them to the new one
      } else if (newKey) b.key = newKey
      b.url = u
    } else if (newKey) b.key = newKey
    if (body.clear_key) b.key = ''
    b.next_try = 0; b.fails = 0; save()
    if (b.enabled) syncBackup().catch(() => {})
    return json({ ok: true, enabled: b.enabled !== false, has_key: !!b.key, url: b.url, backup_messages: b.backup_messages !== false, backup_photos: b.backup_photos !== false, backup_videos: b.backup_videos === true, backup_contacts: b.backup_contacts !== false })
  }
  // Local backup file (owner order v1.16): save contacts (+ message text)
  // to a file he picks, restore from that file. No session/auth material
  // and no media binaries in the file; server backup covers those.
  if ((req.method === 'POST' || req.method === 'GET') && p === '/api/backup/export') {
    const b = backupCfg()
    const wantContacts = b.backup_contacts !== false
    const plain = { app: 'MultiWA', kind: 'multiwa-local-backup', v: 1, exported_at: now,
      accounts: db.accounts.map((a) => ({ name: a.name, uuid: a.uuid })),
      contacts: wantContacts ? db.contacts.map((c) => ({
        account_name: accById(c.account_id)?.name || '', account_uuid: accById(c.account_id)?.uuid || '', number: c.number,
        saved_name: c.saved_name || '', notify_name: c.notify_name || '' })) : [],
      messages: b.backup_messages === false ? [] : db.messages.map((m) => ({
        account_name: accById(m.account_id)?.name || '', account_uuid: accById(m.account_id)?.uuid || '', direction: m.direction, number: m.number,
        body: m.body || '', status: m.status, created_at: m.created_at, wa_id: m.wa_id || null,
        media_type: m.media_type || null, media_name: m.media_name || null,
        view_once: m.view_once ? 1 : 0, deleted: m.deleted ? 1 : 0, starred: m.starred ? 1 : 0,
        sender: m.sender || null, sender_name: m.sender_name || null })),
      tombstones: db.tombstones.map((t) => ({ uid: t.uid, wa_id: t.wa_id, account_uid: t.account_uid, at: t.at })) }
    const pw = typeof body?.password === 'string' ? body.password : ''
    if (pw) {
      if (pw.length < 4) return json({ error: 'Backup password must be at least 4 characters' }, 400)
      return json({ app: 'MultiWA', kind: 'multiwa-local-backup-encrypted', v: 1, exported_at: now,
        encrypted: await encryptWithPassword(plain, pw, 'multiwa-local-backup-v1') })
    }
    return json(plain)
  }
  if (req.method === 'POST' && p === '/api/backup/import') {
    if (body.kind === 'multiwa-local-backup-encrypted' && body.encrypted) {
      const pw = typeof body?.password === 'string' ? body.password : ''
      if (!pw) return json({ error: 'password_required', need_password: true }, 400)
      try { body = await decryptWithPassword(body.encrypted, pw, 'multiwa-local-backup-v1') }
      catch { return json({ error: 'Wrong backup password' }, 400) }
    }
    if (body.kind !== 'multiwa-local-backup' || body.v !== 1)
      return json({ error: 'This is not a MultiWA backup file' }, 400)
    for (const t of (Array.isArray(body.tombstones) ? body.tombstones : []).slice(0, 5000))
      if (t.uid && !db.tombstones.some((x) => x.uid === t.uid))
        db.tombstones.push({ uid: t.uid, wa_id: t.wa_id || null, account_uid: t.account_uid || '', at: t.at || now, pushed: 0 })
    let contactsIn = 0, messagesIn = 0
    const accFor = (name, uuid) => {
      // Match by stable UUID first, then by name (old files); never dump
      // another account's data into the first account.
      let a = (uuid && db.accounts.find((x) => x.uuid === uuid)) || db.accounts.find((x) => x.name === name)
      if (!a) {
        a = { id: nextId('accounts'), uuid: /^[0-9a-f-]{36}$/i.test(uuid || '') ? uuid : newAccountUuid(),
          name: String(name || 'MultiWA 1').slice(0, 40), status: 'offline',
          qr: null, relay_seen: 0, command: null, created_at: now, hide_online: false,
          read_receipts: true, hide_double_tick: false, keep_deleted: true, keep_view_once: true }
        db.accounts.push(a)
      }
      return a
    }
    for (const c of (Array.isArray(body.contacts) ? body.contacts : []).slice(0, 10000)) {
      const num = String(c.number || '').replace(/\D/g, '')
      if (num.length < 11 || num.length > 15) continue
      const acc = accFor(String(c.account_name || '').slice(0, 40), c.account_uuid)
      if (mergeContact(acc.id, num, c.saved_name, c.notify_name)) contactsIn++
    }
    for (const m of (Array.isArray(body.messages) ? body.messages : []).slice(0, 20000)) {
      const acc = accFor(String(m.account_name || '').slice(0, 40), m.account_uuid)
      const num = norm(m.number)
      if (!num) continue
      if (isTombstoned(null, m.wa_id, acc.uuid)) continue
      const dup = db.messages.some((x) => x.account_id === acc.id &&
        ((m.wa_id && x.wa_id === m.wa_id) ||
         (x.number === num && x.created_at === m.created_at && x.body === (m.body || ''))))
      if (dup) continue
      db.messages.push({ id: nextId('messages'), account_id: acc.id,
        direction: m.direction === 'out' ? 'out' : 'in', number: num,
        body: String(m.body || '').slice(0, MAX_TEXT),
        status: m.direction === 'out' ? 'sent' : 'received',
        created_at: Number(m.created_at) || now, updated_at: Number(m.created_at) || now,
        media_key: null, media_type: m.media_type || null, media_name: m.media_name || null,
        wa_id: m.wa_id || null, view_once: m.view_once ? 1 : 0, deleted: m.deleted ? 1 : 0,
        starred: m.starred ? 1 : 0, sender: m.sender || null, sender_name: m.sender_name || null, wa_id: m.wa_id || null, reply_wa_id: m.reply_wa_id || null,
        read_at: Number(m.created_at) || now })
      messagesIn++
    }
    save()
    return json({ ok: true, contacts: contactsIn, messages: messagesIn })
  }
  if (req.method === 'POST' && p === '/api/backup/check') {
    // Real server check for the Settings status card: distinguishes
    // connected / wrong key / not connected, with server counts.
    const b = backupCfg()
    let state = 'no_key', data = null
    if (b.key) {
      try {
        const r = await backupHttp(b, '/api/backup/status', {}, 15000)
        if (r.status === 401) state = 'wrong_key'
        else if (!r.ok) state = 'not_connected'
        else { state = 'connected'; data = await r.json() }
      } catch { state = 'not_connected' }
    }
    b.server_status = { state, at: Date.now(),
      sessions: data?.sessions || [], messages: data?.messages || 0,
      media: data?.media || 0, last_message_at: data?.last_message_at || 0 }
    save()
    return json({ ok: state === 'connected', server: b.server_status })
  }
  if (req.method === 'POST' && p === '/api/backup/sync') {
    const r = await syncBackup(true)
    const b = backupCfg()
    return json({ ok: r.ok, error: r.error || '', pushed: r.pushed || 0, pulled: r.pulled || 0, sessions_restored: r.sessions_restored || 0,
      enabled: !!b.enabled, has_key: !!b.key, last_ok: b.last_ok || 0, last_error: b.last_error || '' })
  }
  // ---------- relay ----------
  if (req.method === 'POST' && p === '/api/relay/creds-changed') {
    // Signal keys advanced: refresh the encrypted session backup soon,
    // so a later restore never rolls back to stale key state.
    scheduleSessionPush()
    return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/logged-out') {
    // WhatsApp invalidated this device session (401). Tombstone its
    // identity and delete the server backup so auto-restore can never
    // resurrect the dead session in a logout loop.
    const acc = accById(body.account)
    if (acc) {
      const b = backupCfg()
      const meId = localCreds(acc)?.me?.id || acc.last_me_id || ''
      if (meId) { b.tombstones = b.tombstones || {}; b.tombstones[meId] = Date.now() }
      acc.error = 'WhatsApp logged this device out. Scan the QR code or use phone-number login to link again.'
      save()
      deleteSessionBackup(acc).catch(() => {})
      console.log('logged-out tombstone recorded for account', acc.name)
    }
    return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/sync') {
    const states = body.states || {}
    // Dirty-check: unconditional save() here rewrote the whole DB every
    // ~3s sync (event-loop stall -> 428/battery). Lease extensions and
    // relay_seen are volatile; only real changes persist.
    let syncDirty = false
    for (const [id, st] of Object.entries(states)) {
      const a = accById(id); if (!a) continue
      if (a.status !== st.status || (a.error || '') !== (st.error || '') ||
          (a.privacy_error || '') !== (st.privacy_error || '') ||
          (st.me && a.last_me_id !== st.me)) syncDirty = true
      a.status = st.status; a.qr = st.qr || null; a.error = st.error || ''; a.privacy_error = st.privacy_error || ''; a.relay_seen = now
      if (st.me) a.last_me_id = st.me
    }
    const accounts = db.accounts.slice().sort((a, b) => a.id - b.id)
      .map((a) => ({ id: a.id, name: a.name, command: a.command || null, me_id: localCreds(a)?.me?.id || '', hide_online: !!a.hide_online, hide_last_seen: a.hide_last_seen !== undefined ? !!a.hide_last_seen : !!a.hide_online, read_receipts: a.read_receipts !== false, hide_double_tick: !!a.hide_double_tick, keep_view_once: a.keep_view_once !== false }))
    for (const a of db.accounts) { if (a.command) syncDirty = true; a.command = null }
    // Job lease + heartbeat: a claimed job/action/command is leased to
    // the relay; each sync the relay lists what it is still working on
    // (body.active) and the lease extends. Only an EXPIRED lease (relay
    // died / stopped reporting) requeues — a slow media send can no
    // longer be handed out a second time after a fixed 120s. Legacy rows
    // without a lease fall back to updated_at/created_at age.
    const LEASE_MS = 45000
    const active = body.active || {}
    const activeJobs = new Set((active.jobs || []).map(String))
    const activeActions = new Set((active.actions || []).map(String))
    const activeCommands = new Set((active.commands || []).map(String))
    const jobUid = (m) => `${m.account_id}:${m.id}:${m.created_at}`
    for (const m of db.messages) {
      if (m.direction !== 'out' || m.status !== 'sending') continue
      if (activeJobs.has(jobUid(m))) m.lease_until = now + LEASE_MS
      else if ((m.lease_until || (m.updated_at || 0) + 120000) < now) { m.status = 'pending'; m.updated_at = now; m.lease_until = 0; syncDirty = true }
    }
    for (const a of db.actions) {
      if (a.status !== 'sending') continue
      if (activeActions.has(`${a.account_id}:${a.id}:${a.created_at}`)) a.lease_until = now + LEASE_MS
      else if ((a.lease_until || (a.created_at || 0) + 120000) < now) { a.status = 'pending'; a.lease_until = 0; syncDirty = true }
    }
    for (const c of db.commands) {
      if (c.status !== 'sending') continue
      if (activeCommands.has(`${c.account_id}:${c.id}:${c.created_at}`)) c.lease_until = now + LEASE_MS
      else if ((c.lease_until || (c.created_at || 0) + 120000) < now) { c.status = 'failed'; c.error = 'The relay did not answer'; c.lease_until = 0; syncDirty = true }
    }
    const online = Object.keys(states).map(Number).filter((id) => states[id].status === 'online')
    let jobs = [], actions = [], commands = []
    if (online.length) {
      const pending = db.messages.filter((m) => m.direction === 'out' && m.status === 'pending' && (m.next_try || 0) <= now && online.includes(m.account_id))
        .sort((a, b) => a.id - b.id).slice(0, 20)
      for (const m of pending) { m.status = 'sending'; m.updated_at = now; m.lease_until = now + LEASE_MS; syncDirty = true }
      jobs = pending.map((m) => {
        const q = m.reply_wa_id ? db.messages.find((x) => x.wa_id === m.reply_wa_id && x.account_id === m.account_id) : null
        const j = { id: m.id, uid: jobUid(m), account_id: m.account_id, number: m.number, body: m.body, media_key: m.media_key || null,
          media_type: m.media_type || null, media_name: m.media_name || null, media_mime: m.media_mime || null,
          ptt: m.ptt || 0, view_once: m.view_once || 0, reply_wa_id: m.reply_wa_id || null, reply_text: m.reply_text || null,
          reply_dir: q?.direction || null, reply_sender: q?.sender || null }
        if (m.number === 'status')
          // Status audience = contacts (privacy category applied in relay
          // for whitelist/blacklist), not "anyone ever messaged".
          j.recipients = [...new Set(db.contacts.filter((x) => x.account_id === m.account_id)
            .map((x) => String(x.number).replace(/\D/g, '')).filter((n) => /^\d{11,15}$/.test(n)))].slice(0, 1000)
        return j
      })
      const pa = db.actions.filter((a) => a.status === 'pending' && (a.next_try || 0) <= now && online.includes(a.account_id)).sort((a, b) => a.id - b.id).slice(0, 20)
      for (const a of pa) { a.status = 'sending'; a.lease_until = now + LEASE_MS; syncDirty = true }
      actions = pa.map((a) => { const m = db.messages.find((x) => x.id === a.target_id) || {}
        return { id: a.id, uid: `${a.account_id}:${a.id}:${a.created_at}`, account_id: a.account_id, number: a.number, kind: a.kind, text: a.text, wa_id: m.wa_id || null, direction: m.direction || null, sender: m.sender || null,
          poll_secret: m.poll_secret || null, poll_creator: m.poll_creator || null } })
      const pc = db.commands.filter((c) => c.status === 'pending' && (c.next_try || 0) <= now && c.kind !== 'pairing_code' && online.includes(c.account_id)).sort((a, b) => a.id - b.id).slice(0, 10)
      for (const c of pc) { c.status = 'sending'; c.lease_until = now + LEASE_MS; syncDirty = true }
      commands = pc.map((c) => ({ id: c.id, uid: `${c.account_id}:${c.id}:${c.created_at}`, account_id: c.account_id, kind: c.kind, payload: c.payload || {} }))
    }
    // Pairing-code login must run while unlinked (qr/connecting), not online.
    const linkable = Object.keys(states).map(Number).filter((id) => ['qr', 'connecting'].includes(states[id].status))
    for (const c of db.commands) {
      if (c.kind !== 'pairing_code' || c.status !== 'pending' || !linkable.includes(c.account_id)) continue
      c.status = 'sending'; c.lease_until = now + LEASE_MS; syncDirty = true
      commands.push({ id: c.id, uid: `${c.account_id}:${c.id}:${c.created_at}`, account_id: c.account_id, kind: c.kind, payload: c.payload || {} })
    }
    const watchBefore = db.presence_watch.length
    db.presence_watch = db.presence_watch.filter((w) => w.until >= now)
    if (db.presence_watch.length !== watchBefore) syncDirty = true
    if (now - (db.last_cleanup || 0) > 3600000) {
      syncDirty = true
      db.last_cleanup = now
      const weekAgo = now - 7 * 24 * 3600 * 1000
      db.actions = db.actions.filter((a) => a.status === 'pending' || a.status === 'sending' || a.created_at >= weekAgo)
      db.commands = db.commands.filter((c) => c.status === 'pending' || c.status === 'sending' || c.created_at >= weekAgo)
      db.pending_events = db.pending_events.filter((e) => e.at >= weekAgo)
      db.tombstones = db.tombstones.filter((t) => t.at >= now - 180 * 24 * 3600 * 1000)
      db.presence = db.presence.filter((x) => x.updated_at >= weekAgo)
      // expired statuses + orphan media/avatar files (storage growth)
      const oldStatus = db.messages.filter((m) => m.number === 'status' && m.created_at < now - 24 * 3600 * 1000)
      oldStatus.forEach((m) => delMedia(m.media_key))
      if (oldStatus.length) { const ids = new Set(oldStatus.map((m) => m.id)); db.messages = db.messages.filter((m) => !ids.has(m.id)) }
      const liveAcc = new Set(db.accounts.map((a) => a.id))
      db.avatars = db.avatars.filter((a) => { if (liveAcc.has(a.account_id)) return true; delMedia(a.media_key); return false })
      try {
        const referenced = new Set()
        for (const m of db.messages) if (m.media_key) referenced.add(m.media_key)
        for (const a of db.avatars) if (a.media_key) referenced.add(a.media_key)
        let orphans = 0
        for (const f of fs.readdirSync(MEDIA_DIR)) {
          if (f.endsWith('.json')) continue
          if (!referenced.has(f)) {
            const st = fs.statSync(path.join(MEDIA_DIR, f))
            if (now - st.mtimeMs > 24 * 3600 * 1000) { delMedia(f); orphans++ }
          }
        }
        if (orphans) console.log('cleanup: removed', orphans, 'orphan media file(s)')
      } catch {}
    }
    if (syncDirty) save()
    return json({ accounts, jobs, watch: db.presence_watch.slice().sort((a,b)=>(b.priority||1)-(a.priority||1)).map((w) => ({ account_id: w.account_id, number: w.number })), actions, commands })
  }
  if (req.method === 'POST' && p === '/api/relay/avatar-todo') {
    const seen = new Map()
    // v1.61: own profile photo FIRST (it was never fetched - own number
    // has no incoming message), then every chat number both directions.
    for (const a of db.accounts) {
      const n = String(localCreds(a)?.me?.id || a.last_me_id || '').split('@')[0].split(':')[0].replace(/\D/g, '')
      if (n) seen.set(a.id + ':' + n, { account_id: a.id, number: n, own: true })
    }
    for (const m of db.messages.slice(-2000)) { // v1.64: was full history scan
      if (m.number !== 'status' && !m.number.startsWith('g:') && m.number) seen.set(m.account_id + ':' + m.number, { account_id: m.account_id, number: m.number })
      if (m.number === 'status' && m.sender) seen.set(m.account_id + ':' + m.sender, { account_id: m.account_id, number: m.sender })
    }
    // v1.62 ROOT CAUSE: contacts/chat names were never in the todo, so
    // contact profile photos were never fetched at all.
    for (const c of db.contacts) if (c.number) seen.set(c.account_id + ':' + c.number, { account_id: c.account_id, number: c.number })
    for (const c of db.chat_meta) if (c.number && !c.number.startsWith('g:') && c.number !== 'status')
      seen.set(c.account_id + ':' + c.number, { account_id: c.account_id, number: c.number })
    const avatarByKey = new Map(db.avatars.map((v) => [v.account_id + ':' + v.number, v])) // v1.64 O(n) not O(n^2)
    const todo = [...seen.values()].filter((x) => accById(x.account_id)).filter((x) => {
      const a = avatarByKey.get(x.account_id + ':' + x.number)
      // No photo yet: retry hourly, not after 3 days (one failed fetch
      // used to hide the picture for 3 days). Have photo: refresh 3d.
      // v1.63: own photo retries every 10 min until it arrives (one
      // account stayed on initials); contacts hourly as before.
      return !a || (a.media_key && !mediaExists(a.media_key)) ||
        (!a.media_key && a.checked_at < now - (x.own ? 1800 : 21600) * 1000) || // v1.64 negative cache 30m own / 6h contacts
        a.checked_at < now - 7 * 24 * 3600 * 1000
    }).sort((x, y) => (y.own ? 1 : 0) - (x.own ? 1 : 0)).slice(0, 6) // v1.64 was 24/run forever
    return json({ todo })
  }
  if (req.method === 'POST' && p === '/api/relay/avatar') {
    const num = String(body.number || '').replace(/\D/g, ''), accId = Number(body.account)
    if (!num || !accId || !accById(accId)) return json({ error: 'unknown account/number' }, 400)
    const mk = body.media_key ? String(body.media_key) : null
    if (mk && !validMediaKey(mk)) return json({ error: 'invalid media key' }, 400)
    const old = db.avatars.find((a) => a.account_id === accId && a.number === num)
    // A failed refresh must never delete a picture that still works.
    if (!mk && old?.media_key && mediaExists(old.media_key)) {
      old.checked_at = now; save(); return json({ ok: true, kept: true })
    }
    if (old?.media_key && old.media_key !== mk) delMedia(old.media_key)
    db.avatars = db.avatars.filter((a) => !(a.account_id === accId && a.number === num))
    db.avatars.push({ account_id: accId, number: num, media_key: mk, about: typeof body.about === 'string' ? body.about.slice(0,300) : (old?.about || ''), checked_at: now }); save()
    return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/ack') {
    if (!['delivered', 'read'].includes(body.status) || !body.wa_id) return json({ error: 'bad ack' }, 400)
    let matched = false
    for (const m of db.messages) {
      if (m.account_id !== Number(body.account) || m.wa_id !== String(body.wa_id) || m.direction !== 'out') continue
      matched = true
      if (body.status === 'read') { if (['sent', 'delivered', 'pending', 'sending'].includes(m.status)) m.status = 'read'; m.read_at_receipt = m.read_at_receipt || now; m.delivered_at = m.delivered_at || now; m.updated_at = now }
      if (body.status === 'delivered') { if (['sent', 'pending', 'sending'].includes(m.status)) m.status = 'delivered'; m.delivered_at = m.delivered_at || now; m.updated_at = now }
      if (body.participant) { m.receipts = m.receipts || {}; const r = m.receipts[body.participant] || {}; if (body.status === 'delivered') r.delivered_at = r.delivered_at || now; if (body.status === 'read') { r.read_at = r.read_at || now; r.delivered_at = r.delivered_at || now } m.receipts[body.participant] = r }
    }
    if (!matched) { db.pending_events.push({ account_id: Number(body.account), wa_id: String(body.wa_id), kind: 'ack_' + body.status, participant: body.participant || null, at: now }); if (db.pending_events.length > 500) db.pending_events = db.pending_events.slice(-500) }
    save(); return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/presence') {
    const num = norm(body.number)
    if (!num || !Number(body.account) || !accById(body.account) || !body.state) return json({ error: 'bad presence' }, 400)
    const prev = db.presence.find((x) => x.account_id === Number(body.account) && x.number === num)
    const st = String(body.state).slice(0, 20)
    let ls = body.last_seen ? Number(body.last_seen) * (Number(body.last_seen) < 1e11 ? 1000 : 1) : null
    if (ls && prev?.last_seen) ls = Math.max(ls, prev.last_seen)
    if (!ls && st === 'unavailable' && prev && ['available','composing','recording','paused'].includes(prev.state))
      ls = Math.max(prev.last_seen || 0, prev.updated_at || 0) || null
    if (!ls) ls = prev?.last_seen ?? null
    if (ls && ls > now + 60000) ls = now
    db.presence = db.presence.filter((x) => !(x.account_id === Number(body.account) && x.number === num))
    db.presence.push({ account_id: Number(body.account), number: num, state: st, updated_at: now, last_seen: ls }) // volatile: no full-DB save per presence
    return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/status') {
    if (!['sent', 'failed'].includes(body.status)) return json({ error: 'bad status' }, 400)
    const m = db.messages.find((x) => x.id === Number(body.id) && x.direction === 'out')
    if (m) {
      if (body.status === 'failed' && body.retry && (m.attempts || 0) < 5) {
        m.attempts = (m.attempts || 0) + 1; m.status = 'pending'
        m.next_try = now + Math.min(5 * 60 * 1000, 15000 * 2 ** m.attempts)
      } else { if (!(body.status === 'sent' && ['delivered','read'].includes(m.status))) m.status = body.status; if (body.status === 'sent') m.sent_at = m.sent_at || now; m.next_try = 0 }
      m.error = body.error ? String(body.error).slice(0, 300) : null
      m.lease_until = 0; m.updated_at = now; if (body.wa_id) m.wa_id = String(body.wa_id).slice(0, 80)
      if (body.poll_secret) { m.poll_secret = String(body.poll_secret).slice(0, 200); m.poll_creator = body.poll_creator || m.poll_creator }
      save()
    }
    return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/command-done') {
    const c = db.commands.find((x) => x.id === Number(body.id))
    if (c && !body.ok && body.retry && c.kind !== 'pairing_code' && (c.attempts || 0) < 3) {
      c.attempts = (c.attempts || 0) + 1; c.status = 'pending'; c.lease_until = 0
      c.next_try = now + Math.min(5 * 60 * 1000, 15000 * 2 ** c.attempts)
      c.error = body.error ? String(body.error).slice(0, 300) : null; save()
      return json({ ok: true, retrying: true })
    }
    if (c) { c.status = body.ok ? 'done' : 'failed'; c.lease_until = 0; c.next_try = 0; c.result = body.result || null
      c.error = body.error ? String(body.error).slice(0, 300) : null
      if (c.kind === 'pairing_code') c.payload = {} // never keep the number stored
      if (c.kind === 'media_refetch' && body.ok && validMediaKey(body.result?.media_key)) {
        const m = db.messages.find((x) => x.id === Number(c.payload?.message_id))
        if (m) { if (m.media_key && m.media_key !== body.result.media_key) delMedia(m.media_key)
          m.media_key = body.result.media_key; m.updated_at = now }
      }
      save() }
    return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/action-done') {
    const a = db.actions.find((x) => x.id === Number(body.id))
    if (a && !body.ok && body.retry && (a.attempts || 0) < 3) {
      a.attempts = (a.attempts || 0) + 1; a.status = 'pending'; a.lease_until = 0
      a.next_try = now + Math.min(5 * 60 * 1000, 15000 * 2 ** a.attempts)
      a.error = body.error ? String(body.error).slice(0, 300) : null; save()
      return json({ ok: true, retrying: true })
    }
    if (a) {
      a.status = body.ok ? 'done' : 'failed'; a.lease_until = 0; a.next_try = 0; a.error = body.error ? String(body.error).slice(0, 300) : null
      if (!body.ok && a.undo && a.kind !== 'revoke') {
        // Optimistic edit/react/poll-vote failed on WhatsApp: roll back
        // instead of showing a state WhatsApp never accepted.
        const m = db.messages.find((x) => x.id === a.target_id)
        if (m) {
          if (a.kind === 'react') m.my_reaction = a.undo.my_reaction ?? null
          else if (a.kind === 'edit') { m.body = a.undo.body; m.edited = a.undo.edited || 0 }
          else if (a.kind === 'poll_vote') {
            m.my_poll_vote = a.undo.my_poll_vote ?? null
            m.poll_votes = m.poll_votes || {}
            if (a.undo.poll_votes_me) m.poll_votes.me = a.undo.poll_votes_me; else delete m.poll_votes.me
          }
          m.error = 'WhatsApp did not accept this change: ' + (a.error || 'failed')
          m.updated_at = now
        }
        delete a.undo
      } else if (body.ok && a.undo && a.kind !== 'revoke') delete a.undo
      if (a.kind === 'revoke' && a.undo) {
        const m = db.messages.find((x) => x.id === a.target_id)
        if (body.ok) { delMedia(a.undo.media_key) }
        else if (m) {
          // WhatsApp refused (e.g. too old): bring the message back with
          // the honest reason instead of pretending it was deleted.
          Object.assign(m, { deleted: 0, body: a.undo.body, media_key: a.undo.media_key,
            media_type: a.undo.media_type, reply_text: a.undo.reply_text, updated_at: now,
            error: 'Delete for everyone failed: ' + (a.error || 'WhatsApp refused') })
        }
        delete a.undo
      }
      save()
    }
    return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/event') {
    const acc = Number(body.account), wa = String(body.wa_id || '')
    if (!acc || !accById(acc) || !wa) return json({ error: 'bad event' }, 400)
    const m = db.messages.find((x) => x.account_id === acc && x.wa_id === wa)
    if (!m) {
      // Reaction/edit/delete/vote arrived before the message itself:
      // keep it and apply when the message lands (was: silently lost).
      db.pending_events.push({ account_id: acc, wa_id: wa, kind: body.kind, text: body.text || '',
        from_me: !!body.from_me, voter: body.voter || '', options: body.options || null, at: now })
      if (db.pending_events.length > 500) db.pending_events = db.pending_events.slice(-500)
      save(); return json({ ok: true, pending: true })
    }
    if (m) {
      if (body.kind === 'reaction') {
        // Own reaction from another device syncs to my_reaction, the
        // other person's to reaction.
        if (body.from_me) m.my_reaction = body.text ? String(body.text).slice(0, 8) : null
        else m.reaction = body.text ? String(body.text).slice(0, 8) : null
        m.updated_at = now
      }
      else if (body.kind === 'poll_vote') {
        // options arrive as SHA-256 hashes of option names; map back
        let names = []
        try { names = (JSON.parse(m.body).options || []) } catch {}
        const byHash = {}
        for (const n of names) byHash[crypto.createHash('sha256').update(n).digest('hex')] = n
        const picked = (body.options || []).map((h) => byHash[String(h).toLowerCase()]).filter(Boolean)
        m.poll_votes = m.poll_votes || {}
        const voter = body.from_me ? 'me' : String(body.voter || 'unknown')
        if (picked.length) m.poll_votes[voter] = picked; else delete m.poll_votes[voter]
        if (body.from_me) m.my_poll_vote = picked
        m.updated_at = now
      }
      else if (body.kind === 'edit') { m.body = String(body.text || '').slice(0, MAX_TEXT); m.edited = 1; m.updated_at = now }
      else if (body.kind === 'revoke') {
        if (body.from_me) {
          // Deleted by the owner on another device: same as deleting
          // here — clear it, do not keep an anti-delete copy of own msg.
          if (m.media_key) delMedia(m.media_key)
          Object.assign(m, { deleted: 1, body: '', media_key: null, media_type: null, reply_text: null, updated_at: now })
        } else {
          const accObj = accById(acc)
          if (accObj && accObj.keep_deleted === false) {
            addTombstone(m) // history/append redelivery must not resurrect it
            if (m.media_key) delMedia(m.media_key); db.messages = db.messages.filter((x) => x.id !== m.id)
          }
          else { m.deleted = 1; m.updated_at = now } // anti-delete (default): keep body/media locally
        }
      }
      save()
    }
    return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/incoming') {
    const rawNum = String(body.number || '')
    const inNum = rawNum === 'status' ? 'status' : rawNum.startsWith('g:') ? norm(rawNum) : rawNum.replace(/\D/g, '')
    if (!inNum) return json({ error: 'bad number' }, 400)
    const acc = accById(body.account)
    if (!acc) return json({ error: 'unknown account' }, 400)
    if (body.wa_id && isTombstoned(null, String(body.wa_id), acc.uuid)) {
      if (validMediaKey(body.media_key)) delMedia(body.media_key)
      return json({ ok: true, tombstoned: true })
    }
    const existing = body.wa_id ? db.messages.find((m) => m.account_id === acc.id && m.wa_id === String(body.wa_id)) : null
    if (existing) {
      // A view-once placeholder arrived first and the real media came
      // later: upgrade the placeholder in place instead of dropping
      // the real message as a duplicate.
      const wasPlaceholder = !existing.media_key && /^(View-once media|Message could not be loaded|.*could not be loaded)/.test(existing.body || '') // v1.56 decrypt placeholder upgrades too
      // Media arrives in a second report after the text-first report
      // (v1.42): upgrade whenever the file lands, placeholder or not.
      const mediaUpgrade = !existing.media_key && validMediaKey(body.media_key)
      if ((wasPlaceholder || mediaUpgrade) && (body.media_key || (body.body && body.body !== existing.body))) {
        if (validMediaKey(body.media_key) && existing.media_key && existing.media_key !== body.media_key)
          delMedia(body.media_key) // orphan upload, row already has its file
        existing.body = String(body.body || '').slice(0, MAX_TEXT)
        if (validMediaKey(body.media_key)) existing.media_key = body.media_key
        existing.media_type = body.media_type || existing.media_type
        existing.media_mime = body.media_mime || existing.media_mime
        existing.media_proto = body.media_proto || existing.media_proto
        existing.updated_at = now; saveNow()
        return json({ ok: true, upgraded: true, needs_media: false })
      }
      if (validMediaKey(body.media_key) && existing.media_key !== body.media_key) delMedia(body.media_key)
      // Tell relay whether the file is still needed, so duplicates are
      // not downloaded/uploaded again before dedupe.
      return json({ ok: true, duplicate: true,
        needs_media: !existing.media_key && !!body.media_type && body.media_type !== 'call' })
    }
    const dir = body.direction === 'out' ? 'out' : 'in'
    if (dir === 'out' && body.wa_id) {
      // Echo of a message this app just sent, arriving before the send
      // status report stored its wa_id: attach to that row instead of
      // creating a duplicate bubble.
      const mine = db.messages.filter((m) => m.account_id === acc.id && m.direction === 'out' &&
        m.number === inNum && !m.wa_id && ['pending', 'sending', 'sent'].includes(m.status) &&
        now - m.created_at < 10 * 60 * 1000 &&
        (m.body || '') === String(body.body || '').slice(0, MAX_TEXT) &&
        (m.media_type || null) === (body.media_type || null))
        .sort((a, b) => b.id - a.id)[0]
      if (mine) { mine.wa_id = String(body.wa_id).slice(0, 80); if (mine.status !== 'sending') mine.status = 'sent'; mine.updated_at = now; save(); return json({ ok: true, attached: true }) }
    }
    const newMsg = { id: nextId('messages'), account_id: acc.id, direction: dir, number: inNum,
      body: String(body.body || '').slice(0, MAX_TEXT), status: dir === 'out' ? 'sent' : 'received', created_at: newMsgTs(body, now), updated_at: now,
      poll_secret: body.poll_secret ? String(body.poll_secret).slice(0, 200) : null,
      poll_creator: body.poll_creator ? String(body.poll_creator).slice(0, 80) : null,
      media_key: validMediaKey(body.media_key) ? body.media_key : null, media_type: body.media_type || null, media_name: body.media_name || null,
      media_mime: body.media_mime || null,
      media_proto: (body.media_proto && typeof body.media_proto === 'object') ? body.media_proto : null,
      wa_id: body.wa_id ? String(body.wa_id).slice(0, 80) : null,
      reply_wa_id: body.reply_wa_id ? String(body.reply_wa_id).slice(0, 80) : null,
      reply_text: body.reply_text ? String(body.reply_text).slice(0, 120) : null, ptt: body.ptt ? 1 : 0,
      sender: body.sender ? String(body.sender).replace(/\D/g, '').slice(0, 20) : null,
      sender_name: body.sender_name ? String(body.sender_name).slice(0, 60) : null, view_once: body.view_once ? 1 : 0,
      read_at: dir === 'out' ? now : (body.history && newMsgTs(body, now) < now - 24 * 3600 * 1000 ? newMsgTs(body, now) : null) } // v1.56 history catch-up <24h stays unread so missed conversation is seen
    db.messages.push(newMsg)
    // Apply any reaction/edit/delete/vote that arrived before this message
    if (newMsg.wa_id) {
      const pend = db.pending_events.filter((e) => e.account_id === acc.id && e.wa_id === newMsg.wa_id)
      if (pend.length) {
        db.pending_events = db.pending_events.filter((e) => !pend.includes(e))
        for (const e of pend) {
          if (e.kind === 'reaction') { if (e.from_me) newMsg.my_reaction = e.text || null; else newMsg.reaction = e.text || null }
          else if (e.kind === 'edit') { newMsg.body = String(e.text || '').slice(0, MAX_TEXT); newMsg.edited = 1 }
          else if (e.kind === 'revoke' && e.from_me) { newMsg.deleted = 1; newMsg.body = ''; newMsg.media_key = null }
          else if (e.kind === 'revoke' && !e.from_me && acc.keep_deleted !== false) newMsg.deleted = 1
          else if (e.kind === 'revoke' && !e.from_me && acc.keep_deleted === false) newMsg._suppress = true
          else if (e.kind === 'ack_delivered' || e.kind === 'ack_read') {
            if (e.kind === 'ack_read') { newMsg.status = 'read'; newMsg.read_at_receipt = e.at; newMsg.delivered_at = newMsg.delivered_at || e.at }
            else if (newMsg.status !== 'read') { newMsg.status = 'delivered'; newMsg.delivered_at = e.at }
            if (e.participant) { newMsg.receipts = newMsg.receipts || {}; const r = newMsg.receipts[e.participant] || {}; if (e.kind === 'ack_delivered') r.delivered_at = e.at; else { r.read_at = e.at; r.delivered_at = r.delivered_at || e.at } newMsg.receipts[e.participant] = r }
          }
          else if (e.kind === 'poll_vote') {
            let names = []; try { names = JSON.parse(newMsg.body).options || [] } catch {}
            const byHash = {}; for (const n of names) byHash[crypto.createHash('sha256').update(n).digest('hex')] = n
            const picked = (e.options || []).map((h) => byHash[String(h).toLowerCase()]).filter(Boolean)
            newMsg.poll_votes = newMsg.poll_votes || {}
            newMsg.poll_votes[e.from_me ? 'me' : (e.voter || 'unknown')] = picked
            if (e.from_me) newMsg.my_poll_vote = picked
          }
        }
        newMsg.updated_at = now
      }
    }
    if (newMsg._suppress) {
      delete newMsg._suppress
      addTombstone(newMsg)
      if (newMsg.media_key) delMedia(newMsg.media_key)
      db.messages = db.messages.filter((x) => x.id !== newMsg.id)
      saveNow(); return json({ ok: true, suppressed: true })
    }
    if (inNum !== 'status' && body.chat_name) {
      let c = db.chat_meta.find((x) => x.account_id === acc.id && x.number === inNum)
      if (!c) { c = { account_id: acc.id, number: inNum }; db.chat_meta.push(c) }
      c.name = String(body.chat_name).slice(0, 80); c.updated_at = now
    }
    saveNow()
    const meta0 = db.chat_meta.find((c) => c.account_id === acc.id && c.number === inNum)
    if (inNum !== 'status' && dir === 'in' && !meta0?.muted && !meta0?.archived && !body.no_notify && !body.history) {
      try {
        const isGroupChat = inNum.startsWith('g:')
        const senderLabel = displayName(acc.id, body.sender) || body.sender_name || (body.sender ? '+' + body.sender : '')
        const title = String(isGroupChat
          ? ((body.chat_name || displayName(acc.id, inNum) || 'Group') + (senderLabel ? ' · ' + senderLabel : ''))
          : (displayName(acc.id, inNum) || body.chat_name || body.sender_name || ('+' + inNum))).slice(0, 60)
        const specialLabel = { location: 'Location', contact: 'Contact card', poll: 'Poll', call: body.body || 'Call',
          image: 'Photo', video: 'Video', audio: body.ptt ? 'Voice message' : 'Audio', document: 'Document', sticker: 'Sticker' }[body.media_type]
        const text = (specialLabel && ['location', 'contact', 'poll'].includes(body.media_type))
          ? specialLabel
          : (String(body.body || '').slice(0, 200) || specialLabel || 'Message')
        // Append to a queue, never overwrite a single slot: bursts used
        // to lose every notification except the last (v1.42 fix).
        const qf = path.join(DATA, '..', 'notify-queue.json')
        let q = []
        try { q = JSON.parse(fs.readFileSync(qf, 'utf8')) || [] } catch {}
        if (!Array.isArray(q)) q = []
        // v1.52: coalesce per chat (reconnect bursts queued 50+ entries
        // for the same chats and the cap dropped unseen ones). One
        // pending entry per account+chat, newest wins; cap 200.
        q = q.filter((e) => !(e.account_id === acc.id && e.number === inNum) && e.id !== newMsg.id)
        q.push({ id: newMsg.id, title, body: text, ts: now,
          account_id: acc.id, account_name: acc.name, number: inNum })
        if (q.length > 200) logOnce('notify-cap', `notification queue full: dropped ${q.length - 200} oldest`, 3600000)
        fs.writeFileSync(qf + '.tmp', JSON.stringify(q.slice(-200)))
        fs.renameSync(qf + '.tmp', qf)
      } catch {}
    }
    return json({ ok: true })
  }
  if (req.method === 'POST' && p === '/api/relay/contacts') {
    const accId = Number(body.account)
    if (!accId || !accById(accId) || !Array.isArray(body.contacts)) return json({ error: 'bad contacts' }, 400)
    let changed = 0
    for (const c of body.contacts.slice(0, 1000)) {
      const num = String(c.number || '').replace(/\D/g, '')
      if (num.length < 11 || num.length > 15) continue
      const saved = String(c.saved_name || '').trim().slice(0, 80)
      const notify = String(c.notify_name || '').trim().slice(0, 80)
      // Nameless rows are kept (number known, name may arrive later).
      let row = db.contacts.find((x) => x.account_id === accId && x.number === num)
      if (!row) { row = { account_id: accId, number: num, saved_name: '', notify_name: '' }; db.contacts.push(row) }
      // A saved name is never overwritten by an empty/push-only update.
      if (saved && row.saved_name !== saved) { row.saved_name = saved; changed++ }
      if (notify && row.notify_name !== notify) { row.notify_name = notify; changed++ }
      row.updated_at = now
    }
    if (changed) save()
    return json({ ok: true, changed, total: db.contacts.filter((x) => x.account_id === accId).length })
  }
  if (req.method === 'POST' && p === '/api/relay/groups') {
    const accId = Number(body.account)
    if (!accId || !accById(accId) || !Array.isArray(body.groups)) return json({ error: 'bad groups' }, 400)
    if (body.replace) {
      const keep = new Set(body.groups.map((g) => norm('g:' + String(g.id || '').split('@')[0])))
      db.chat_meta = db.chat_meta.filter((c) => !(c.account_id === accId && c.number.startsWith('g:') && !keep.has(c.number)))
    }
    for (const g of body.groups.slice(0, 300)) {
      const gid = norm('g:' + String(g.id || '').split('@')[0])
      if (gid.length < 8) continue
      let c = db.chat_meta.find((x) => x.account_id === accId && x.number === gid)
      if (!c) { c = { account_id: accId, number: gid }; db.chat_meta.push(c) }
      c.name = String(g.name || '').slice(0, 80); c.updated_at = now
    }
    save(); return json({ ok: true })
  }
  return json({ error: 'not found' }, 404)
}

// ---------- server backup engine ----------
// Optional and OFF by default. When the owner turns it on and pastes his
// Worker app key (stored only in this app-private db), messages are pushed
// to his wa-messenger Worker (text encrypted there with ENC_KEY in D1,
// media encrypted in KV) and pulled back after a reinstall. Deleted and
// view-once messages are backed up with their local copies, per the app's
// anti-delete / view-once features. The key is never logged or returned.
function backupCfg() {
  // Auto backup default ON (owner spec); it only runs once a key is saved.
  if (!db.backup) db.backup = { enabled: true, backup_messages: true, backup_photos: true, backup_videos: false, backup_contacts: true, url: 'https://wa-messenger.openapps.workers.dev',
    key: '', device_id: crypto.randomUUID(), last_push: 0, last_pull: 0, last_ok: 0, last_error: '', next_try: 0, fails: 0 }
  return db.backup
}

// ---------- account session backup (encrypted on this phone) ----------
// Baileys auth state (creds + keys) is account-takeover material, so it is
// encrypted HERE with a key derived from the owner's backup key
// (PBKDF2-SHA256, 210k rounds, random salt + AES-256-GCM, random IV)
// before upload. The Worker/D1 only store ciphertext it cannot decrypt
// with ENC_KEY alone. Losing the backup key = session restore impossible
// (QR scan again). Plaintext is never logged or written to a temp file.
const AUTH_ROOT = process.env.AUTH_DIR || path.join(DATA, 'auth')
const SESSION_AAD = Buffer.from('multiwa-session-v1')
const MAX_SESSION_PLAIN = 10 * 1024 * 1024
// Async PBKDF2 (was pbkdf2Sync): the sync version blocked this single
// Node event loop - the same loop that runs the WhatsApp socket
// keepalive and the local API - for the whole 210k-round derivation.
// That is a direct cause of missed keepalives (WhatsApp then closes
// with 428/408) and "local server not answering / sync fetch failed".
function sessionKey(passphrase, salt) {
  return new Promise((resolve, reject) =>
    crypto.pbkdf2(String(passphrase), salt, 210000, 32, 'sha256',
      (e, key) => e ? reject(e) : resolve(key)))
}
async function encryptSession(plainObj, passphrase) {
  const salt = crypto.randomBytes(16), iv = crypto.randomBytes(12)
  const cipher = crypto.createCipheriv('aes-256-gcm', await sessionKey(passphrase, salt), iv)
  cipher.setAAD(SESSION_AAD)
  const data = Buffer.concat([cipher.update(JSON.stringify(plainObj), 'utf8'), cipher.final()])
  return JSON.stringify({ v: 1, kdf: 'pbkdf2-sha256-210k', salt: salt.toString('base64'),
    iv: iv.toString('base64'), tag: cipher.getAuthTag().toString('base64'), data: data.toString('base64') })
}
async function encryptWithPassword(plainObj, passphrase, aad) {
  const salt = crypto.randomBytes(16), iv = crypto.randomBytes(12)
  const cipher = crypto.createCipheriv('aes-256-gcm', await sessionKey(passphrase, salt), iv)
  cipher.setAAD(Buffer.from(aad))
  const data = Buffer.concat([cipher.update(JSON.stringify(plainObj), 'utf8'), cipher.final()])
  return { v: 1, kdf: 'pbkdf2-sha256-210k', salt: salt.toString('base64'),
    iv: iv.toString('base64'), tag: cipher.getAuthTag().toString('base64'), data: data.toString('base64') }
}
async function decryptWithPassword(j, passphrase, aad) {
  const decipher = crypto.createDecipheriv('aes-256-gcm',
    await sessionKey(passphrase, Buffer.from(j.salt, 'base64')), Buffer.from(j.iv, 'base64'))
  decipher.setAAD(Buffer.from(aad)); decipher.setAuthTag(Buffer.from(j.tag, 'base64'))
  return JSON.parse(Buffer.concat([decipher.update(Buffer.from(j.data, 'base64')), decipher.final()]).toString('utf8'))
}
async function decryptSession(blob, passphrase) {
  const j = JSON.parse(blob)
  if (j.v !== 1 || !j.salt || !j.iv || !j.tag || !j.data) throw new Error('bad session backup format')
  const decipher = crypto.createDecipheriv('aes-256-gcm',
    await sessionKey(passphrase, Buffer.from(j.salt, 'base64')), Buffer.from(j.iv, 'base64'))
  decipher.setAAD(SESSION_AAD)
  decipher.setAuthTag(Buffer.from(j.tag, 'base64'))
  const plain = Buffer.concat([decipher.update(Buffer.from(j.data, 'base64')), decipher.final()])
  return JSON.parse(plain.toString('utf8'))
}
async function collectAuthOnce(acc) {
  const dir = path.join(AUTH_ROOT, String(acc.id))
  let names
  try { names = await fs.promises.readdir(dir) } catch { return null }
  const files = {}
  let total = 0, creds = null
  for (const name of names) {
    if (!/^[A-Za-z0-9._-]+\.json$/.test(name)) continue
    let content
    try { content = await fs.promises.readFile(path.join(dir, name), 'utf8') } catch { return null }
    total += content.length
    if (total > MAX_SESSION_PLAIN) return null
    if (name === 'creds.json') {
      try { creds = JSON.parse(content) } catch { return null }
    }
    files[name] = content
  }
  if (!creds?.me?.id || !files['creds.json']) return null
  return { v: 2, account_name: acc.name, account_uuid: acc.uuid,
    // Android companion identity marker: without it a restored session
    // pairs as Web and WhatsApp withholds one-view media again.
    identity_android: fs.existsSync(path.join(dir, '.identity-android')),
    // Full identity state: a pairing-linked account backed up before the
    // Android trial committed must restore WITH its trial trigger, not
    // as plain Web with one-view withheld forever.
    identity_state: fs.existsSync(path.join(dir, '.identity-web-fallback')) ? 'web-fallback'
      : fs.existsSync(path.join(dir, '.identity-web-pairing')) ? 'web-pairing'
      : fs.existsSync(path.join(dir, '.identity-android')) ? 'android' : 'web',
    hide_online: !!acc.hide_online, hide_last_seen: acc.hide_last_seen !== undefined ? !!acc.hide_last_seen : !!acc.hide_online,
    read_receipts: acc.read_receipts !== false, hide_double_tick: !!acc.hide_double_tick,
    keep_deleted: acc.keep_deleted !== false, keep_view_once: acc.keep_view_once !== false,
    // Identity + freshness inside the encrypted blob: restore uses these
    // to refuse duplicate-identity and known-dead (tombstoned) sessions.
    me_id: creds.me.id, backed_up_at: Date.now(),
    // Contacts ride inside the same owner-key-encrypted blob (v1.16):
    // the server only ever sees ciphertext, no Worker change needed.
    contacts: backupCfg().backup_contacts === false ? [] :
      db.contacts.filter((c) => c.account_id === acc.id)
        .map((c) => ({ number: c.number, saved_name: c.saved_name || '', notify_name: c.notify_name || '' })),
    counters: { nextPreKeyId: creds.nextPreKeyId || 0,
      firstUnuploadedPreKeyId: creds.firstUnuploadedPreKeyId || 0,
      accountSyncCounter: creds.accountSyncCounter || 0 },
    files }
}
async function collectAuth(acc) {
  // Baileys writes auth files one by one (atomic per file, not per set).
  // Read twice; only back up a snapshot whose file set is stable, so
  // creds and Signal keys in the blob belong to the same moment.
  const a = await collectAuthOnce(acc)
  if (!a) return null
  const b = await collectAuthOnce(acc)
  if (!b) return null
  const ha = crypto.createHash('sha256').update(JSON.stringify(a.files)).digest('hex')
  const hb = crypto.createHash('sha256').update(JSON.stringify(b.files)).digest('hex')
  return ha === hb ? b : null // changed mid-read: next sync will capture it
}
const credsCache = new Map() // id -> {mtimeMs, creds}; relay sync read+parsed creds every 3s
function localCreds(acc) {
  const f = path.join(AUTH_ROOT, String(acc.id), 'creds.json')
  try {
    const st = fs.statSync(f)
    const hit = credsCache.get(acc.id)
    if (hit && hit.mtimeMs === st.mtimeMs) return hit.creds
    const creds = JSON.parse(fs.readFileSync(f, 'utf8'))
    credsCache.set(acc.id, { mtimeMs: st.mtimeMs, creds })
    return creds
  } catch { credsCache.delete(acc.id); return null }
}
function localLinked(acc) { return !!localCreds(acc)?.me?.id }
const sleepMs = (ms) => new Promise((r) => setTimeout(r, ms))
async function pushSessions(b, manual) {
  b.session_state = b.session_state || {}
  let pushed = 0
  for (const acc of db.accounts) {
    if (acc.command === 'logout') continue // never re-upload a session being logged out/deleted
    if ((db.deleted_account_uuids || []).includes(acc.uuid)) continue
    if ((b.pending_deletes || []).some((d) => d.uuid && d.uuid === acc.uuid)) continue
    const plain = await collectAuth(acc)
    if (!plain) continue
    const hash = crypto.createHash('sha256')
      .update(JSON.stringify(plain.files) + JSON.stringify(plain.contacts || []) +
        String(!!plain.identity_android) + String(plain.identity_state || '') +
        String(plain.account_uuid || '') + String(plain.account_name || '') +
        JSON.stringify([plain.hide_online, plain.hide_last_seen, plain.read_receipts,
          plain.hide_double_tick, plain.keep_deleted, plain.keep_view_once])).digest('hex')
    const prev = b.session_state[acc.uuid] || b.session_state[acc.name]
    if (prev?.hash === hash) continue
    // Per-account isolation: one account's failed upload must not stop
    // the others' session backups.
    try {
      await backupFetch(b, '/api/backup/session', { method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ account_name: acc.name, account_uid: acc.uuid, blob: await encryptSession(plain, b.key) }) })
    } catch (e) {
      logOnce('session-push-' + acc.id, `session backup push failed for "${acc.name}": ${backupErrText(e)}`)
      continue
    }
    b.session_state[acc.uuid] = { hash, at: Date.now() }
    delete b.session_state[acc.name]
    pushed++
  }
  if (pushed) save()
  return pushed
}
async function pullSessions(b, manual = false) {
  const r = await backupFetch(b, '/api/backup/sessions')
  const j = await r.json()
  let restored = 0
  // Skip cache: pullSessions used to PBKDF2-decrypt every blob and
  // re-log "restore skipped" on EVERY 60s sync. Remember the decision
  // for this exact blob + this exact local state; only a changed blob,
  // a changed local link state, or a manual Restore re-evaluates it.
  b.restore_skip = b.restore_skip || {}
  // Skip signature includes the backup-key fingerprint: fixing a wrong
  // key must re-try decrypt-failed blobs, not stay skipped forever.
  const keyFp = crypto.createHash('sha256').update(String(b.key || '')).digest('hex').slice(0, 12)
  const localSig = keyFp + '|' + db.accounts.map((a) => a.id + ':' + (localCreds(a)?.me?.id || '-')).sort().join(',')
  for (const row of j.sessions || []) {
    const name = String(row.account_name || '').slice(0, 40)
    if (!name || !row.blob) continue
    const blobHash = crypto.createHash('sha256').update(String(row.blob)).digest('hex').slice(0, 16)
    const skipKey = (row.account_uid || name) + ':' + blobHash
    if (!manual && b.restore_skip[skipKey]?.sig === localSig) continue
    const rememberSkip = (reason) => { b.restore_skip[skipKey] = { sig: localSig, reason, at: Date.now() }; save() }
    let plain
    try { plain = await decryptSession(row.blob, b.key) }
    catch {
      // One unreadable blob must not abort the whole backup sync.
      rememberSkip('decrypt-failed')
      logOnce('session-decrypt', 'session backup could not be opened - wrong backup key? (other backup stages continue)')
      continue
    }
    if (!plain?.files?.['creds.json']) continue
    let blobCreds = null
    try { blobCreds = JSON.parse(plain.files['creds.json']) } catch { continue }
    const meId = plain.me_id || blobCreds?.me?.id || ''
    if (!meId) continue
    const blobUuid = /^[0-9a-f-]{36}$/i.test(plain.account_uuid || '') ? plain.account_uuid
      : /^[0-9a-f-]{36}$/i.test(row.account_uid || '') ? row.account_uid : ''
    // Deleted/logged-out here: never resurrect from the server blob.
    if ((blobUuid && (db.deleted_account_uuids || []).includes(blobUuid)) ||
        (db.deleted_accounts || []).some((d) => d.me_id && d.me_id === meId) ||
        (b.pending_deletes || []).some((d) => (d.uuid && d.uuid === blobUuid) || (!d.uuid && d.name === name))) {
      rememberSkip('deleted-account'); continue
    }
    // Identity match: UUID, or same me_id. Name fallback ONLY for old
    // blobs with no UUID and exactly one same-name unlinked account -
    // a same-name different account must not absorb this session/contacts.
    const sameName = db.accounts.filter((a) => a.name === name)
    let acc = (blobUuid && db.accounts.find((a) => a.uuid === blobUuid)) ||
      db.accounts.find((a) => localCreds(a)?.me?.id === meId) ||
      (!blobUuid && sameName.length === 1 && !localLinked(sameName[0]) ? sameName[0] : null)
    const mergeBlobContacts = () => {
      if (!acc || !Array.isArray(plain.contacts) || backupCfg().backup_contacts === false) return
      let merged = 0
      for (const c of plain.contacts.slice(0, 10000)) {
        const num = String(c.number || '').replace(/\D/g, '')
        if (num.length >= 11 && num.length <= 15 && mergeContact(acc.id, num, c.saved_name, c.notify_name)) merged++
      }
      if (merged) { save(); console.log('contacts restored from server backup:', merged, 'for account', acc.id) }
    }
    // Guard 1: never restore over an account that is already linked here.
    if (acc && localLinked(acc)) {
      if (localCreds(acc)?.me?.id !== meId)
        logOnce('restore-linked-diff-' + acc.id,
          `session restore skipped for account ${acc.id}: a different WhatsApp account is linked here - log it out first, then Restore`, 3600000)
      else mergeBlobContacts() // same identity: contacts merge is safe
      rememberSkip('already-linked')
      continue
    }
    // Guard 2: never create a second live copy of the same WhatsApp
    // device identity under a different account name. Two sockets with
    // the same creds fight (440 connectionReplaced) and WhatsApp then
    // logs the device out (401) - the exact failure Rajesh hit.
    const dup = db.accounts.find((a) => a !== acc && localCreds(a)?.me?.id === meId)
    if (dup) {
      b.restore_note = `Restore skipped: this WhatsApp account is already linked here as "${dup.name}".`
      logOnce('restore-dup-' + dup.id, 'session restore skipped: identity already linked as account ' + dup.id, 3600000)
      rememberSkip('duplicate-identity')
      continue
    }
    // Guard 3: a session WhatsApp already logged out (401) is dead
    // forever. Never resurrect a backup taken before that logout.
    const tomb = (b.tombstones || {})[meId]
    if (tomb && (!plain.backed_up_at || plain.backed_up_at <= tomb)) {
      b.restore_note = 'Restore skipped: WhatsApp already logged that session out. Link again with QR or phone number.'
      logOnce('restore-tomb', 'session restore skipped: tombstoned dead session', 3600000)
      rememberSkip('tombstoned')
      continue
    }
    if (!acc) {
      acc = { id: nextId('accounts'), uuid: blobUuid || newAccountUuid(), name, status: 'offline', qr: null, relay_seen: 0,
        command: null, created_at: Date.now(),
        hide_online: !!plain.hide_online, hide_last_seen: !!plain.hide_last_seen,
        read_receipts: plain.read_receipts !== false, hide_double_tick: !!plain.hide_double_tick,
        keep_deleted: plain.keep_deleted !== false, keep_view_once: plain.keep_view_once !== false }
      db.accounts.push(acc)
    }
    mergeBlobContacts() // guards passed
    // Pause the relay socket for this account first, so its in-memory
    // creds cannot be written back over the restored files, then swap
    // the whole auth folder atomically (creds + keys together).
    acc.command = 'pause'; save()
    for (let i = 0; i < 34 && acc.status !== 'paused'; i++) await sleepMs(300)
    if (acc.status !== 'paused') {
      // Single-socket guarantee: never swap creds under a live socket.
      // That is how the restored copy and the old copy ended up connected
      // at once -> 401 conflict -> device logged out.
      acc.command = 'restart'; save()
      b.restore_note = 'Restore postponed: the account connection did not stop in time. Tap Restore from server again.'
      logOnce('restore-pause-' + name, 'session restore aborted: socket did not pause for ' + name, 3600000)
      rememberSkip('pause-timeout')
      continue
    }
    const dir = path.join(AUTH_ROOT, String(acc.id))
    const tmpDir = dir + '.restore-tmp'
    fs.rmSync(tmpDir, { recursive: true, force: true })
    fs.mkdirSync(tmpDir, { recursive: true })
    for (const [fname, content] of Object.entries(plain.files)) {
      if (!/^[A-Za-z0-9._-]+\.json$/.test(fname) || typeof content !== 'string') continue
      fs.writeFileSync(path.join(tmpDir, fname), content)
    }
    fs.writeFileSync(path.join(tmpDir, '.restored'), String(Date.now()))
    if (plain.identity_android || plain.identity_state === 'android')
      fs.writeFileSync(path.join(tmpDir, '.identity-android'), 'android\n')
    if (plain.identity_state === 'web-pairing' || plain.identity_state === 'web-fallback')
      fs.writeFileSync(path.join(tmpDir, '.identity-web-pairing'), 'web-pairing\n')
    if (plain.identity_state === 'web-fallback')
      fs.writeFileSync(path.join(tmpDir, '.identity-web-fallback'), 'web-fallback\n')
    if (blobUuid && acc.uuid !== blobUuid && !db.accounts.some((a) => a !== acc && a.uuid === blobUuid)) acc.uuid = blobUuid
    fs.rmSync(dir, { recursive: true, force: true })
    fs.renameSync(tmpDir, dir)
    acc.command = 'restart' // relay reconnects with the restored session, no QR
    acc.error = ''
    b.session_state = b.session_state || {}
    b.session_state[acc.uuid] = { hash: crypto.createHash('sha256')
      .update(JSON.stringify(plain.files) + JSON.stringify(plain.contacts || []) +
        String(!!plain.identity_android) + String(plain.identity_state || '') +
        String(acc.uuid) + String(plain.account_name || acc.name || '') +
        JSON.stringify([plain.hide_online, plain.hide_last_seen, plain.read_receipts,
          plain.hide_double_tick, plain.keep_deleted, plain.keep_view_once])).digest('hex'), at: Date.now() }
    if (plain.backed_up_at && Date.now() - plain.backed_up_at > 24 * 3600 * 1000)
      b.restore_note = 'Account restored from an old backup. If WhatsApp logs it out, link again with QR or phone number.'
    else b.restore_note = ''
    restored++
    save()
  }
  if (restored) { b.sessions_restored = (b.sessions_restored || 0) + restored; save() }
  return restored
}
// Persistent pending server-delete queue: delete/logout used to be
// fire-and-forget, so offline/disabled/no-key left the server blob to
// resurrect the account later. Queue survives until the server acks.
function queueBackupDelete(kind, acc) {
  const b = backupCfg()
  b.pending_deletes = b.pending_deletes || []
  const uuid = typeof acc === 'string' ? '' : acc?.uuid || ''
  const name = typeof acc === 'string' ? acc : acc?.name || ''
  if (!b.pending_deletes.some((d) => d.kind === kind && d.uuid === uuid && d.name === name))
    b.pending_deletes.push({ kind, uuid, name, at: Date.now() })
  save()
}
async function processPendingDeletes(b) {
  if (!b.enabled || !b.key || !(b.pending_deletes || []).length) return
  const keep = []
  for (const d of b.pending_deletes) {
    try {
      if (d.kind === 'account')
        await backupFetch(b, '/api/backup/account-delete', { method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ account_uid: d.uuid || '', account_name: d.name || '' }) })
      else
        await backupFetch(b, '/api/backup/session?account_name=' + encodeURIComponent(d.name || '') +
          (d.uuid ? '&account_uid=' + encodeURIComponent(d.uuid) : ''), { method: 'DELETE' })
    } catch (e) { keep.push(d); logOnce('pending-delete', 'server backup delete pending (will retry): ' + backupErrText(e)) }
  }
  b.pending_deletes = keep; save()
}
async function deleteSessionBackup(acc) {
  const b = backupCfg()
  const name = typeof acc === 'string' ? acc : acc?.name || ''
  const uuid = typeof acc === 'string' ? '' : acc?.uuid || ''
  if (b.session_state) { delete b.session_state[name]; if (uuid) delete b.session_state[uuid] }
  queueBackupDelete('session', acc)
  await processPendingDeletes(b)
}
async function deleteAccountBackup(acc) {
  const b = backupCfg()
  queueBackupDelete('account', acc)
  await processPendingDeletes(b)
}
let backupBusy = false
let sessionPushTimer = null, sessionPushFails = 0, lastSessionPushAt = 0
function scheduleSessionPush() {
  if (sessionPushTimer) return
  // Coalesce creds-changed bursts (history sync fires many): at most
  // one session push per 20s, and a failing server backs off instead
  // of being hammered every few seconds.
  const wait = Math.max(5000, lastSessionPushAt + 20000 - Date.now(),
    sessionPushFails ? Math.min(5 * 60 * 1000, 15000 * 2 ** Math.min(sessionPushFails, 5)) : 0)
  sessionPushTimer = setTimeout(async () => {
    sessionPushTimer = null
    const b = backupCfg()
    if (!b.enabled || !b.key) return
    if (backupBusy) { scheduleSessionPush(); return }
    backupBusy = true; lastSessionPushAt = Date.now()
    try { await pushSessions(b, false); sessionPushFails = 0; b.last_ok = Date.now(); save() }
    catch (e) {
      sessionPushFails++
      b.last_error = backupErrText(e); save()
      logOnce('session-push', 'session backup push failed: ' + b.last_error)
    } finally { backupBusy = false }
  }, wait)
}
// Backup fetch with a size-scaled timeout and bounded retry.
// Old bug: one flat 30s timeout for everything - a multi-MB session
// blob or a 25MB media upload on a slow phone network always timed
// out, the whole sync aborted, and the next sync retried the same
// head-of-line item forever ("backup sync timeout / fetch failed"
// every minute). Timeout now scales with payload size; transient
// network/5xx failures retry with backoff (push/session/media are
// upserts, so a retry after a lost response is harmless); the log
// carries the real cause code (ENOTFOUND/ETIMEDOUT/...) instead of
// undici's bare "fetch failed".
// Undici fetch ignores IPv4 preference and stalls on broken IPv6;
// backup traffic goes over https/http family:4 like the relay socket.
function backupHttp(b, path, opts, timeoutMs) {
  return new Promise((resolve, reject) => {
    let u; try { u = new URL(b.url + path) } catch { return reject(new Error('bad backup url')) }
    if (u.protocol !== 'https:' && !(u.protocol === 'http:' && u.hostname === '127.0.0.1'))
      return reject(new Error('backup url must be https'))
    const lib = u.protocol === 'http:' ? http : https
    const req = lib.request(u, { method: opts.method || 'GET', family: 4,
      headers: { 'x-api-key': b.key, ...(opts.headers || {}),
        ...(opts.body ? { 'content-length': Buffer.byteLength(opts.body) } : {}) } }, (res) => {
      const chunks = []; let size = 0
      res.on('data', (c) => { size += c.length
        if (size > 64 * 1024 * 1024) { req.destroy(new Error('backup response too large')); return } chunks.push(c) })
      res.on('end', () => {
        const buf = Buffer.concat(chunks)
        resolve({ ok: res.statusCode >= 200 && res.statusCode < 300, status: res.statusCode,
          headers: { get: (h) => res.headers[String(h).toLowerCase()] || null },
          json: async () => JSON.parse(buf.toString('utf8')),
          text: async () => buf.toString('utf8'),
          arrayBuffer: async () => buf.buffer.slice(buf.byteOffset, buf.byteOffset + buf.byteLength) })
      })
      res.on('error', reject)
    })
    req.setTimeout(timeoutMs, () => req.destroy(Object.assign(new Error('timed out'), { name: 'TimeoutError' })))
    req.on('error', reject)
    if (opts.body) req.write(opts.body)
    req.end()
  })
}
function backupErrText(e) {
  const cause = e?.cause?.code || e?.cause?.message || ''
  const msg = e?.name === 'TimeoutError' || /timed out|timeout/i.test(e?.message || '')
    ? 'timed out' : (e?.message || String(e))
  return cause && !msg.includes(cause) ? `${msg} (${cause})` : msg
}
async function backupFetch(b, path, opts = {}) {
  const bodyBytes = opts.body ? (Buffer.isBuffer(opts.body) ? opts.body.length : String(opts.body).length) : 0
  const timeoutMs = Math.round(opts.timeoutMs || Math.min(180000, Math.max(30000, 30000 + bodyBytes / 40)))
  const retries = opts.retries ?? ((opts.method || 'GET') === 'GET' ? 2 : 1)
  let lastErr
  for (let attempt = 0; attempt <= retries; attempt++) {
    if (attempt) await sleepMs(Math.min(15000, 2000 * 2 ** attempt) * (0.75 + Math.random() * 0.5))
    try {
      const r = await backupHttp(b, path, opts, timeoutMs)
      if (!r.ok) {
        const err = new Error('backup server HTTP ' + r.status)
        err.status = r.status
        if (r.status < 500 && r.status !== 429) throw err // 4xx will not fix itself
        lastErr = err; continue
      }
      return r
    } catch (e) {
      if (e.status && e.status < 500 && e.status !== 429) throw e
      lastErr = e
    }
  }
  throw new Error(backupErrText(lastErr) + ' host=' + (() => { try { return new URL(b.url).host } catch { return 'backup' } })() + ' path=' + path.split('?')[0])
}
// Per-stage backoff: one failing stage (e.g. profiles) must not block
// or delay the others, and must not retry every minute forever.
function stageDue(b, stage, manual) {
  if (manual) return true
  const st = (b.stage_state || {})[stage]
  return !st || Date.now() >= (st.next_try || 0)
}
const STAGE_INTERVAL_MS = { messages: 5*60000, pull: 5*60000, profiles: 15*60000, sessions: 5*60000, 'session-push': 5*60000, purge: 60*60000 }
function stageDone(b, stage) {
  // v1.54 CPU root cause: success left next_try=0, so EVERY backup stage
  // (messages/profiles/pull/session crypto) reran every 60s forever -
  // PowerGenie killed the fg-service for abnormal CPU load.
  b.stage_state = b.stage_state || {}
  b.stage_state[stage] = { fails: 0, next_try: Date.now() + (STAGE_INTERVAL_MS[stage] || 5*60000), last_error: '' }
}
function stageFailed(b, stage, e) {
  b.stage_state = b.stage_state || {}
  const st = b.stage_state[stage] || { fails: 0 }
  st.fails = (st.fails || 0) + 1
  st.next_try = Date.now() + Math.min(30 * 60 * 1000, 60000 * 2 ** Math.min(st.fails, 5))
  st.last_error = backupErrText(e)
  b.stage_state[stage] = st; save()
  logOnce('backup-stage-' + stage,
    `backup ${stage} failed: ${st.last_error} (retry in ${Math.round((st.next_try - Date.now()) / 60000)} min)`)
  return st.last_error
}
async function syncBackup(manual = false) {
  const b = backupCfg()
  if (!b.enabled) return { ok: false, error: 'backup is off' }
  if (!b.key) return { ok: false, error: 'backup key not set' }
  if (backupBusy) return { ok: false, error: 'backup already running' }
  backupBusy = true
  let pushed = 0, pulled = 0, sessionsRestored = 0
  const stageErrors = []
  const wantMessages = b.backup_messages !== false
  const wantMedia = (m) => {
    const t = m.media_type || (String(m.media_mime || '').startsWith('image/') ? 'image' : String(m.media_mime || '').startsWith('video/') ? 'video' : '')
    if (t === 'video') return b.backup_videos === true
    // photos toggle covers image/sticker/audio/document/avatar too:
    // turning it off must really stop those uploads (was: only images)
    return b.backup_photos !== false
  }
  const msgRow = (m) => {
    const acc = accById(m.account_id)
    return { uid: m.backup_uid || `${b.device_id}:${m.account_id}:${m.id}`,
      account_name: acc?.name || '', account_uid: acc?.uuid || '', direction: m.direction, number: m.number, body: m.body || '',
      wa_id: m.wa_id || null, reply_wa_id: m.reply_wa_id || null,
      status: m.status, created_at: m.created_at, updated_at: m.updated_at || m.created_at,
      media_key: wantMedia(m) ? (m.backup_media_key || null) : null, media_type: m.media_type || null,
      media_name: m.media_name || null, media_mime: m.media_mime || null,
      reply_text: m.reply_text || null, reaction: m.reaction || null, my_reaction: m.my_reaction || null,
      edited: m.edited ? 1 : 0, deleted: m.deleted ? 1 : 0, ptt: m.ptt ? 1 : 0,
      view_once: m.view_once ? 1 : 0, starred: m.starred ? 1 : 0,
      sender: m.sender || null, sender_name: m.sender_name || null, read_at: m.read_at || null,
      poll_votes: m.poll_votes || null, my_poll_vote: m.my_poll_vote || null,
      chat_name: db.chat_meta.find((c) => c.account_id === m.account_id && c.number === m.number)?.name || null }
  }
  // Upload one message's media; failure marks only that message for a
  // later retry instead of aborting the batch/sync (head-of-line bug).
  const uploadMsgMedia = async (m) => {
    const meta = mediaMeta(m.media_key) || {}
    const buf = fs.readFileSync(mediaPath(m.media_key))
    if (buf.length > MAX_MEDIA) { m.backup_media_skip = 1; return false }
    const up = await backupFetch(b, '/api/backup/media?name=' + encodeURIComponent(m.media_name || meta.name || 'file') +
      '&mime=' + encodeURIComponent(m.media_mime || meta.mime || 'application/octet-stream'),
      { method: 'POST', headers: { 'content-type': 'application/octet-stream' }, body: buf })
    m.backup_media_key = (await up.json()).key
    m.backup_media_tries = 0; m.backup_media_next = 0
    b.last_media_backup = Date.now()
    return true
  }
  try {
    await processPendingDeletes(b).catch(() => {})
    // Stage 1: session restore. Needed promptly only when nothing is
    // linked (fresh install); when accounts are already linked it is
    // a 30-minute check, not a decrypt-every-minute chore.
    const anyLinked = db.accounts.some((a) => localLinked(a))
    if (stageDue(b, 'sessions', manual) &&
        (manual || !anyLinked || Date.now() - (b.last_session_pull || 0) > 30 * 60 * 1000)) {
      try {
        sessionsRestored = await pullSessions(b, manual)
        b.last_session_pull = Date.now(); stageDone(b, 'sessions')
      } catch (e) { stageErrors.push(stageFailed(b, 'sessions', e)) }
    }
    if (stageDue(b, 'purge', manual)) {
      try {
        // Push deletion tombstones so deleted chats/messages are
        // removed from the server backup and never restore back.
        const unpushed = db.tombstones.filter((t) => !t.pushed).slice(0, 500)
        if (unpushed.length) {
          await backupFetch(b, '/api/backup/push', { method: 'POST',
            headers: { 'content-type': 'application/json' },
            body: JSON.stringify({ messages: [], tombstones: unpushed.map((t) => ({ uid: t.uid, wa_id: t.wa_id, account_uid: t.account_uid, account_name: t.account_name, at: t.at })) }) })
          unpushed.forEach((t) => { t.pushed = 1 }); save()
        }
        // Media toggle turned off: delete already-uploaded files of
        // that kind from the server instead of leaving them forever.
        const purgeItems = [] // {key, clear()} - keys cleared ONLY after server ack
        for (const m of db.messages)
          if (m.backup_media_key && !wantMedia(m))
            purgeItems.push({ key: m.backup_media_key, clear: () => { m.backup_media_key = null } })
        if (b.backup_photos === false) for (const a of db.avatars)
          if (a.backup_key) purgeItems.push({ key: a.backup_key,
            clear: () => { a.backup_key = null; a.backup_src = null; a.profile_hash = null } })
        const purgeKeys = purgeItems.map((x) => x.key)
        for (let i = 0; i < purgeItems.length; i += 100) {
          const slice = purgeItems.slice(i, i + 100)
          await backupFetch(b, '/api/backup/media-purge', { method: 'POST',
            headers: { 'content-type': 'application/json' },
            body: JSON.stringify({ keys: slice.map((x) => x.key) }) })
          slice.forEach((x) => x.clear())
        }
        if (purgeKeys.length) { save(); logOnce('media-purge', `backup media purge: ${purgeKeys.length} file(s) removed from server (toggle off)`, 3600000) }
        stageDone(b, 'purge')
      } catch (e) { stageErrors.push(stageFailed(b, 'purge', e)) }
    }
    if (wantMessages && stageDue(b, 'messages', manual)) {
      try {
        // Push new/changed messages in small batches (25: the Worker
        // writes each row to D1 sequentially, so 100-row batches blew
        // the client timeout and were retried whole). Cap per sync so
        // one sync cannot hold the backup lock for an hour; the next
        // sync continues from last_push.
        const since = Math.max(0, (b.last_push || 0) - 120000)
        const todo = db.messages.filter((m) => (m.updated_at || m.created_at) > since)
          .sort((x, y) => (x.updated_at || x.created_at) - (y.updated_at || y.created_at))
          .slice(0, 500)
        let maxTs = b.last_push || 0
        for (let i = 0; i < todo.length; i += 25) {
          const batch = []
          for (const m of todo.slice(i, i + 25)) {
            if (m.media_key && !m.backup_media_key && !m.backup_media_skip &&
                mediaExists(m.media_key) && wantMedia(m) && Date.now() >= (m.backup_media_next || 0)) {
              try { await uploadMsgMedia(m) } catch (e) {
                m.backup_media_tries = (m.backup_media_tries || 0) + 1
                m.backup_media_next = Date.now() + Math.min(30 * 60 * 1000, 60000 * 2 ** Math.min(m.backup_media_tries, 5))
                logOnce('media-backup-' + m.id, `media backup failed for one message: ${backupErrText(e)} (text still backed up, media retries later)`)
              }
            }
            batch.push(msgRow(m))
            maxTs = Math.max(maxTs, m.updated_at || m.created_at)
          }
          const r = await backupFetch(b, '/api/backup/push', { method: 'POST',
            headers: { 'content-type': 'application/json' }, body: JSON.stringify({ messages: batch }) })
          pushed += (await r.json()).saved || 0
          b.last_push = maxTs; save()
        }
        // Media that failed earlier: retry a few, then re-push just
        // those rows so the server row gains its media_key.
        const mediaTodo = db.messages.filter((m) => m.media_key && !m.backup_media_key &&
          !m.backup_media_skip && mediaExists(m.media_key) && wantMedia(m) &&
          Date.now() >= (m.backup_media_next || 0) && (m.updated_at || m.created_at) <= since)
          .slice(0, 10)
        const mediaRows = []
        for (const m of mediaTodo) {
          try { if (await uploadMsgMedia(m)) mediaRows.push(msgRow(m)) }
          catch (e) {
            m.backup_media_tries = (m.backup_media_tries || 0) + 1
            m.backup_media_next = Date.now() + Math.min(30 * 60 * 1000, 60000 * 2 ** Math.min(m.backup_media_tries, 5))
          }
        }
        if (mediaRows.length) {
          await backupFetch(b, '/api/backup/push', { method: 'POST',
            headers: { 'content-type': 'application/json' }, body: JSON.stringify({ messages: mediaRows }) })
          save()
        }
        stageDone(b, 'messages')
      } catch (e) { stageErrors.push(stageFailed(b, 'messages', e)) }
    }
    if (wantMessages && b.backup_photos !== false && stageDue(b, 'profiles', manual)) {
      // Profiles (avatar + about) for MultiWA Web: only CHANGED ones,
      // in chunks of 50, each avatar isolated. Old code re-pushed
      // every profile every minute and one failing avatar upload
      // aborted all of them, every minute ("profile backup failed").
      try {
        const changed = []
        let avatarFails = 0
        for (const a of db.avatars) {
          const acc = accById(a.account_id); if (!acc) continue
          const hash = crypto.createHash('sha256')
            .update([acc.uuid, a.number, a.about || '', a.media_key || ''].join('|')).digest('hex')
          if (a.profile_hash === hash) continue
          if (a.media_key && mediaExists(a.media_key) && a.backup_src !== a.media_key &&
              Date.now() >= (a.profile_next_try || 0)) {
            try {
              const up = await backupFetch(b, '/api/backup/media?name=avatar.jpg&mime=image/jpeg',
                { method: 'POST', headers: { 'content-type': 'application/octet-stream' }, body: fs.readFileSync(mediaPath(a.media_key)) })
              a.backup_key = (await up.json()).key; a.backup_src = a.media_key; a.profile_next_try = 0
            } catch (e) {
              avatarFails++
              a.profile_next_try = Date.now() + 15 * 60 * 1000
              logOnce('avatar-backup', `profile photo backup failed for one contact: ${backupErrText(e)} (about text still backed up)`)
              // fall through: push about + previous avatar_key now
            }
          }
          changed.push({ row: { account_name: acc.name, account_uid: acc.uuid, number: a.number,
            about: a.about || '', avatar_key: a.backup_key || null }, a, hash })
        }
        for (let i = 0; i < changed.length; i += 50) {
          const slice = changed.slice(i, i + 50)
          await backupFetch(b, '/api/backup/push', { method: 'POST',
            headers: { 'content-type': 'application/json' },
            body: JSON.stringify({ messages: [], profiles: slice.map((x) => x.row) }) })
          for (const x of slice) if (Date.now() >= (x.a.profile_next_try || 0)) x.a.profile_hash = x.hash
          save()
        }
        if (changed.length) logOnce('profile-backup-ok',
          `profile backup: ${changed.length} changed profile(s) pushed${avatarFails ? `, ${avatarFails} photo(s) retry later` : ''}`, 3600000)
        stageDone(b, 'profiles')
      } catch (e) { stageErrors.push(stageFailed(b, 'profiles', e)) }
    }
    if (wantMessages && stageDue(b, 'pull', manual)) {
      try {
        for (let page = 0; page < 50; page++) {
          const r = await backupFetch(b, `/api/backup/pull?after=${b.last_pull || 0}&limit=200&tomb_after=${b.last_tomb_pull || 0}`)
          const j = await r.json()
          if (j.last_tomb_at) b.last_tomb_pull = j.last_tomb_at
          if (!j.messages?.length && !j.tombstones?.length) { b.last_pull = j.last_seq ?? b.last_pull; break }
          for (const t of (j.tombstones || [])) {
            if (t.uid && !db.tombstones.some((x) => x.uid === t.uid))
              db.tombstones.push({ uid: t.uid, wa_id: t.wa_id || null, account_uid: t.account_uid || '', at: t.at || Date.now(), pushed: 1 })
            const before = db.messages.length
            db.messages = db.messages.filter((x) => msgUid(x) !== t.uid &&
              !(t.wa_id && x.wa_id === t.wa_id &&
                (!t.account_uid || accById(x.account_id)?.uuid === t.account_uid)))
            if (db.messages.length !== before) save()
          }
          for (const m of j.messages) {
            if (isTombstoned(m.uid, m.wa_id, m.account_uid)) continue
            if (m.account_uid && db.deleted_account_uuids.includes(m.account_uid)) continue
            const ownUid = m.uid.startsWith(b.device_id + ':')
            const existingRow = db.messages.find((x) => x.backup_uid === m.uid ||
              (ownUid && x.account_id === Number(m.uid.split(':')[1]) && x.id === Number(m.uid.split(':')[2])))
            if (existingRow) {
              // Changed rows (reaction/edit/star/read/delete) update in
              // place instead of being skipped forever.
              if ((m.updated_at || 0) > (existingRow.updated_at || 0)) {
                existingRow.body = m.body || existingRow.body
                existingRow.reaction = m.reaction; existingRow.my_reaction = m.my_reaction
                existingRow.edited = m.edited; existingRow.deleted = m.deleted
                existingRow.starred = m.starred; existingRow.status = m.status || existingRow.status
                if (m.read_at) existingRow.read_at = m.read_at
                if (m.poll_votes) { try { existingRow.poll_votes = typeof m.poll_votes === 'string' ? JSON.parse(m.poll_votes) : m.poll_votes } catch {} }
                if (m.my_poll_vote) { try { existingRow.my_poll_vote = typeof m.my_poll_vote === 'string' ? JSON.parse(m.my_poll_vote) : m.my_poll_vote } catch {} }
                existingRow.updated_at = m.updated_at
              }
              continue
            }
            // Reuse a same-name account instead of creating a duplicate
            // row (duplicates later fight over the same session).
            const sameNameAccs = db.accounts.filter((a) => a.name === m.account_name)
            let acc = (m.account_uid && db.accounts.find((a) => a.uuid === m.account_uid)) ||
              (!m.account_uid && sameNameAccs.length === 1 ? sameNameAccs[0] : null)
            if (!acc) {
              acc = { id: nextId('accounts'), uuid: /^[0-9a-f-]{36}$/i.test(m.account_uid || '') ? m.account_uid : newAccountUuid(),
                name: m.account_name || 'MultiWA 1', status: 'offline', qr: null,
                relay_seen: 0, command: null, created_at: Date.now(), hide_online: false, read_receipts: true, hide_double_tick: false }
              db.accounts.push(acc)
            }
            let mk = null
            if (m.media_key && validMediaKey(m.media_key) && wantMedia(m)) {
              try {
                const mr = await backupFetch(b, '/api/backup/media/' + m.media_key, { retries: 0 })
                const mbuf = Buffer.from(await mr.arrayBuffer())
                if (mbuf.length <= MAX_MEDIA) mk = await putMediaAsync(mbuf, m.media_name || 'file', m.media_mime || 'application/octet-stream')
              } catch { /* media gone on server: restore the text without it */ }
            }
            db.messages.push({ id: nextId('messages'), account_id: acc.id, direction: m.direction, number: m.number,
              body: m.body || '', status: m.direction === 'out' ? (['delivered', 'read'].includes(m.status) ? m.status : 'sent') : 'received',
              created_at: m.created_at, updated_at: m.updated_at || m.created_at, media_key: mk,
              backup_media_key: validMediaKey(m.media_key) ? m.media_key : null, backup_uid: m.uid,
              media_type: m.media_type, media_name: m.media_name, media_mime: m.media_mime,
              reply_text: m.reply_text, reaction: m.reaction, my_reaction: m.my_reaction,
              edited: m.edited, deleted: m.deleted, ptt: m.ptt, view_once: m.view_once, starred: m.starred,
              sender: m.sender, sender_name: m.sender_name, wa_id: m.wa_id || null, reply_wa_id: m.reply_wa_id || null,
              read_at: m.read_at || m.created_at,
              poll_votes: (() => { try { return typeof m.poll_votes === 'string' ? JSON.parse(m.poll_votes) : m.poll_votes } catch { return null } })(),
              my_poll_vote: (() => { try { return typeof m.my_poll_vote === 'string' ? JSON.parse(m.my_poll_vote) : m.my_poll_vote } catch { return null } })() })
            if (m.chat_name && m.number !== 'status') {
              let c = db.chat_meta.find((x) => x.account_id === acc.id && x.number === m.number)
              if (!c) { c = { account_id: acc.id, number: m.number }; db.chat_meta.push(c) }
              if (!c.name) c.name = m.chat_name
            }
            pulled++
          }
          b.last_pull = j.last_seq; save()
          if ((j.messages?.length || 0) < 200) break
        }
        stageDone(b, 'pull')
      } catch (e) { stageErrors.push(stageFailed(b, 'pull', e)) }
    }
    if (stageDue(b, 'session-push', manual)) {
      try { await pushSessions(b, manual); stageDone(b, 'session-push') }
      catch (e) { stageErrors.push(stageFailed(b, 'session-push', e)) }
    }
    if (stageErrors.length) {
      b.last_error = stageErrors[0]; save()
      return { ok: false, error: b.last_error, pushed, pulled, sessions_restored: sessionsRestored }
    }
    b.last_ok = Date.now(); b.last_error = ''; b.fails = 0; b.next_try = 0; save()
    return { ok: true, pushed, pulled, sessions_restored: sessionsRestored }
  } finally { backupBusy = false }
}
setInterval(() => { const b = db.backup; if (b?.enabled && b.key && !db.accounts.some((a)=>a.status==='connecting')) syncBackup().catch(() => {}) }, 600000) // v1.64 backup crypto 10m not 3m // v1.50: backup crypto/JSON during reconnect flap starved keepalive
// ---------- MultiWA Web outbox (web -> Worker -> this phone -> Baileys) ----------
let webOutboxBusy=false
let webOutboxFails=0, webOutboxNextAt=0
async function pollWebOutbox(){
  const b=backupCfg(); if(!b.enabled||!b.key||webOutboxBusy||backupBusy) return // v1.44: don't fight a running backup sync for bandwidth/loop; next 10s tick retries, no failure counted
  // Failure backoff: polling the Worker every 10s through a network
  // outage hammered it and filled the Log ("web outbox poll failed:
  // timed out" again and again). Back off to 5 minutes; queued web
  // messages wait safely on the Worker meanwhile.
  if(Date.now()<webOutboxNextAt) return
  webOutboxBusy=true
  try{
    const r=await backupFetch(b,'/api/backup/outbox',{retries:0,timeoutMs:30000}); const j=await r.json()
    const done=[], failed=[]; let created=false
    // Done is reported ONLY after WhatsApp actually accepted the
    // message/action/command (terminal local status), never merely
    // because a pending row was created. Until then the outbox item
    // stays queued on the Worker and Web truthfully shows it pending;
    // web_outbox_id dedupe prevents any duplicate on re-poll.
    for(const o of (j.outbox||[])){
      const kind=o.kind||'text', pl=o.payload||{}
      // Account identity: UUID first; name only when it matches exactly
      // one account. Never fall back to the first account — a wrong or
      // ambiguous account is reported failed so Web shows it.
      let acc = o.account_uid ? db.accounts.find(a=>a.uuid===o.account_uid) : null
      if(!acc && !o.account_uid){
        const byName=db.accounts.filter(a=>a.name===o.account_name)
        if(byName.length===1) acc=byName[0]
        else if(byName.length>1){ failed.push({id:o.id,error:'Two accounts share this name on the phone; rename one account, then Retry'}); continue }
      }
      if(!acc){ failed.push({id:o.id,error:'Account not found on this phone'}); continue }
      const ageMs=Date.now()-(o.created_at||0)
      try{
        if(kind==='react'||kind==='edit'||kind==='delete'){
          const exA=db.actions.find(a=>a.web_outbox_id===o.id)
          if(exA){
            if(exA.status==='failed'&&(o.retry_count||0)>(exA.web_retry_count||0)){
              const m=db.messages.find(x=>x.account_id===acc.id&&x.wa_id===pl.wa_id)
              if(!m){ failed.push({id:o.id,error:'Message not found on this phone'}); continue }
              if(kind==='react'){ exA.undo={my_reaction:m.my_reaction??null}; m.my_reaction=pl.emoji||null }
              else if(kind==='edit'){ exA.undo={body:m.body,edited:m.edited||0}; m.body=o.body||''; m.edited=1; m.updated_at=Date.now() }
              else { exA.undo={body:m.body,media_key:m.media_key,media_type:m.media_type,reply_text:m.reply_text}
                Object.assign(m,{deleted:1,body:'',media_key:null,media_type:null,reply_text:null,updated_at:Date.now()}) }
              Object.assign(exA,{status:'pending',attempts:0,next_try:0,error:null,web_acked:0,web_retry_count:o.retry_count})
              created=true; continue
            }
            if(exA.status==='done') done.push(o.id)
            else if(exA.status==='failed') failed.push({id:o.id,error:exA.error||'WhatsApp refused this change'})
            continue
          }
          const m=db.messages.find(x=>x.account_id===acc.id&&x.wa_id===pl.wa_id)
          if(!m){
            if(ageMs>30*60*1000) failed.push({id:o.id,error:'Message not found on this phone'})
            continue // may arrive with the next backup sync: retry
          }
          if(kind==='react'){ const undo={my_reaction:m.my_reaction??null}; m.my_reaction=pl.emoji||null
            db.actions.push({id:nextId('actions'),account_id:acc.id,number:m.number,kind:'react',target_id:m.id,text:pl.emoji||'',status:'pending',created_at:Date.now(),web_outbox_id:o.id,undo}) }
          else if(kind==='edit'){
            if(m.direction!=='out'){ failed.push({id:o.id,error:'Only your own messages can be edited'}); continue }
            const undo={body:m.body,edited:m.edited||0}; m.body=o.body||''; m.edited=1; m.updated_at=Date.now()
            db.actions.push({id:nextId('actions'),account_id:acc.id,number:m.number,kind:'edit',target_id:m.id,text:o.body||'',status:'pending',created_at:Date.now(),web_outbox_id:o.id,undo}) }
          else {
            if(m.direction!=='out'){ failed.push({id:o.id,error:'Only your own messages can be deleted for everyone'}); continue }
            const undo={body:m.body,media_key:m.media_key,media_type:m.media_type,reply_text:m.reply_text}
            Object.assign(m,{deleted:1,body:'',media_key:null,media_type:null,reply_text:null,updated_at:Date.now()})
            db.actions.push({id:nextId('actions'),account_id:acc.id,number:m.number,kind:'revoke',target_id:m.id,text:null,status:'pending',created_at:Date.now(),web_outbox_id:o.id,undo}) }
          created=true; continue
        }
        if(kind==='profile'){
          // Own profile edit: sub-steps individually retryable. Photo is
          // downloaded BEFORE any command is queued, and each kind is
          // deduped separately, so a photo failure cannot drop the photo
          // while name/about report done.
          const wanted=[]
          if(pl.name) wanted.push('profile_name')
          if(o.body) wanted.push('profile_status')
          if(pl.media_key) wanted.push('profile_picture')
          const exC=db.commands.filter(c=>c.web_outbox_id===o.id)
          const have=new Set(exC.map(c=>c.kind))
          if(wanted.every(k=>have.has(k))){
            if(exC.some(c=>c.status==='failed')&&(o.retry_count||0)>Math.max(0,...exC.map(c=>c.web_retry_count||0))){
              for(const c of exC){ c.web_retry_count=o.retry_count; c.web_acked=0
                if(c.status==='failed') Object.assign(c,{status:'pending',attempts:0,next_try:0,error:null}) }
              created=true; continue
            }
            if(exC.every(c=>c.status==='done')) done.push(o.id)
            else if(exC.some(c=>c.status==='failed'))
              failed.push({id:o.id,error:exC.find(c=>c.status==='failed')?.error||'Profile update failed'})
            continue
          }
          let photoMk=null
          if(pl.media_key && !have.has('profile_picture')){
            if(!validMediaKey(pl.media_key)){ failed.push({id:o.id,error:'Profile photo file is missing on the server'}); continue }
            const mr=await backupFetch(b,'/api/backup/media/'+pl.media_key)
            const pbuf=Buffer.from(await mr.arrayBuffer())
            if(pbuf.length>MAX_MEDIA){ failed.push({id:o.id,error:'Profile photo is too large'}); continue }
            photoMk=await putMediaAsync(pbuf,'profile.jpg','image/jpeg')
          }
          if(pl.name && !have.has('profile_name')) db.commands.push({id:nextId('commands'),account_id:acc.id,kind:'profile_name',payload:{name:String(pl.name).slice(0,25)},status:'pending',result:null,error:null,created_at:Date.now(),web_outbox_id:o.id})
          if(o.body && !have.has('profile_status')) db.commands.push({id:nextId('commands'),account_id:acc.id,kind:'profile_status',payload:{text:String(o.body).slice(0,139)},status:'pending',result:null,error:null,created_at:Date.now(),web_outbox_id:o.id})
          if(photoMk) db.commands.push({id:nextId('commands'),account_id:acc.id,kind:'profile_picture',payload:{media_key:photoMk},status:'pending',result:null,error:null,created_at:Date.now(),web_outbox_id:o.id})
          created=true; continue
        }
        const exM=db.messages.find(m=>m.web_outbox_id===o.id)
        if(exM){
          if(exM.status==='failed'&&(o.retry_count||0)>(exM.web_retry_count||0)){
            Object.assign(exM,{status:'pending',attempts:0,next_try:0,error:null,web_acked:0,
              web_retry_count:o.retry_count,updated_at:Date.now()})
            created=true; continue
          }
          if(['sent','delivered','read'].includes(exM.status)) done.push(o.id)
          else if(exM.status==='failed') failed.push({id:o.id,error:exM.error||'Message could not be sent'})
          continue
        }
        let mk=null
        if(pl.media_key){
          if(!validMediaKey(pl.media_key)){ failed.push({id:o.id,error:'Media file is missing on the server'}); continue }
          const mr=await backupFetch(b,'/api/backup/media/'+pl.media_key)
          const mbuf=Buffer.from(await mr.arrayBuffer())
          if(mbuf.length>MAX_MEDIA){ failed.push({id:o.id,error:'Media file is too large (max 25 MB)'}); continue }
          mk=await putMediaAsync(mbuf,pl.media_name||'file',pl.media_mime||'application/octet-stream')
        }
        const q=pl.reply_wa_id?db.messages.find(x=>x.account_id===acc.id&&x.wa_id===pl.reply_wa_id):null
        db.messages.push({id:nextId('messages'),account_id:acc.id,direction:'out',
          number:kind==='status'?'status':o.number,body:o.body||'',status:'pending',
          created_at:Date.now(),updated_at:Date.now(),web_outbox_id:o.id,
          media_key:mk,media_type:pl.media_type||null,
          media_name:kind==='status'&&!mk?(/^#[0-9a-fA-F]{6}$/.test(pl.bg||'')?pl.bg:'#075E54'):(pl.media_name||null),
          media_mime:pl.media_mime||null,ptt:pl.ptt?1:0,view_once:pl.view_once?1:0,
          reply_id:q?.id||null,reply_wa_id:pl.reply_wa_id||null,reply_text:pl.reply_text||null})
        created=true
      }catch(e){
        logOnce('web-outbox-item','web outbox item failed, will retry: '+kind+' '+backupErrText(e))
        if(ageMs>24*3600*1000) failed.push({id:o.id,error:e.message||'phone could not send this'})
      }
    }
    if(created) await flushDb() // durable before anything is reported
    const ackRows=[]
    const seenAck=new Set([...done,...failed.map(f=>f.id)])
    for(const m of db.messages){
      if(!m.web_outbox_id||m.web_acked||seenAck.has(m.web_outbox_id)) continue
      if(['sent','delivered','read'].includes(m.status)&&done.length<50){done.push(m.web_outbox_id);ackRows.push(m)}
      else if(m.status==='failed'&&failed.length<50){failed.push({id:m.web_outbox_id,error:m.error||'Message could not be sent'});ackRows.push(m)}
    }
    for(const a of db.actions){
      if(!a.web_outbox_id||a.web_acked||seenAck.has(a.web_outbox_id)) continue
      if(a.status==='done'&&done.length<50){done.push(a.web_outbox_id);ackRows.push(a)}
      else if(a.status==='failed'&&failed.length<50){failed.push({id:a.web_outbox_id,error:a.error||'WhatsApp refused this change'});ackRows.push(a)}
    }
    const cmdGroups={}
    for(const c of db.commands) if(c.web_outbox_id&&!c.web_acked&&!seenAck.has(c.web_outbox_id))
      (cmdGroups[c.web_outbox_id]=cmdGroups[c.web_outbox_id]||[]).push(c)
    for(const [oid,rows] of Object.entries(cmdGroups)){
      if(rows.every(c=>c.status==='done')&&done.length<50){done.push(Number(oid));ackRows.push(...rows)}
      else if(rows.every(c=>c.status==='done'||c.status==='failed')&&rows.some(c=>c.status==='failed')&&failed.length<50){
        failed.push({id:Number(oid),error:rows.find(c=>c.status==='failed')?.error||'Profile update failed'});ackRows.push(...rows)}
    }
    if(done.length||failed.length){ await flushDb(); await backupFetch(b,'/api/backup/outbox/done',{method:'POST',
      headers:{'content-type':'application/json'},body:JSON.stringify({ids:done,failed})})
      if(ackRows.length){ for(const r of ackRows) r.web_acked=1; await flushDb() } }
    webOutboxFails=0; webOutboxNextAt=0
  }catch(e){
    webOutboxFails++
    webOutboxNextAt=Date.now()+Math.min(5*60*1000,10000*2**Math.min(webOutboxFails,5))
    logOnce('web-outbox','web outbox poll failed: '+backupErrText(e)+
      ' (retry in '+Math.round((webOutboxNextAt-Date.now())/1000)+'s)')
  } finally{webOutboxBusy=false}
}
setInterval(pollWebOutbox,60000) // v1.64 CPU // v1.54 CPU


export function startLocalServer(port) {
  const server = http.createServer((req, res) => {
    const url0 = new URL(req.url, 'http://127.0.0.1')
    // Auth BEFORE buffering the body: unauthenticated callers must not
    // make the phone buffer up to ~26 MB per connection.
    if (!(req.method === 'GET' && (url0.pathname === '/' || url0.pathname === '/index.html'))) {
      const expected = url0.pathname.startsWith('/api/relay/') ? RELAY_KEY : APP_KEY
      const kb = Buffer.from(String(req.headers['x-api-key'] || '')), eb = Buffer.from(expected)
      if (kb.length !== eb.length || !crypto.timingSafeEqual(kb, eb)) {
        res.writeHead(401, { 'content-type': 'application/json' }); res.end(JSON.stringify({ error: 'unauthorized' }))
        req.destroy(); return
      }
    }
    if (Number(req.headers['content-length'] || 0) > MAX_MEDIA + 1024 * 1024) {
      res.writeHead(413, { 'content-type': 'application/json' }); res.end(JSON.stringify({ error: 'file too large (max 25 MB)' }))
      req.destroy(); return
    }
    const chunks = []
    let size = 0, tooBig = false
    req.on('data', (c) => { size += c.length
      if (size > MAX_MEDIA + 1024 * 1024) { if (!tooBig) { tooBig = true
        res.writeHead(413, { 'content-type': 'application/json' }); res.end(JSON.stringify({ error: 'file too large (max 25 MB)' })) }
        req.destroy(); return }
      chunks.push(c) })
    req.on('end', () => {
      if (tooBig) return
      handle(req, res, url0, Buffer.concat(chunks))
        .catch((e) => { console.log('local server error:', e.message)
          if (!res.headersSent) { res.writeHead(500, { 'content-type': 'application/json' }); res.end(JSON.stringify({ error: e.message })) } })
    })
  })
  server.requestTimeout = 120000
  server.maxConnections = 64
  // v1.44: default 5s keep-alive closed pooled sockets under the relay
  // and the Android UI (ECONNRESET). Hold them well past poll intervals.
  server.keepAliveTimeout = 75000
  server.headersTimeout = 80000
  return new Promise((resolve) => server.listen(port, '127.0.0.1', () => {
    console.log(`local server on 127.0.0.1:${port}, data=${DATA}`)
    resolve(server)
  }))
}
