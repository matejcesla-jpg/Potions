'use strict';

const http = require('node:http');
const fs = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');
const { WebSocketServer, WebSocket } = require('ws');

const DATA_FILE = path.resolve(process.env.MINEPHONE_DATA_FILE || './data/minephone.json');
const TOKEN_SECRET = process.env.MINEPHONE_TOKEN_SECRET || '';
const SECRET_FILE = path.resolve(process.env.MINEPHONE_SECRET_FILE || './data/.minephone-secret');
const MAX_BODY = 32 * 1024;
const MAX_MESSAGE = 2000;
const SESSION_DAYS = 30;

let signingSecret = '';

async function loadSigningSecret() {
  // An explicitly configured secret takes precedence. Otherwise create one
  // once and keep it in the server's persistent data directory.
  if (TOKEN_SECRET) {
    if (TOKEN_SECRET.length < 32) {
      throw new Error('MINEPHONE_TOKEN_SECRET must contain at least 32 characters.');
    }
    return TOKEN_SECRET;
  }

  await fs.mkdir(path.dirname(SECRET_FILE), { recursive: true });
  try {
    const existing = (await fs.readFile(SECRET_FILE, 'utf8')).trim();
    if (existing.length < 32) {
      throw new Error(`MinePhone secret file is invalid or too short: ${SECRET_FILE}`);
    }
    return existing;
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
  }

  const generated = crypto.randomBytes(48).toString('hex');
  try {
    await fs.writeFile(SECRET_FILE, `${generated}\n`, { flag: 'wx', mode: 0o600 });
    console.log(`[MINEPHONE] Created a persistent signing secret at ${SECRET_FILE}`);
    return generated;
  } catch (error) {
    // If another startup created it at the same time, reuse that file.
    if (error.code !== 'EEXIST') throw error;
    const existing = (await fs.readFile(SECRET_FILE, 'utf8')).trim();
    if (existing.length < 32) throw new Error(`MinePhone secret file is invalid or too short: ${SECRET_FILE}`);
    return existing;
  }
}

let store = { users: [], sessions: [], friendships: [], requests: [], messages: [] };
let saveChain = Promise.resolve();
const socketsByUser = new Map();
const activeCalls = new Map();
const callByUser = new Map();
const rateBuckets = new Map();

const sha256 = value => crypto.createHash('sha256').update(value).digest('hex');
const pairKey = (a, b) => [a, b].sort().join(':');
const publicUser = user => ({ id: user.id, username: user.username, createdAt: user.createdAt });

async function loadStore() {
  await fs.mkdir(path.dirname(DATA_FILE), { recursive: true });
  try {
    const raw = await fs.readFile(DATA_FILE, 'utf8');
    const parsed = JSON.parse(raw);
    for (const key of Object.keys(store)) if (Array.isArray(parsed[key])) store[key] = parsed[key];
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;
    await persist();
  }
}
function persist() {
  saveChain = saveChain.then(async () => {
    const tmp = `${DATA_FILE}.tmp`;
    await fs.writeFile(tmp, JSON.stringify(store), { mode: 0o600 });
    await fs.rename(tmp, DATA_FILE);
  });
  return saveChain;
}

function sendJson(res, status, data) {
  const body = JSON.stringify(data);
  res.writeHead(status, {
    'content-type': 'application/json; charset=utf-8',
    'content-length': Buffer.byteLength(body),
    'cache-control': 'no-store',
    'access-control-allow-origin': '*',
    'access-control-allow-headers': 'authorization, content-type',
    'access-control-allow-methods': 'GET, POST, OPTIONS'
  });
  res.end(body);
}
function fail(res, status, error) { sendJson(res, status, { error }); }
async function readJson(req) {
  let raw = '';
  for await (const chunk of req) {
    raw += chunk;
    if (Buffer.byteLength(raw) > MAX_BODY) throw Object.assign(new Error('Request body too large.'), { status: 413 });
  }
  if (!raw) return {};
  try { return JSON.parse(raw); }
  catch { throw Object.assign(new Error('Invalid JSON.'), { status: 400 }); }
}
function rateLimit(req, res) {
  const authRoute = req.url?.startsWith('/api/register') || req.url?.startsWith('/api/login');
  const clientIp = req.socket.remoteAddress || 'unknown';
  const key = `${clientIp}:${authRoute ? 'auth' : 'general'}`;
  const now = Date.now();
  let bucket = rateBuckets.get(key);
  if (!bucket || now - bucket.start > 60_000) bucket = { start: now, count: 0 };
  bucket.count++;
  rateBuckets.set(key, bucket);
  const limit = authRoute ? 25 : 180;
  if (bucket.count > limit) { fail(res, 429, 'Too many requests.'); return false; }
  if (rateBuckets.size > 5000) {
    for (const [k, v] of rateBuckets) if (now - v.start > 120_000) rateBuckets.delete(k);
  }
  return true;
}
function sessionUser(req) {
  const header = req.headers.authorization || '';
  const token = header.startsWith('Bearer ') ? header.slice(7) : '';
  if (!token) return null;
  const hash = sha256(`${token}.${signingSecret}`);
  const session = store.sessions.find(s => s.tokenHash === hash && s.expiresAt > Date.now());
  return session ? store.users.find(u => u.id === session.userId) || null : null;
}
function issueSession(user) {
  const token = crypto.randomBytes(32).toString('base64url');
  store.sessions = store.sessions.filter(s => s.expiresAt > Date.now());
  store.sessions.push({ tokenHash: sha256(`${token}.${signingSecret}`), userId: user.id, expiresAt: Date.now() + SESSION_DAYS * 86400_000 });
  return token;
}
function isFriend(a, b) { return store.friendships.some(f => f.key === pairKey(a, b)); }
function sendToUser(userId, payload) {
  const sockets = socketsByUser.get(userId);
  if (!sockets) return;
  const data = JSON.stringify(payload);
  for (const ws of sockets) if (ws.readyState === WebSocket.OPEN) ws.send(data);
}
function endCall(callId, reason, notify = true) {
  const call = activeCalls.get(callId);
  if (!call) return;
  if (call.timeout) clearTimeout(call.timeout);
  activeCalls.delete(callId);
  callByUser.delete(call.callerId);
  callByUser.delete(call.calleeId);
  if (notify) {
    const packet = { type: 'call_ended', callId, reason };
    sendToUser(call.callerId, packet);
    sendToUser(call.calleeId, packet);
  }
}
function relayCallAudio(fromUserId, data) {
  const callId = callByUser.get(fromUserId);
  const call = callId && activeCalls.get(callId);
  if (!call || call.status !== 'active' || data.length > 2048) return;
  const toUserId = call.callerId === fromUserId ? call.calleeId : call.callerId;
  const sockets = socketsByUser.get(toUserId);
  if (!sockets) return;
  for (const ws of sockets) if (ws.readyState === WebSocket.OPEN) ws.send(data, { binary: true });
}
function onlineIds() {
  return [...socketsByUser.entries()].filter(([, sockets]) => sockets.size).map(([id]) => id);
}
function updatePresence(userId, online) {
  const user = store.users.find(u => u.id === userId);
  if (!user) return;
  for (const f of store.friendships) {
    if (f.key.split(':').includes(userId)) {
      const other = f.key.split(':').find(id => id !== userId);
      sendToUser(other, { type: 'presence', userId, username: user.username, online });
    }
  }
}

async function route(req, res) {
  if (req.method === 'OPTIONS') {
    res.writeHead(204, {
      'access-control-allow-origin': '*',
      'access-control-allow-headers': 'authorization, content-type',
      'access-control-allow-methods': 'GET, POST, OPTIONS'
    });
    res.end();
    return;
  }
  if (!rateLimit(req, res)) return;
  const url = new URL(req.url, `http://${req.headers.host || 'localhost'}`);
  const method = req.method;

  if (method === 'GET' && url.pathname === '/health') return sendJson(res, 200, { ok: true, service: 'minephone', version: '0.3.0' });

  if (method === 'POST' && url.pathname === '/api/register') {
    const body = await readJson(req);
    const username = String(body.username || '').trim();
    const password = String(body.password || '');
    if (!/^[a-zA-Z0-9_]{3,16}$/.test(username)) return fail(res, 400, 'Username must be 3–16 characters (letters, numbers, underscore).');
    if (password.length < 10 || password.length > 128) return fail(res, 400, 'Password must be 10–128 characters.');
    if (store.users.some(u => u.username.toLowerCase() === username.toLowerCase())) return fail(res, 409, 'Username is already taken.');
    const salt = crypto.randomBytes(16).toString('hex');
    const passwordHash = await new Promise((resolve, reject) => crypto.scrypt(password, salt, 64, (err, key) => err ? reject(err) : resolve(key.toString('hex'))));
    // Re-check after the async hash to avoid duplicate usernames during concurrent sign-ups.
    if (store.users.some(u => u.username.toLowerCase() === username.toLowerCase())) return fail(res, 409, 'Username is already taken.');
    const user = { id: crypto.randomUUID(), username, salt, passwordHash, createdAt: new Date().toISOString() };
    store.users.push(user);
    const token = issueSession(user);
    await persist();
    return sendJson(res, 201, { token, user: publicUser(user) });
  }

  if (method === 'POST' && url.pathname === '/api/login') {
    const body = await readJson(req);
    const username = String(body.username || '').trim();
    const password = String(body.password || '');
    if (password.length > 128) return fail(res, 400, 'Password must be at most 128 characters.');
    const user = store.users.find(u => u.username.toLowerCase() === username.toLowerCase());
    if (!user) return fail(res, 401, 'Invalid username or password.');
    const actual = await new Promise((resolve, reject) => crypto.scrypt(password, user.salt, 64, (err, key) => err ? reject(err) : resolve(key.toString('hex'))));
    const a = Buffer.from(actual, 'hex'), b = Buffer.from(user.passwordHash, 'hex');
    if (a.length !== b.length || !crypto.timingSafeEqual(a, b)) return fail(res, 401, 'Invalid username or password.');
    const token = issueSession(user);
    await persist();
    return sendJson(res, 200, { token, user: publicUser(user) });
  }

  const user = sessionUser(req);
  if (!user) return fail(res, 401, 'Please sign in to MinePhone.');

  if (method === 'POST' && url.pathname === '/api/logout') {
    const header = req.headers.authorization || '';
    const token = header.startsWith('Bearer ') ? header.slice(7) : '';
    const tokenHash = sha256(`${token}.${signingSecret}`);
    store.sessions = store.sessions.filter(session => session.tokenHash !== tokenHash);
    await persist();
    const callId = callByUser.get(user.id);
    if (callId) endCall(callId, 'signed_out');
    const sockets = socketsByUser.get(user.id);
    if (sockets) for (const ws of sockets) ws.close(4401, 'Signed out');
    return sendJson(res, 200, { ok: true });
  }

  if (method === 'GET' && url.pathname === '/api/me') return sendJson(res, 200, { user: publicUser(user) });

  if (method === 'GET' && url.pathname === '/api/users/search') {
    const q = String(url.searchParams.get('q') || '').trim().toLowerCase();
    if (q.length < 2) return fail(res, 400, 'Enter at least 2 characters.');
    const users = store.users.filter(u => u.id !== user.id && u.username.toLowerCase().includes(q)).slice(0, 20).map(u => ({ ...publicUser(u), online: onlineIds().includes(u.id), friend: isFriend(user.id, u.id) }));
    return sendJson(res, 200, { users });
  }

  if (method === 'GET' && url.pathname === '/api/friends') {
    const ids = store.friendships.filter(f => f.key.split(':').includes(user.id)).map(f => f.key.split(':').find(id => id !== user.id));
    const friends = ids.map(id => store.users.find(u => u.id === id)).filter(Boolean).map(u => ({ ...publicUser(u), online: onlineIds().includes(u.id) }));
    return sendJson(res, 200, { friends });
  }

  if (method === 'GET' && url.pathname === '/api/friend-requests') {
    const requests = store.requests.filter(r => r.toId === user.id && r.status === 'pending').map(r => ({ id: r.id, from: publicUser(store.users.find(u => u.id === r.fromId)) }));
    return sendJson(res, 200, { requests });
  }

  if (method === 'POST' && url.pathname === '/api/friends/request') {
    const body = await readJson(req);
    const target = store.users.find(u => u.id === String(body.userId || ''));
    if (!target || target.id === user.id) return fail(res, 404, 'User not found.');
    if (isFriend(user.id, target.id)) return fail(res, 409, 'You are already friends.');
    const existing = store.requests.find(r => r.status === 'pending' && ((r.fromId === user.id && r.toId === target.id) || (r.fromId === target.id && r.toId === user.id)));
    if (existing) return fail(res, 409, 'A request already exists.');
    const request = { id: crypto.randomUUID(), fromId: user.id, toId: target.id, status: 'pending', createdAt: new Date().toISOString() };
    store.requests.push(request);
    await persist();
    sendToUser(target.id, { type: 'friend_request', from: publicUser(user) });
    return sendJson(res, 201, { ok: true });
  }

  if (method === 'POST' && url.pathname === '/api/friends/accept') {
    const body = await readJson(req);
    const request = store.requests.find(r => r.id === String(body.requestId || '') && r.toId === user.id && r.status === 'pending');
    if (!request) return fail(res, 404, 'Friend request not found.');
    request.status = 'accepted';
    store.friendships.push({ key: pairKey(user.id, request.fromId), createdAt: new Date().toISOString() });
    await persist();
    const other = store.users.find(u => u.id === request.fromId);
    sendToUser(request.fromId, { type: 'friend_added', user: publicUser(user) });
    return sendJson(res, 200, { ok: true, friend: publicUser(other) });
  }

  if (method === 'GET' && url.pathname === '/api/messages') {
    const otherId = String(url.searchParams.get('with') || '');
    if (!isFriend(user.id, otherId)) return fail(res, 403, 'You can only message a friend.');
    const messages = store.messages.filter(m => (m.fromId === user.id && m.toId === otherId) || (m.fromId === otherId && m.toId === user.id)).slice(-100);
    return sendJson(res, 200, { messages: messages.map(m => ({ id: m.id, fromId: m.fromId, toId: m.toId, text: m.text, createdAt: m.createdAt })) });
  }

  if (method === 'POST' && url.pathname === '/api/messages') {
    const body = await readJson(req);
    const toId = String(body.toId || '');
    const text = String(body.text || '').trim();
    if (!isFriend(user.id, toId)) return fail(res, 403, 'You can only message a friend.');
    if (!text || text.length > MAX_MESSAGE) return fail(res, 400, `Message must be 1–${MAX_MESSAGE} characters.`);
    const message = { id: crypto.randomUUID(), fromId: user.id, toId, text, createdAt: new Date().toISOString() };
    store.messages.push(message);
    if (store.messages.length > 100_000) store.messages.splice(0, store.messages.length - 100_000);
    await persist();
    const packet = { type: 'message', message };
    sendToUser(user.id, packet);
    sendToUser(toId, packet);
    return sendJson(res, 201, { message });
  }

  return fail(res, 404, 'Endpoint not found.');
}

function normalizeBasePath(value) {
  const trimmed = String(value || '').trim();
  if (!trimmed || trimmed === '/') return '';
  return '/' + trimmed.replace(/^\/+|\/+$/g, '');
}

async function attachMinePhone({ app, server, basePath = '/minephone' }) {
  if (!app || typeof app.use !== 'function') {
    throw new TypeError('attachMinePhone requires an Express app.');
  }
  if (!server || typeof server.on !== 'function') {
    throw new TypeError('attachMinePhone requires an HTTP server.');
  }
  const prefix = normalizeBasePath(basePath);
  const wsPath = `${prefix}/ws` || '/ws';
  signingSecret = await loadSigningSecret();
  await loadStore();

  app.use(prefix || '/', (req, res, next) => {
    route(req, res).catch(error => {
      console.error('[MINEPHONE] Request error:', error);
      if (!res.headersSent) fail(res, error.status || 500, error.status ? error.message : 'Internal server error.');
      else res.destroy();
    });
  });

  const wss = new WebSocketServer({ noServer: true, maxPayload: 16 * 1024 });
  server.on('upgrade', (req, socket, head) => {
    let pathname;
    try {
      pathname = new URL(req.url, `http://${req.headers.host || 'localhost'}`).pathname;
    } catch {
      socket.destroy();
      return;
    }
    // Leave unrelated upgrade requests to any other service sharing this HTTP server.
    if (pathname !== wsPath) return;
    wss.handleUpgrade(req, socket, head, ws => wss.emit('connection', ws));
  });

  wss.on('connection', ws => {
    let userId = null;
    const authTimer = setTimeout(() => { if (!userId) ws.close(4401, 'Authentication required'); }, 8000);
    ws.on('message', async (raw, isBinary) => {
      if (isBinary) {
        if (!userId) { ws.close(4401, 'Authentication required'); return; }
        relayCallAudio(userId, raw);
        return;
      }
      let packet;
      try { packet = JSON.parse(raw.toString()); } catch { ws.close(4400, 'Invalid JSON'); return; }
      if (!userId) {
        if (packet.type !== 'auth' || typeof packet.token !== 'string') { ws.close(4401, 'Authentication required'); return; }
        const hash = sha256(`${packet.token}.${signingSecret}`);
        const session = store.sessions.find(s => s.tokenHash === hash && s.expiresAt > Date.now());
        const found = session && store.users.find(u => u.id === session.userId);
        if (!found) { ws.close(4401, 'Invalid session'); return; }
        userId = found.id;
        clearTimeout(authTimer);
        if (!socketsByUser.has(userId)) socketsByUser.set(userId, new Set());
        socketsByUser.get(userId).add(ws);
        ws.send(JSON.stringify({ type: 'ready', user: publicUser(found) }));
        const friendIds = store.friendships
          .filter(f => f.key.split(':').includes(userId))
          .map(f => f.key.split(':').find(id => id !== userId));
        ws.send(JSON.stringify({ type: 'presence_snapshot', onlineUserIds: friendIds.filter(id => socketsByUser.has(id)) }));
        updatePresence(userId, true);
        return;
      }

      if (packet.type === 'ping') {
        ws.send(JSON.stringify({ type: 'pong', at: Date.now() }));
        return;
      }

      if (packet.type === 'call_start') {
        const targetId = String(packet.toId || '');
        const target = store.users.find(candidate => candidate.id === targetId);
        if (!target || !isFriend(userId, targetId)) { ws.send(JSON.stringify({ type: 'call_error', error: 'Calls are only allowed with friends.' })); return; }
        if (!socketsByUser.has(targetId)) { ws.send(JSON.stringify({ type: 'call_error', error: 'This friend is offline.' })); return; }
        if (callByUser.has(userId) || callByUser.has(targetId)) { ws.send(JSON.stringify({ type: 'call_error', error: 'One of the users is already in a call.' })); return; }
        const callId = crypto.randomUUID();
        const call = { id: callId, callerId: userId, calleeId: targetId, status: 'ringing', createdAt: Date.now() };
        call.timeout = setTimeout(() => endCall(callId, 'no_answer'), 30_000);
        call.timeout.unref?.();
        activeCalls.set(callId, call);
        callByUser.set(userId, callId);
        callByUser.set(targetId, callId);
        const caller = store.users.find(candidate => candidate.id === userId);
        sendToUser(targetId, { type: 'call_invite', callId, from: publicUser(caller) });
        sendToUser(userId, { type: 'call_ringing', callId, to: publicUser(target) });
        return;
      }

      if (packet.type === 'call_accept' || packet.type === 'call_reject') {
        const callId = callByUser.get(userId);
        const call = callId && activeCalls.get(callId);
        if (!call || call.calleeId !== userId || call.id !== String(packet.callId || '') || call.status !== 'ringing') {
          ws.send(JSON.stringify({ type: 'call_error', error: 'There is no incoming call to answer.' }));
          return;
        }
        const caller = store.users.find(candidate => candidate.id === call.callerId);
        const callee = store.users.find(candidate => candidate.id === userId);
        if (packet.type === 'call_reject') {
          endCall(call.id, 'rejected');
          sendToUser(call.callerId, { type: 'call_rejected', callId: call.id, peer: publicUser(callee) });
        } else {
          if (call.timeout) clearTimeout(call.timeout);
          call.timeout = null;
          call.status = 'active';
          sendToUser(call.callerId, { type: 'call_active', callId: call.id, peer: publicUser(callee) });
          sendToUser(call.calleeId, { type: 'call_active', callId: call.id, peer: publicUser(caller) });
        }
        return;
      }

      if (packet.type === 'call_end') {
        const callId = callByUser.get(userId);
        const call = callId && activeCalls.get(callId);
        if (call && (!packet.callId || call.id === String(packet.callId))) endCall(call.id, 'ended');
      }
    });
    ws.on('close', () => {
      clearTimeout(authTimer);
      if (!userId) return;
      const set = socketsByUser.get(userId);
      if (set) {
        set.delete(ws);
        if (!set.size) {
          socketsByUser.delete(userId);
          updatePresence(userId, false);
          const callId = callByUser.get(userId);
          if (callId) endCall(callId, 'connection_lost');
        }
      }
    });
  });

  server.once('close', () => {
    for (const sockets of socketsByUser.values()) {
      for (const ws of sockets) ws.close(1001, 'Server shutting down');
    }
    wss.close();
  });

  console.log(`[MINEPHONE] API mounted at ${prefix || '/'} (WebSocket: ${wsPath})`);
  console.log(`[MINEPHONE] Data file: ${DATA_FILE}`);
  return { wss, basePath: prefix, wsPath };
}

if (require.main === module) {
  const express = require('express');
  const standaloneApp = express();
  const standaloneServer = http.createServer(standaloneApp);
  const PORT = Number(process.env.PORT || 8080);
  const HOST = process.env.HOST || '0.0.0.0';
  attachMinePhone({ app: standaloneApp, server: standaloneServer, basePath: process.env.MINEPHONE_BASE_PATH || '' })
    .then(() => standaloneServer.listen(PORT, HOST, () => {
      console.log(`[MINEPHONE] Standalone backend listening on http://${HOST}:${PORT}`);
    }))
    .catch(error => {
      console.error('[MINEPHONE] Could not initialize backend:', error);
      process.exitCode = 1;
    });
}

module.exports = { attachMinePhone };
