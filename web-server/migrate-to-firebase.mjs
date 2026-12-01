import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { FarmNavStore } from './db.mjs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const PROJECT_ID = 'farmer-teams';
const API_KEY = 'AIzaSyDlEW8VW0TJJU9NM7_aF9e17pj13-cJBTY';
const ADMIN_EMAIL = 'admin@farmnav.app';
const ADMIN_PASSWORD = process.env.ADMIN_PASSWORD || 'admin123';

function toFirestoreValue(val) {
  if (val === null || val === undefined) return { nullValue: null };
  if (typeof val === 'boolean') return { booleanValue: val };
  if (typeof val === 'number') {
    return Number.isInteger(val) ? { integerValue: String(val) } : { doubleValue: val };
  }
  if (typeof val === 'string') return { stringValue: val };
  if (Array.isArray(val)) {
    return { arrayValue: { values: val.map(toFirestoreValue) } };
  }
  if (typeof val === 'object') {
    const fields = {};
    for (const [k, v] of Object.entries(val)) {
      if (v !== undefined) fields[k] = toFirestoreValue(v);
    }
    return { mapValue: { fields } };
  }
  return { stringValue: String(val) };
}

function toFirestoreDoc(obj) {
  const fields = {};
  for (const [k, v] of Object.entries(obj)) {
    if (v !== undefined) fields[k] = toFirestoreValue(v);
  }
  return { fields };
}

async function signInOrCreateAdmin() {
  let res = await fetch(
    `https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=${API_KEY}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: ADMIN_EMAIL, password: ADMIN_PASSWORD, returnSecureToken: true })
    }
  );
  let data = await res.json();
  if (res.ok) {
    console.log('✅ 已登入既有 Firebase 維護者帳號:', ADMIN_EMAIL);
    return data;
  }

  // 若尚未建立帳號則自動註冊
  res = await fetch(
    `https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=${API_KEY}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: ADMIN_EMAIL, password: ADMIN_PASSWORD, returnSecureToken: true })
    }
  );
  data = await res.json();
  if (!res.ok) {
    throw new Error(`無法建立 Firebase admin 帳號：${JSON.stringify(data)}`);
  }
  console.log('✅ 已建立 Firebase 維護者帳號:', ADMIN_EMAIL);
  return data;
}

async function writeDoc(token, collection, docId, obj) {
  const url = `https://firestore.googleapis.com/v1/projects/${PROJECT_ID}/databases/(default)/documents/${collection}/${encodeURIComponent(docId)}`;
  const res = await fetch(url, {
    method: 'PATCH',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json'
    },
    body: JSON.stringify(toFirestoreDoc(obj))
  });
  if (!res.ok) {
    const txt = await res.text();
    throw new Error(`寫入 ${collection}/${docId} 失敗 (${res.status}): ${txt}`);
  }
}

async function main() {
  const dbPath = path.join(__dirname, 'data', 'farmnav.sqlite');
  const store = new FarmNavStore(dbPath);
  const snapshot = store.getSnapshot();
  const localUsers = store.listUsers();
  store.close();

  const auth = await signInOrCreateAdmin();
  const token = auth.idToken;
  const adminUid = auth.localId;

  const localAdmin = localUsers.find((u) => u.username === 'admin');
  const now = Date.now();

  await writeDoc(token, 'users', adminUid, {
    id: adminUid,
    username: 'admin',
    displayName: localAdmin?.displayName || '隊長（維護者）',
    role: 'MAINTAINER',
    vehicleRole: localAdmin?.vehicleRole || 'HARVESTER',
    groupId: localAdmin?.groupId || 'group-1',
    createdAt: localAdmin?.createdAt || now,
    updatedAt: now
  });
  console.log('✅ 已寫入 users/' + adminUid);

  for (const g of snapshot.groups) {
    await writeDoc(token, 'team_groups', g.id, {
      id: g.id,
      name: g.name,
      colorHex: g.colorHex || '#EA580C',
      createdAt: g.createdAt || now,
      updatedAt: g.updatedAt || now
    });
  }
  console.log(`✅ 已匯入 ${snapshot.groups.length} 個作業群組`);

  for (const o of snapshot.landowners) {
    await writeDoc(token, 'landowners', o.id, {
      id: o.id,
      name: o.name,
      phone: o.phone || '',
      createdAt: o.createdAt || now,
      updatedAt: o.updatedAt || now
    });
  }
  console.log(`✅ 已匯入 ${snapshot.landowners.length} 位地主`);

  for (const f of snapshot.fields) {
    await writeDoc(token, 'field_plots', f.id, {
      id: f.id,
      landownerId: f.landownerId || null,
      name: f.name,
      ownerName: f.ownerName || '',
      ownerPhone: f.ownerPhone || '',
      entryLat: Number(f.entryLat),
      entryLng: Number(f.entryLng),
      polygon: f.polygon || [],
      areaFen: Number(f.areaFen || 0),
      isAreaAutoCalculated: Boolean(f.isAreaAutoCalculated),
      notes: f.notes || '',
      photoUris: (f.photoUris || []).filter((u) => u.startsWith('fsphoto://') || u.startsWith('http')),
      updatedAt: f.updatedAt || now
    });
  }
  console.log(`✅ 已匯入 ${snapshot.fields.length} 塊農地`);

  for (const t of snapshot.tasks) {
    await writeDoc(token, 'schedule_tasks', t.id, {
      id: t.id,
      fieldId: t.fieldId,
      groupId: t.groupId || null,
      scheduledDate: t.scheduledDate,
      cropSeason: t.cropSeason || '',
      workType: t.workType || 'HARVEST',
      sortOrder: Number(t.sortOrder || 0),
      status: t.status || 'PENDING',
      assignedVehicleId: t.assignedVehicleId || null,
      assignedVehicleName: t.assignedVehicleName || null,
      completedAt: t.completedAt ?? null,
      completedByName: t.completedByName || null,
      updatedAt: t.updatedAt || now
    });
  }
  console.log(`✅ 已匯入 ${snapshot.tasks.length} 筆排程`);

  for (const p of snapshot.pickups) {
    await writeDoc(token, 'grain_pickup_requests', p.id, {
      id: p.id,
      taskId: p.taskId || null,
      fieldId: p.fieldId,
      groupId: p.groupId || null,
      urgency: p.urgency || 'FULL',
      requesterVehicleName: p.requesterVehicleName || '',
      carrierVehicleName: p.carrierVehicleName || null,
      status: p.status || 'WAITING',
      note: p.note || '',
      createdAt: p.createdAt || now,
      updatedAt: p.updatedAt || now
    });
  }
  console.log(`✅ 已匯入 ${snapshot.pickups.length} 筆載穀呼叫紀錄`);

  console.log('\n🎉 所有既有 SQLite 資料已成功搬家至 Firebase Firestore（專案：farmer-teams）！');
}

main().catch((err) => {
  console.error('❌ 匯入失敗:', err);
  process.exit(1);
});
