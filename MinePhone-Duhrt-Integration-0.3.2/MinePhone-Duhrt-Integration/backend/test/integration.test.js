'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { spawn } = require('node:child_process');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const fs = require('node:fs/promises');
const WebSocket = require('ws');

function freePort() {
  return new Promise((resolve, reject) => {
    const server = net.createServer();
    server.once('error', reject);
    server.listen(0, '127.0.0.1', () => {
      const port = server.address().port;
      server.close(error => error ? reject(error) : resolve(port));
    });
  });
}

function waitForPacket(socket, predicate, timeoutMs = 5000) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => cleanup(new Error('Timed out waiting for WebSocket packet.')), timeoutMs);
    const onMessage = (data, isBinary) => {
      if (isBinary) return;
      let packet;
      try { packet = JSON.parse(data.toString()); } catch { return; }
      if (predicate(packet)) cleanup(null, packet);
    };
    function cleanup(error, result) {
      clearTimeout(timer);
      socket.off('message', onMessage);
      if (error) reject(error);
      else resolve(result);
    }
    socket.on('message', onMessage);
  });
}

function waitForBinary(socket, timeoutMs = 5000) {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => cleanup(new Error('Timed out waiting for audio frame.')), timeoutMs);
    const onMessage = (data, isBinary) => {
      if (isBinary) cleanup(null, data);
    };
    function cleanup(error, result) {
      clearTimeout(timer);
      socket.off('message', onMessage);
      if (error) reject(error);
      else resolve(result);
    }
    socket.on('message', onMessage);
  });
}

async function jsonRequest(baseUrl, route, { method = 'GET', token, body } = {}) {
  const response = await fetch(`${baseUrl}${route}`, {
    method,
    headers: {
      ...(token ? { authorization: `Bearer ${token}` } : {}),
      ...(body ? { 'content-type': 'application/json' } : {})
    },
    body: body ? JSON.stringify(body) : undefined
  });
  const payload = await response.json();
  return { status: response.status, payload };
}

async function connectSocket(baseUrl, token) {
  const socketUrl = baseUrl.replace(/^http/, 'ws') + '/ws';
  const socket = new WebSocket(socketUrl);
  await new Promise((resolve, reject) => {
    socket.once('open', resolve);
    socket.once('error', reject);
  });
  const ready = waitForPacket(socket, packet => packet.type === 'ready');
  socket.send(JSON.stringify({ type: 'auth', token }));
  await ready;
  return socket;
}

test('accounts, friendships, offline messages, live events and voice-call relay', async t => {
  const dataDir = await fs.mkdtemp(path.join(os.tmpdir(), 'minephone-test-'));
  const dataFile = path.join(dataDir, 'minephone.json');
  const port = await freePort();
  const baseUrl = `http://127.0.0.1:${port}/minephone`;
  const secret = 'integration-test-secret-at-least-32-characters';
  const server = spawn(process.execPath, ['src/server.js'], {
    cwd: path.resolve(__dirname, '..'),
    env: { ...process.env, HOST: '127.0.0.1', PORT: String(port), MINEPHONE_DATA_FILE: dataFile, MINEPHONE_TOKEN_SECRET: secret, MINEPHONE_BASE_PATH: '/minephone' },
    stdio: ['ignore', 'pipe', 'pipe']
  });
  let serverOutput = '';
  server.stdout.on('data', chunk => { serverOutput += chunk.toString(); });
  server.stderr.on('data', chunk => { serverOutput += chunk.toString(); });
  let aliceSocket;
  let bobSocket;

  t.after(async () => {
    for (const socket of [aliceSocket, bobSocket]) {
      if (socket && socket.readyState === WebSocket.OPEN) socket.close();
    }
    if (server.exitCode === null) server.kill('SIGTERM');
    await new Promise(resolve => {
      if (server.exitCode !== null) return resolve();
      server.once('exit', resolve);
      setTimeout(resolve, 1500).unref?.();
    });
    await fs.rm(dataDir, { recursive: true, force: true });
  });

  let healthy = false;
  for (let attempt = 0; attempt < 50; attempt++) {
    try {
      const response = await fetch(`${baseUrl}/health`);
      if (response.ok) { healthy = true; break; }
    } catch { /* The child server may still be starting. */ }
    await new Promise(resolve => setTimeout(resolve, 100));
  }
  assert.equal(healthy, true, `Backend did not start. Output: ${serverOutput}`);

  const aliceResult = await jsonRequest(baseUrl, '/api/register', {
    method: 'POST', body: { username: 'Alice_Mine', password: 'a-very-strong-test-password' }
  });
  const bobResult = await jsonRequest(baseUrl, '/api/register', {
    method: 'POST', body: { username: 'Bob_Mine', password: 'another-strong-test-password' }
  });
  assert.equal(aliceResult.status, 201);
  assert.equal(bobResult.status, 201);
  const alice = aliceResult.payload;
  const bob = bobResult.payload;

  const duplicate = await jsonRequest(baseUrl, '/api/register', {
    method: 'POST', body: { username: 'ALICE_MINE', password: 'a-different-strong-password' }
  });
  assert.equal(duplicate.status, 409);

  const search = await jsonRequest(baseUrl, '/api/users/search?q=Bob', { token: alice.token });
  assert.equal(search.status, 200);
  const bobId = search.payload.users[0].id;
  const request = await jsonRequest(baseUrl, '/api/friends/request', {
    method: 'POST', token: alice.token, body: { userId: bobId }
  });
  assert.equal(request.status, 201);
  const incoming = await jsonRequest(baseUrl, '/api/friend-requests', { token: bob.token });
  assert.equal(incoming.payload.requests.length, 1);
  const accepted = await jsonRequest(baseUrl, '/api/friends/accept', {
    method: 'POST', token: bob.token, body: { requestId: incoming.payload.requests[0].id }
  });
  assert.equal(accepted.status, 200);

  bobSocket = await connectSocket(baseUrl, bob.token);
  aliceSocket = await connectSocket(baseUrl, alice.token);
  const presenceFriends = await jsonRequest(baseUrl, '/api/friends', { token: alice.token });
  assert.equal(presenceFriends.payload.friends.find(friend => friend.id === bobId).online, true);

  const invite = waitForPacket(bobSocket, packet => packet.type === 'call_invite');
  const ringing = waitForPacket(aliceSocket, packet => packet.type === 'call_ringing');
  aliceSocket.send(JSON.stringify({ type: 'call_start', toId: bobId }));
  const [incomingCall, outgoingCall] = await Promise.all([invite, ringing]);
  assert.ok(incomingCall.callId);
  assert.equal(outgoingCall.callId, incomingCall.callId);

  const aliceActive = waitForPacket(aliceSocket, packet => packet.type === 'call_active');
  const bobActive = waitForPacket(bobSocket, packet => packet.type === 'call_active');
  bobSocket.send(JSON.stringify({ type: 'call_accept', callId: incomingCall.callId }));
  await Promise.all([aliceActive, bobActive]);

  const audioFrame = waitForBinary(bobSocket);
  aliceSocket.send(Buffer.alloc(640, 7));
  const receivedFrame = await audioFrame;
  assert.equal(receivedFrame.length, 640);
  assert.equal(receivedFrame[0], 7);

  const ended = waitForPacket(bobSocket, packet => packet.type === 'call_ended');
  aliceSocket.send(JSON.stringify({ type: 'call_end', callId: incomingCall.callId }));
  await ended;

  const liveMessage = waitForPacket(bobSocket, packet => packet.type === 'message');
  const sent = await jsonRequest(baseUrl, '/api/messages', {
    method: 'POST', token: alice.token, body: { toId: bobId, text: 'Hello while online' }
  });
  assert.equal(sent.status, 201);
  assert.equal((await liveMessage).message.text, 'Hello while online');

  await new Promise(resolve => { bobSocket.once('close', resolve); bobSocket.close(1000, 'going offline'); });
  const offlineSent = await jsonRequest(baseUrl, '/api/messages', {
    method: 'POST', token: alice.token, body: { toId: bobId, text: 'Delivered while offline' }
  });
  assert.equal(offlineSent.status, 201);
  const offlineHistory = await jsonRequest(baseUrl, `/api/messages?with=${encodeURIComponent(alice.user.id)}`, { token: bob.token });
  assert.ok(offlineHistory.payload.messages.some(message => message.text === 'Delivered while offline'));

  const logout = await jsonRequest(baseUrl, '/api/logout', { method: 'POST', token: alice.token, body: {} });
  assert.equal(logout.status, 200);
  const revoked = await jsonRequest(baseUrl, '/api/me', { token: alice.token });
  assert.equal(revoked.status, 401);
});
