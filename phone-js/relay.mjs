// Baileys relay: runs one WhatsApp session per account listed in the Cloudflare Worker.
import makeWASocket, {
  useMultiFileAuthState,
  DisconnectReason,
  fetchLatestBaileysVersion,
  fetchLatestWaWebVersion,
  Browsers,
  downloadMediaMessage,
} from '@whiskeysockets/baileys'
import pino from 'pino'
import fs from 'node:fs'
import { spawn } from 'node:child_process'

// Baileys can throw async errors (e.g. 428 "Connection Closed") while a socket is reconnecting.
// Log them instead of crashing the whole relay.
process.on('unhandledRejection', (e) => console.log('unhandled:', e?.message || e))
process.on('uncaughtException', (e) => console.log('uncaught:', e?.message || e))

const WORKER_URL = (process.env.WORKER_URL || 'http://127.0.0.1:18765').replace(/\/$/, '')
const RELAY_KEY = process.env.RELAY_KEY || 'local-relay'
const DEFAULT_CC = process.env.DEFAULT_CC || '91'

if (!WORKER_URL || !RELAY_KEY) {
  console.error('Set WORKER_URL and RELAY_KEY')
  process.exit(1)
}

const sessions = new Map() // id (string) -> { sock, status, qr, stopped }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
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

async function relay(path, body = {}) {
  const r = await fetch(WORKER_URL + path, {
    method: 'POST',
    headers: { 'x-api-key': RELAY_KEY, 'content-type': 'application/json' },
    body: JSON.stringify(body),
  })
  if (!r.ok) throw new Error(`Worker ${r.status}`)
  return r.json()
}


const subscribed = new Map() // presence subscriptions we already made
const MAX_MEDIA = 25 * 1024 * 1024
const MEDIA_KINDS = {
  imageMessage: 'image', videoMessage: 'video', audioMessage: 'audio',
  documentMessage: 'document', stickerMessage: 'sticker',
}

// unwrap ephemeral / view-once wrappers so the real message is visible
function unwrap(message) {
  let m = message
  for (let i = 0; i < 4; i++) {
    const inner = m?.ephemeralMessage?.message || m?.viewOnceMessage?.message ||
      m?.viewOnceMessageV2?.message || m?.documentWithCaptionMessage?.message
    if (!inner) break
    m = inner
  }
  return m
}

async function uploadMedia(buf, name, mime) {
  const r = await fetch(`${WORKER_URL}/api/relay/media?name=${encodeURIComponent(name)}&mime=${encodeURIComponent(mime)}`, {
    method: 'POST',
    headers: { 'x-api-key': RELAY_KEY, 'content-type': 'application/octet-stream' },
    body: buf,
  })
  if (!r.ok) throw new Error(`media upload ${r.status}`)
  return (await r.json()).key
}

async function downloadFromWorker(key) {
  const r = await fetch(`${WORKER_URL}/api/relay/media/${key}`, { headers: { 'x-api-key': RELAY_KEY } })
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
    if (pn) { const n = pn.split('@')[0].split(':')[0]; lidToPn.set(jid, n); return n }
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
  if (groups.length) await relay('/api/relay/groups', { account: Number(id), groups })
}

async function applyPresence(id, s) {
  if (!s?.sock || s.status !== 'online') return
  try { await s.sock.sendPresenceUpdate(s.hideOnline ? 'unavailable' : 'available') } catch {}
  // last-seen privacy follows the same toggle (WhatsApp privacy setting)
  try { if (s.sock.updatePrivacySettings) await s.sock.updatePrivacySettings({ lastSeen: s.hideOnline ? 'none' : 'all' }) } catch {}
}
async function fetchVersion() {
  // Android Agent lesson: fetchLatestBaileysVersion has NO timeout; if DNS/TLS
  // stalls on the phone, startSession hung forever, session stayed "offline"
  // and no QR ever appeared (sync loop never retries an existing session).
  // Prefer live WA Web revision, 8s cap each, fall back to built-in version.
  let version
  for (const [label, fn] of [['WA Web', fetchLatestWaWebVersion], ['Baileys', fetchLatestBaileysVersion]]) {
    if (typeof fn !== 'function') continue
    try {
      const r = await Promise.race([fn(), new Promise((_, rej) => setTimeout(() => rej(new Error('version fetch timed out after 8s')), 8000))])
      if (r?.version && r.isLatest) { console.log(`WA version ${r.version.join('.')} (${label})`); return r.version }
      if (r?.version && !version) version = r.version
    } catch (e) { console.log(`${label} version fetch failed: ${e.message}`) }
  }
  return version
}
async function startSession(id, name) {
  let s = sessions.get(id)
  if (!s) {
    s = { sock: null, status: 'connecting', qr: null, stopped: false, name, hideOnline: false, readReceipts: true, error: '' }
    sessions.set(id, s)
  }
  if (s.starting) return
  s.starting = true; s.status = 'connecting'; s.error = ''
  try {
  fs.mkdirSync(authDir(id), { recursive: true })
  const { state, saveCreds } = await useMultiFileAuthState(authDir(id))
  const version = await fetchVersion()
  const sock = makeWASocket({
    ...(version ? { version } : {}),
    auth: state,
    logger: pino({ level: 'silent' }),
    // Standard tuple like Android Agent: custom OS name (account name) can
    // make WhatsApp reject/close before sending a QR.
    browser: (Browsers && Browsers.ubuntu) ? Browsers.ubuntu('Chrome') : ['Ubuntu', 'Chrome', '22.04.4'],
    markOnlineOnConnect: !s.hideOnline, // hide-online toggle
    printQRInTerminal: false, syncFullHistory: false, generateHighQualityLinkPreview: false,
    connectTimeoutMs: 60000, keepAliveIntervalMs: 20000, retryRequestDelayMs: 2000, maxMsgRetryCount: 5,
  })
  s.sock = sock
  console.log(`[${id}] socket created - waiting for QR`)

  sock.ev.on('creds.update', saveCreds)

  sock.ev.on('connection.update', ({ connection, lastDisconnect, qr }) => {
    if (s.sock !== sock) return // old socket
    if (qr) { s.status = 'qr'; s.qr = qr; s.error = ''; console.log(`[${id}] QR ready`) }
    if (connection === 'open') {
      s.status = 'online'; s.qr = null; s.error = ''; console.log(`[${id}] connected`)
      applyPresence(id, s)
      syncGroups(id, sock).catch(() => {})
      s.groupTimer && clearInterval(s.groupTimer)
      s.groupTimer = setInterval(() => syncGroups(id, sock).catch(() => {}), 30 * 60 * 1000)
    }
    if (connection === 'close') {
      const code = lastDisconnect?.error?.output?.statusCode
      const detail = 'code ' + code + (lastDisconnect?.error?.message ? ': ' + lastDisconnect.error.message : '')
      console.log(`[${id}] connection closed - ${detail}`)
      s.status = 'connecting'; s.qr = null; s.error = detail
      if (s.stopped) { s.status = 'offline'; return }
      if (code === DisconnectReason.loggedOut) {
        fs.rmSync(authDir(id), { recursive: true, force: true })
        setTimeout(() => startSession(id, s.name), 1000) // fresh QR
      } else if (code === DisconnectReason.restartRequired) {
        setTimeout(() => startSession(id, s.name), 500) // normal after QR scan
      } else {
        setTimeout(() => startSession(id, s.name), 3000)
      }
    }
  })

  // delivered / read ticks for messages we sent
  sock.ev.on('messages.update', (updates) => {
    for (const u of updates) {
      if (!u.key?.fromMe || !u.key.id || typeof u.update?.status !== 'number') continue
      const st = u.update.status // 3 = delivered, 4 = read, 5 = played
      if (st < 3) continue
      relay('/api/relay/ack', { account: Number(id), wa_id: u.key.id, status: st >= 4 ? 'read' : 'delivered' }).catch(() => {})
    }
  })

  // online / typing of people we are watching
  sock.ev.on('presence.update', async ({ id: jid, presences }) => {
    if (!jid || jid.endsWith('@g.us')) return
    const p = presences?.[jid] || Object.values(presences || {})[0]
    if (!p?.lastKnownPresence) return
    const number = await pnOf(sock, jid)
    console.log(`[${id}] presence ${number}: ${p.lastKnownPresence}`)
    relay('/api/relay/presence', { account: Number(id), number, state: p.lastKnownPresence, last_seen: p.lastSeen || undefined }).catch(() => {})
  })

  // incoming call notice only (no calling support): show in chat
  sock.ev.on('call', async (calls) => {
    for (const c of calls || []) {
      if (c.status !== 'offer') continue
      const from = c.from || ''
      const number = from.endsWith('@g.us') ? 'g:' + from.split('@')[0] : await pnOf(sock, from)
      if (!number) continue
      const kind = c.isVideo ? 'Video' : 'Voice'
      relay('/api/relay/incoming', { account: Number(id), number,
        body: `Incoming ${kind.toLowerCase()} call`, media_type: 'call', wa_id: c.id || '' }).catch(() => {})
    }
  })

  sock.ev.on('messages.upsert', ({ messages, type }) => {
    if (type !== 'notify') return
    for (const m of messages) {
      if (!m.message) continue
      // the other person reacted, edited or deleted a message
      const pm = m.message.protocolMessage || m.message.editedMessage?.message?.protocolMessage
      if (!m.key.fromMe && pm && (pm.type === 0 || pm.type === 14) && pm.key?.id) {
        const kind = pm.type === 0 ? 'revoke' : 'edit'
        const t = pm.editedMessage?.conversation || pm.editedMessage?.extendedTextMessage?.text || ''
        relay('/api/relay/event', { account: Number(id), kind, wa_id: pm.key.id, text: t }).catch(() => {})
        continue
      }
      if (!m.key.fromMe && m.message.reactionMessage?.key?.id) {
        relay('/api/relay/event', { account: Number(id), kind: 'reaction', wa_id: m.message.reactionMessage.key.id, text: m.message.reactionMessage.text || '' }).catch(() => {})
        continue
      }
      if (m.key.fromMe) continue
      const jid = m.key.remoteJid
      const isStatus = jid === 'status@broadcast'
      const isGroup = jid.endsWith('@g.us')
      // Baileys 7 may give an internal LID; use the real phone-number JID when WhatsApp provides it
      const from = jid.endsWith('@lid') ? (m.key.remoteJidAlt || jid) : jid
      if (m.key.remoteJidAlt && jid.endsWith('@lid')) lidToPn.set(jid, m.key.remoteJidAlt.split('@')[0].split(':')[0])
      const msg = unwrap(m.message)
      const text =
        msg.conversation ||
        msg.extendedTextMessage?.text ||
        msg.imageMessage?.caption ||
        msg.videoMessage?.caption ||
        msg.documentMessage?.caption ||
        ''
      const kindKey = Object.keys(MEDIA_KINDS).find((k) => msg[k])
      const number = isStatus ? 'status' : isGroup ? 'g:' + jid.split('@')[0] : from.split('@')[0]
      const partJid = m.key.participantAlt || m.key.participant

      ;(async () => {
        const payload = { account: Number(id), number, body: text, wa_id: m.key.id }
        if (isStatus || isGroup) payload.sender = await pnOf(sock, partJid)
        if (m.pushName) payload.sender_name = m.pushName
        if (isGroup) payload.chat_name = await groupName(id, sock, jid)
        else if (!isStatus && m.pushName) payload.chat_name = m.pushName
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
        if (m.message.viewOnceMessage || m.message.viewOnceMessageV2 || msg.imageMessage?.viewOnce || msg.videoMessage?.viewOnce) payload.view_once = true
        const lm = msg.locationMessage, cm = msg.contactMessage || msg.contactsArrayMessage?.contacts?.[0]
        const pc = msg.pollCreationMessage || msg.pollCreationMessageV2 || msg.pollCreationMessageV3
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
        if (kindKey) {
          const info = msg[kindKey]
          payload.media_type = MEDIA_KINDS[kindKey]
          payload.media_mime = info.mimetype || 'application/octet-stream'
          payload.media_name = info.fileName || `${MEDIA_KINDS[kindKey]}`
          try {
            if (Number(info.fileLength || 0) > MAX_MEDIA) throw new Error('too large')
            const buf = await downloadMediaMessage(m, 'buffer', {}, { logger: pino({ level: 'silent' }), reuploadRequest: sock.updateMediaMessage })
            payload.media_key = await uploadMedia(buf, payload.media_name, payload.media_mime)
          } catch (e) {
            console.log(`[${id}] media skipped:`, e.message)
            payload.body = (text ? text + '\n' : '') + `[${payload.media_type} could not be loaded]`
            delete payload.media_type
          }
        }
        if (!payload.body && !payload.media_key) return
        console.log(`[${id}] ${isStatus ? 'status' : isGroup ? 'group ' + (payload.chat_name || '') : from}: ${payload.body || '[' + (payload.media_type || 'media') + ']'}`)
        await relay('/api/relay/incoming', payload)
      })().catch((e) => console.log(`[${id}] incoming error:`, e.message))
    }
  })
  } catch (e) {
    // Never leave a dead session blocking retry: log, mark error, retry.
    s.status = 'connecting'; s.error = e.message || String(e)
    console.log(`[${id}] start error: ${s.error} - retry in 5s`)
    if (!s.stopped) setTimeout(() => startSession(id, s.name), 5000)
  } finally { s.starting = false }
}

// fetch profile pictures for numbers the Worker says are missing/stale (max 5 per cycle)
async function refreshAvatars() {
  const { todo } = await relay('/api/relay/avatar-todo')
  for (const t of todo || []) {
    const s = sessions.get(String(t.account_id))
    if (!s || s.status !== 'online') continue
    let mediaKey = null
    try {
      const url = await s.sock.profilePictureUrl(toJid(t.number), 'image') // throws / undefined if hidden or none
      if (url) {
        const r = await fetch(url)
        if (r.ok) {
          const buf = Buffer.from(await r.arrayBuffer())
          if (buf.length && buf.length < 2 * 1024 * 1024) {
            mediaKey = await uploadMedia(buf, `avatar-${t.number}.jpg`, r.headers.get('content-type') || 'image/jpeg')
          }
        }
      }
    } catch (e) { /* no picture or hidden: store as empty so we do not retry for 3 days */ }
    await relay('/api/relay/avatar', { account: t.account_id, number: t.number, media_key: mediaKey }).catch(() => {})
    await sleep(800)
  }
}

async function stopSession(id) {
  const s = sessions.get(id)
  if (!s) return
  s.stopped = true
  if (s.groupTimer) clearInterval(s.groupTimer)
  try { await s.sock?.logout() } catch {} // unlinks the device from the phone
  fs.rmSync(authDir(id), { recursive: true, force: true })
  sessions.delete(id)
  console.log(`[${id}] removed`)
}

async function doCommand(c) {
  const s = sessions.get(String(c.account_id))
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
      return { name: md.subject || '', desc: md.desc || '', participants, me: meNum, me_admin: participants.some((x) => x.number === meNum && x.admin) }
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
    case 'group_invite': return { link: 'https://chat.whatsapp.com/' + (await sock.groupInviteCode(gjid(p.group))) }
    case 'block': await sock.updateBlockStatus(toJid(p.number), 'block'); return {}
    case 'unblock': await sock.updateBlockStatus(toJid(p.number), 'unblock'); return {}
    case 'profile_get': {
      let about = ''
      try {
        const st = await sock.fetchStatus(meJid)
        about = (Array.isArray(st) ? st[0]?.status?.status || st[0]?.status : st?.status?.status || st?.status) || ''
        if (typeof about !== 'string') about = ''
      } catch { /* about text not available */ }
      return { number: meNum, name: sock.user?.name || '', about }
    }
    case 'profile_name': await sock.updateProfileName(String(p.name || '').trim().slice(0, 25)); return {}
    case 'profile_status': await sock.updateProfileStatus(String(p.text || '').slice(0, 139)); return {}
    case 'profile_picture': {
      if (!p.media_key) throw new Error('no picture')
      await sock.updateProfilePicture(meJid, await downloadFromWorker(p.media_key))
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
    if (s.readReceipts === false) return // toggle OFF: no blue ticks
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
  if (a.kind === 'react') return s.sock.sendMessage(jid, { react: { text: a.text || '', key } })
  if (a.kind === 'edit') return s.sock.sendMessage(jid, { text: a.text, edit: key })
  if (a.kind === 'revoke') return s.sock.sendMessage(jid, { delete: key })
  throw new Error('unknown action')
}

async function send(id, job) {
  const s = sessions.get(String(id))
  if (!s || s.status !== 'online') throw new Error('account offline')

  // ----- status post -----
  if (job.number === 'status') {
    const me = (s.sock.user?.id || '').split(':')[0].split('@')[0]
    const list = [...new Set([...(job.recipients || []), me].filter(Boolean))].map((n) => `${n}@s.whatsapp.net`)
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
    const [r] = await s.sock.onWhatsApp(target)
    if (!r?.exists) throw new Error('Number is not on WhatsApp')
    target = r.jid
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
    return s.sock.sendMessage(target, { poll: { name: d.q, values: d.options, selectableCount: d.multi ? d.options.length : 1 } }, opts)
  }
  if (!job.media_key) return s.sock.sendMessage(target, { text: job.body }, opts)

  let buf = await downloadFromWorker(job.media_key)
  if (buf.length > MAX_MEDIA) throw new Error('file too large')
  const caption = job.body || undefined
  let mimetype = job.media_mime || 'application/octet-stream'
  let content
  if (job.media_type === 'sticker') content = { sticker: buf }
  else if (job.media_type === 'image') content = { image: buf, caption, mimetype }
  else if (job.media_type === 'video') content = { video: buf, caption, mimetype }
  else if (job.media_type === 'audio') {
    if (job.ptt) {
      if (!isOpus(mimetype)) {
        const conv = await toOpus(buf)
        if (conv) { buf = conv; mimetype = 'audio/ogg; codecs=opus' }
        else console.log(`[${id}] voice note is not OGG/Opus and ffmpeg is missing: WhatsApp may not play it (Termux: pkg install ffmpeg)`)
      } else mimetype = 'audio/ogg; codecs=opus'
      content = { audio: buf, mimetype, ptt: true }
    } else content = { audio: buf, mimetype }
  } else content = { document: buf, caption, mimetype, fileName: job.media_name || 'file' }
  return s.sock.sendMessage(target, content, opts)
}

while (true) {
  try {
    const states = {}
    for (const [id, s] of sessions) states[id] = { status: s.status, qr: s.status === 'qr' ? s.qr : null, error: s.error || '' }

    const { accounts, jobs, watch, actions, commands } = await relay('/api/relay/sync', { states })
    const wanted = new Set(accounts.map((a) => String(a.id)))

    for (const a of accounts) {
      const id = String(a.id)
      const s = sessions.get(id)
      if (!s) { startSession(id, a.name).then(() => { const ns = sessions.get(id); if (ns) { ns.hideOnline = !!a.hide_online; ns.readReceipts = a.read_receipts !== false } }).catch((e) => console.log(`[${id}] start error:`, e.message)); continue }
      s.name = a.name
      const hide = !!a.hide_online
      if (s.hideOnline !== hide) { s.hideOnline = hide; applyPresence(id, s) }
      s.readReceipts = a.read_receipts !== false
      if (a.command === 'logout') s.sock?.logout().catch(() => {}) // close handler wipes auth and shows a new QR
      if (a.command === 'restart') s.sock?.end(new Error('restart'))
    }
    for (const id of [...sessions.keys()]) if (!wanted.has(id)) await stopSession(id)

    for (const w of watch || []) {
      const s = sessions.get(String(w.account_id))
      const k = w.account_id + ':' + w.number
      if (!s || s.status !== 'online' || Date.now() - (subscribed.get(k) || 0) < 120000) continue
      subscribed.set(k, Date.now())
      s.sock.presenceSubscribe(toJid(w.number)).catch(() => {})
    }

    refreshAvatars().catch((e) => console.log('avatar error:', e.message))

    ;(async () => {
      for (const a of actions || []) {
        try { await doAction(a); await relay('/api/relay/action-done', { id: a.id, ok: true }) }
        catch (e) { await relay('/api/relay/action-done', { id: a.id, ok: false, error: e.message }).catch(() => {}) }
        await sleep(700)
      }
    })().catch(() => {})

    ;(async () => {
      for (const c of commands || []) {
        try { const result = await doCommand(c); await relay('/api/relay/command-done', { id: c.id, ok: true, result }) }
        catch (e) { console.log(`[${c.account_id}] command ${c.kind} failed:`, e.message); await relay('/api/relay/command-done', { id: c.id, ok: false, error: e.message }).catch(() => {}) }
      }
    })().catch(() => {})

    // each account sends its own queue, with a random gap between messages
    const byAcc = {}
    for (const j of jobs) (byAcc[j.account_id] ||= []).push(j)
    Promise.all(
      Object.values(byAcc).map(async (list) => {
        for (const j of list) {
          try {
            const res = await send(j.account_id, j)
            await relay('/api/relay/status', { id: j.id, status: 'sent', wa_id: res?.key?.id })
          } catch (e) {
            await relay('/api/relay/status', { id: j.id, status: 'failed', error: e.message }).catch(() => {})
          }
          await sleep(1500 + Math.random() * 2500)
        }
      })
    ).catch(() => {})
  } catch (e) {
    console.log('sync error:', e.message)
  }
  await sleep(3000)
}
