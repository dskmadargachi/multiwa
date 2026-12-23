// Cloudflare Worker: control plane for multiple WhatsApp accounts.
// Serves the web panel at "/", the API for the panel + Android app (APP_KEY),
// and the API for the Baileys relay (RELAY_KEY). Bindings: DB (D1), MEDIA (KV, for images/files).
import panel from './panel.html'


// ---------- encryption at rest (AES-256-GCM) ----------
// ENC_KEY (secret, base64 of 32 bytes) encrypts message text, quoted text and stored files.
// Text is stored as "enc1:" + base64(iv + ciphertext). Anything without that prefix is treated as old plain text,
// so turning this on never breaks existing data; /api/admin/encrypt-old converts the old rows.
const PREFIX = 'enc1:'
const b64 = (u8) => { let s = ''; for (let i = 0; i < u8.length; i += 0x8000) s += String.fromCharCode(...u8.subarray(i, i + 0x8000)); return btoa(s) }
const unb64 = (s) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0))
let _key = null
async function getKey(env) {
  if (!env.ENC_KEY) return null
  if (!_key || _key.raw !== env.ENC_KEY) {
    const raw = unb64(env.ENC_KEY)
    if (raw.length !== 32) throw new Error('ENC_KEY must be 32 bytes, base64')
    _key = { raw: env.ENC_KEY, key: await crypto.subtle.importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']) }
  }
  return _key.key
}
async function encBytes(env, buf) {
  const k = await getKey(env)
  // Fail closed: never silently store plaintext when ENC_KEY is missing.
  if (!k) throw new Error('ENC_KEY is not set on the server: refusing to save unencrypted data')
  const iv = crypto.getRandomValues(new Uint8Array(12))
  const ct = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, k, buf))
  const out = new Uint8Array(4 + 12 + ct.length)
  out.set([0x45, 0x4e, 0x43, 0x31], 0); out.set(iv, 4); out.set(ct, 16)   // "ENC1" + iv + ciphertext
  return out.buffer
}
async function decBytes(env, buf) {
  const u = new Uint8Array(buf)
  if (!(u.length > 16 && u[0] === 0x45 && u[1] === 0x4e && u[2] === 0x43 && u[3] === 0x31)) return buf   // old, unencrypted file
  const k = await getKey(env)
  if (!k) throw new Error('file is encrypted but ENC_KEY is not set')
  return crypto.subtle.decrypt({ name: 'AES-GCM', iv: u.slice(4, 16) }, k, u.slice(16))
}
async function enc(env, text) {
  if (text == null || text === '') return text
  const k = await getKey(env)
  if (!k) throw new Error('ENC_KEY is not set on the server: refusing to save unencrypted data')
  const iv = crypto.getRandomValues(new Uint8Array(12))
  const ct = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, k, new TextEncoder().encode(String(text))))
  const out = new Uint8Array(12 + ct.length); out.set(iv, 0); out.set(ct, 12)
  return PREFIX + b64(out)
}
async function dec(env, text) {
  if (typeof text !== 'string' || !text.startsWith(PREFIX)) return text
  const k = await getKey(env)
  if (!k) return '[encrypted: ENC_KEY missing]'
  try {
    const u = unb64(text.slice(PREFIX.length))
    return new TextDecoder().decode(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: u.slice(0, 12) }, k, u.slice(12)))
  } catch { return '[could not decrypt]' }
}
async function decRows(env, rows) {
  for (const r of rows) {
    if ('body' in r) r.body = await dec(env, r.body)
    if ('reply_text' in r) r.reply_text = await dec(env, r.reply_text)
  }
  return rows
}

const json = (o, s = 200) =>
  new Response(JSON.stringify(o), { status: s, headers: { 'content-type': 'application/json', 'x-content-type-options': 'nosniff', 'cache-control': 'no-store' } })
// Payload caps: reject oversized JSON bodies before parsing them into
// memory (content-length first, then the actual text length).
async function readJson(req, maxBytes) {
  const declared = Number(req.headers.get('content-length')) || 0
  if (declared > maxBytes) { const e = new Error('payload too large'); e.status = 413; throw e }
  const text = await req.text()
  if (text.length > maxBytes) { const e = new Error('payload too large'); e.status = 413; throw e }
  if (!text) return {}
  try { return JSON.parse(text) } catch { return {} }
}
// LIMIT clamp: a negative limit means "no limit" in SQLite, so every
// caller-supplied limit is clamped into [1, max], never passed through raw.
const clampLimit = (v, def, max) => Math.max(1, Math.min(max, Math.floor(Number(v)) || def))
const clampAfter = (v) => Math.max(0, Math.floor(Number(v)) || 0)
// constant-time string compare for API keys (length leak only, as usual)
function timingSafeEqual(a, b) {
  const ea = new TextEncoder().encode(String(a))
  const eb = new TextEncoder().encode(String(b))
  if (ea.length !== eb.length) return false
  let diff = 0
  for (let i = 0; i < ea.length; i++) diff |= ea[i] ^ eb[i]
  return diff === 0
}
const LIVE_MS = 30000
const SPECIAL = { location: 'Location', contact: 'Contact', poll: 'Poll' }   // messages whose body is JSON, not text
const COMMANDS = ['group_create', 'group_info', 'group_add', 'group_remove', 'group_promote', 'group_demote', 'group_rename', 'group_leave', 'group_invite', 'block', 'unblock', 'profile_get', 'profile_name', 'profile_status', 'profile_picture', 'blocklist', 'community_list', 'channel_follow_invite', 'group_picture', 'privacy_get']
const DEFAULT_CC = '91'
// digits only; a bare 10-digit number gets the default country code so one person is always one chat
const norm = (s) => {
  s = String(s || '').trim()
  if (s.startsWith('g:')) return 'g:' + s.slice(2).replace(/[^0-9-]/g, '')   // group chat
  if (s === 'status') return 'status'                                         // status feed
  const n = s.replace(/\D/g, '')
  return n.length === 10 ? DEFAULT_CC + n : n
}
const MAX_MEDIA = 25 * 1024 * 1024 // KV value limit
// ---------- MultiWA Web scoped session (item: web/phone key separation) ----------
// The backup key is used ONCE at /api/web/login and exchanged for a
// short-lived random token; only its SHA-256 hash is stored. Web endpoints
// accept ONLY that token, so a leaked web token can never reach backup
// push/pull, session blobs or outbox acknowledgement (phone-only routes
// still require APP_KEY/MULTIWA_KEY). Login failures are rate-limited
// per IP with a growing lockout.
const WEB_TOKEN_TTL = 8 * 3600 * 1000
const sha256hex = async (text) => {
  const h = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(String(text)))
  return [...new Uint8Array(h)].map((x) => x.toString(16).padStart(2, '0')).join('')
}
const b64url = (u8) => b64(u8).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
async function ensureWebAuthTables(db) {
  await db.prepare(`CREATE TABLE IF NOT EXISTS web_sessions (
    token_hash TEXT PRIMARY KEY, expires_at INTEGER, created_at INTEGER)`).run()
  await db.prepare(`CREATE TABLE IF NOT EXISTS web_login_attempts (
    ip TEXT PRIMARY KEY, fails INTEGER DEFAULT 0, locked_until INTEGER DEFAULT 0, updated_at INTEGER)`).run()
}
let backupTablesReady = null
function ensureBackupTables(db) {
  // Was ~14 DDL statements on EVERY backup/web poll. Once per isolate.
  if (!backupTablesReady) backupTablesReady = ensureBackupTablesOnce(db)
    .catch((e) => { backupTablesReady = null; throw e })
  return backupTablesReady
}
async function ensureBackupTablesOnce(db) {
  await db.prepare(`CREATE TABLE IF NOT EXISTS backup_messages (
    seq INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT UNIQUE NOT NULL,
    account_name TEXT, direction TEXT, number TEXT, body TEXT, status TEXT,
    created_at INTEGER, updated_at INTEGER, media_key TEXT, media_type TEXT,
    media_name TEXT, media_mime TEXT, reply_text TEXT, reaction TEXT,
    my_reaction TEXT, edited INTEGER, deleted INTEGER, ptt INTEGER,
    view_once INTEGER, starred INTEGER, sender TEXT, sender_name TEXT, chat_name TEXT)`).run()
  await db.prepare(`CREATE TABLE IF NOT EXISTS backup_sessions (
    account_name TEXT PRIMARY KEY, blob TEXT NOT NULL, updated_at INTEGER)`).run()
  // v2 session store keyed by the stable per-account UUID: two accounts
  // may share a display name, and the legacy name-keyed table would let
  // one overwrite the other's login blob.
  await db.prepare(`CREATE TABLE IF NOT EXISTS backup_sessions_v2 (
    account_uid TEXT PRIMARY KEY, account_name TEXT, blob TEXT NOT NULL, updated_at INTEGER)`).run()
  await db.prepare(`CREATE TABLE IF NOT EXISTS web_outbox (
    id INTEGER PRIMARY KEY AUTOINCREMENT, account_name TEXT, number TEXT,
    body TEXT, status TEXT DEFAULT 'pending', created_at INTEGER, done_at INTEGER)`).run()
  await db.prepare(`CREATE TABLE IF NOT EXISTS web_meta (k TEXT PRIMARY KEY, v INTEGER)`).run()
  await db.prepare(`CREATE TABLE IF NOT EXISTS web_profiles (
    account_name TEXT, number TEXT, about TEXT, avatar_key TEXT, updated_at INTEGER,
    PRIMARY KEY(account_name, number))`).run()
  await db.prepare(`CREATE TABLE IF NOT EXISTS backup_tombstones (
    uid TEXT PRIMARY KEY, wa_id TEXT, account_uid TEXT, account_name TEXT, at INTEGER)`).run()
  for (const [t, c, d] of [['backup_messages','wa_id','TEXT'],['backup_messages','reply_wa_id','TEXT'],
    ['backup_messages','account_uid','TEXT'],['backup_messages','read_at','INTEGER'],
    ['backup_messages','poll_votes','TEXT'],['backup_messages','my_poll_vote','TEXT'],
    ['web_outbox','kind',"TEXT DEFAULT 'text'"],['web_outbox','payload','TEXT'],
    ['web_outbox','error','TEXT'],['web_outbox','account_uid','TEXT'],
    // claimed_at: outbox claim lease (phone poll claims rows atomically);
    // client_id: panel-generated idempotency key for web sends.
    ['web_outbox','claimed_at','INTEGER'],['web_outbox','client_id','TEXT'],
    ['web_outbox','retry_count','INTEGER DEFAULT 0'],
    ['web_profiles','account_uid','TEXT']])
    await db.prepare(`ALTER TABLE ${t} ADD COLUMN ${c} ${d}`).run().catch(() => {})
  // Indexes for the hot lookups (thread/state/search/tombstone/outbox
  // claim). IF NOT EXISTS + once per isolate, so this stays cheap.
  for (const sql of [
    `CREATE UNIQUE INDEX IF NOT EXISTS idx_web_outbox_client ON web_outbox(client_id) WHERE client_id IS NOT NULL`,
    `CREATE INDEX IF NOT EXISTS idx_web_outbox_status ON web_outbox(status, id)`,
    `CREATE INDEX IF NOT EXISTS idx_backup_msg_uid_num ON backup_messages(account_uid, number, seq)`,
    `CREATE INDEX IF NOT EXISTS idx_backup_msg_name_num ON backup_messages(account_name, number, seq)`,
    `CREATE INDEX IF NOT EXISTS idx_backup_msg_uid_wa ON backup_messages(account_uid, wa_id)`,
    `CREATE INDEX IF NOT EXISTS idx_backup_msg_wa ON backup_messages(wa_id)`,
    `CREATE INDEX IF NOT EXISTS idx_backup_tomb_at ON backup_tombstones(at)`,
    `CREATE INDEX IF NOT EXISTS idx_web_profiles_uid ON web_profiles(account_uid, number)`,
  ]) await db.prepare(sql).run().catch(() => {})
}
// Best-effort unique index for relay dedup; fails silently if the legacy
// table already holds duplicates (the SELECT check still dedups) or the
// legacy tables do not exist yet on a fresh database.
let relayIndexReady = null
function ensureRelayIndex(db) {
  if (!relayIndexReady) relayIndexReady = (async () => {
    await db.prepare(`CREATE UNIQUE INDEX IF NOT EXISTS idx_messages_acc_wa ON messages(account_id, wa_id) WHERE wa_id IS NOT NULL AND wa_id != ''`).run().catch(() => {})
    await db.prepare(`CREATE INDEX IF NOT EXISTS idx_messages_acc_num ON messages(account_id, number, id)`).run().catch(() => {})
  })().catch(() => { relayIndexReady = null })
  return relayIndexReady
}
// Account identity: stable UUID when the phone provides one; legacy
// name-only rows still match by name (old backups keep restoring), but a
// row already stamped with a different UUID never matches by name alone.
const accMatch = (alias, uid, name) => uid
  ? { sql: `(${alias}.account_uid = ? OR ((${alias}.account_uid IS NULL OR ${alias}.account_uid = '') AND ${alias}.account_name = ?))`, params: [uid, name] }
  : { sql: `${alias}.account_name = ?`, params: [name] }
const cleanUid = (v) => /^[0-9a-f-]{36}$/i.test(String(v || '')) ? String(v) : ''
const MEDIA_TTL = 60 * 60 * 24 * 30 // files expire after 30 days
// Video seeking: media is encrypted in KV, so decrypt then slice.
// Returns 206 with Content-Range when the browser asks for a range.
function rangeResponse(req, plain, type) {
  const buf = new Uint8Array(plain)
  const headers = { 'content-type': type, 'cache-control': 'private, max-age=86400', 'accept-ranges': 'bytes', 'x-content-type-options': 'nosniff' }
  const m = /^bytes=(\d*)-(\d*)$/.exec(req.headers.get('range') || '')
  if (m && (m[1] !== '' || m[2] !== '')) {
    let start, end
    if (m[1] === '') { start = Math.max(0, buf.length - Number(m[2])); end = buf.length - 1 }
    else { start = Number(m[1]); end = m[2] === '' ? buf.length - 1 : Math.min(Number(m[2]), buf.length - 1) }
    if (start > end || start >= buf.length)
      return new Response(null, { status: 416, headers: { 'content-range': `bytes */${buf.length}` } })
    headers['content-range'] = `bytes ${start}-${end}/${buf.length}`
    headers['content-length'] = String(end - start + 1)
    return new Response(buf.slice(start, end + 1), { status: 206, headers })
  }
  headers['content-length'] = String(buf.length)
  return new Response(buf, { headers })
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url)
    const p = url.pathname
    const now = Date.now()

    if (req.method === 'GET' && (p === '/' || p === '/index.html')) {
      // CSP: the panel is one inline script/style file, so inline is
      // allowed, but nothing external may load and the page may only
      // talk back to this Worker (connect-src 'self') — an injected
      // script cannot exfiltrate the web token to another origin.
      return new Response(panel, { headers: {
        'content-type': 'text/html;charset=utf-8', 'cache-control': 'no-store',
        'content-security-policy': "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob:; connect-src 'self'; object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'",
        'x-content-type-options': 'nosniff', 'x-frame-options': 'DENY', 'referrer-policy': 'no-referrer',
      } })
    }

    const key = req.headers.get('x-api-key') || ''
    const db = env.DB
    // Web login: backup key in, short-lived scoped token out (see above).
    // Rate-limited per IP; the key itself is never stored by the panel.
    if (req.method === 'POST' && p === '/api/web/login') {
      try {
        await ensureWebAuthTables(db)
        const ip = req.headers.get('cf-connecting-ip') || (req.headers.get('x-forwarded-for') || '').split(',')[0].trim() || 'unknown'
        const att = await db.prepare('SELECT fails, locked_until FROM web_login_attempts WHERE ip = ?').bind(ip).first()
        if (att && att.locked_until > now)
          return json({ error: 'Too many wrong tries. Wait ' + Math.ceil((att.locked_until - now) / 60000) + ' minute(s), then try again.' }, 429)
        const bodyIn = await readJson(req, 4096)
        const given = String(bodyIn.key || '').slice(0, 512)
        const okKey = [env.APP_KEY, env.MULTIWA_KEY].some((expected) => expected && given && timingSafeEqual(given, expected))
        if (!okKey) {
          // Atomic increment: the old read-then-write let parallel
          // guesses all read the same fail count and bypass the lockout.
          // One upsert increments and computes the lock (5/10/20/40/60
          // minutes from the 5th fail) in SQL; the WHERE keeps an
          // already-locked row from being extended by racing requests.
          const row = await db.prepare(`INSERT INTO web_login_attempts (ip, fails, locked_until, updated_at) VALUES (?,1,0,?)
            ON CONFLICT(ip) DO UPDATE SET
              fails = web_login_attempts.fails + 1,
              locked_until = CASE WHEN web_login_attempts.fails + 1 >= 5
                THEN excluded.updated_at + MIN(60, 5 * (1 << MIN(web_login_attempts.fails + 1 - 5, 4))) * 60000
                ELSE 0 END,
              updated_at = excluded.updated_at
            WHERE web_login_attempts.locked_until <= excluded.updated_at
            RETURNING fails, locked_until`).bind(ip, now).first()
          if (!row || row.locked_until > now)
            return json({ error: 'Too many wrong tries. Wait a few minutes, then try again.' }, 429)
          return json({ error: 'unauthorized' }, 401)
        }
        await db.prepare('DELETE FROM web_login_attempts WHERE ip = ?').bind(ip).run()
        await db.prepare('DELETE FROM web_login_attempts WHERE updated_at < ?').bind(now - 7 * 24 * 3600 * 1000).run().catch(() => {})
        await db.prepare('DELETE FROM web_sessions WHERE expires_at < ?').bind(now).run()
        const token = b64url(crypto.getRandomValues(new Uint8Array(32)))
        await db.prepare('INSERT INTO web_sessions (token_hash, expires_at, created_at) VALUES (?,?,?)')
          .bind(await sha256hex(token), now + WEB_TOKEN_TTL, now).run()
        return json({ ok: true, token, expires_at: now + WEB_TOKEN_TTL })
      } catch (e) { return json({ error: e.message }, e.status || 500) }
    }
    // Auth scopes:
    //  /api/relay/*   RELAY_KEY only
    //  /api/web/*     scoped web token only (never the backup key)
    //  /api/backup/*  APP_KEY or MULTIWA_KEY (the phone; a web token is
    //                 rejected here, so it cannot push fake backup rows,
    //                 delete session blobs or ack the outbox)
    //  everything else APP_KEY (legacy panel/relay plane)
    if (p.startsWith('/api/web/')) {
      let ok = false
      if (key) {
        try {
          await ensureWebAuthTables(db)
          const row = await db.prepare('SELECT expires_at FROM web_sessions WHERE token_hash = ?')
            .bind(await sha256hex(key)).first()
          ok = !!row && row.expires_at > now
        } catch { ok = false }
      }
      if (!ok) return json({ error: 'unauthorized' }, 401)
    } else {
      const accepted = p.startsWith('/api/relay/')
        ? [env.RELAY_KEY]
        : p.startsWith('/api/backup/')
          ? [env.APP_KEY, env.MULTIWA_KEY]
          : [env.APP_KEY]
      if (!accepted.some((expected) => expected && timingSafeEqual(key, expected))) {
        return json({ error: 'unauthorized' }, 401)
      }
    }

    // ---------- media (KV) ----------
    // relay uploads raw bytes:  POST /api/relay/media?name=..&mime=..   -> { key }
    if (req.method === 'POST' && p === '/api/relay/media') {
      if (!(await getKey(env))) return json({ error: 'ENC_KEY is not set on the server: refusing to save unencrypted data' }, 503)
      if ((Number(req.headers.get('content-length')) || 0) > MAX_MEDIA) return json({ error: 'file too large (max 25 MB)' }, 413)
      const buf = await req.arrayBuffer()
      if (!buf.byteLength) return json({ error: 'empty' }, 400)
      if (buf.byteLength > MAX_MEDIA) return json({ error: 'file too large (max 25 MB)' }, 413)
      const mime = url.searchParams.get('mime') || 'application/octet-stream'
      const name = (url.searchParams.get('name') || 'file').slice(0, 120)
      const mkey = crypto.randomUUID()
      await env.MEDIA.put(mkey, await encBytes(env, buf), { expirationTtl: MEDIA_TTL, metadata: { mime, name } })
      return json({ ok: true, key: mkey })
    }
    // app/panel uploads raw bytes to send a file: POST /api/media?name=..&mime=..
    if (req.method === 'POST' && p === '/api/media') {
      if (!(await getKey(env))) return json({ error: 'ENC_KEY is not set on the server: refusing to save unencrypted data' }, 503)
      if ((Number(req.headers.get('content-length')) || 0) > MAX_MEDIA) return json({ error: 'file too large (max 25 MB)' }, 413)
      const buf = await req.arrayBuffer()
      if (!buf.byteLength) return json({ error: 'empty' }, 400)
      if (buf.byteLength > MAX_MEDIA) return json({ error: 'file too large (max 25 MB)' }, 413)
      const mime = url.searchParams.get('mime') || 'application/octet-stream'
      const name = (url.searchParams.get('name') || 'file').slice(0, 120)
      const mkey = crypto.randomUUID()
      await env.MEDIA.put(mkey, await encBytes(env, buf), { expirationTtl: MEDIA_TTL, metadata: { mime, name } })
      return json({ ok: true, key: mkey })
    }
    // download (APP_KEY via header, relay via RELAY_KEY): GET /api/media/<key>  or /api/relay/media/<key>
    const mm = p.match(/^\/api\/(?:relay\/)?media\/([0-9a-f-]{36})$/)
    if (req.method === 'GET' && mm) {
      const { value, metadata } = await env.MEDIA.getWithMetadata(mm[1], 'arrayBuffer')
      if (!value) return json({ error: 'expired or not found' }, 404)
      let plain
      try { plain = await decBytes(env, value) } catch { return json({ error: 'cannot decrypt this file (wrong or missing ENC_KEY)' }, 500) }
      return new Response(plain, {
        headers: {
          'content-type': metadata?.mime || 'application/octet-stream',
          'content-disposition': `inline; filename="${(metadata?.name || 'file').replace(/"/g, '')}"`,
          'cache-control': 'private, max-age=86400',
        },
      })
    }
    // ---------- MultiWA server backup media (APP_KEY, encrypted, no expiry) ----------
    if (req.method === 'POST' && p === '/api/backup/media') {
      if (!(await getKey(env))) return json({ error: 'ENC_KEY is not set on the server: refusing to save unencrypted data' }, 503)
      if ((Number(req.headers.get('content-length')) || 0) > MAX_MEDIA) return json({ error: 'file too large (max 25 MB)' }, 413)
      const buf = await req.arrayBuffer()
      if (!buf.byteLength) return json({ error: 'empty' }, 400)
      if (buf.byteLength > MAX_MEDIA) return json({ error: 'file too large (max 25 MB)' }, 413)
      const mime = url.searchParams.get('mime') || 'application/octet-stream'
      const name = (url.searchParams.get('name') || 'file').slice(0, 120)
      const mkey = crypto.randomUUID()
      await env.MEDIA.put('backup/' + mkey, await encBytes(env, buf), { metadata: { mime, name } })
      return json({ ok: true, key: mkey })
    }
    // Web panel uploads a file to send: stored like backup media so the
    // phone can fetch it via /api/backup/media/<key> when it polls outbox.
    if (req.method === 'POST' && p === '/api/web/upload') {
      if (!(await getKey(env))) return json({ error: 'ENC_KEY is not set on the server: refusing to save unencrypted data' }, 503)
      if ((Number(req.headers.get('content-length')) || 0) > MAX_MEDIA) return json({ error: 'file too large (max 25 MB)' }, 413)
      const buf = await req.arrayBuffer()
      if (!buf.byteLength) return json({ error: 'empty' }, 400)
      if (buf.byteLength > MAX_MEDIA) return json({ error: 'file too large (max 25 MB)' }, 413)
      const mime = url.searchParams.get('mime') || 'application/octet-stream'
      const name = (url.searchParams.get('name') || 'file').slice(0, 120)
      const mkey = crypto.randomUUID()
      await env.MEDIA.put('backup/' + mkey, await encBytes(env, buf), { metadata: { mime, name } })
      return json({ ok: true, key: mkey })
    }
    const bm = p.match(/^\/api\/backup\/media\/([0-9a-f-]{36})$/)
    if (req.method === 'GET' && bm) {
      const { value, metadata } = await env.MEDIA.getWithMetadata('backup/' + bm[1], 'arrayBuffer')
      if (!value) return json({ error: 'not found' }, 404)
      let plain
      try { plain = await decBytes(env, value) } catch { return json({ error: 'cannot decrypt this file (wrong or missing ENC_KEY)' }, 500) }
      return new Response(plain, { headers: { 'content-type': metadata?.mime || 'application/octet-stream', 'cache-control': 'private, no-store' } })
    }
    try {
      const maxBody = p === '/api/backup/session' ? 15 * 1024 * 1024
        : p === '/api/backup/push' ? 10 * 1024 * 1024 : 1024 * 1024
      const body = req.method === 'GET' || req.method === 'DELETE' ? {} : await readJson(req, maxBody)

      // ---------- panel / Android app ----------
      if (req.method === 'GET' && p === '/api/accounts') {
        const { results } = await db.prepare('SELECT id, name, status, qr, relay_seen FROM accounts ORDER BY id').all()
        return json({
          accounts: results.map((a) => {
            const state = a.relay_seen && now - a.relay_seen < LIVE_MS ? a.status : 'offline'
            return { id: a.id, name: a.name, state, qr: state === 'qr' ? a.qr : null }
          }),
        })
      }

      if (req.method === 'POST' && p === '/api/accounts') {
        const name = String(body.name || '').trim().slice(0, 40)
        if (!name) return json({ error: 'name required' }, 400)
        const r = await db.prepare('INSERT INTO accounts (name, created_at) VALUES (?, ?)').bind(name, now).run()
        return json({ ok: true, id: r.meta.last_row_id })
      }

      const m = p.match(/^\/api\/accounts\/(\d+)(\/command)?$/)
      if (m) {
        const id = Number(m[1])
        if (req.method === 'DELETE' && !m[2]) {
          await db.batch([
            db.prepare('DELETE FROM messages WHERE account_id = ?').bind(id),
            db.prepare('DELETE FROM avatars WHERE account_id = ?').bind(id),
            db.prepare('DELETE FROM actions WHERE account_id = ?').bind(id),
            db.prepare('DELETE FROM commands WHERE account_id = ?').bind(id),
            db.prepare('DELETE FROM presence WHERE account_id = ?').bind(id),
            db.prepare('DELETE FROM presence_watch WHERE account_id = ?').bind(id),
            db.prepare('DELETE FROM accounts WHERE id = ?').bind(id),
          ])
          return json({ ok: true })
        }
        if ((req.method === 'PATCH' || req.method === 'POST') && !m[2]) {  // POST too: Android's HttpURLConnection has no PATCH
          const nm = String(body.name || '').trim().slice(0, 40)
          if (!nm) return json({ error: 'name required' }, 400)
          await db.prepare('UPDATE accounts SET name = ? WHERE id = ?').bind(nm, id).run()
          return json({ ok: true })
        }
        if (req.method === 'POST' && m[2]) {
          if (!['logout', 'restart'].includes(body.command)) return json({ error: 'bad command' }, 400)
          await db.prepare('UPDATE accounts SET command = ? WHERE id = ?').bind(body.command, id).run()
          return json({ ok: true })
        }
      }

      if (req.method === 'GET' && p === '/api/messages') {
        const limit = clampLimit(url.searchParams.get('limit'), 50, 200)
        const acc = Number(url.searchParams.get('account')) || 0
        const sql = 'SELECT id, account_id, direction, number, body, status, error, created_at, media_key, media_type, media_name, media_mime, reply_text, reaction, my_reaction, edited, deleted, ptt, sender, sender_name FROM messages'
        const { results } = acc
          ? await db.prepare(sql + ' WHERE account_id = ? ORDER BY id DESC LIMIT ?').bind(acc, limit).all()
          : await db.prepare(sql + ' ORDER BY id DESC LIMIT ?').bind(limit).all()
        return json({ messages: await decRows(env, results) })
      }

      // ---------- conversations (one entry per number, per account) ----------
      if (req.method === 'GET' && p === '/api/conversations') {
        const acc = Number(url.searchParams.get('account')) || 0
        if (!acc) return json({ error: 'account required' }, 400)
        const { results } = await db.prepare(
          `SELECT m.number, m.body, m.direction, m.media_type, m.created_at AS ts,
                  (SELECT COUNT(*) FROM messages u WHERE u.account_id = m.account_id AND u.number = m.number
                     AND u.direction = 'in' AND u.read_at IS NULL) AS unread,
                  (SELECT a.media_key FROM avatars a WHERE a.account_id = m.account_id AND a.number = m.number) AS avatar,
                  (SELECT c.name FROM chat_meta c WHERE c.account_id = m.account_id AND c.number = m.number) AS name,
                  m.sender, m.sender_name, m.status
           FROM messages m
           WHERE m.account_id = ? AND m.id IN (SELECT MAX(id) FROM messages WHERE account_id = ? AND number != 'status' GROUP BY number)
           ORDER BY m.id DESC`
        ).bind(acc, acc).all()
        return json({ conversations: await decRows(env, results) })
      }

      if (req.method === 'GET' && p === '/api/thread') {
        const acc = Number(url.searchParams.get('account')) || 0
        const num = norm(url.searchParams.get('number'))
        const limit = clampLimit(url.searchParams.get('limit'), 100, 300)
        if (!acc || !num) return json({ error: 'account and number required' }, 400)
        const { results } = await db.prepare(
          'SELECT id, account_id, direction, number, body, status, error, created_at, media_key, media_type, media_name, media_mime, reply_text, reaction, my_reaction, edited, deleted, ptt, sender, sender_name FROM messages WHERE account_id = ? AND number = ? ORDER BY id DESC LIMIT ?'
        ).bind(acc, num, limit).all()
        const av = await db.prepare('SELECT media_key FROM avatars WHERE account_id = ? AND number = ?').bind(acc, num).first()
        const nm = await db.prepare('SELECT name FROM chat_meta WHERE account_id = ? AND number = ?').bind(acc, num).first()
        return json({ messages: await decRows(env, results), avatar: av?.media_key || null, name: nm?.name || null })
      }

      if (req.method === 'POST' && p === '/api/thread/read') {
        const num = norm(body.number)
        if (!num || !Number(body.account)) return json({ error: 'account and number required' }, 400)
        await db.prepare("UPDATE messages SET read_at = ? WHERE account_id = ? AND number = ? AND direction = 'in' AND read_at IS NULL")
          .bind(now, Number(body.account), num).run()
        return json({ ok: true })
      }

      // ---------- one-time conversion of data saved before ENC_KEY was set ----------
      // POST /api/admin/encrypt-old  {"files": false}  -> encrypts a batch of old messages, returns how many are left
      // POST /api/admin/encrypt-old  {"files": true, "cursor": "..."}  -> encrypts a batch of old files, returns the next cursor
      if (req.method === 'POST' && p === '/api/admin/encrypt-old') {
        if (!(await getKey(env))) return json({ error: 'set the ENC_KEY secret first' }, 400)
        if (body.files) {
          const page = await env.MEDIA.list({ cursor: body.cursor || undefined, limit: 50 })
          let done = 0, skipped = 0
          for (const k of page.keys) {
            const { value, metadata } = await env.MEDIA.getWithMetadata(k.name, 'arrayBuffer')
            if (!value) continue
            const u = new Uint8Array(value)
            if (u.length > 16 && u[0] === 0x45 && u[1] === 0x4e && u[2] === 0x43 && u[3] === 0x31) { skipped++; continue }
            await env.MEDIA.put(k.name, await encBytes(env, value), k.expiration ? { metadata, expiration: k.expiration } : { metadata })
            done++
          }
          return json({ ok: true, encrypted: done, already: skipped, cursor: page.list_complete ? null : page.cursor, finished: page.list_complete })
        }
        const { results: rows } = await db.prepare(
          "SELECT id, body, reply_text FROM messages WHERE (body IS NOT NULL AND body != '' AND body NOT LIKE 'enc1:%') OR (reply_text IS NOT NULL AND reply_text != '' AND reply_text NOT LIKE 'enc1:%') LIMIT 100"
        ).all()
        for (const r of rows) {
          await db.prepare('UPDATE messages SET body = ?, reply_text = ? WHERE id = ?')
            .bind(r.body && !r.body.startsWith(PREFIX) ? await enc(env, r.body) : r.body, r.reply_text && !r.reply_text.startsWith(PREFIX) ? await enc(env, r.reply_text) : r.reply_text, r.id).run()
        }
        const { results: act } = await db.prepare("SELECT id, text FROM actions WHERE kind = 'edit' AND text IS NOT NULL AND text != '' AND text NOT LIKE 'enc1:%' LIMIT 100").all()
        for (const a of act) await db.prepare('UPDATE actions SET text = ? WHERE id = ?').bind(await enc(env, a.text), a.id).run()
        const left = await db.prepare(
          "SELECT COUNT(*) AS c FROM messages WHERE (body IS NOT NULL AND body != '' AND body NOT LIKE 'enc1:%') OR (reply_text IS NOT NULL AND reply_text != '' AND reply_text NOT LIKE 'enc1:%')"
        ).first()
        return json({ ok: true, converted: rows.length, left: left.c })
      }

      // ---------- chat tools: delete chat / delete one message ----------
      if (req.method === 'POST' && p === '/api/thread/delete') {
        const num = norm(body.number), acc = Number(body.account)
        if (!num || !acc) return json({ error: 'account and number required' }, 400)
        const { results: files } = await db.prepare(
          'SELECT media_key FROM messages WHERE account_id = ? AND number = ? AND media_key IS NOT NULL').bind(acc, num).all()
        for (const f of files) await env.MEDIA.delete(f.media_key).catch(() => {})
        await db.batch([
          db.prepare('DELETE FROM messages WHERE account_id = ? AND number = ?').bind(acc, num),
          db.prepare('DELETE FROM actions WHERE account_id = ? AND number = ?').bind(acc, num),
          db.prepare('DELETE FROM presence WHERE account_id = ? AND number = ?').bind(acc, num),
          db.prepare('DELETE FROM presence_watch WHERE account_id = ? AND number = ?').bind(acc, num),
        ])
        return json({ ok: true, deleted: files.length })
      }

      // ---------- actions on a message: react, edit, delete for everyone ----------
      if (req.method === 'POST' && p === '/api/messages/react') {
        const m = await db.prepare('SELECT id, account_id, number, wa_id FROM messages WHERE id = ?').bind(Number(body.id)).first()
        if (!m) return json({ error: 'message not found' }, 404)
        const emoji = String(body.emoji || '').slice(0, 8)           // empty string removes our reaction
        await db.batch([
          db.prepare('UPDATE messages SET my_reaction = ? WHERE id = ?').bind(emoji || null, m.id),
          db.prepare("INSERT INTO actions (account_id, number, kind, target_id, text, created_at) VALUES (?, ?, 'react', ?, ?, ?)").bind(m.account_id, m.number, m.id, emoji, now),
        ])
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/messages/edit') {
        const m = await db.prepare("SELECT id, account_id, number, created_at, media_key, direction, status FROM messages WHERE id = ?").bind(Number(body.id)).first()
        const text = String(body.text || '').trim()
        if (!m || m.direction !== 'out') return json({ error: 'only your own messages can be edited' }, 400)
        if (m.status === 'pending' || m.status === 'sending' || m.status === 'failed') return json({ error: 'message is not sent yet' }, 400)
        if (!text || text.length > 16384) return json({ error: 'Message too long (max 16384 characters)' }, 400)
        if (now - m.created_at > 14 * 60 * 1000) return json({ error: 'WhatsApp only allows editing for 15 minutes' }, 400)
        await db.batch([
          db.prepare('UPDATE messages SET body = ?, edited = 1 WHERE id = ?').bind(await enc(env, text), m.id),
          db.prepare("INSERT INTO actions (account_id, number, kind, target_id, text, created_at) VALUES (?, ?, 'edit', ?, ?, ?)").bind(m.account_id, m.number, m.id, await enc(env, text), now),
        ])
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/messages/revoke') {
        const m = await db.prepare("SELECT id, account_id, number, direction, status, media_key FROM messages WHERE id = ?").bind(Number(body.id)).first()
        if (!m || m.direction !== 'out') return json({ error: 'only your own messages can be deleted for everyone' }, 400)
        if (!['sent', 'delivered', 'read'].includes(m.status)) return json({ error: 'message is not sent yet' }, 400)
        if (m.media_key) await env.MEDIA.delete(m.media_key).catch(() => {})
        await db.batch([
          db.prepare("UPDATE messages SET deleted = 1, body = '', media_key = NULL, media_type = NULL, reply_text = NULL WHERE id = ?").bind(m.id),
          db.prepare("INSERT INTO actions (account_id, number, kind, target_id, created_at) VALUES (?, ?, 'revoke', ?, ?)").bind(m.account_id, m.number, m.id, now),
        ])
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/messages/delete') {
        const id = Number(body.id)
        if (!id) return json({ error: 'id required' }, 400)
        const m = await db.prepare('SELECT media_key FROM messages WHERE id = ?').bind(id).first()
        if (m?.media_key) await env.MEDIA.delete(m.media_key).catch(() => {})
        await db.prepare('DELETE FROM messages WHERE id = ?').bind(id).run()
        return json({ ok: true })
      }

      // ---------- online / typing (app polls this; it also asks the relay to watch the number) ----------
      if (req.method === 'GET' && p === '/api/presence') {
        const acc = Number(url.searchParams.get('account')) || 0
        const num = norm(url.searchParams.get('number'))
        if (!acc || !num) return json({ error: 'account and number required' }, 400)
        await db.prepare('INSERT OR REPLACE INTO presence_watch (account_id, number, until) VALUES (?, ?, ?)').bind(acc, num, now + 90000).run()
        const r = await db.prepare('SELECT state, updated_at, last_seen FROM presence WHERE account_id = ? AND number = ?').bind(acc, num).first()
        let state = 'unknown'
        if (r) {
          const age = now - r.updated_at
          if (r.state === 'composing' || r.state === 'recording') state = age < 12000 ? r.state : 'available'
          else if (r.state === 'available' || r.state === 'paused') state = 'available'
          else if (r.state === 'unavailable') state = 'offline'
        }
        return json({ state, last_seen: r?.last_seen || null })
      }

      // ---------- groups and statuses (app side) ----------
      if (req.method === 'GET' && p === '/api/groups') {
        const acc = Number(url.searchParams.get('account')) || 0
        const { results } = await db.prepare("SELECT number, name FROM chat_meta WHERE account_id = ? AND number LIKE 'g:%' ORDER BY name").bind(acc).all()
        return json({ groups: results })
      }

      // statuses live for 24 hours: older ones are removed whenever the list is read
      if (req.method === 'GET' && p === '/api/statuses') {
        const acc = Number(url.searchParams.get('account')) || 0
        if (!acc) return json({ error: 'account required' }, 400)
        const { results: old } = await db.prepare("SELECT id, media_key FROM messages WHERE account_id = ? AND number = 'status' AND created_at < ? LIMIT 50")
          .bind(acc, now - 24 * 3600 * 1000).all()
        for (const o of old) if (o.media_key) await env.MEDIA.delete(o.media_key).catch(() => {})
        if (old.length) await db.prepare(`DELETE FROM messages WHERE id IN (${old.map(() => '?').join(',')})`).bind(...old.map((o) => o.id)).run()
        const { results } = await db.prepare(
          `SELECT m.id, m.direction, m.sender, m.sender_name, m.body, m.media_key, m.media_type, m.media_mime, m.media_name, m.status, m.error, m.created_at,
                  (SELECT c.name FROM chat_meta c WHERE c.account_id = m.account_id AND c.number = m.sender) AS name,
                  (SELECT a.media_key FROM avatars a WHERE a.account_id = m.account_id AND a.number = m.sender) AS avatar
           FROM messages m WHERE m.account_id = ? AND m.number = 'status' ORDER BY m.id`
        ).bind(acc).all()
        return json({ statuses: await decRows(env, results) })
      }

      // post a status: text (media_name holds the background colour) or a photo/video
      if (req.method === 'POST' && p === '/api/status/post') {
        const acc = await db.prepare('SELECT id FROM accounts WHERE id = ?').bind(Number(body.account)).first()
        if (!acc) return json({ error: 'unknown account' }, 400)
        const text = typeof body.text === 'string' ? body.text.slice(0, 700) : ''
        const mkey = body.media_key ? String(body.media_key) : null
        if (!mkey && !text.trim()) return json({ error: 'empty status' }, 400)
        let mtype = null, mname = null
        if (mkey) {
          if (!/^[0-9a-f-]{36}$/.test(mkey)) return json({ error: 'invalid media key' }, 400)
          const { value } = await env.MEDIA.getWithMetadata(mkey, 'arrayBuffer')
          if (!value) return json({ error: 'media expired or not found' }, 400)
          mtype = body.media_type === 'video' ? 'video' : 'image'
          mname = body.media_name ? String(body.media_name).slice(0, 120) : null
        } else {
          mname = /^#[0-9a-fA-F]{6}$/.test(body.bg || '') ? body.bg : '#075E54'
        }
        const r = await db.prepare(
          "INSERT INTO messages (account_id, direction, number, body, status, created_at, updated_at, media_key, media_type, media_name, media_mime) VALUES (?, 'out', 'status', ?, 'pending', ?, ?, ?, ?, ?, ?)"
        ).bind(acc.id, await enc(env, text), now, now, mkey, mtype, mname, body.media_mime ? String(body.media_mime).slice(0, 100) : null).run()
        return json({ ok: true, id: r.meta.last_row_id })
      }

      // ---------- location / contact card / poll ----------
      // body is JSON (encrypted like any text): location {lat,lng,name}, contact {name,vcard}, poll {q,options[],multi}
      if (req.method === 'POST' && p === '/api/messages/special') {
        const n = norm(body.number)
        const kind = String(body.kind || '')
        if (!SPECIAL[kind]) return json({ error: 'unknown message kind' }, 400)
        if (n === 'status' || !(n.startsWith('g:') ? n.length >= 8 && n.length <= 40 : n.length >= 10 && n.length <= 15)) return json({ error: 'invalid number' }, 400)
        const acc = await db.prepare('SELECT id FROM accounts WHERE id = ?').bind(Number(body.account)).first()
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
        const r = await db.prepare(
          "INSERT INTO messages (account_id, direction, number, body, status, created_at, updated_at, media_type) VALUES (?, 'out', ?, ?, 'pending', ?, ?, ?)"
        ).bind(acc.id, n, await enc(env, JSON.stringify(data)), now, now, kind).run()
        return json({ ok: true, id: r.meta.last_row_id })
      }

      // ---------- one-off commands for the relay: groups, block, profile ----------
      if (req.method === 'POST' && p === '/api/commands') {
        const kind = String(body.kind || '')
        if (!COMMANDS.includes(kind)) return json({ error: 'unknown command' }, 400)
        const acc = await db.prepare('SELECT id FROM accounts WHERE id = ?').bind(Number(body.account)).first()
        if (!acc) return json({ error: 'unknown account' }, 400)
        const payload = JSON.stringify(body.payload && typeof body.payload === 'object' ? body.payload : {})
        if (payload.length > 4000) return json({ error: 'payload too large' }, 400)
        await db.prepare('DELETE FROM commands WHERE created_at < ?').bind(now - 24 * 3600 * 1000).run()
        const r = await db.prepare("INSERT INTO commands (account_id, kind, payload, created_at) VALUES (?, ?, ?, ?)").bind(acc.id, kind, payload, now).run()
        return json({ ok: true, id: r.meta.last_row_id })
      }

      const cm = p.match(/^\/api\/commands\/(\d+)$/)
      if (req.method === 'GET' && cm) {
        const c = await db.prepare('SELECT id, account_id, kind, status, result, error, created_at FROM commands WHERE id = ?').bind(Number(cm[1])).first()
        if (!c) return json({ error: 'not found' }, 404)
        let result = null
        try { result = c.result ? JSON.parse(c.result) : null } catch { /* keep null */ }
        if (c.status === 'sending' && now - c.created_at > 90000) {
          await db.prepare("UPDATE commands SET status = 'failed', error = 'The relay did not answer (is it running?)' WHERE id = ? AND status = 'sending'").bind(c.id).run()
          c.status = 'failed'; c.error = 'The relay did not answer (is it running?)'
        }
        if (c.status === 'pending' && now - c.created_at > 90000) {
          await db.prepare("UPDATE commands SET status = 'failed', error = 'The account is offline' WHERE id = ? AND status = 'pending'").bind(c.id).run()
          c.status = 'failed'; c.error = 'The account is offline'
        }
        // show names next to the numbers of group members
        if (c.kind === 'group_info' && result?.participants) {
          for (const pt of result.participants) {
            const nm = await db.prepare(
              "SELECT COALESCE((SELECT name FROM chat_meta WHERE account_id = ? AND number = ?), (SELECT sender_name FROM messages WHERE account_id = ? AND sender = ? AND sender_name IS NOT NULL ORDER BY id DESC LIMIT 1)) AS n"
            ).bind(c.account_id, pt.number, c.account_id, pt.number).first()
            if (nm?.n) pt.name = nm.n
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
        if (msg.length > 16384) return json({ error: 'Message too long (max 16384 characters)' }, 400)
        if (!mkey && !msg.trim()) return json({ error: 'invalid message' }, 400)
        const acc = await db.prepare('SELECT id FROM accounts WHERE id = ?').bind(Number(body.account)).first()
        if (!acc) return json({ error: 'unknown account' }, 400)
        if (mkey) {
          if (!/^[0-9a-f-]{36}$/.test(mkey)) return json({ error: 'invalid media key' }, 400)
          const { value } = await env.MEDIA.getWithMetadata(mkey, 'arrayBuffer')
          if (!value) return json({ error: 'media expired or not found' }, 400)
        }
        let replyId = null, replyWa = null, replyText = null
        if (body.reply_id) {
          const rm = await db.prepare('SELECT id, wa_id, body, media_type FROM messages WHERE id = ? AND account_id = ? AND number = ?')
            .bind(Number(body.reply_id), acc.id, n).first()
          if (rm) { replyId = rm.id; replyWa = rm.wa_id; replyText = (SPECIAL[rm.media_type] || (await dec(env, rm.body)) || ({ image: 'Photo', video: 'Video', audio: 'Audio' }[rm.media_type] || 'File')).slice(0, 120) }
        }
        const mtype = mkey ? (['image', 'video', 'audio', 'document'].includes(body.media_type) ? body.media_type : 'document') : null
        const r = await db.prepare(
          "INSERT INTO messages (account_id, direction, number, body, status, created_at, updated_at, media_key, media_type, media_name, media_mime, reply_id, reply_wa_id, reply_text, ptt) VALUES (?, 'out', ?, ?, 'pending', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
        ).bind(acc.id, n, await enc(env, msg), now, now, mkey, mtype, body.media_name ? String(body.media_name).slice(0, 120) : null, body.media_mime ? String(body.media_mime).slice(0, 100) : null,
          replyId, replyWa, await enc(env, replyText), mtype === 'audio' && body.ptt ? 1 : 0).run()
        return json({ ok: true, id: r.meta.last_row_id })
      }

      // ---------- MultiWA server backup (optional, default off in the app) ----------
      // The phone pushes its messages here (text encrypted with ENC_KEY in
      // D1, media encrypted in KV) and pulls them back after a reinstall.
      // Additive only: its own table, existing routes/data untouched.
      if (p.startsWith('/api/backup/') || p.startsWith('/api/web/')) await ensureBackupTables(db)
      if (req.method === 'POST' && p === '/api/backup/push') {
        await db.prepare("INSERT INTO web_meta (k,v) VALUES ('phone_seen_at',?) ON CONFLICT(k) DO UPDATE SET v=excluded.v").bind(now).run().catch(()=>{})
        const list = Array.isArray(body.messages) ? body.messages.slice(0, 200) : []
        let saved = 0
        for (const m of list) {
          const uid = String(m.uid || '').slice(0, 120)
          if (!uid || !m.number) continue
          // Clamp future timestamps (skewed phone clock must not make a
          // row permanently "newer" than every later legit update).
          const createdAt = Math.min(Number(m.created_at) || now, now + 300000)
          const updatedAt = Math.min(Number(m.updated_at) || now, now + 300000)
          const waId = m.wa_id ? String(m.wa_id).slice(0, 80) : null
          const accUid = cleanUid(m.account_uid) || null
          const accName = String(m.account_name || '').slice(0, 40)
          // Stale/tombstone guards: a tombstoned message is never
          // resurrected by a later push, and an older updated_at never
          // overwrites a newer row (out-of-order/retried pushes).
          const applied = await db.prepare(`INSERT INTO backup_messages
            (uid, account_name, account_uid, direction, number, body, status, created_at, updated_at,
             media_key, media_type, media_name, media_mime, reply_text, reaction, my_reaction,
             edited, deleted, ptt, view_once, starred, sender, sender_name, chat_name, wa_id, reply_wa_id,
             read_at, poll_votes, my_poll_vote)
            SELECT ?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?
            WHERE NOT EXISTS (SELECT 1 FROM backup_tombstones t WHERE t.uid = ?
              OR (? IS NOT NULL AND t.wa_id = ? AND (t.account_uid = ? OR t.account_name = ?)))
            ON CONFLICT(uid) DO UPDATE SET body=excluded.body, status=excluded.status,
             seq=(SELECT COALESCE(MAX(seq),0)+1 FROM backup_messages),
             account_name=excluded.account_name,
             account_uid=COALESCE(NULLIF(excluded.account_uid,''), backup_messages.account_uid),
             updated_at=excluded.updated_at, media_key=excluded.media_key, reply_text=excluded.reply_text,
             reaction=excluded.reaction, my_reaction=excluded.my_reaction, edited=excluded.edited,
             deleted=excluded.deleted, starred=excluded.starred, chat_name=excluded.chat_name,
             wa_id=excluded.wa_id, reply_wa_id=excluded.reply_wa_id,
             read_at=excluded.read_at, poll_votes=excluded.poll_votes, my_poll_vote=excluded.my_poll_vote
            WHERE excluded.updated_at >= COALESCE(backup_messages.updated_at, 0)
            RETURNING uid`)
            .bind(uid, accName, accUid, m.direction === 'out' ? 'out' : 'in',
              String(m.number).slice(0, 40), await enc(env, String(m.body || '').slice(0, 16384)),
              String(m.status || '').slice(0, 20), createdAt, updatedAt,
              m.media_key ? String(m.media_key).slice(0, 60) : null,
              m.media_type ? String(m.media_type).slice(0, 20) : null,
              m.media_name ? String(m.media_name).slice(0, 120) : null,
              m.media_mime ? String(m.media_mime).slice(0, 100) : null,
              m.reply_text ? await enc(env, String(m.reply_text).slice(0, 500)) : null,
              m.reaction ? String(m.reaction).slice(0, 8) : null,
              m.my_reaction ? String(m.my_reaction).slice(0, 8) : null,
              m.edited ? 1 : 0, m.deleted ? 1 : 0, m.ptt ? 1 : 0, m.view_once ? 1 : 0, m.starred ? 1 : 0,
              m.sender ? String(m.sender).slice(0, 20) : null,
              m.sender_name ? String(m.sender_name).slice(0, 60) : null,
              m.chat_name ? String(m.chat_name).slice(0, 80) : null,
              waId,
              m.reply_wa_id ? String(m.reply_wa_id).slice(0, 80) : null,
              Number(m.read_at) || null,
              m.poll_votes ? JSON.stringify(m.poll_votes).slice(0, 4000) : null,
              m.my_poll_vote ? JSON.stringify(m.my_poll_vote).slice(0, 1000) : null,
              uid, waId, waId, accUid, accName).first()
          if (applied) saved++
        }
        for (const t of (Array.isArray(body.tombstones) ? body.tombstones.slice(0, 500) : [])) {
          const tuid = String(t.uid || '').slice(0, 120); if (!tuid) continue
          // Clamp `at` to now: a future tombstone would move the pull
          // cursor past real later tombstones and hide them forever.
          // A stale re-push never moves an existing tombstone backwards.
          await db.prepare(`INSERT INTO backup_tombstones (uid, wa_id, account_uid, account_name, at) VALUES (?,?,?,?,?)
            ON CONFLICT(uid) DO UPDATE SET wa_id=excluded.wa_id, account_uid=excluded.account_uid,
              account_name=excluded.account_name, at=excluded.at
            WHERE excluded.at >= COALESCE(backup_tombstones.at, 0)`)
            .bind(tuid, t.wa_id ? String(t.wa_id).slice(0, 80) : null, cleanUid(t.account_uid) || null,
              String(t.account_name || '').slice(0, 40), Math.min(Number(t.at) || now, now)).run()
          await db.prepare('DELETE FROM backup_messages WHERE uid = ?').bind(tuid).run()
          if (t.wa_id) await db.prepare('DELETE FROM backup_messages WHERE wa_id = ? AND (account_uid = ? OR account_name = ?)')
            .bind(String(t.wa_id).slice(0, 80), cleanUid(t.account_uid), String(t.account_name || '')).run()
        }
        for (const pr of (Array.isArray(body.profiles) ? body.profiles.slice(0, 200) : [])) {
          const num = norm(pr.number); if (!pr.account_name || !num || num === 'status') continue
          await db.prepare(`INSERT INTO web_profiles (account_name,account_uid,number,about,avatar_key,updated_at)
            VALUES (?,?,?,?,?,?) ON CONFLICT(account_name,number) DO UPDATE SET
            account_uid=COALESCE(NULLIF(excluded.account_uid,''), web_profiles.account_uid),
            about=excluded.about, avatar_key=excluded.avatar_key, updated_at=excluded.updated_at`)
            .bind(String(pr.account_name).slice(0,40), cleanUid(pr.account_uid) || null, num,
              pr.about ? await enc(env, String(pr.about).slice(0,300)) : null,
              pr.avatar_key && /^[0-9a-f-]{36}$/.test(pr.avatar_key) ? pr.avatar_key : null, now).run()
        }
        return json({ ok: true, saved })
      }
      if (req.method === 'GET' && p === '/api/backup/pull') {
        const after = clampAfter(url.searchParams.get('after'))
        const limit = clampLimit(url.searchParams.get('limit'), 200, 500)
        const { results } = await db.prepare(
          'SELECT * FROM backup_messages WHERE seq > ? ORDER BY seq LIMIT ?').bind(after, limit).all()
        for (const r of results) { r.body = await dec(env, r.body); r.reply_text = await dec(env, r.reply_text) }
        const tombAfter = clampAfter(url.searchParams.get('tomb_after'))
        const { results: tombs } = await db.prepare(
          'SELECT uid, wa_id, account_uid, at FROM backup_tombstones WHERE at > ? ORDER BY at, uid LIMIT 500').bind(tombAfter).all()
        return json({ messages: results, tombstones: tombs,
          // Full page: step the cursor back 1ms so same-`at` tombstones
          // past the LIMIT are re-read next pull (phone dedups by uid)
          // instead of being skipped forever.
          last_tomb_at: tombs.length >= 500 ? tombs[tombs.length - 1].at - 1
            : tombs.length ? tombs[tombs.length - 1].at : tombAfter,
          last_seq: results.length ? results[results.length - 1].seq : after })
      }

      // ---------- MultiWA account session backup ----------
      // Opaque ciphertext only: the phone encrypts its Baileys auth state
      // with a key derived from the owner's backup key before upload, so
      // this Worker (and ENC_KEY) cannot decrypt it. APP_KEY auth above
      // applies to every route here. One blob per account name.
      if (req.method === 'POST' && p === '/api/backup/session') {
        const name = String(body.account_name || '').slice(0, 40)
        const auid = cleanUid(body.account_uid)
        const blob = typeof body.blob === 'string' ? body.blob : ''
        if (!name || !blob) return json({ error: 'account_name and blob required' }, 400)
        if (blob.length > 14 * 1024 * 1024) return json({ error: 'session backup too large' }, 413)
        if (auid) {
          await db.prepare(`INSERT INTO backup_sessions_v2 (account_uid, account_name, blob, updated_at) VALUES (?,?,?,?)
            ON CONFLICT(account_uid) DO UPDATE SET account_name=excluded.account_name, blob=excluded.blob, updated_at=excluded.updated_at`)
            .bind(auid, name, blob, now).run()
          // The legacy name-keyed copy for this account is now stale and
          // could resurrect an old session on restore: remove it. (If a
          // second same-name account still uses the legacy row, its next
          // push re-creates it; new phones always push with a UUID.)
          await db.prepare('DELETE FROM backup_sessions WHERE account_name = ?').bind(name).run()
        } else {
          await db.prepare(`INSERT INTO backup_sessions (account_name, blob, updated_at) VALUES (?,?,?)
            ON CONFLICT(account_name) DO UPDATE SET blob=excluded.blob, updated_at=excluded.updated_at`)
            .bind(name, blob, now).run()
        }
        return json({ ok: true })
      }
      if (req.method === 'GET' && p === '/api/backup/sessions') {
        const { results: v2 } = await db.prepare(
          'SELECT account_uid, account_name, blob, updated_at FROM backup_sessions_v2 ORDER BY account_name').all()
        const { results: legacy } = await db.prepare(
          'SELECT account_name, blob, updated_at FROM backup_sessions ORDER BY account_name').all()
        const v2names = new Set(v2.map((r) => r.account_name))
        return json({ sessions: [...v2, ...legacy.filter((r) => !v2names.has(r.account_name))] })
      }
      if (req.method === 'DELETE' && p === '/api/backup/session') {
        const name = String(url.searchParams.get('account_name') || '').slice(0, 40)
        const auid = cleanUid(url.searchParams.get('account_uid'))
        if (!name && !auid) return json({ error: 'account_name required' }, 400)
        if (auid) await db.prepare('DELETE FROM backup_sessions_v2 WHERE account_uid = ?').bind(auid).run()
        if (name) await db.prepare('DELETE FROM backup_sessions WHERE account_name = ?').bind(name).run()
        return json({ ok: true })
      }

      // ---------- MultiWA Web (owner panel, same Stitch design) ----------
      // Web reads the phone-synced backup_messages (phone Baileys is the
      // only WhatsApp connection) and queues sends in web_outbox; the phone
      // polls /api/backup/outbox and sends through its own Baileys session.
      // Auth: scoped web token only (login exchanges the backup key once).
      // Revoke this web token server-side (panel logout used to only
      // forget it locally; a copied token stayed valid for 8 hours).
      if (req.method === 'POST' && p === '/api/web/logout') {
        await ensureWebAuthTables(db)
        await db.prepare('DELETE FROM web_sessions WHERE token_hash = ?')
          .bind(await sha256hex(key)).run()
        return json({ ok: true })
      }
      if (req.method === 'GET' && p === '/api/web/state') {
        // A queued item the phone never picked up in 7 days is failed,
        // not pending forever (wrong account / phone gone).
        await db.prepare("UPDATE web_outbox SET status='failed', done_at=?, error='Phone did not pick this up in 7 days' WHERE status IN ('pending','sending') AND created_at < ?")
          .bind(now, now - 7 * 24 * 3600 * 1000).run()
        const { results: v2 } = await db.prepare('SELECT account_uid, account_name, updated_at FROM backup_sessions_v2 ORDER BY account_name').all()
        const { results: legacy } = await db.prepare('SELECT account_name, updated_at FROM backup_sessions ORDER BY account_name').all()
        const { results: accs } = await db.prepare(
          "SELECT DISTINCT account_name, account_uid FROM backup_messages WHERE account_name IS NOT NULL AND account_name != ''").all()
        // Identity list: UUID accounts first, then legacy name-only ones.
        const idents = []
        const seenUid = new Set(), seenName = new Set()
        for (const r of [...v2, ...accs]) {
          const uid = cleanUid(r.account_uid)
          if (uid && !seenUid.has(uid)) { seenUid.add(uid); idents.push({ name: r.account_name, uid }) }
        }
        for (const r of [...legacy, ...accs]) {
          if (!r.account_name || seenName.has(r.account_name)) continue
          if (idents.some((i) => i.name === r.account_name)) continue
          seenName.add(r.account_name); idents.push({ name: r.account_name, uid: '' })
        }
        const accounts = []
        for (const ident of idents) {
          const m1 = accMatch('backup_messages', ident.uid, ident.name)
          const { results: convs } = await db.prepare(
            `SELECT number, body, direction, media_type, chat_name, sender_name, status, created_at AS ts,
             (SELECT avatar_key FROM web_profiles wp WHERE wp.number=backup_messages.number
                AND (wp.account_uid = ? OR ((wp.account_uid IS NULL OR wp.account_uid='') AND wp.account_name = ?))) AS avatar_key
             FROM backup_messages WHERE ${m1.sql} AND number!='status'
             AND seq IN (SELECT MAX(seq) FROM backup_messages WHERE ${m1.sql} AND number!='status' GROUP BY number)
             ORDER BY seq DESC LIMIT 100`).bind(ident.uid || null, ident.name, ...m1.params, ...m1.params).all()
          for (const c of convs) c.body = await dec(env, c.body)
          const { results: unreadRows } = await db.prepare(
            `SELECT number, COUNT(*) AS n FROM backup_messages WHERE ${m1.sql}
             AND direction='in' AND number!='status' AND (read_at IS NULL OR read_at=0) GROUP BY number`)
            .bind(...m1.params).all()
          const unreadMap = {}
          for (const u of unreadRows) unreadMap[u.number] = u.n
          for (const c of convs) c.unread = unreadMap[c.number] || 0
          const { results: statuses } = await db.prepare(
            `SELECT seq AS id, direction, sender, sender_name, body, media_key, media_type, media_name, ptt, created_at,
             (SELECT avatar_key FROM web_profiles wp WHERE wp.number=backup_messages.sender
                AND (wp.account_uid = ? OR ((wp.account_uid IS NULL OR wp.account_uid='') AND wp.account_name = ?))) AS avatar_key
             FROM backup_messages WHERE ${m1.sql} AND number='status' AND created_at > ?
             ORDER BY created_at DESC LIMIT 100`).bind(ident.uid || null, ident.name, ...m1.params, now - 24*3600*1000).all()
          for (const st of statuses) st.body = await dec(env, st.body)
          const sess = v2.find(x=>x.account_uid===ident.uid) || legacy.find(x=>x.account_name===ident.name)
          accounts.push({ name: ident.name, uid: ident.uid, backup_at: sess?.updated_at || 0, conversations: convs, statuses })
        }
        const msg = await db.prepare('SELECT COUNT(*) AS n, MAX(updated_at) AS last_at FROM backup_messages').first()
        const out = await db.prepare("SELECT COUNT(*) AS n FROM web_outbox WHERE status IN ('pending','sending')").first()
        const { results: outboxRows } = await db.prepare(
          `SELECT id, account_name, account_uid, number, kind, status, error, created_at FROM web_outbox
           WHERE status IN ('pending','sending','failed') OR done_at > ? ORDER BY id DESC LIMIT 50`).bind(now - 24*3600*1000).all()
        const seen = await db.prepare("SELECT v FROM web_meta WHERE k='phone_seen_at'").first().catch(()=>null)
        return json({ ok:true, accounts, messages: msg?.n||0, last_sync_at: msg?.last_at||0,
          pending_sends: out?.n||0, phone_seen_at: seen?.v||0, outbox: outboxRows })
      }
      if (req.method === 'GET' && p === '/api/web/thread') {
        const acc = String(url.searchParams.get('account')||'').slice(0,40)
        const auid = cleanUid(url.searchParams.get('account_uid'))
        const num = norm(url.searchParams.get('number'))
        if ((!acc && !auid) || !num) return json({ error:'account and number required' },400)
        const m1 = accMatch('backup_messages', auid, acc)
        const before = clampAfter(url.searchParams.get('before'))
        const { results } = await db.prepare(
          `SELECT seq AS id, direction, number, body, status, created_at, media_key, media_type, media_name, media_mime, ptt,
                  reply_text, reaction, my_reaction, edited, deleted, view_once, starred, sender_name, sender, wa_id,
                  poll_votes, my_poll_vote
           FROM backup_messages WHERE ${m1.sql} AND number=? ${before ? 'AND created_at < ?' : ''}
           ORDER BY created_at DESC, seq DESC LIMIT 151`).bind(...m1.params, num, ...(before ? [before] : [])).all()
        const hasMore = results.length > 150
        if (hasMore) results.pop()
        for (const r of results) { r.body = await dec(env,r.body); r.reply_text = await dec(env,r.reply_text) }
        results.reverse()
        // Every queued kind is visible in the thread: text/media as the
        // message itself, react/edit/delete as a labelled queued action,
        // with failed + reason + retry/cancel when the phone refused it.
        const mq = accMatch('web_outbox', auid, acc)
        const { results: queued } = await db.prepare(
          `SELECT id, body, status, error, created_at, kind, payload FROM web_outbox
           WHERE ${mq.sql} AND number=? AND (status IN ('pending','sending','failed') OR done_at > ?)
           ORDER BY id`).bind(...mq.params, num, now - 15*60*1000).all()
        for (const q of queued) {
          const text = await dec(env, q.body)
          let pl = {}; try { pl = JSON.parse(await dec(env, q.payload) || '{}') } catch {}
          const kind = q.kind || 'text'
          // Identical text sent twice: hide only as many done outbox
          // copies as there are matching backup rows (count-based).
          if (kind === 'text' && q.status === 'done') {
            const matches = results.filter(m => m.direction==='out' && m.body===text && Math.abs((m.created_at||0)-q.created_at) < 15*60*1000).length
            const earlierDone = queued.filter(x => x.id < q.id && (x.kind||'text')==='text' && x.status==='done').length
            if (matches > earlierDone) continue
          }
          const label = kind === 'react' ? 'Reaction ' + (pl.emoji || '')
            : kind === 'edit' ? 'Edit: ' + text
            : kind === 'delete' ? 'Delete for everyone'
            : text
          results.push({ id:'web'+q.id, outbox_id:q.id, kind, direction:'out', number:num, body:label,
            status: (q.status==='pending'||q.status==='sending') ? 'queued — waiting for phone'
              : q.status==='failed' ? 'failed' + (q.error ? ': ' + q.error : '')
              : q.status==='cancelled' ? 'cancelled' : 'sent from web',
            outbox_status:q.status, error:q.error || null,
            created_at:q.created_at, media_key: pl.media_key || null, media_type: pl.media_type || null,
            media_name: pl.media_name || null, reply_text: pl.reply_text || null })
        }
        results.sort((a,b)=>(a.created_at||0)-(b.created_at||0))
        return json({ messages: results, has_more: hasMore })
      }
      // chat profile from backup data only (name/number/counts/avatar/about
      // synced by the phone; the panel must not invent the rest)
      if (req.method === 'GET' && p === '/api/web/profile') {
        const acc = String(url.searchParams.get('account')||'').slice(0,40)
        const auid = cleanUid(url.searchParams.get('account_uid'))
        const num = norm(url.searchParams.get('number'))
        if ((!acc && !auid) || !num) return json({ error:'account and number required' },400)
        const m1 = accMatch('backup_messages', auid, acc)
        const row = await db.prepare(
          `SELECT (SELECT chat_name FROM backup_messages WHERE account_name=backup_messages.account_name AND number=backup_messages.number AND chat_name IS NOT NULL AND chat_name!='' ORDER BY created_at DESC, seq DESC LIMIT 1) AS chat_name, COUNT(*) AS total,
                  SUM(CASE WHEN media_key IS NOT NULL THEN 1 ELSE 0 END) AS media,
                  SUM(CASE WHEN direction='in' THEN 1 ELSE 0 END) AS incoming,
                  MIN(created_at) AS first_at, MAX(created_at) AS last_at
           FROM backup_messages WHERE ${m1.sql} AND number=?`).bind(...m1.params,num).first()
        const { results: senders } = num.startsWith('g:')
          ? await db.prepare(
              `SELECT DISTINCT sender_name FROM backup_messages
               WHERE ${m1.sql} AND number=? AND sender_name IS NOT NULL AND sender_name!='' LIMIT 30`).bind(...m1.params,num).all()
          : { results: [] }
        const mp = accMatch('web_profiles', auid, acc)
        const prof = await db.prepare(`SELECT about, avatar_key FROM web_profiles WHERE ${mp.sql} AND number=?`)
          .bind(...mp.params,num).first().catch(()=>null)
        return json({ ok:true, account:acc, number:num, is_group:num.startsWith('g:'),
          about: prof?.about ? await dec(env, prof.about) : null, avatar_key: prof?.avatar_key || null,
          chat_name: row?.chat_name || null, total: row?.total || 0, media: row?.media || 0,
          incoming: row?.incoming || 0, first_at: row?.first_at || 0, last_at: row?.last_at || 0,
          participants: senders.map(s=>s.sender_name) })
      }
      // backup media for the web panel (scoped web token auth above)
      if (req.method === 'GET' && p === '/api/web/search') {
        const q = (url.searchParams.get('q') || '').trim().toLowerCase().slice(0, 200)
        if (!q) return json({ ok: true, results: [] })
        const { results } = await db.prepare(
          `SELECT account_name, account_uid, number, chat_name, body, created_at FROM backup_messages
           WHERE number != 'status' ORDER BY created_at DESC LIMIT 2000`).all()
        const hits = []
        for (const r of results) {
          const plain = await dec(env, r.body)
          if ((plain || '').toLowerCase().includes(q))
            hits.push({ account: r.account_name, account_uid: r.account_uid || '', number: r.number,
              chat_name: r.chat_name, body: plain, created_at: r.created_at })
          if (hits.length >= 50) break
        }
        return json({ ok: true, results: hits })
      }
      const wm = p.match(/^\/api\/web\/media\/([0-9a-f-]{36})$/)
      if (req.method === 'GET' && wm) {
        const { value, metadata } = await env.MEDIA.getWithMetadata('backup/' + wm[1], 'arrayBuffer')
        if (!value) return json({ error: 'not found' }, 404)
        let plain
        try { plain = await decBytes(env, value) } catch { return json({ error: 'cannot decrypt this file' }, 500) }
        return rangeResponse(req, plain, metadata?.mime || 'application/octet-stream')
      }
      if (req.method === 'POST' && (p === '/api/web/send' || p === '/api/web/action')) {
        const acc = String(body.account||'').slice(0,40)
        const auid = cleanUid(body.account_uid)
        const kind = p === '/api/web/send' ? 'text' : String(body.kind||'')
        const num = (kind === 'status' || kind === 'profile') ? 'status' : norm(body.number)
        const text = String(body.message ?? body.text ?? '').trim()
        if (text.length > 16384) return json({ error:'Message too long (max 16384 characters)' },400)
        const pl = (body.payload && typeof body.payload === 'object') ? body.payload : {}
        if ((!acc && !auid) || !num) return json({ error:'account and number required' },400)
        if (num !== 'status' && (num.startsWith('g:') ? num.length < 8 : num.length < 10 || num.length > 15)) return json({ error:'invalid number' },400)
        if (!['text','media','react','edit','delete','status','profile'].includes(kind)) return json({ error:'unknown action' },400)
        if (kind === 'text' && !text) return json({ error:'message required' },400)
        if (['react','edit','delete'].includes(kind) && !pl.wa_id) return json({ error:'message has no WhatsApp id yet' },400)
        if (kind === 'edit' && !text) return json({ error:'new text required' },400)
        if ((kind === 'media' || (kind === 'status' && pl.media_key)) && !/^[0-9a-f-]{36}$/.test(pl.media_key || '')) return json({ error:'media upload missing' },400)
        if (kind === 'profile' && !text && !pl.name && !pl.media_key) return json({ error:'profile name, about or photo required' },400)
        if (kind === 'status' && !text && !pl.media_key) return json({ error:'status text or photo/video required' },400)
        // Account must be one the phone actually backed up; an unknown
        // account used to sit pending forever and never fail.
        const known = auid
          ? (await db.prepare('SELECT account_uid FROM backup_sessions_v2 WHERE account_uid=?').bind(auid).first()
             || await db.prepare('SELECT account_uid FROM backup_messages WHERE account_uid=? LIMIT 1').bind(auid).first())
          : (await db.prepare('SELECT account_name FROM backup_sessions WHERE account_name=?').bind(acc).first()
             || await db.prepare('SELECT account_name FROM backup_messages WHERE account_name=? LIMIT 1').bind(acc).first())
        if (!known) return json({ error:'unknown account — open MultiWA on the phone and run Backup now first' },400)
        // Whitelisted, size-capped payload: the old spread stored any
        // arbitrary client object (unbounded) in the encrypted outbox.
        const payload = {}
        if (pl.wa_id) payload.wa_id = String(pl.wa_id).slice(0,80)
        if (pl.emoji) payload.emoji = String(pl.emoji).slice(0,8)
        if (pl.media_key && /^[0-9a-f-]{36}$/.test(pl.media_key)) payload.media_key = pl.media_key
        if (['image','video','audio','document'].includes(pl.media_type)) payload.media_type = pl.media_type
        if (pl.media_name) payload.media_name = String(pl.media_name).slice(0,120)
        if (pl.media_mime) payload.media_mime = String(pl.media_mime).slice(0,100)
        if (pl.reply_wa_id) payload.reply_wa_id = String(pl.reply_wa_id).slice(0,80)
        if (pl.reply_text) payload.reply_text = String(pl.reply_text).slice(0,500)
        if (pl.name) payload.name = String(pl.name).slice(0,40)
        if (/^#[0-9a-fA-F]{6}$/.test(pl.bg || '')) payload.bg = pl.bg
        if (pl.ptt) payload.ptt = 1
        if (pl.view_once) payload.view_once = 1
        // Idempotency: the panel sends a client_id per composed send and
        // reuses it on retry, so a double-click / lost response queues
        // exactly one outbox row. Old clients without one still work.
        const clientId = /^[A-Za-z0-9_-]{8,64}$/.test(String(body.client_id || '')) ? String(body.client_id) : null
        const inserted = await db.prepare(`INSERT INTO web_outbox (account_name,account_uid,number,body,status,created_at,kind,payload,client_id)
          VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT(client_id) WHERE client_id IS NOT NULL DO NOTHING RETURNING id`)
          .bind(acc,auid || null,num,await enc(env,text),'pending',now,kind,await enc(env,JSON.stringify(payload)),clientId).first()
        if (inserted) return json({ ok:true, id:inserted.id, note:'Queued. Your phone app sends it when online.' })
        const existing = await db.prepare('SELECT id FROM web_outbox WHERE client_id = ?').bind(clientId).first()
        return json({ ok:true, id:existing?.id || null, duplicate:true, note:'Already queued. Your phone app sends it when online.' })
      }
      const om = p.match(/^\/api\/web\/outbox\/(\d+)\/(retry|cancel)$/)
      if (req.method === 'POST' && om) {
        const id = Number(om[1])
        if (om[2] === 'retry')
          await db.prepare("UPDATE web_outbox SET status='pending', error=NULL, done_at=NULL, claimed_at=NULL, created_at=?, retry_count=COALESCE(retry_count,0)+1 WHERE id=? AND status IN ('failed','cancelled')").bind(now,id).run()
        else
          await db.prepare("UPDATE web_outbox SET status='cancelled', done_at=?, claimed_at=NULL WHERE id=? AND status IN ('pending','failed')").bind(now,id).run()
        return json({ ok:true })
      }
      if (req.method === 'GET' && p === '/api/backup/outbox') {
        await db.prepare("DELETE FROM web_outbox WHERE status IN ('done','cancelled') AND created_at < ?")
          .bind(now - 7 * 24 * 3600 * 1000).run().catch(() => {})
        await db.prepare("INSERT INTO web_meta (k,v) VALUES ('phone_seen_at',?) ON CONFLICT(k) DO UPDATE SET v=excluded.v").bind(now).run().catch(()=>{})
        // Claim, don't just read: two overlapping polls (phone restart,
        // second device) used to receive the same rows and send twice.
        // Rows are claimed atomically ('sending' + lease); a claim the
        // phone never acks returns to 'pending' after 5 minutes, and
        // the phone also dedups by web_outbox_id before sending.
        await db.prepare("UPDATE web_outbox SET status='pending', claimed_at=NULL WHERE status='sending' AND (claimed_at IS NULL OR claimed_at < ?)")
          .bind(now - 5 * 60 * 1000).run()
        const { results } = await db.prepare(
          `UPDATE web_outbox SET status='sending', claimed_at=?
           WHERE id IN (SELECT id FROM web_outbox WHERE status='pending' ORDER BY id LIMIT 20)
           RETURNING id,account_name,account_uid,number,body,created_at,kind,payload,retry_count`).bind(now).all()
        results.sort((a, b) => a.id - b.id)
        for (const r of results) { r.body = await dec(env,r.body); r.kind = r.kind || 'text'
          try { r.payload = JSON.parse(await dec(env,r.payload) || '{}') } catch { r.payload = {} } }
        return json({ outbox: results })
      }
      if (req.method === 'POST' && p === '/api/backup/outbox/done') {
        const ids = (Array.isArray(body.ids)?body.ids:[]).map(Number).filter(Boolean).slice(0,50)
        // 'done' from the phone is authoritative: it wins over a stale
        // claim's 'failed', but never resurrects a cancelled row.
        for (const id of ids) await db.prepare("UPDATE web_outbox SET status='done',done_at=?,error=NULL,claimed_at=NULL WHERE id=? AND status IN ('pending','sending','failed')").bind(now,id).run()
        const failed = (Array.isArray(body.failed)?body.failed:[]).slice(0,50)
        for (const f of failed) {
          const id = Number(f?.id); if (!id) continue
          await db.prepare("UPDATE web_outbox SET status='failed',done_at=?,error=?,claimed_at=NULL WHERE id=? AND status IN ('pending','sending')")
            .bind(now, String(f.error || 'phone could not send this').slice(0,300), id).run()
        }
        return json({ ok:true, done:ids.length, failed:failed.length })
      }

      if (req.method === 'POST' && p === '/api/backup/media-purge') {
        const keys = (Array.isArray(body.keys) ? body.keys : []).map(String)
          .filter((k) => /^[0-9a-f-]{36}$/.test(k)).slice(0, 100)
        let deleted = 0
        for (const k of keys) { try { await env.MEDIA.delete('backup/' + k); deleted++ } catch {} }
        return json({ ok: true, deleted })
      }
      if (req.method === 'POST' && p === '/api/backup/account-delete') {
        const auid = cleanUid(body.account_uid), name = String(body.account_name || '').slice(0, 40)
        if (!auid && !name) return json({ error: 'account required' }, 400)
        if (auid) {
          await db.batch([
            db.prepare('DELETE FROM backup_messages WHERE account_uid = ?').bind(auid),
            db.prepare('DELETE FROM web_profiles WHERE account_uid = ?').bind(auid),
            db.prepare('DELETE FROM backup_sessions_v2 WHERE account_uid = ?').bind(auid),
            db.prepare('DELETE FROM web_outbox WHERE account_uid = ?').bind(auid),
          ])
        }
        if (name) {
          await db.batch([
            db.prepare("DELETE FROM backup_messages WHERE account_name = ? AND (account_uid IS NULL OR account_uid = '')").bind(name),
            db.prepare("DELETE FROM web_profiles WHERE account_name = ? AND (account_uid IS NULL OR account_uid = '')").bind(name),
            db.prepare('DELETE FROM backup_sessions WHERE account_name = ?').bind(name),
          ])
        }
        return json({ ok: true })
      }
      // Backup status for the app Settings card: counts and times only,
      // never message/session content. Phone backup-key auth above.
      if (req.method === 'GET' && p === '/api/backup/status') {
        const { results: v2 } = await db.prepare(
          'SELECT account_uid, account_name, updated_at FROM backup_sessions_v2 ORDER BY account_name').all()
        const { results: legacy } = await db.prepare(
          'SELECT account_name, updated_at FROM backup_sessions ORDER BY account_name').all()
        const v2names = new Set(v2.map((r) => r.account_name))
        const sessions = [...v2, ...legacy.filter((r) => !v2names.has(r.account_name))]
        const msg = await db.prepare(
          `SELECT COUNT(*) AS n, SUM(CASE WHEN media_key IS NOT NULL THEN 1 ELSE 0 END) AS media,
                  MAX(updated_at) AS last_at FROM backup_messages`).first()
        return json({ ok: true, sessions,
          messages: msg?.n || 0, media: msg?.media || 0, last_message_at: msg?.last_at || 0 })
      }

      // ---------- Baileys relay ----------
      // One call per cycle: relay reports each running session's state,
      // gets back the account list (+ one-shot commands) and queued jobs.
      if (req.method === 'POST' && p === '/api/relay/sync') {
        await ensureRelayIndex(db)
        const rawStates = (body.states && typeof body.states === 'object') ? body.states : {}
        const states = {}
        for (const [k, v] of Object.entries(rawStates).slice(0, 50))
          states[k] = { status: String(v?.status || '').slice(0, 20), qr: v?.qr ? String(v.qr).slice(0, 4096) : null }
        const ids = Object.keys(states).map(Number).filter(Boolean)
        if (ids.length) {
          const ph0 = ids.map(() => '?').join(',')
          const { results: cur } = await db.prepare(`SELECT id, status, qr, relay_seen FROM accounts WHERE id IN (${ph0})`).bind(...ids).all()
          const curMap = new Map(cur.map((c) => [c.id, c]))
          const changed = ids.filter((id) => {
            const c = curMap.get(id)
            if (!c) return false
            return c.status !== states[id].status || (c.qr || null) !== (states[id].qr || null) || now - c.relay_seen > 15000
          })
          if (changed.length) {
            await db.batch(changed.map((id) =>
              db.prepare('UPDATE accounts SET status = ?, qr = ?, relay_seen = ? WHERE id = ?')
                .bind(states[id].status, states[id].qr || null, now, id)))
          }
        }

        const { results: accounts } = await db.prepare('SELECT id, name, command FROM accounts ORDER BY id').all()
        // One-shot account commands are claimed atomically: two relays
        // syncing at once must not both receive (and run) the command.
        for (const a of accounts) {
          if (!a.command) continue
          const claimed = await db.prepare('UPDATE accounts SET command = NULL WHERE id = ? AND command = ? RETURNING id')
            .bind(a.id, a.command).first()
          if (!claimed) a.command = null
        }

        await db.prepare(
          "UPDATE messages SET status = 'pending', updated_at = ? WHERE direction = 'out' AND status = 'sending' AND updated_at < ?"
        ).bind(now, now - 120000).run()

        const online = ids.filter((id) => states[id].status === 'online')
        let jobs = []
        if (online.length) {
          const ph = online.map(() => '?').join(',')
          const r = await db.prepare(
            `UPDATE messages SET status = 'sending', updated_at = ? WHERE id IN (
               SELECT id FROM messages WHERE direction = 'out' AND status = 'pending' AND account_id IN (${ph})
               ORDER BY id LIMIT 20) RETURNING id`
          ).bind(now, ...online).all()
          if (r.results.length) {
            const idl = r.results.map((x) => x.id)
            const res = await db.prepare(
              `SELECT id, account_id, number, body, media_key, media_type, media_name, media_mime, ptt, reply_wa_id, reply_text,
                      (SELECT q.direction FROM messages q WHERE q.wa_id = messages.reply_wa_id AND q.account_id = messages.account_id LIMIT 1) AS reply_dir,
                      (SELECT q.sender FROM messages q WHERE q.wa_id = messages.reply_wa_id AND q.account_id = messages.account_id LIMIT 1) AS reply_sender
               FROM messages WHERE id IN (${idl.map(() => '?').join(',')}) ORDER BY id`
            ).bind(...idl).all()
            jobs = await decRows(env, res.results)
            // a status is shown only to people we chat with: hand the relay that list
            for (const aid of new Set(jobs.filter((j) => j.number === 'status').map((j) => j.account_id))) {
              const { results: rc } = await db.prepare(
                "SELECT DISTINCT number FROM messages WHERE account_id = ? AND number != 'status' AND number NOT LIKE 'g:%' LIMIT 500").bind(aid).all()
              for (const j of jobs) if (j.number === 'status' && j.account_id === aid) j.recipients = rc.map((x) => x.number)
            }
          }
        }
        let actions = []
        if (online.length) {
          const ph2 = online.map(() => '?').join(',')
          await db.prepare("UPDATE actions SET status = 'pending' WHERE status = 'sending' AND created_at < ?").bind(now - 120000).run()
          const ar = await db.prepare(
            `UPDATE actions SET status = 'sending' WHERE id IN (SELECT id FROM actions WHERE status = 'pending' AND account_id IN (${ph2}) ORDER BY id LIMIT 20) RETURNING id`
          ).bind(...online).all()
          if (ar.results.length) {
            const il = ar.results.map((x) => x.id)
            actions = (await db.prepare(
              `SELECT a.id, a.account_id, a.number, a.kind, a.text, m.wa_id, m.direction, m.sender
               FROM actions a JOIN messages m ON m.id = a.target_id WHERE a.id IN (${il.map(() => '?').join(',')}) ORDER BY a.id`
            ).bind(...il).all()).results
            for (const a of actions) if (a.kind === 'edit') a.text = await dec(env, a.text)
          }
        }
        let commands = []
        if (online.length) {
          const phc = online.map(() => '?').join(',')
          await db.prepare("UPDATE commands SET status = 'failed', error = 'The relay did not answer' WHERE status = 'sending' AND created_at < ?").bind(now - 120000).run()
          const cr = await db.prepare(
            `UPDATE commands SET status = 'sending' WHERE id IN (SELECT id FROM commands WHERE status = 'pending' AND account_id IN (${phc}) ORDER BY id LIMIT 10) RETURNING id, account_id, kind, payload`
          ).bind(...online).all()
          commands = cr.results.map((c) => { let pl = {}; try { pl = JSON.parse(c.payload || '{}') } catch { } return { id: c.id, account_id: c.account_id, kind: c.kind, payload: pl } })
        }
        await db.prepare('DELETE FROM presence_watch WHERE until < ?').bind(now).run()
        const { results: watch } = await db.prepare('SELECT account_id, number FROM presence_watch').all()
        return json({ accounts, jobs, watch, actions, commands })
      }

      // numbers whose picture was never checked, or last checked more than 3 days ago
      if (req.method === 'POST' && p === '/api/relay/avatar-todo') {
        const { results } = await db.prepare(
          `SELECT x.account_id, x.number FROM (
             SELECT DISTINCT account_id, number FROM messages WHERE direction = 'in' AND number != 'status' AND number NOT LIKE 'g:%'
             UNION
             SELECT DISTINCT account_id, sender AS number FROM messages WHERE number = 'status' AND sender IS NOT NULL AND sender != ''
           ) x LEFT JOIN avatars a ON a.account_id = x.account_id AND a.number = x.number
           WHERE a.checked_at IS NULL OR a.checked_at < ? LIMIT 5`
        ).bind(now - 3 * 24 * 3600 * 1000).all()
        return json({ todo: results })
      }

      if (req.method === 'POST' && p === '/api/relay/avatar') {
        const num = String(body.number || '').replace(/\D/g, '')
        const accId = Number(body.account)
        if (!num || !accId) return json({ error: 'account and number required' }, 400)
        const mk = body.media_key ? String(body.media_key) : null
        if (mk && !/^[0-9a-f-]{36}$/.test(mk)) return json({ error: 'invalid media key' }, 400)
        const old = await db.prepare('SELECT media_key FROM avatars WHERE account_id = ? AND number = ?').bind(accId, num).first()
        await db.prepare('INSERT OR REPLACE INTO avatars (account_id, number, media_key, checked_at) VALUES (?, ?, ?, ?)')
          .bind(accId, num, mk, now).run()
        if (old?.media_key && old.media_key !== mk) await env.MEDIA.delete(old.media_key)
        return json({ ok: true })
      }

      // delivered / read ticks reported by WhatsApp
      if (req.method === 'POST' && p === '/api/relay/ack') {
        if (!['delivered', 'read'].includes(body.status) || !body.wa_id) return json({ error: 'bad ack' }, 400)
        const ok = body.status === 'read' ? "('sent','delivered')" : "('sent')"
        await db.prepare(`UPDATE messages SET status = ?, updated_at = ? WHERE account_id = ? AND wa_id = ? AND direction = 'out' AND status IN ${ok}`)
          .bind(body.status, now, Number(body.account), String(body.wa_id)).run()
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/relay/presence') {
        const num = norm(body.number)
        if (!num || !Number(body.account) || !body.state) return json({ error: 'bad presence' }, 400)
        const prev = await db.prepare('SELECT last_seen FROM presence WHERE account_id = ? AND number = ?').bind(Number(body.account), num).first()
        const st = String(body.state).slice(0, 20)
        const ls = body.last_seen ? Number(body.last_seen) * (Number(body.last_seen) < 1e11 ? 1000 : 1) : (st === 'unavailable' ? now : prev?.last_seen ?? null)
        await db.prepare('INSERT OR REPLACE INTO presence (account_id, number, state, updated_at, last_seen) VALUES (?, ?, ?, ?, ?)')
          .bind(Number(body.account), num, st, now, ls).run()
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/relay/status') {
        if (!['sent', 'failed'].includes(body.status)) return json({ error: 'bad status' }, 400)
        await db.prepare("UPDATE messages SET status = ?, error = ?, updated_at = ?, wa_id = COALESCE(?, wa_id) WHERE id = ? AND direction = 'out' AND status IN ('pending','sending','failed')")
          .bind(body.status, body.error ? String(body.error).slice(0, 300) : null, now, body.wa_id ? String(body.wa_id).slice(0, 80) : null, Number(body.id)).run()
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/relay/command-done') {
        await db.prepare("UPDATE commands SET status = ?, result = ?, error = ? WHERE id = ? AND status != 'done'")
          .bind(body.ok ? 'done' : 'failed', body.result ? JSON.stringify(body.result).slice(0, 60000) : null, body.error ? String(body.error).slice(0, 300) : null, Number(body.id)).run()
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/relay/action-done') {
        await db.prepare("UPDATE actions SET status = ?, error = ? WHERE id = ? AND status != 'done'")
          .bind(body.ok ? 'done' : 'failed', body.error ? String(body.error).slice(0, 300) : null, Number(body.id)).run()
        return json({ ok: true })
      }

      // the other person reacted / edited / deleted something
      if (req.method === 'POST' && p === '/api/relay/event') {
        const acc = Number(body.account), wa = String(body.wa_id || '')
        if (!acc || !wa) return json({ error: 'bad event' }, 400)
        if (body.kind === 'reaction') {
          await db.prepare('UPDATE messages SET reaction = ? WHERE account_id = ? AND wa_id = ?').bind(body.text ? String(body.text).slice(0, 8) : null, acc, wa).run()
        } else if (body.kind === 'edit') {
          await db.prepare('UPDATE messages SET body = ?, edited = 1 WHERE account_id = ? AND wa_id = ?').bind(await enc(env, String(body.text || '').slice(0, 16384)), acc, wa).run()
        } else if (body.kind === 'revoke') {
          const old = await db.prepare('SELECT media_key FROM messages WHERE account_id = ? AND wa_id = ?').bind(acc, wa).first()
          if (old?.media_key) await env.MEDIA.delete(old.media_key).catch(() => {})
          await db.prepare("UPDATE messages SET deleted = 1, body = '', media_key = NULL, media_type = NULL, reply_text = NULL WHERE account_id = ? AND wa_id = ?").bind(acc, wa).run()
        }
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/relay/incoming') {
        const raw = String(body.number || '')
        const inNum = raw === 'status' ? 'status' : raw.startsWith('g:') ? norm(raw) : raw.replace(/\D/g, '')
        if (!inNum) return json({ error: 'bad number' }, 400)
        const inAcc = await db.prepare('SELECT id FROM accounts WHERE id = ?').bind(Number(body.account)).first()
        if (!inAcc) return json({ error: 'unknown account' }, 400)
        const snd = body.sender ? String(body.sender).replace(/\D/g, '').slice(0, 20) : null
        const inWaId = body.wa_id ? String(body.wa_id).slice(0, 80) : null
        // Duplicate relay delivery (retry / reconnect replay) must not
        // insert the same WhatsApp message twice.
        await ensureRelayIndex(db)
        if (inWaId) {
          const dup = await db.prepare('SELECT id FROM messages WHERE account_id = ? AND wa_id = ? LIMIT 1')
            .bind(inAcc.id, inWaId).first()
          if (dup) return json({ ok: true, duplicate: true })
        }
        try {
          await db.prepare(
            "INSERT INTO messages (account_id, direction, number, body, status, created_at, updated_at, media_key, media_type, media_name, media_mime, wa_id, reply_wa_id, reply_text, ptt, sender, sender_name) VALUES (?, 'in', ?, ?, 'received', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
          ).bind(inAcc.id, inNum, await enc(env, String(body.body || '').slice(0, 16384)), now, now,
            body.media_key && /^[0-9a-f-]{36}$/.test(body.media_key) ? body.media_key : null,
            body.media_type ? String(body.media_type).slice(0, 20) : null,
            body.media_name ? String(body.media_name).slice(0, 120) : null,
            body.media_mime ? String(body.media_mime).slice(0, 100) : null,
            inWaId, body.reply_wa_id ? String(body.reply_wa_id).slice(0, 80) : null,
            body.reply_text ? await enc(env, String(body.reply_text).slice(0, 120)) : null, body.ptt ? 1 : 0,
            snd, body.sender_name ? String(body.sender_name).slice(0, 60) : null).run()
        } catch (e) {
          // Unique (account_id, wa_id) index caught a racing duplicate.
          if (inWaId && /unique|constraint/i.test(e.message || '')) return json({ ok: true, duplicate: true })
          throw e
        }
        if (inNum !== 'status' && body.chat_name) {   // contact name (DM) or group subject
          await db.prepare('INSERT OR REPLACE INTO chat_meta (account_id, number, name, updated_at) VALUES (?, ?, ?, ?)')
            .bind(inAcc.id, inNum, String(body.chat_name).slice(0, 80), now).run()
        }
        return json({ ok: true })
      }

      // the groups this account is in (so you can start a chat in a group before anyone wrote)
      if (req.method === 'POST' && p === '/api/relay/groups') {
        const accId = Number(body.account)
        if (!accId || !Array.isArray(body.groups)) return json({ error: 'bad groups' }, 400)
        for (const g of body.groups.slice(0, 300)) {
          const gid = norm('g:' + String(g.id || '').split('@')[0])
          if (gid.length < 8) continue
          await db.prepare('INSERT OR REPLACE INTO chat_meta (account_id, number, name, updated_at) VALUES (?, ?, ?, ?)')
            .bind(accId, gid, String(g.name || '').slice(0, 80), now).run()
        }
        return json({ ok: true })
      }
    } catch (e) {
      return json({ error: e.message }, e.status || 500)
    }
    return json({ error: 'not found' }, 404)
  },
}
