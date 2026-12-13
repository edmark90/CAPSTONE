// Run only against the demo Realtime Database emulator; never a production database.
const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const host = process.env.FIREBASE_DATABASE_EMULATOR_HOST;
assert(host, 'Start with firebase emulators:exec --only database --project demo-smartplantcare');
const base = `http://${host}`;
const namespace = 'demo-smartplantcare-default-rtdb';
const deviceId = 'irrigation-test';
const path = `/devices/${deviceId}`;
const encode = value => Buffer.from(JSON.stringify(value)).toString('base64url');
function token(uid, extra = {}) {
  const now = Math.floor(Date.now() / 1000);
  return `${encode({ alg: 'none', typ: 'JWT' })}.${encode({
    iss: 'https://securetoken.google.com/demo-smartplantcare', aud: 'demo-smartplantcare',
    iat: now, exp: now + 3600, auth_time: now, sub: uid, user_id: uid,
    firebase: { sign_in_provider: 'password' }, ...extra,
  })}.`;
}
const owner = token('owner');
const operator = token('operator');
const viewer = token('viewer');
const hardware = token('esp32', { role: 'device', deviceId });
async function request(method, node, value, auth = 'owner') {
  const response = await fetch(`${base}${node}.json?ns=${namespace}${auth === 'owner' ? '' : `&auth=${encodeURIComponent(auth)}`}`, {
    method, headers: { 'Content-Type': 'application/json', ...(auth === 'owner' ? { Authorization: 'Bearer owner' } : {}) },
    body: value === undefined ? undefined : JSON.stringify(value),
  });
  return { status: response.status, body: await response.text() };
}
const ok = result => assert.equal(result.status, 200, result.body);
const denied = result => assert.equal(result.status, 401, result.body);
const timestamp = { '.sv': 'timestamp' };
function command(overrides = {}) {
  return { type: 'WATER_CROP', state: 'PENDING', protocolVersion: 2,
    expectedBootId: 'boot-a', ownershipEpoch: 1, requestedByUid: 'owner',
    createdAt: timestamp, expiresAt: Date.now() + 9000, crop: 'tomato', durationMs: 4000, ...overrides };
}
function result(id, state, overrides = {}) {
  return { commandId: id, state, reason: state, updatedAt: timestamp,
    ownershipEpoch: 1, bootId: 'boot-a', deviceUptimeMs: 1000, executionDurationMs: 0, ...overrides };
}
async function seed(status = {}) {
  ok(await request('PUT', path, {
    meta: { ownershipState: 'OWNED', ownershipEpoch: 1, ownerUid: 'owner' },
    acl: { ownerUid: 'owner', members: { operator: { role: 'operator' }, viewer: { role: 'viewer' } } },
    status: { online: true, lastSeenAt: Date.now(), bootId: 'boot-a', ready: true,
      commandProtocolVersion: 2, ownershipEpoch: 1, mode: 'OUTDOOR', physicalLoadsEnabled: true,
      pumpState: 'OFF', irrigationState: 'IDLE', reservoirSysState: 'NORMAL',
      rainSuspensionActive: false, emergencyStop: false, faultLockout: false, ...status },
    telemetry: { reservoirValid: true },
  }));
}
let passed = 0;
async function test(name, action) {
  await seed();
  await action();
  passed++;
  console.log(`PASS ${name}`);
}
(async () => {
  const rules = require('node:fs').readFileSync(require('node:path').join(__dirname, '../database.rules.json'), 'utf8');
  const installed = await fetch(`${base}/.settings/rules.json?ns=${namespace}`, {
    method: 'PUT', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer owner' }, body: rules,
  });
  assert.equal(installed.status, 200, await installed.text());
  await test('per-crop soak deadlines are hardware-owned status data', async () => {
    const soakEndsAtMs = { tomato: Date.now() + 180000, chili: Date.now() + 120000, eggplant: 0 };
    ok(await request('PATCH', `${path}/status`, { soakEndsAtMs, lastSeenAt: timestamp }, hardware));
    const readback = await request('GET', `${path}/status/soakEndsAtMs`, undefined, viewer);
    ok(readback);
    assert.deepEqual(JSON.parse(readback.body), soakEndsAtMs);
    denied(await request('PATCH', `${path}/status`, { soakEndsAtMs: { tomato: 0 } }, operator));
  });
  for (const durationMs of [4000, 8000, 12000]) {
    await test(`normal ordered ${durationMs}ms lifecycle and atomic cleanup`, async () => {
      const id = randomUUID();
      ok(await request('PUT', `${path}/commandRequests/${id}`, command({ durationMs }), owner));
      denied(await request('PUT', `${path}/commandResults/${id}`, result(id, 'RUNNING'), hardware));
      for (const state of ['ACKNOWLEDGED', 'RUNNING'])
        ok(await request('PUT', `${path}/commandResults/${id}`, result(id, state), hardware));
      const completed = result(id, 'COMPLETED', { executionDurationMs: durationMs });
      ok(await request('PATCH', path, { [`commandResults/${id}`]: completed, [`commandRequests/${id}`]: null }, hardware));
      denied(await request('PUT', `${path}/commandResults/${id}`, result(id, 'RUNNING'), hardware));
      denied(await request('PUT', `${path}/commandRequests/${id}`, command(), owner));
      ok(await request('PATCH', path, { [`commandResults/${id}`]: completed, [`commandRequests/${id}`]: null }, hardware));
    });
  }
  await test('owner/operator control and viewer isolation', async () => {
    ok(await request('PUT', `${path}/commandRequests/owner`, command(), owner));
    ok(await request('PUT', `${path}/commandRequests/operator`, command({ requestedByUid: 'operator' }), operator));
    denied(await request('PUT', `${path}/commandRequests/viewer`, command({ requestedByUid: 'viewer' }), viewer));
    denied(await request('PUT', `${path}/commandResults/owner`, result('owner', 'COMPLETED'), owner));
    denied(await request('PUT', `${path}/status/ready`, true, owner));
    denied(await request('GET', path, undefined, token('stranger')));
  });
  await test('immutable requests reject duplicate/reordered writes and stale ownership', async () => {
    ok(await request('PUT', `${path}/commandRequests/same`, command(), owner));
    denied(await request('PUT', `${path}/commandRequests/same`, command(), owner));
    denied(await request('PUT', `${path}/commandRequests/same/state`, 'PROCESSED', owner));
    denied(await request('PUT', `${path}/commandRequests/old-owner`, command({ ownershipEpoch: 0 }), owner));
  });
  await test('legacy, expired, future and delayed offline requests rejected', async () => {
    for (const overrides of [{ protocolVersion: 1 }, { expectedBootId: '' },
      { expiresAt: Date.now() - 1 }, { createdAt: Date.now() - 60000 },
      { createdAt: Date.now() + 60000 }, { expiresAt: Date.now() + 60000 }, { durationMs: -1 }])
      denied(await request('PUT', `${path}/commandRequests/${randomUUID()}`, command(overrides), owner));
  });
  for (const status of [{ online: false }, { ready: false }, { lastSeenAt: Date.now() - 60000 },
    { bootId: 'boot-b' }, { reservoirSysState: 'EMPTY' }, { reservoirSysState: 'SENSOR_FAULT' },
    { pumpState: 'ON' }, { rainSuspensionActive: true }, { emergencyStop: true }]) {
    await test(`hardware admission ${JSON.stringify(status)}`, async () => {
      await seed(status);
      denied(await request('PUT', `${path}/commandRequests/${randomUUID()}`, command(), owner));
      ok(await request('PUT', `${path}/commandRequests/${randomUUID()}`, command({ type: 'STOP_WATERING', expectedBootId: status.bootId || 'boot-a' }), owner));
    });
  }
  for (const prior of [null, 'ACKNOWLEDGED', 'RUNNING', 'COMPLETED']) {
    await test(`reboot reconciliation after ${prior || 'PENDING'}`, async () => {
      const id = randomUUID();
      ok(await request('PUT', `${path}/commandRequests/${id}`, command(), owner));
      if (prior) ok(await request('PUT', `${path}/commandResults/${id}`, result(id, prior), 'owner'));
      ok(await request('PATCH', `${path}/status`, { bootId: 'boot-b', lastSeenAt: Date.now() }));
      denied(await request('PUT', `${path}/commandRequests/old-boot`, command(), owner));
      const recovery = { [`commandRequests/${id}`]: null };
      if (prior !== 'COMPLETED') recovery[`commandResults/${id}`] = result(id, 'FAILED', { bootId: 'boot-b' });
      ok(await request('PATCH', path, recovery, hardware));
    });
  }
  await test('cancellation and expiration are terminal', async () => {
    for (const state of ['CANCELLED', 'EXPIRED', 'FAILED']) {
      const id = randomUUID();
      ok(await request('PUT', `${path}/commandRequests/${id}`, command(), owner));
      ok(await request('PUT', `${path}/commandResults/${id}`, result(id, state), hardware));
      denied(await request('PUT', `${path}/commandResults/${id}`, result(id, 'ACKNOWLEDGED'), hardware));
    }
  });
  await test('atomic weather permissions, expiry and saved location', async () => {
    ok(await request('PUT', `${path}/meta/location`, {lat: 14.5, lon: 120.9}));
    const at = Date.now();
    const weather = {provider: 'open-meteo-gps-android', valid: true, lat: 14.5, lon: 120.9,
      rainProbabilityPct: 70, fetchedAt: at, validUntil: at + 3600000};
    const historyPath = `deviceHistory/${deviceId}/weatherDays/2026-12-09/${at}`;
    const patch = {[`devices/${deviceId}/weather`]: weather, [historyPath]: weather};
    ok(await request('PATCH', '/', patch, owner));
    ok(await request('PATCH', '/', patch, operator));
    denied(await request('PATCH', '/', patch, viewer));
    denied(await request('DELETE', `/${historyPath}`, undefined, operator));
    denied(await request('PUT', `/${historyPath}`, {...weather, rainProbabilityPct: 30}, operator));
    denied(await request('PATCH', '/', {...patch, [`devices/${deviceId}/weather`]: {...weather, lat: 22}}, operator));
    denied(await request('PUT', `${path}/weather`, {...weather, fetchedAt: at - 1}, owner));
    denied(await request('PUT', `/${historyPath}`, {...weather, validUntil: at + 3600001}, operator));
    denied(await request('PUT', `/deviceHistory/${deviceId}/days/2026-12-09/hours/00`, {sampleCount: 20}, operator));
    ok(await request('PATCH', path, {'status/online': false}));
    ok(await request('GET', `/deviceHistory/${deviceId}`, undefined, viewer));
  });
  await test('hardware history atomic retries preserve previous records while offline', async () => {
    const day = `/deviceHistory/${deviceId}/days/2026-12-09`;
    ok(await request('PUT', day, {dateKey: '2026-12-09', irrigations: {legacy: {durationMs: 4000}}}));
    const record = {irrigationId: 'irr_new', durationMs: 8000, startedAt: Date.now() - 8000, endedAt: Date.now()};
    const patch = {'irrigations/irr_new': record, dateKey: '2026-12-09', updatedAt: timestamp};
    ok(await request('PATCH', day, patch, hardware));
    ok(await request('PATCH', day, patch, hardware));
    ok(await request('PATCH', path, {'status/online': false}));
    const read = await request('GET', day, undefined, viewer);
    ok(read);
    const stored = JSON.parse(read.body);
    assert.equal(Object.keys(stored.irrigations).length, 2);
    assert.deepEqual(stored.irrigations.irr_new, record);
    assert.equal(stored.irrigations.legacy.durationMs, 4000);
  });
  console.log(`${passed} irrigation rules scenarios passed`);
})().catch(error => { console.error(error); process.exitCode = 1; });
