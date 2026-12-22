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
  if (!k) return buf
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
  if (!k) return text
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
  new Response(JSON.stringify(o), { status: s, headers: { 'content-type': 'application/json' } })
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
const COMMANDS = ['group_create', 'group_info', 'group_add', 'group_remove', 'group_promote', 'group_demote', 'group_rename', 'group_leave', 'group_invite', 'block', 'unblock', 'profile_get', 'profile_name', 'profile_status', 'profile_picture']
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
const MEDIA_TTL = 60 * 60 * 24 * 30 // files expire after 30 days

export default {
  async fetch(req, env) {
    const url = new URL(req.url)
    const p = url.pathname
    const now = Date.now()

    if (req.method === 'GET' && (p === '/' || p === '/index.html')) {
      return new Response(panel, { headers: { 'content-type': 'text/html;charset=utf-8', 'cache-control': 'no-store' } })
    }

    const key = req.headers.get('x-api-key') || ''
    // Backup endpoints also accept MULTIWA_KEY (a separate secret the owner
    // creates in the Cloudflare dashboard and pastes into MultiWA Settings),
    // so the legacy APP_KEY never has to be viewed or changed. Panel, relay
    // and legacy media still require their original keys only.
    const isBackup = p.startsWith('/api/backup/') || p.startsWith('/api/web/')
    const accepted = p.startsWith('/api/relay/')
      ? [env.RELAY_KEY]
      : isBackup
        ? [env.APP_KEY, env.MULTIWA_KEY]
        : [env.APP_KEY]
    if (!accepted.some((expected) => expected && timingSafeEqual(key, expected))) {
      return json({ error: 'unauthorized' }, 401)
    }

    const db = env.DB

    // ---------- media (KV) ----------
    // relay uploads raw bytes:  POST /api/relay/media?name=..&mime=..   -> { key }
    if (req.method === 'POST' && p === '/api/relay/media') {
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
      const body = req.method === 'GET' || req.method === 'DELETE' ? {} : await req.json().catch(() => ({}))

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
        const limit = Math.min(Number(url.searchParams.get('limit')) || 50, 200)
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
        const limit = Math.min(Number(url.searchParams.get('limit')) || 100, 300)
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
        if (!text || text.length > 4000) return json({ error: 'invalid text' }, 400)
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
        if (msg.length > 4000) return json({ error: 'invalid message' }, 400)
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
      if (p === '/api/backup/push' || p === '/api/backup/pull') {
        await db.prepare(`CREATE TABLE IF NOT EXISTS backup_messages (
          seq INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT UNIQUE NOT NULL,
          account_name TEXT, direction TEXT, number TEXT, body TEXT, status TEXT,
          created_at INTEGER, updated_at INTEGER, media_key TEXT, media_type TEXT,
          media_name TEXT, media_mime TEXT, reply_text TEXT, reaction TEXT,
          my_reaction TEXT, edited INTEGER, deleted INTEGER, ptt INTEGER,
          view_once INTEGER, starred INTEGER, sender TEXT, sender_name TEXT, chat_name TEXT)`).run()
      }
      if (req.method === 'POST' && p === '/api/backup/push') {
        await db.prepare(`CREATE TABLE IF NOT EXISTS web_meta (k TEXT PRIMARY KEY, v INTEGER)`).run()
        await db.prepare(`CREATE TABLE IF NOT EXISTS web_profiles (
          account_name TEXT, number TEXT, about TEXT, avatar_key TEXT, updated_at INTEGER,
          PRIMARY KEY(account_name, number))`).run()
        for (const c of ['wa_id','reply_wa_id'])
          await db.prepare(`ALTER TABLE backup_messages ADD COLUMN ${c} TEXT`).run().catch(()=>{})
        await db.prepare("INSERT INTO web_meta (k,v) VALUES ('phone_seen_at',?) ON CONFLICT(k) DO UPDATE SET v=excluded.v").bind(now).run().catch(()=>{})
        const list = Array.isArray(body.messages) ? body.messages.slice(0, 200) : []
        let saved = 0
        for (const m of list) {
          const uid = String(m.uid || '').slice(0, 120)
          if (!uid || !m.number) continue
          await db.prepare(`INSERT INTO backup_messages
            (uid, account_name, direction, number, body, status, created_at, updated_at,
             media_key, media_type, media_name, media_mime, reply_text, reaction, my_reaction,
             edited, deleted, ptt, view_once, starred, sender, sender_name, chat_name, wa_id, reply_wa_id)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(uid) DO UPDATE SET body=excluded.body, status=excluded.status,
             updated_at=excluded.updated_at, media_key=excluded.media_key, reply_text=excluded.reply_text,
             reaction=excluded.reaction, my_reaction=excluded.my_reaction, edited=excluded.edited,
             deleted=excluded.deleted, starred=excluded.starred, chat_name=excluded.chat_name,
             wa_id=excluded.wa_id, reply_wa_id=excluded.reply_wa_id`)
            .bind(uid, String(m.account_name || '').slice(0, 40), m.direction === 'out' ? 'out' : 'in',
              String(m.number).slice(0, 40), await enc(env, String(m.body || '').slice(0, 4000)),
              String(m.status || '').slice(0, 20), Number(m.created_at) || now, Number(m.updated_at) || now,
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
              m.wa_id ? String(m.wa_id).slice(0, 80) : null,
              m.reply_wa_id ? String(m.reply_wa_id).slice(0, 80) : null).run()
          saved++
        }
        for (const pr of (Array.isArray(body.profiles) ? body.profiles.slice(0, 200) : [])) {
          const num = norm(pr.number); if (!pr.account_name || !num || num === 'status') continue
          await db.prepare(`INSERT INTO web_profiles (account_name,number,about,avatar_key,updated_at)
            VALUES (?,?,?,?,?) ON CONFLICT(account_name,number) DO UPDATE SET
            about=excluded.about, avatar_key=excluded.avatar_key, updated_at=excluded.updated_at`)
            .bind(String(pr.account_name).slice(0,40), num,
              pr.about ? await enc(env, String(pr.about).slice(0,300)) : null,
              pr.avatar_key && /^[0-9a-f-]{36}$/.test(pr.avatar_key) ? pr.avatar_key : null, now).run()
        }
        return json({ ok: true, saved })
      }
      if (req.method === 'GET' && p === '/api/backup/pull') {
        const after = Number(url.searchParams.get('after')) || 0
        const limit = Math.min(Number(url.searchParams.get('limit')) || 200, 500)
        const { results } = await db.prepare(
          'SELECT * FROM backup_messages WHERE seq > ? ORDER BY seq LIMIT ?').bind(after, limit).all()
        for (const r of results) { r.body = await dec(env, r.body); r.reply_text = await dec(env, r.reply_text) }
        return json({ messages: results, last_seq: results.length ? results[results.length - 1].seq : after })
      }

      // ---------- MultiWA account session backup ----------
      // Opaque ciphertext only: the phone encrypts its Baileys auth state
      // with a key derived from the owner's backup key before upload, so
      // this Worker (and ENC_KEY) cannot decrypt it. APP_KEY auth above
      // applies to every route here. One blob per account name.
      if (p === '/api/backup/session' || p === '/api/backup/sessions') {
        await db.prepare(`CREATE TABLE IF NOT EXISTS backup_sessions (
          account_name TEXT PRIMARY KEY, blob TEXT NOT NULL, updated_at INTEGER)`).run()
      }
      if (req.method === 'POST' && p === '/api/backup/session') {
        const name = String(body.account_name || '').slice(0, 40)
        const blob = typeof body.blob === 'string' ? body.blob : ''
        if (!name || !blob) return json({ error: 'account_name and blob required' }, 400)
        if (blob.length > 14 * 1024 * 1024) return json({ error: 'session backup too large' }, 413)
        await db.prepare(`INSERT INTO backup_sessions (account_name, blob, updated_at) VALUES (?,?,?)
          ON CONFLICT(account_name) DO UPDATE SET blob=excluded.blob, updated_at=excluded.updated_at`)
          .bind(name, blob, now).run()
        return json({ ok: true })
      }
      if (req.method === 'GET' && p === '/api/backup/sessions') {
        const { results } = await db.prepare(
          'SELECT account_name, blob, updated_at FROM backup_sessions ORDER BY account_name').all()
        return json({ sessions: results })
      }
      if (req.method === 'DELETE' && p === '/api/backup/session') {
        const name = String(url.searchParams.get('account_name') || '').slice(0, 40)
        if (!name) return json({ error: 'account_name required' }, 400)
        await db.prepare('DELETE FROM backup_sessions WHERE account_name = ?').bind(name).run()
        return json({ ok: true })
      }

      // ---------- MultiWA Web (owner panel, same Stitch design) ----------
      // Web reads the phone-synced backup_messages (phone Baileys is the
      // only WhatsApp connection) and queues sends in web_outbox; the phone
      // polls /api/backup/outbox and sends through its own Baileys session.
      // Auth: APP_KEY or owner's MULTIWA_KEY (same key as app Settings).
      if (p.startsWith('/api/web/') || p.startsWith('/api/backup/outbox')) {
        await db.prepare(`CREATE TABLE IF NOT EXISTS backup_messages (
          seq INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT UNIQUE NOT NULL,
          account_name TEXT, direction TEXT, number TEXT, body TEXT, status TEXT,
          created_at INTEGER, updated_at INTEGER, media_key TEXT, media_type TEXT,
          media_name TEXT, media_mime TEXT, reply_text TEXT, reaction TEXT,
          my_reaction TEXT, edited INTEGER, deleted INTEGER, ptt INTEGER,
          view_once INTEGER, starred INTEGER, sender TEXT, sender_name TEXT, chat_name TEXT)`).run()
        await db.prepare(`CREATE TABLE IF NOT EXISTS backup_sessions (
          account_name TEXT PRIMARY KEY, blob TEXT NOT NULL, updated_at INTEGER)`).run()
        await db.prepare(`CREATE TABLE IF NOT EXISTS web_outbox (
          id INTEGER PRIMARY KEY AUTOINCREMENT, account_name TEXT, number TEXT,
          body TEXT, status TEXT DEFAULT 'pending', created_at INTEGER, done_at INTEGER)`).run()
        await db.prepare(`CREATE TABLE IF NOT EXISTS web_meta (
          k TEXT PRIMARY KEY, v INTEGER)`).run()
        await db.prepare(`CREATE TABLE IF NOT EXISTS web_profiles (
          account_name TEXT, number TEXT, about TEXT, avatar_key TEXT, updated_at INTEGER,
          PRIMARY KEY(account_name, number))`).run()
        // additive columns for deep web features (kind/payload outbox, wa_id)
        for (const [t,c,d] of [['backup_messages','wa_id','TEXT'],['backup_messages','reply_wa_id','TEXT'],
          ['web_outbox','kind',"TEXT DEFAULT 'text'"],['web_outbox','payload','TEXT']])
          await db.prepare(`ALTER TABLE ${t} ADD COLUMN ${c} ${d}`).run().catch(()=>{})
      }
      if (req.method === 'GET' && p === '/api/web/state') {
        const { results: sessions } = await db.prepare('SELECT account_name, updated_at FROM backup_sessions ORDER BY account_name').all()
        const { results: accs } = await db.prepare('SELECT DISTINCT account_name FROM backup_messages WHERE account_name IS NOT NULL AND account_name != \'\'').all()
        const names = [...new Set([...sessions.map(x=>x.account_name), ...accs.map(x=>x.account_name)])]
        const accounts = []
        for (const name of names) {
          const { results: convs } = await db.prepare(
            `SELECT number, body, direction, media_type, chat_name, sender_name, status, created_at AS ts,
             (SELECT avatar_key FROM web_profiles wp WHERE wp.account_name=backup_messages.account_name AND wp.number=backup_messages.number) AS avatar_key
             FROM backup_messages WHERE account_name=? AND number!='status'
             AND seq IN (SELECT MAX(seq) FROM backup_messages WHERE account_name=? AND number!='status' GROUP BY number)
             ORDER BY seq DESC LIMIT 100`).bind(name, name).all()
          for (const c of convs) c.body = await dec(env, c.body)
          // statuses ride in the same backup (number='status'), 24h only
          const { results: statuses } = await db.prepare(
            `SELECT seq AS id, direction, sender, sender_name, body, media_key, media_type, media_name, ptt, created_at,
             (SELECT avatar_key FROM web_profiles wp WHERE wp.account_name=backup_messages.account_name AND wp.number=backup_messages.sender) AS avatar_key
             FROM backup_messages WHERE account_name=? AND number='status' AND created_at > ?
             ORDER BY created_at DESC LIMIT 100`).bind(name, now - 24*3600*1000).all()
          for (const s of statuses) s.body = await dec(env, s.body)
          const sess = sessions.find(x=>x.account_name===name)
          accounts.push({ name, backup_at: sess?.updated_at || 0, conversations: convs, statuses })
        }
        const msg = await db.prepare('SELECT COUNT(*) AS n, MAX(updated_at) AS last_at FROM backup_messages').first()
        const out = await db.prepare("SELECT COUNT(*) AS n FROM web_outbox WHERE status='pending'").first()
        const seen = await db.prepare("SELECT v FROM web_meta WHERE k='phone_seen_at'").first().catch(()=>null)
        return json({ ok:true, accounts, messages: msg?.n||0, last_sync_at: msg?.last_at||0, pending_sends: out?.n||0, phone_seen_at: seen?.v||0 })
      }
      if (req.method === 'GET' && p === '/api/web/thread') {
        const acc = String(url.searchParams.get('account')||'').slice(0,40)
        const num = norm(url.searchParams.get('number'))
        if (!acc || !num) return json({ error:'account and number required' },400)
        const { results } = await db.prepare(
          `SELECT seq AS id, direction, number, body, status, created_at, media_key, media_type, media_name, media_mime, ptt,
                  reply_text, reaction, my_reaction, edited, deleted, view_once, starred, sender_name, sender, wa_id
           FROM backup_messages WHERE account_name=? AND number=? ORDER BY created_at DESC, seq DESC LIMIT 150`).bind(acc,num).all()
        for (const r of results) { r.body = await dec(env,r.body); r.reply_text = await dec(env,r.reply_text) }
        results.reverse()
        const { results: queued } = await db.prepare(
          `SELECT id, body, status, created_at, kind, payload FROM web_outbox
           WHERE account_name=? AND number=? AND kind IN ('text','media') AND (status='pending' OR done_at > ?)
           ORDER BY id`).bind(acc, num, now - 15*60*1000).all()
        for (const q of queued) {
          const text = await dec(env, q.body)
          let pl = {}; try { pl = JSON.parse(await dec(env, q.payload) || '{}') } catch {}
          const dup = q.kind === 'text' && results.some(m => m.direction==='out' && m.body===text && Math.abs((m.created_at||0)-q.created_at) < 15*60*1000)
          if (!dup) results.push({ id:'web'+q.id, direction:'out', number:num, body:text,
            status: q.status==='pending' ? 'queued — waiting for phone' : 'sent from web',
            created_at:q.created_at, media_key: pl.media_key || null, media_type: pl.media_type || null,
            media_name: pl.media_name || null, reply_text: pl.reply_text || null })
        }
        results.sort((a,b)=>(a.created_at||0)-(b.created_at||0))
        return json({ messages: results })
      }
      // chat profile from backup data only (name/number/counts; avatar and
      // about text are not in the backup, so the panel must not invent them)
      if (req.method === 'GET' && p === '/api/web/profile') {
        const acc = String(url.searchParams.get('account')||'').slice(0,40)
        const num = norm(url.searchParams.get('number'))
        if (!acc || !num) return json({ error:'account and number required' },400)
        const row = await db.prepare(
          `SELECT MAX(chat_name) AS chat_name, COUNT(*) AS total,
                  SUM(CASE WHEN media_key IS NOT NULL THEN 1 ELSE 0 END) AS media,
                  SUM(CASE WHEN direction='in' THEN 1 ELSE 0 END) AS incoming,
                  MIN(created_at) AS first_at, MAX(created_at) AS last_at
           FROM backup_messages WHERE account_name=? AND number=?`).bind(acc,num).first()
        const { results: senders } = num.startsWith('g:')
          ? await db.prepare(
              `SELECT DISTINCT sender_name FROM backup_messages
               WHERE account_name=? AND number=? AND sender_name IS NOT NULL AND sender_name!='' LIMIT 30`).bind(acc,num).all()
          : { results: [] }
        const prof = await db.prepare('SELECT about, avatar_key FROM web_profiles WHERE account_name=? AND number=?').bind(acc,num).first().catch(()=>null)
        return json({ ok:true, account:acc, number:num, is_group:num.startsWith('g:'),
          about: prof?.about ? await dec(env, prof.about) : null, avatar_key: prof?.avatar_key || null,
          chat_name: row?.chat_name || null, total: row?.total || 0, media: row?.media || 0,
          incoming: row?.incoming || 0, first_at: row?.first_at || 0, last_at: row?.last_at || 0,
          participants: senders.map(s=>s.sender_name) })
      }
      // backup media for the web panel (same backup-key auth as /api/web/*)
      const wm = p.match(/^\/api\/web\/media\/([0-9a-f-]{36})$/)
      if (req.method === 'GET' && wm) {
        const { value, metadata } = await env.MEDIA.getWithMetadata('backup/' + wm[1], 'arrayBuffer')
        if (!value) return json({ error: 'not found' }, 404)
        let plain
        try { plain = await decBytes(env, value) } catch { return json({ error: 'cannot decrypt this file' }, 500) }
        return new Response(plain, { headers: { 'content-type': metadata?.mime || 'application/octet-stream', 'cache-control': 'private, max-age=86400' } })
      }
      if (req.method === 'POST' && (p === '/api/web/send' || p === '/api/web/action')) {
        const acc = String(body.account||'').slice(0,40)
        const kind = p === '/api/web/send' ? 'text' : String(body.kind||'')
        const num = kind === 'status' ? 'status' : norm(body.number)
        const text = String(body.message ?? body.text ?? '').trim().slice(0,4000)
        const pl = (body.payload && typeof body.payload === 'object') ? body.payload : {}
        if (!acc || !num) return json({ error:'account and number required' },400)
        if (num !== 'status' && (num.startsWith('g:') ? num.length < 8 : num.length < 10 || num.length > 15)) return json({ error:'invalid number' },400)
        if (!['text','media','react','edit','delete','status'].includes(kind)) return json({ error:'unknown action' },400)
        if (kind === 'text' && !text) return json({ error:'message required' },400)
        if (['react','edit','delete'].includes(kind) && !pl.wa_id) return json({ error:'message has no WhatsApp id yet' },400)
        if (kind === 'edit' && !text) return json({ error:'new text required' },400)
        if ((kind === 'media' || (kind === 'status' && pl.media_key)) && !/^[0-9a-f-]{36}$/.test(pl.media_key || '')) return json({ error:'media upload missing' },400)
        if (kind === 'status' && !text && !pl.media_key) return json({ error:'status text or photo/video required' },400)
        const payload = { ...pl, wa_id: pl.wa_id ? String(pl.wa_id).slice(0,80) : undefined,
          emoji: pl.emoji ? String(pl.emoji).slice(0,8) : undefined }
        const r = await db.prepare('INSERT INTO web_outbox (account_name,number,body,status,created_at,kind,payload) VALUES (?,?,?,?,?,?,?)')
          .bind(acc,num,await enc(env,text),'pending',now,kind,await enc(env,JSON.stringify(payload))).run()
        return json({ ok:true, id:r.meta.last_row_id, note:'Queued. Your phone app sends it when online.' })
      }
      if (req.method === 'GET' && p === '/api/backup/outbox') {
        await db.prepare("INSERT INTO web_meta (k,v) VALUES ('phone_seen_at',?) ON CONFLICT(k) DO UPDATE SET v=excluded.v").bind(now).run().catch(()=>{})
        const { results } = await db.prepare("SELECT id,account_name,number,body,created_at,kind,payload FROM web_outbox WHERE status='pending' ORDER BY id LIMIT 20").all()
        for (const r of results) { r.body = await dec(env,r.body); r.kind = r.kind || 'text'
          try { r.payload = JSON.parse(await dec(env,r.payload) || '{}') } catch { r.payload = {} } }
        return json({ outbox: results })
      }
      if (req.method === 'POST' && p === '/api/backup/outbox/done') {
        const ids = (Array.isArray(body.ids)?body.ids:[]).map(Number).filter(Boolean).slice(0,50)
        for (const id of ids) await db.prepare("UPDATE web_outbox SET status='done',done_at=? WHERE id=?").bind(now,id).run()
        return json({ ok:true, done:ids.length })
      }

      // Backup status for the app Settings card: counts and times only,
      // never message/session content. Same backup-key auth as above.
      if (req.method === 'GET' && p === '/api/backup/status') {
        await db.prepare(`CREATE TABLE IF NOT EXISTS backup_sessions (
          account_name TEXT PRIMARY KEY, blob TEXT NOT NULL, updated_at INTEGER)`).run()
        await db.prepare(`CREATE TABLE IF NOT EXISTS backup_messages (
          seq INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT UNIQUE NOT NULL,
          account_name TEXT, direction TEXT, number TEXT, body TEXT, status TEXT,
          created_at INTEGER, updated_at INTEGER, media_key TEXT, media_type TEXT,
          media_name TEXT, media_mime TEXT, reply_text TEXT, reaction TEXT,
          my_reaction TEXT, edited INTEGER, deleted INTEGER, ptt INTEGER,
          view_once INTEGER, starred INTEGER, sender TEXT, sender_name TEXT, chat_name TEXT)`).run()
        const { results: sessions } = await db.prepare(
          'SELECT account_name, updated_at FROM backup_sessions ORDER BY account_name').all()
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
        const states = body.states || {}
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
        const withCmd = accounts.filter((a) => a.command).map((a) => a.id)
        if (withCmd.length) {
          await db.prepare(`UPDATE accounts SET command = NULL WHERE id IN (${withCmd.map(() => '?').join(',')})`).bind(...withCmd).run()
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
        await db.prepare("UPDATE messages SET status = ?, error = ?, updated_at = ?, wa_id = COALESCE(?, wa_id) WHERE id = ? AND direction = 'out'")
          .bind(body.status, body.error ? String(body.error).slice(0, 300) : null, now, body.wa_id ? String(body.wa_id).slice(0, 80) : null, Number(body.id)).run()
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/relay/command-done') {
        await db.prepare("UPDATE commands SET status = ?, result = ?, error = ? WHERE id = ?")
          .bind(body.ok ? 'done' : 'failed', body.result ? JSON.stringify(body.result).slice(0, 60000) : null, body.error ? String(body.error).slice(0, 300) : null, Number(body.id)).run()
        return json({ ok: true })
      }

      if (req.method === 'POST' && p === '/api/relay/action-done') {
        await db.prepare("UPDATE actions SET status = ?, error = ? WHERE id = ?")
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
          await db.prepare('UPDATE messages SET body = ?, edited = 1 WHERE account_id = ? AND wa_id = ?').bind(await enc(env, String(body.text || '').slice(0, 4000)), acc, wa).run()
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
        await db.prepare(
          "INSERT INTO messages (account_id, direction, number, body, status, created_at, updated_at, media_key, media_type, media_name, media_mime, wa_id, reply_wa_id, reply_text, ptt, sender, sender_name) VALUES (?, 'in', ?, ?, 'received', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
        ).bind(inAcc.id, inNum, await enc(env, String(body.body || '').slice(0, 4000)), now, now,
          body.media_key || null, body.media_type || null, body.media_name || null, body.media_mime || null,
          body.wa_id ? String(body.wa_id).slice(0, 80) : null, body.reply_wa_id ? String(body.reply_wa_id).slice(0, 80) : null,
          body.reply_text ? await enc(env, String(body.reply_text).slice(0, 120)) : null, body.ptt ? 1 : 0,
          snd, body.sender_name ? String(body.sender_name).slice(0, 60) : null).run()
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
      return json({ error: e.message }, 500)
    }
    return json({ error: 'not found' }, 404)
  },
}
