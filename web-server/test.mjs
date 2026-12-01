import test from 'node:test';
import assert from 'node:assert/strict';
import os from 'node:os';
import path from 'node:path';
import fs from 'node:fs';
import { createFarmNavServer } from './server.mjs';
import { FarmNavStore } from './db.mjs';
import { calculatePolygonAreaFen, distanceKm } from './geo.mjs';

test('刪光所有農地後重啟資料庫，絕不自動復原範例農地', () => {
  const tmpDb = path.join(os.tmpdir(), `farmnav-test-${Date.now()}.sqlite`);
  try {
    const s1 = new FarmNavStore(tmpDb);
    const initialFields = s1.listFields();
    assert.ok(initialFields.length >= 4);
    for (const f of initialFields) {
      s1.deleteField(f.id);
    }
    assert.equal(s1.listFields().length, 0);
    s1.close();

    // 模擬伺服器重啟，開啟同一個 SQLite 檔案
    const s2 = new FarmNavStore(tmpDb);
    assert.equal(s2.listFields().length, 0);
    s2.close();
  } finally {
    fs.rmSync(tmpDb, { force: true });
  }
});

test('台灣農地多邊形面積換算（約 10 分 / 1 甲）', () => {
  const dLat = 100.0 / 111195.0;
  const dLng = 97.0 / 101740.0;
  const poly = [
    { lat: 23.8, lng: 120.46 },
    { lat: 23.8, lng: 120.46 + dLng },
    { lat: 23.8 + dLat, lng: 120.46 + dLng },
    { lat: 23.8 + dLat, lng: 120.46 }
  ];
  const fen = calculatePolygonAreaFen(poly);
  assert.ok(fen > 9.6 && fen < 10.4, `預期約 10 分，實測 ${fen}`);
  assert.ok(distanceKm(23.796, 120.464, 23.796, 120.464) === 0);
});

test('帳號登入、嚴格權限控管（維護者 vs 一般使用者）與雙向同步流程', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'farmnav-srv-'));
  const tmpDb = path.join(tmpDir, 'farmnav.sqlite');
  const { server, store } = createFarmNavServer({ dbPath: tmpDb, port: 0 });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const addr = server.address();
  const base = `http://127.0.0.1:${addr.port}`;

  try {
    // 1. 未登入呼叫 /api/snapshot 應回傳 401
    const unauthRes = await fetch(`${base}/api/snapshot`);
    assert.equal(unauthRes.status, 401);

    // 2. 以維護者 admin 登入（此時只有 admin 上線，driver 未登入不可顯示在地圖）
    const adminLoginRes = await fetch(`${base}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: 'admin', password: 'admin123' })
    });
    assert.equal(adminLoginRes.status, 200);
    const adminAuth = await adminLoginRes.json();
    assert.equal(adminAuth.user.role, 'MAINTAINER');
    const adminHeaders = {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${adminAuth.token}`
    };

    const vehBeforeDriver = await (await fetch(`${base}/api/vehicles`, { headers: adminHeaders })).json();
    const onlineBeforeDriver = vehBeforeDriver.filter((v) => v.isOnline);
    assert.equal(onlineBeforeDriver.length, 1);
    assert.equal(onlineBeforeDriver[0].userId, 'user-admin');

    // 3. 以一般使用者 driver 登入（driver 立刻變為 isOnline = true）
    const driverLoginRes = await fetch(`${base}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: 'driver', password: 'driver123' })
    });
    assert.equal(driverLoginRes.status, 200);
    const driverAuth = await driverLoginRes.json();
    assert.equal(driverAuth.user.role, 'USER');
    const driverHeaders = {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${driverAuth.token}`
    };

    const vehAfterDriver = await (await fetch(`${base}/api/vehicles`, { headers: adminHeaders })).json();
    assert.equal(vehAfterDriver.filter((v) => v.isOnline).length, 2);

    // 登出測試稍後於測試結尾驗證 driver 登出即下線

    // 4. 一般使用者嘗試新增農地、刪除農地、批次加排程、管理帳號 -> 全部必須 403 Forbidden
    const driverCreateField = await fetch(`${base}/api/fields`, {
      method: 'POST',
      headers: driverHeaders,
      body: JSON.stringify({ name: '非法新增田', entryLat: 23.8, entryLng: 120.46 })
    });
    assert.equal(driverCreateField.status, 403);

    const driverDeleteField = await fetch(`${base}/api/fields/demo-field-1`, {
      method: 'DELETE',
      headers: driverHeaders
    });
    assert.equal(driverDeleteField.status, 403);

    const driverBatchTask = await fetch(`${base}/api/tasks/batch`, {
      method: 'POST',
      headers: driverHeaders,
      body: JSON.stringify({ fieldIds: ['demo-field-1'], scheduledDate: '2026-11-30', workType: 'HARVEST' })
    });
    assert.equal(driverBatchTask.status, 403);

    const driverUsersList = await fetch(`${base}/api/users`, { headers: driverHeaders });
    assert.equal(driverUsersList.status, 403);

    // 5. 維護者新增農地與排程 -> 成功
    const createFieldRes = await fetch(`${base}/api/fields`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify({
        name: '維護者新建田',
        ownerName: '黃農友',
        ownerPhone: '0911-222-333',
        entryLat: 23.7999,
        entryLng: 120.4699,
        polygon: [
          { lat: 23.8002, lng: 120.4695 },
          { lat: 23.8002, lng: 120.4702 },
          { lat: 23.7996, lng: 120.4702 },
          { lat: 23.7996, lng: 120.4695 }
        ],
        isAreaAutoCalculated: true
      })
    });
    assert.equal(createFieldRes.status, 200);
    const createdField = await createFieldRes.json();
    assert.ok(createdField.areaFen > 0);

    const batchRes = await fetch(`${base}/api/tasks/batch`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify({
        fieldIds: [createdField.id],
        scheduledDate: '2027-06-15',
        cropSeason: '2027 一期稻',
        workType: 'HARVEST',
        groupId: 'group-1'
      })
    });
    const tasks = await batchRes.json();
    assert.equal(tasks.length, 1);

    // 6. 一般使用者可以回報排程完工與呼叫載穀 -> 成功
    const driverCompleteTask = await fetch(`${base}/api/tasks/${tasks[0].id}/status`, {
      method: 'PATCH',
      headers: driverHeaders,
      body: JSON.stringify({ status: 'COMPLETED' })
    });
    assert.equal(driverCompleteTask.status, 200);
    const completed = await driverCompleteTask.json();
    assert.equal(completed.status, 'COMPLETED');
    assert.equal(completed.completedByName, '阿明（運穀車）');

    const driverPickup = await fetch(`${base}/api/pickups`, {
      method: 'POST',
      headers: driverHeaders,
      body: JSON.stringify({ fieldId: createdField.id, note: '滿槽需要接穀' })
    });
    assert.equal(driverPickup.status, 201);

    // 7. 維護者新增一位新成員帳號並測試登入
    const newUserRes = await fetch(`${base}/api/users`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify({
        username: 'ahong',
        displayName: '阿宏（2號割稻機）',
        password: 'pass1234',
        role: 'USER',
        vehicleRole: 'HARVESTER'
      })
    });
    assert.equal(newUserRes.status, 201);

    const ahongLogin = await fetch(`${base}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: 'ahong', password: 'pass1234' })
    });
    assert.equal(ahongLogin.status, 200);

    // 8. driver 登出後，driver 車輛必須立即變回 isOnline = false（從地圖消失）
    const logoutRes = await fetch(`${base}/api/auth/logout`, {
      method: 'POST',
      headers: driverHeaders
    });
    assert.equal(logoutRes.status, 200);
    const vehAfterLogout = await (await fetch(`${base}/api/vehicles`, { headers: adminHeaders })).json();
    const driverVeh = vehAfterLogout.find((v) => v.userId === 'user-driver');
    assert.equal(driverVeh?.isOnline, false);

    // 9. 新增「車種為 NONE（無）」的調度員帳號，登入後不應產生上線農機
    const dispatcherRes = await fetch(`${base}/api/users`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify({
        username: 'office',
        displayName: '辦公室調度員',
        password: 'pass1234',
        role: 'MAINTAINER',
        vehicleRole: 'NONE'
      })
    });
    assert.equal(dispatcherRes.status, 201);
    const dispatcherUser = await dispatcherRes.json();
    assert.equal(dispatcherUser.vehicleRole, 'NONE');

    const officeLogin = await fetch(`${base}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: 'office', password: 'pass1234' })
    });
    assert.equal(officeLogin.status, 200);
    const vehAfterOffice = await (await fetch(`${base}/api/vehicles`, { headers: adminHeaders })).json();
    assert.equal(vehAfterOffice.some((v) => v.userId === dispatcherUser.id), false);

    // 10. 群組 CRUD、群組歸屬與兩段式載穀呼叫（快滿 ALMOST_FULL / 滿了 FULL）驗證
    const newGroupRes = await fetch(`${base}/api/groups`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify({ name: '第三組', colorHex: '#7C3AED' })
    });
    assert.equal(newGroupRes.status, 201);
    const newGroup = await newGroupRes.json();
    assert.equal(newGroup.name, '第三組');

    const almostFullRes = await fetch(`${base}/api/pickups`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify({
        fieldId: createdField.id,
        groupId: newGroup.id,
        urgency: 'ALMOST_FULL',
        note: '快滿了先準備'
      })
    });
    assert.equal(almostFullRes.status, 201);
    const almostPickup = await almostFullRes.json();
    assert.equal(almostPickup.groupId, newGroup.id);
    assert.equal(almostPickup.urgency, 'ALMOST_FULL');

    // 11. 獨立地主主檔 CRUD 與修改電話自動同步全部名下農地驗證
    const ownerRes = await fetch(`${base}/api/landowners`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify({ name: '王大頭', phone: '0900-111-111' })
    });
    assert.equal(ownerRes.status, 201);
    const owner = await ownerRes.json();

    const fA = await (await fetch(`${base}/api/fields`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify({ name: '王大頭-1', landownerId: owner.id, entryLat: 23.791, entryLng: 120.461, areaFen: 3.5 })
    })).json();
    const fB = await (await fetch(`${base}/api/fields`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify({ name: '王大頭-2', landownerId: owner.id, entryLat: 23.792, entryLng: 120.462, areaFen: 4.5 })
    })).json();
    assert.equal(fA.ownerName, '王大頭');
    assert.equal(fB.ownerPhone, '0900-111-111');

    // 更新地主電話，兩塊農地應同步變成新電話
    await fetch(`${base}/api/landowners/${owner.id}`, {
      method: 'PUT',
      headers: adminHeaders,
      body: JSON.stringify({ name: '王大頭', phone: '0988-999-888' })
    });
    const allFieldsAfter = await (await fetch(`${base}/api/fields`, { headers: adminHeaders })).json();
    assert.equal(allFieldsAfter.find((x) => x.id === fA.id)?.ownerPhone, '0988-999-888');
    assert.equal(allFieldsAfter.find((x) => x.id === fB.id)?.ownerPhone, '0988-999-888');

    // 12. 現場照片上傳（二進位 JPEG）與靜態存取驗證
    const fakeJpeg = Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0xff, 0xd9]);
    const uploadRes = await fetch(`${base}/api/photos`, {
      method: 'POST',
      headers: {
        Authorization: adminHeaders.Authorization,
        'Content-Type': 'image/jpeg'
      },
      body: fakeJpeg
    });
    assert.equal(uploadRes.status, 201);
    const uploaded = await uploadRes.json();
    assert.ok(uploaded.url.startsWith('/uploads/photo_'));

    const getPhotoRes = await fetch(`${base}${uploaded.url}`);
    assert.equal(getPhotoRes.status, 200);
    const downloadedBuf = Buffer.from(await getPhotoRes.arrayBuffer());
    assert.equal(downloadedBuf.length, fakeJpeg.length);

    // 13. 匯出 Excel 多工作表報表與 JSON 備份／還原驗證
    const excelRes = await fetch(`${base}/api/export/excel`, { headers: adminHeaders });
    assert.equal(excelRes.status, 200);
    const excelXml = await excelRes.text();
    assert.ok(excelXml.includes('地主彙總'));
    assert.ok(excelXml.includes('農地明細'));
    assert.ok(excelXml.includes('王大頭-1'));

    const backupRes = await fetch(`${base}/api/backup/json`, { headers: adminHeaders });
    assert.equal(backupRes.status, 200);
    const backupJson = await backupRes.json();
    assert.equal(backupJson.format, 'FarmNavBackup');
    assert.ok(backupJson.fields.some((x) => x.id === fA.id));

    const sqliteRes = await fetch(`${base}/api/backup/sqlite`, { headers: adminHeaders });
    assert.equal(sqliteRes.status, 200);
    const sqliteBuf = Buffer.from(await sqliteRes.arrayBuffer());
    assert.ok(sqliteBuf.subarray(0, 15).toString('utf8').startsWith('SQLite format 3'));

    // 刪除一塊農地後再從 JSON 備份還原，確認資料完整復原
    await fetch(`${base}/api/fields/${fA.id}`, { method: 'DELETE', headers: adminHeaders });
    const restoreRes = await fetch(`${base}/api/backup/restore`, {
      method: 'POST',
      headers: adminHeaders,
      body: JSON.stringify(backupJson)
    });
    assert.equal(restoreRes.status, 200);
    const fieldsRestored = await (await fetch(`${base}/api/fields`, { headers: adminHeaders })).json();
    assert.ok(fieldsRestored.some((x) => x.id === fA.id));
  } finally {
    server.closeAllConnections?.();
    server.close();
    store.close();
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});
