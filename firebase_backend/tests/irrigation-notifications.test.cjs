// Execute the compiled production trigger with in-memory RTDB and FCM adapters.
// No credentials, production database or real device tokens are used.
const assert = require('node:assert/strict');
const Module = require('node:module');
const originalLoad = Module._load;
const store = new Map();
const sends = [];
const value = data => ({ val: () => data ?? null, exists: () => data != null,
  child: key => value(data?.[key]), forEach: action => Object.entries(data || {}).forEach(([key, val]) => action({ ...value(val), key })) });
const db = { ref: path => ({
  get: async () => value(store.get(path)),
  transaction: async update => {
    const next = update(store.get(path) ?? null);
    if (next === undefined) return { committed: false, snapshot: value(store.get(path)) };
    store.set(path, next); return { committed: true, snapshot: value(next) };
  },
  update: async updates => { store.set(path, { ...store.get(path), ...updates }); },
}) };
const register = (options, run) => ({ options, run });
Module._load = function(name, ...args) {
  if (name === 'firebase-admin') return { initializeApp() {}, database: () => db, firestore: () => ({}),
    messaging: () => ({ sendEachForMulticast: async message => {
      sends.push(message); return { responses: message.tokens.map(() => ({ success: true })) };
    } }) };
  if (name === 'firebase-functions/v2/database') return { onValueCreated: register };
  if (name === 'firebase-functions/v2/https') return { onRequest: register, onCall: register, HttpsError: Error };
  if (name === 'firebase-functions/v2/scheduler') return { onSchedule: register };
  return originalLoad.call(this, name, ...args);
};
const trigger = require('../functions/lib/index.js').onDeviceEventCreated;
Module._load = originalLoad;
const token = 'test-token-at-least-twenty-characters';
store.set('/devices/box/meta', { ownershipState: 'OWNED', ownershipEpoch: 1, ownerUid: 'owner', displayName: 'Test garden' });
store.set('/devices/box/acl/members', { owner: { role: 'owner' }, viewer: { role: 'viewer' } });
store.set('/users/owner/fcmTokens', { token: { token } });
store.set('/users/viewer/fcmTokens', { token: { token: `${token}-viewer` } });
const event = (eventId, type, ownershipEpoch = 1, severity = 'info') => ({ params: { deviceId: 'box', eventId }, data: value({
  type, ownershipEpoch, dedupeKey: `${type}:tomato`, title: type, message: 'Hardware confirmed',
  createdAt: Date.now(), crop: 'tomato', severity,
}) });
(async () => {
  assert.equal(trigger.options.region, 'asia-southeast1');
  for (const id of ['cycle-1', 'cycle-2']) {
    for (const type of ['IRRIGATION_STARTED', 'IRRIGATION_COMPLETED']) {
      const confirmed = event(`${id}-${type}`, type);
      await trigger.run(confirmed);
      await trigger.run(confirmed);
    }
  }
  assert.equal(sends.length, 8, 'Two recipients get every start/end once, including repeated cycles');
  for (const message of sends) {
    assert.equal(message.android.priority, 'high');
    assert.equal(message.data.deviceName, 'Test garden');
    assert.ok(['owner', 'viewer'].includes(message.data.targetUid));
    assert.equal(message.notification, undefined, 'Data-only foreground/background service delivery');
  }
  await trigger.run(event('stale-ownership', 'IRRIGATION_STARTED', 0));
  assert.equal(sends.length, 8);
  store.delete('/devices/box/acl/members');
  await trigger.run(event('owner-fallback', 'IRRIGATION_STARTED'));
  assert.equal(sends.length, 9, 'Authoritative owner is included even without a mirrored ACL member');
  assert.equal(sends.at(-1).data.targetUid, 'owner');
  await trigger.run(event('fault-1', 'DHT_SENSOR_FAULT'));
  await trigger.run(event('fault-2', 'DHT_SENSOR_FAULT'));
  assert.equal(sends.length, 10, 'Existing advisory cooldown remains');
  assert.equal(sends.at(-1).android.priority, 'normal');
  const realNow = Date.now;
  let clock = realNow();
  Date.now = () => clock;
  try {
    for (const [type, severity] of [['RAIN_SENSOR_WET', 'info'], ['RAIN_SUSPENSION_STARTED', 'warning']]) {
      const before = sends.length;
      const first = event(`${type}-first`, type, 1, severity);
      await trigger.run(first);
      await trigger.run(first);
      assert.equal(sends.length, before + 1, `${type} dispatches once`);
      assert.equal(sends.at(-1).android.priority, 'high', `${type} is time-sensitive even with info/warning severity`);
      clock += 20_000;
      await trigger.run(event(`${type}-bounce`, type, 1, severity));
      assert.equal(sends.length, before + 1, `${type} still has anti-spam protection`);
      clock += 61_000;
      await trigger.run(event(`${type}-next-episode`, type, 1, severity));
      assert.equal(sends.length, before + 2, `${type} is not suppressed for 15 minutes`);
      await trigger.run(event(`${type}-stale-owner`, type, 0, severity));
      assert.equal(sends.length, before + 2);
    }
  } finally { Date.now = realNow; }
  console.log('PASS splash and confirmed/offline rain alerts: high priority, repeat cooldown, duplicate suppression and ownership isolation');
  console.log('PASS trigger region, confirmed repeated cycles, duplicate events, recipient tokens, data-only priority, ownership isolation, owner fallback, advisory cooldown');
})().catch(error => { console.error(error); process.exitCode = 1; });
