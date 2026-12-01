import { DatabaseSync } from 'node:sqlite';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { calculatePolygonAreaFen } from './geo.mjs';

export function formatLocalDate(date = new Date()) {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

export function hashPassword(password, salt = crypto.randomBytes(16).toString('hex')) {
  const hash = crypto.scryptSync(String(password), salt, 32).toString('hex');
  return `${salt}:${hash}`;
}

export function verifyPassword(password, stored) {
  if (!stored || !stored.includes(':')) return false;
  const [salt, expectedHex] = stored.split(':');
  const actualBuf = crypto.scryptSync(String(password), salt, 32);
  const expectedBuf = Buffer.from(expectedHex, 'hex');
  if (actualBuf.length !== expectedBuf.length) return false;
  return crypto.timingSafeEqual(actualBuf, expectedBuf);
}

export class FarmNavStore {
  constructor(dbPath) {
    if (dbPath !== ':memory:') {
      fs.mkdirSync(path.dirname(dbPath), { recursive: true });
    }
    this.db = new DatabaseSync(dbPath);
    this.simTick = 0;
    this.initSchema();
    this.seedDemoIfEmpty(false);
  }

  initSchema() {
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS landowners (
        id TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        phone TEXT NOT NULL DEFAULT '',
        createdAt INTEGER NOT NULL,
        updatedAt INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS field_plots (
        id TEXT PRIMARY KEY,
        landownerId TEXT,
        name TEXT NOT NULL,
        ownerName TEXT NOT NULL DEFAULT '',
        ownerPhone TEXT NOT NULL DEFAULT '',
        entryLat REAL NOT NULL,
        entryLng REAL NOT NULL,
        polygonJson TEXT,
        areaFen REAL NOT NULL DEFAULT 0,
        isAreaAutoCalculated INTEGER NOT NULL DEFAULT 0,
        notes TEXT NOT NULL DEFAULT '',
        photoUrisJson TEXT NOT NULL DEFAULT '[]',
        updatedAt INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS team_groups (
        id TEXT PRIMARY KEY,
        name TEXT NOT NULL,
        colorHex TEXT NOT NULL DEFAULT '#EA580C',
        createdAt INTEGER NOT NULL,
        updatedAt INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS schedule_tasks (
        id TEXT PRIMARY KEY,
        fieldId TEXT NOT NULL,
        groupId TEXT,
        scheduledDate TEXT NOT NULL,
        cropSeason TEXT NOT NULL DEFAULT '',
        workType TEXT NOT NULL DEFAULT 'HARVEST',
        sortOrder INTEGER NOT NULL DEFAULT 0,
        status TEXT NOT NULL DEFAULT 'PENDING',
        assignedVehicleId TEXT,
        assignedVehicleName TEXT,
        completedAt INTEGER,
        completedByName TEXT,
        updatedAt INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS grain_pickup_requests (
        id TEXT PRIMARY KEY,
        taskId TEXT,
        fieldId TEXT NOT NULL,
        groupId TEXT,
        urgency TEXT NOT NULL DEFAULT 'FULL',
        requesterVehicleName TEXT NOT NULL,
        carrierVehicleName TEXT,
        status TEXT NOT NULL DEFAULT 'WAITING',
        note TEXT NOT NULL DEFAULT '',
        createdAt INTEGER NOT NULL,
        updatedAt INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS team_vehicles (
        id TEXT PRIMARY KEY,
        userId TEXT,
        groupId TEXT,
        displayName TEXT NOT NULL,
        role TEXT NOT NULL DEFAULT 'HARVESTER',
        lat REAL NOT NULL,
        lng REAL NOT NULL,
        isSharingLocation INTEGER NOT NULL DEFAULT 1,
        isLocalSelf INTEGER NOT NULL DEFAULT 0,
        lastSeenAt INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS users (
        id TEXT PRIMARY KEY,
        username TEXT NOT NULL UNIQUE,
        displayName TEXT NOT NULL,
        passwordHash TEXT NOT NULL,
        role TEXT NOT NULL DEFAULT 'USER',
        vehicleRole TEXT NOT NULL DEFAULT 'HARVESTER',
        groupId TEXT,
        createdAt INTEGER NOT NULL,
        updatedAt INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS auth_sessions (
        token TEXT PRIMARY KEY,
        userId TEXT NOT NULL,
        createdAt INTEGER NOT NULL
      );

      CREATE TABLE IF NOT EXISTS app_meta (
        key TEXT PRIMARY KEY,
        value TEXT NOT NULL
      );
    `);
    this.ensureSchemaMigrations();
    this.seedDefaultGroupsIfEmpty();
    this.seedDefaultUsersIfEmpty();
  }

  ensureSchemaMigrations() {
    const ensureCol = (table, colName, colDef) => {
      const cols = this.db.prepare(`PRAGMA table_info(${table})`).all();
      if (!cols.some((c) => c.name === colName)) {
        this.db.exec(`ALTER TABLE ${table} ADD COLUMN ${colName} ${colDef}`);
      }
    };
    ensureCol('field_plots', 'landownerId', 'TEXT');
    ensureCol('team_vehicles', 'userId', 'TEXT');
    ensureCol('team_vehicles', 'groupId', 'TEXT');
    ensureCol('users', 'groupId', 'TEXT');
    ensureCol('schedule_tasks', 'groupId', 'TEXT');
    ensureCol('grain_pickup_requests', 'groupId', 'TEXT');
    ensureCol('grain_pickup_requests', 'urgency', "TEXT NOT NULL DEFAULT 'FULL'");

    // 自動將既有的農地依地主姓名歸戶至 landowners 主檔，確保舊資料無縫升級
    const unlinkedFields = this.db
      .prepare("SELECT id, ownerName, ownerPhone FROM field_plots WHERE landownerId IS NULL AND TRIM(ownerName) != ''")
      .all();
    for (const f of unlinkedFields) {
      const owner = this.findOrCreateLandownerByName(f.ownerName, f.ownerPhone);
      if (owner) {
        this.db.prepare('UPDATE field_plots SET landownerId = ? WHERE id = ?').run(owner.id, f.id);
      }
    }

    this.db
      .prepare("UPDATE team_vehicles SET userId = 'user-admin' WHERE id = 'local-self-vehicle' AND userId IS NULL")
      .run();
    this.db
      .prepare("UPDATE team_vehicles SET userId = 'user-driver' WHERE id = 'sim-truck-1' AND userId IS NULL")
      .run();
  }

  seedDefaultGroupsIfEmpty() {
    const count = this.db.prepare('SELECT COUNT(*) AS c FROM team_groups').get().c;
    if (count > 0) return;
    const now = Date.now();
    const stmt = this.db.prepare(`
      INSERT INTO team_groups (id, name, colorHex, createdAt, updatedAt)
      VALUES (?, ?, ?, ?, ?)
    `);
    stmt.run('group-1', '第一組', '#EA580C', now, now);
    stmt.run('group-2', '第二組', '#2563EB', now, now);

    // 既有預設帳號若尚未分組，協助歸到第一組方便開箱測試（不影響使用者自訂群組）
    this.db
      .prepare("UPDATE users SET groupId = 'group-1' WHERE id IN ('user-admin', 'user-driver') AND groupId IS NULL")
      .run();
    this.db
      .prepare("UPDATE team_vehicles SET groupId = 'group-1' WHERE userId IN ('user-admin', 'user-driver') AND groupId IS NULL")
      .run();
  }

  listGroups() {
    return this.db.prepare('SELECT * FROM team_groups ORDER BY createdAt ASC').all();
  }

  upsertGroup({ id, name, colorHex }) {
    const cleanName = String(name || '').trim();
    if (!cleanName) throw new Error('群組名稱不可為空');
    const cleanColor = /^#[0-9A-Fa-f]{6}$/.test(String(colorHex || '')) ? colorHex : '#EA580C';
    const gid = id || crypto.randomUUID();
    const now = Date.now();
    const existing = this.db.prepare('SELECT * FROM team_groups WHERE id = ?').get(gid);
    if (existing) {
      this.db
        .prepare('UPDATE team_groups SET name = ?, colorHex = ?, updatedAt = ? WHERE id = ?')
        .run(cleanName, cleanColor, now, gid);
    } else {
      this.db
        .prepare('INSERT INTO team_groups (id, name, colorHex, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)')
        .run(gid, cleanName, cleanColor, now, now);
    }
    return this.db.prepare('SELECT * FROM team_groups WHERE id = ?').get(gid);
  }

  deleteGroup(groupId) {
    this.db.prepare('UPDATE users SET groupId = NULL WHERE groupId = ?').run(groupId);
    this.db.prepare('UPDATE team_vehicles SET groupId = NULL WHERE groupId = ?').run(groupId);
    this.db.prepare('UPDATE schedule_tasks SET groupId = NULL WHERE groupId = ?').run(groupId);
    this.db.prepare('DELETE FROM team_groups WHERE id = ?').run(groupId);
  }

  seedDefaultUsersIfEmpty() {
    const count = this.db.prepare('SELECT COUNT(*) AS c FROM users').get().c;
    if (count > 0) return;
    const now = Date.now();
    const stmt = this.db.prepare(`
      INSERT INTO users (id, username, displayName, passwordHash, role, vehicleRole, groupId, createdAt, updatedAt)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
    `);
    stmt.run('user-admin', 'admin', '隊長（維護者）', hashPassword('admin123'), 'MAINTAINER', 'HARVESTER', 'group-1', now, now);
    stmt.run('user-driver', 'driver', '阿明（運穀車）', hashPassword('driver123'), 'USER', 'GRAIN_TRUCK', 'group-1', now, now);
  }

  authenticateUser(username, password) {
    const uname = String(username || '').trim().toLowerCase();
    const row = this.db.prepare('SELECT * FROM users WHERE LOWER(username) = ?').get(uname);
    if (!row || !verifyPassword(password, row.passwordHash)) {
      return null;
    }
    const token = crypto.randomBytes(24).toString('hex');
    const now = Date.now();
    this.db.prepare('INSERT INTO auth_sessions (token, userId, createdAt) VALUES (?, ?, ?)').run(
      token,
      row.id,
      now
    );
    // 確保有綁定車種的已登入成員皆有對應車輛紀錄；若車種設為「無 (NONE)」則不建立農機也不顯示於地圖
    if ((row.vehicleRole || 'NONE') !== 'NONE') {
      const existingVeh = this.db.prepare('SELECT * FROM team_vehicles WHERE userId = ? LIMIT 1').get(row.id);
      if (!existingVeh) {
        this.upsertVehicle({
          id: `vehicle-${row.id}`,
          userId: row.id,
          groupId: row.groupId || null,
          displayName: row.displayName,
          role: row.vehicleRole,
          lat: 23.7975,
          lng: 120.464,
          isSharingLocation: true,
          isLocalSelf: false
        });
      } else {
        this.db
          .prepare('UPDATE team_vehicles SET groupId = ?, lastSeenAt = ? WHERE id = ?')
          .run(row.groupId || null, now, existingVeh.id);
      }
    }
    return {
      token,
      user: toSafeUser(row)
    };
  }

  getUserByToken(token) {
    if (!token) return null;
    const row = this.db
      .prepare(`
        SELECT u.* FROM auth_sessions s
        JOIN users u ON s.userId = u.id
        WHERE s.token = ?
      `)
      .get(token);
    return row ? toSafeUser(row) : null;
  }

  logoutToken(token) {
    if (!token) return false;
    const res = this.db.prepare('DELETE FROM auth_sessions WHERE token = ?').run(token);
    return res.changes > 0;
  }

  listUsers() {
    return this.db
      .prepare('SELECT * FROM users ORDER BY role ASC, createdAt ASC')
      .all()
      .map(toSafeUser);
  }

  createUser({ username, displayName, password, role = 'USER', vehicleRole = 'NONE', groupId = null }) {
    const cleanUsername = String(username || '').trim();
    if (!cleanUsername) throw new Error('帳號名稱不可為空');
    if (!password || String(password).length < 4) throw new Error('密碼至少需 4 碼');
    const normalizedRole = role === 'MAINTAINER' ? 'MAINTAINER' : 'USER';

    const dup = this.db.prepare('SELECT id FROM users WHERE LOWER(username) = LOWER(?)').get(cleanUsername);
    if (dup) throw new Error(`帳號「${cleanUsername}」已存在`);

    const id = crypto.randomUUID();
    const now = Date.now();
    this.db.prepare(`
      INSERT INTO users (id, username, displayName, passwordHash, role, vehicleRole, groupId, createdAt, updatedAt)
      VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
    `).run(
      id,
      cleanUsername,
      String(displayName || cleanUsername).trim(),
      hashPassword(password),
      normalizedRole,
      vehicleRole || 'NONE',
      groupId || null,
      now,
      now
    );
    return this.listUsers().find((u) => u.id === id);
  }

  updateUser(userId, { displayName, role, password, vehicleRole, groupId }) {
    const existing = this.db.prepare('SELECT * FROM users WHERE id = ?').get(userId);
    if (!existing) throw new Error('找不到此帳號');

    const nextRole = role ? (role === 'MAINTAINER' ? 'MAINTAINER' : 'USER') : existing.role;
    if (existing.role === 'MAINTAINER' && nextRole !== 'MAINTAINER') {
      const maintainerCount = this.db
        .prepare("SELECT COUNT(*) AS c FROM users WHERE role = 'MAINTAINER'")
        .get().c;
      if (maintainerCount <= 1) {
        throw new Error('系統至少須保留一位維護者帳號');
      }
    }

    const nextPasswordHash =
      password && String(password).trim().length > 0
        ? (String(password).length < 4
            ? (() => { throw new Error('新密碼至少需 4 碼'); })()
            : hashPassword(password))
        : existing.passwordHash;

    const nextVehicleRole = vehicleRole || existing.vehicleRole;
    const nextDisplayName = String(displayName ?? existing.displayName).trim() || existing.displayName;
    const nextGroupId = groupId !== undefined ? (groupId || null) : existing.groupId;

    this.db.prepare(`
      UPDATE users
      SET displayName = ?, role = ?, passwordHash = ?, vehicleRole = ?, groupId = ?, updatedAt = ?
      WHERE id = ?
    `).run(
      nextDisplayName,
      nextRole,
      nextPasswordHash,
      nextVehicleRole,
      nextGroupId,
      Date.now(),
      userId
    );

    // 同步更新該成員對應的團隊車輛：改為「無 (NONE)」則移除車輛不再顯示於地圖
    if (nextVehicleRole === 'NONE') {
      this.db.prepare('DELETE FROM team_vehicles WHERE userId = ?').run(userId);
    } else {
      const existingVeh = this.db.prepare('SELECT * FROM team_vehicles WHERE userId = ? LIMIT 1').get(userId);
      if (existingVeh) {
        this.db
          .prepare('UPDATE team_vehicles SET displayName = ?, role = ?, groupId = ?, lastSeenAt = ? WHERE id = ?')
          .run(nextDisplayName, nextVehicleRole, nextGroupId, Date.now(), existingVeh.id);
      }
    }
    return this.listUsers().find((u) => u.id === userId);
  }

  deleteUser(userId, actorUserId) {
    if (userId === actorUserId) {
      throw new Error('無法刪除目前正在登入中的帳號');
    }
    const existing = this.db.prepare('SELECT * FROM users WHERE id = ?').get(userId);
    if (!existing) return;
    if (existing.role === 'MAINTAINER') {
      const maintainerCount = this.db
        .prepare("SELECT COUNT(*) AS c FROM users WHERE role = 'MAINTAINER'")
        .get().c;
      if (maintainerCount <= 1) {
        throw new Error('系統至少須保留一位維護者帳號');
      }
    }
    this.db.prepare('DELETE FROM auth_sessions WHERE userId = ?').run(userId);
    this.db.prepare('DELETE FROM users WHERE id = ?').run(userId);
  }

  close() {
    this.db.close();
  }

  getSnapshot() {
    return {
      groups: this.listGroups(),
      landowners: this.listLandowners(),
      fields: this.listFields(),
      tasks: this.listAllTasks(),
      pickups: this.listPickups(),
      vehicles: this.listVehicles(),
      serverTime: Date.now()
    };
  }

  listLandowners() {
    return this.db.prepare('SELECT * FROM landowners ORDER BY updatedAt DESC, name ASC').all();
  }

  findOrCreateLandownerByName(name, phone = '') {
    const cleanName = String(name || '').trim();
    if (!cleanName) return null;
    const cleanPhone = String(phone || '').trim();
    const existing = this.db
      .prepare('SELECT * FROM landowners WHERE LOWER(TRIM(name)) = LOWER(?) LIMIT 1')
      .get(cleanName);
    if (existing) {
      if (cleanPhone && !existing.phone) {
        this.db
          .prepare('UPDATE landowners SET phone = ?, updatedAt = ? WHERE id = ?')
          .run(cleanPhone, Date.now(), existing.id);
        return this.db.prepare('SELECT * FROM landowners WHERE id = ?').get(existing.id);
      }
      return existing;
    }
    return this.upsertLandowner({ name: cleanName, phone: cleanPhone });
  }

  upsertLandowner({ id, name, phone = '' }) {
    const cleanName = String(name || '').trim();
    if (!cleanName) throw new Error('地主姓名不可為空');
    const cleanPhone = String(phone || '').trim();
    const now = Date.now();
    const oid = id || crypto.randomUUID();
    const existing = this.db.prepare('SELECT * FROM landowners WHERE id = ?').get(oid);

    if (existing) {
      this.db
        .prepare('UPDATE landowners SET name = ?, phone = ?, updatedAt = ? WHERE id = ?')
        .run(cleanName, cleanPhone, now, oid);
      // 同步更新該地主名下全部農地的姓名與電話
      this.db
        .prepare('UPDATE field_plots SET ownerName = ?, ownerPhone = ?, updatedAt = ? WHERE landownerId = ?')
        .run(cleanName, cleanPhone, now, oid);
    } else {
      this.db
        .prepare('INSERT INTO landowners (id, name, phone, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)')
        .run(oid, cleanName, cleanPhone, now, now);
    }
    return this.db.prepare('SELECT * FROM landowners WHERE id = ?').get(oid);
  }

  deleteLandowner(landownerId) {
    // 僅解除關聯，不誤刪名下農地
    this.db.prepare('UPDATE field_plots SET landownerId = NULL WHERE landownerId = ?').run(landownerId);
    this.db.prepare('DELETE FROM landowners WHERE id = ?').run(landownerId);
  }

  listFields() {
    const rows = this.db.prepare('SELECT * FROM field_plots ORDER BY updatedAt DESC').all();
    return rows.map((r) => ({
      id: r.id,
      landownerId: r.landownerId || null,
      name: r.name,
      ownerName: r.ownerName,
      ownerPhone: r.ownerPhone,
      entryLat: r.entryLat,
      entryLng: r.entryLng,
      polygon: safeJsonParse(r.polygonJson, []),
      areaFen: r.areaFen,
      isAreaAutoCalculated: Boolean(r.isAreaAutoCalculated),
      notes: r.notes,
      photoUris: safeJsonParse(r.photoUrisJson, []),
      updatedAt: r.updatedAt
    }));
  }

  upsertField(input) {
    const now = Date.now();
    const id = input.id || crypto.randomUUID();
    const polygon = Array.isArray(input.polygon) ? input.polygon : [];
    const existing = this.db.prepare('SELECT * FROM field_plots WHERE id = ?').get(id);

    let areaFen = Number(input.areaFen ?? 0);
    let isAuto = Boolean(input.isAreaAutoCalculated);
    if ((!areaFen || isAuto) && polygon.length >= 3) {
      areaFen = Number(calculatePolygonAreaFen(polygon).toFixed(2));
      isAuto = true;
    }

    const photoUris = Array.isArray(input.photoUris)
      ? input.photoUris
      : existing
        ? safeJsonParse(existing.photoUrisJson, [])
        : [];

    // 處理地主關聯：有指定 landownerId 優先同步其最新姓名電話；否則若有填 ownerName 自動歸戶
    let resolvedLandownerId = input.landownerId || null;
    let resolvedOwnerName = String(input.ownerName ?? '').trim();
    let resolvedOwnerPhone = String(input.ownerPhone ?? '').trim();

    if (resolvedLandownerId) {
      const owner = this.db.prepare('SELECT * FROM landowners WHERE id = ?').get(resolvedLandownerId);
      if (owner) {
        resolvedOwnerName = owner.name;
        resolvedOwnerPhone = owner.phone;
      } else {
        resolvedLandownerId = null;
      }
    }
    if (!resolvedLandownerId && resolvedOwnerName) {
      const owner = this.findOrCreateLandownerByName(resolvedOwnerName, resolvedOwnerPhone);
      if (owner) {
        resolvedLandownerId = owner.id;
        resolvedOwnerName = owner.name;
        resolvedOwnerPhone = owner.phone;
      }
    }

    const record = {
      id,
      landownerId: resolvedLandownerId,
      name: String(input.name || '未命名農地').trim() || '未命名農地',
      ownerName: resolvedOwnerName,
      ownerPhone: resolvedOwnerPhone,
      entryLat: Number(input.entryLat ?? 23.7975),
      entryLng: Number(input.entryLng ?? 120.464),
      polygonJson: polygon.length > 0 ? JSON.stringify(polygon) : null,
      areaFen: Number.isFinite(areaFen) ? areaFen : 0,
      isAreaAutoCalculated: isAuto ? 1 : 0,
      notes: String(input.notes ?? '').trim(),
      photoUrisJson: JSON.stringify(photoUris),
      updatedAt: Number(input.updatedAt || now)
    };

    this.db.prepare(`
      INSERT INTO field_plots (
        id, landownerId, name, ownerName, ownerPhone, entryLat, entryLng,
        polygonJson, areaFen, isAreaAutoCalculated, notes, photoUrisJson, updatedAt
      ) VALUES (
        @id, @landownerId, @name, @ownerName, @ownerPhone, @entryLat, @entryLng,
        @polygonJson, @areaFen, @isAreaAutoCalculated, @notes, @photoUrisJson, @updatedAt
      )
      ON CONFLICT(id) DO UPDATE SET
        landownerId = excluded.landownerId,
        name = excluded.name,
        ownerName = excluded.ownerName,
        ownerPhone = excluded.ownerPhone,
        entryLat = excluded.entryLat,
        entryLng = excluded.entryLng,
        polygonJson = excluded.polygonJson,
        areaFen = excluded.areaFen,
        isAreaAutoCalculated = excluded.isAreaAutoCalculated,
        notes = excluded.notes,
        photoUrisJson = excluded.photoUrisJson,
        updatedAt = excluded.updatedAt
    `).run(record);

    return this.listFields().find((f) => f.id === id);
  }

  deleteField(fieldId) {
    this.db.prepare('DELETE FROM grain_pickup_requests WHERE fieldId = ?').run(fieldId);
    this.db.prepare('DELETE FROM schedule_tasks WHERE fieldId = ?').run(fieldId);
    this.db.prepare('DELETE FROM field_plots WHERE id = ?').run(fieldId);
  }

  listAllTasks() {
    return this.db
      .prepare('SELECT * FROM schedule_tasks ORDER BY scheduledDate DESC, sortOrder ASC, updatedAt ASC')
      .all();
  }

  listTasksByDate(date) {
    return this.db
      .prepare('SELECT * FROM schedule_tasks WHERE scheduledDate = ? ORDER BY sortOrder ASC, updatedAt ASC')
      .all(date);
  }

  addTasksForDate({ fieldIds, scheduledDate, cropSeason, workType, groupId = null }) {
    const date = scheduledDate || formatLocalDate();
    const existing = this.listTasksByDate(date);
    let nextOrder = existing.reduce((max, t) => Math.max(max, t.sortOrder), -1) + 1;
    const now = Date.now();

    const stmt = this.db.prepare(`
      INSERT INTO schedule_tasks (
        id, fieldId, groupId, scheduledDate, cropSeason, workType, sortOrder,
        status, assignedVehicleId, assignedVehicleName, completedAt, completedByName, updatedAt
      ) VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING', NULL, NULL, NULL, NULL, ?)
    `);

    for (const fid of fieldIds || []) {
      const id = crypto.randomUUID();
      stmt.run(id, fid, groupId || null, date, cropSeason || defaultCropSeason(date), workType || 'HARVEST', nextOrder++, now);
    }
    return this.listTasksByDate(date);
  }

  updateTaskStatus(taskId, { status, actorVehicleId = null, actorVehicleName = null }) {
    const existing = this.db.prepare('SELECT * FROM schedule_tasks WHERE id = ?').get(taskId);
    if (!existing) return null;
    const now = Date.now();
    const assignedId = status === 'PENDING' ? null : (actorVehicleId ?? existing.assignedVehicleId);
    const assignedName = status === 'PENDING' ? null : (actorVehicleName ?? existing.assignedVehicleName);
    const completedAt = status === 'COMPLETED' ? now : null;
    const completedByName = status === 'COMPLETED' ? (actorVehicleName || '網頁管理員') : null;

    this.db.prepare(`
      UPDATE schedule_tasks
      SET status = ?, assignedVehicleId = ?, assignedVehicleName = ?,
          completedAt = ?, completedByName = ?, updatedAt = ?
      WHERE id = ?
    `).run(status, assignedId, assignedName, completedAt, completedByName, now, taskId);

    return this.db.prepare('SELECT * FROM schedule_tasks WHERE id = ?').get(taskId);
  }

  updateTaskOrder(orderedTaskIds) {
    const now = Date.now();
    const stmt = this.db.prepare('UPDATE schedule_tasks SET sortOrder = ?, updatedAt = ? WHERE id = ?');
    (orderedTaskIds || []).forEach((id, idx) => {
      stmt.run(idx, now, id);
    });
  }

  deleteTask(taskId) {
    this.db.prepare('DELETE FROM schedule_tasks WHERE id = ?').run(taskId);
  }

  listPickups() {
    return this.db.prepare('SELECT * FROM grain_pickup_requests ORDER BY createdAt DESC').all();
  }

  createPickup({ taskId = null, fieldId, groupId = null, urgency = 'FULL', requesterVehicleName, note = '' }) {
    const id = crypto.randomUUID();
    const now = Date.now();
    const normalizedUrgency = urgency === 'ALMOST_FULL' ? 'ALMOST_FULL' : 'FULL';
    let resolvedGroupId = groupId || null;
    if (!resolvedGroupId && taskId) {
      const task = this.db.prepare('SELECT groupId FROM schedule_tasks WHERE id = ?').get(taskId);
      resolvedGroupId = task?.groupId || null;
    }
    const defaultNote =
      normalizedUrgency === 'ALMOST_FULL'
        ? '穀槽快滿了，請先準備過來接穀'
        : '穀槽已滿！請馬上進場接穀';

    this.db.prepare(`
      INSERT INTO grain_pickup_requests (
        id, taskId, fieldId, groupId, urgency, requesterVehicleName, carrierVehicleName,
        status, note, createdAt, updatedAt
      ) VALUES (?, ?, ?, ?, ?, ?, NULL, 'WAITING', ?, ?, ?)
    `).run(id, taskId, fieldId, resolvedGroupId, normalizedUrgency, requesterVehicleName || '現場割稻機', note || defaultNote, now, now);

    return this.db.prepare('SELECT * FROM grain_pickup_requests WHERE id = ?').get(id);
  }

  updatePickupStatus(requestId, { status, carrierVehicleName = null }) {
    const existing = this.db.prepare('SELECT * FROM grain_pickup_requests WHERE id = ?').get(requestId);
    if (!existing) return null;
    const now = Date.now();
    this.db.prepare(`
      UPDATE grain_pickup_requests
      SET status = ?, carrierVehicleName = COALESCE(?, carrierVehicleName), updatedAt = ?
      WHERE id = ?
    `).run(status, carrierVehicleName, now, requestId);

    return this.db.prepare('SELECT * FROM grain_pickup_requests WHERE id = ?').get(requestId);
  }

  listVehicles() {
    const activeUserIds = new Set(
      this.db.prepare('SELECT DISTINCT userId FROM auth_sessions').all().map((r) => r.userId)
    );
    const rows = this.db
      .prepare('SELECT * FROM team_vehicles ORDER BY isLocalSelf DESC, displayName ASC')
      .all();
    return rows.map((r) => {
      const isOnline = Boolean(r.role !== 'NONE' && r.userId && activeUserIds.has(r.userId));
      return {
        id: r.id,
        userId: r.userId || null,
        groupId: r.groupId || null,
        displayName: r.displayName,
        role: r.role,
        lat: r.lat,
        lng: r.lng,
        isSharingLocation: Boolean(r.isSharingLocation),
        isOnline,
        isLocalSelf: Boolean(r.isLocalSelf),
        lastSeenAt: r.lastSeenAt
      };
    });
  }

  upsertVehicle(input) {
    const existingByUser = input.userId
      ? this.db.prepare('SELECT * FROM team_vehicles WHERE userId = ? LIMIT 1').get(input.userId)
      : null;
    const id = input.id || existingByUser?.id || crypto.randomUUID();
    const existing = this.db.prepare('SELECT * FROM team_vehicles WHERE id = ?').get(id) || existingByUser;
    const now = Date.now();

    const record = {
      id: existing?.id || id,
      userId: input.userId !== undefined ? input.userId : (existing?.userId ?? null),
      groupId: input.groupId !== undefined ? (input.groupId || null) : (existing?.groupId ?? null),
      displayName: String(input.displayName || existing?.displayName || '農機車輛').trim(),
      role: input.role || existing?.role || 'HARVESTER',
      lat: Number(input.lat ?? existing?.lat ?? 23.7965),
      lng: Number(input.lng ?? existing?.lng ?? 120.464),
      isSharingLocation:
        input.isSharingLocation === undefined
          ? (existing ? existing.isSharingLocation : 1)
          : (input.isSharingLocation ? 1 : 0),
      isLocalSelf:
        input.isLocalSelf === undefined
          ? (existing ? existing.isLocalSelf : 0)
          : (input.isLocalSelf ? 1 : 0),
      lastSeenAt: now
    };

    this.db.prepare(`
      INSERT INTO team_vehicles (id, userId, groupId, displayName, role, lat, lng, isSharingLocation, isLocalSelf, lastSeenAt)
      VALUES (@id, @userId, @groupId, @displayName, @role, @lat, @lng, @isSharingLocation, @isLocalSelf, @lastSeenAt)
      ON CONFLICT(id) DO UPDATE SET
        userId = COALESCE(excluded.userId, team_vehicles.userId),
        groupId = excluded.groupId,
        displayName = excluded.displayName,
        role = excluded.role,
        lat = excluded.lat,
        lng = excluded.lng,
        isSharingLocation = excluded.isSharingLocation,
        isLocalSelf = excluded.isLocalSelf,
        lastSeenAt = excluded.lastSeenAt
    `).run(record);

    return this.listVehicles().find((v) => v.id === record.id);
  }

  deleteVehicle(vehicleId) {
    this.db.prepare('DELETE FROM team_vehicles WHERE id = ?').run(vehicleId);
  }

  stepSimulatedVehicles() {
    this.simTick += 1;
    const vehicles = this.listVehicles();
    const now = Date.now();
    vehicles
      .filter((v) => v.isOnline && v.isSharingLocation)
      .forEach((v, idx) => {
        const angle = this.simTick * 0.35 + idx * 1.4;
        const dLat = Math.sin(angle) * 0.00025;
        const dLng = Math.cos(angle) * 0.00025;
        this.db
          .prepare('UPDATE team_vehicles SET lat = ?, lng = ?, lastSeenAt = ? WHERE id = ?')
          .run(v.lat + dLat, v.lng + dLng, now, v.id);
      });
    return this.listVehicles();
  }

  seedDemoIfEmpty(forceReset = false) {
    const alreadySeeded = this.db
      .prepare("SELECT value FROM app_meta WHERE key = 'demo_seeded'")
      .get();
    const count = this.db.prepare('SELECT COUNT(*) AS c FROM field_plots').get().c;

    // 只要曾經初始化過（或目前已有資料），就絕不因重啟而自動塞回範例農地
    if (!forceReset && (alreadySeeded || count > 0)) {
      if (!alreadySeeded) {
        this.db
          .prepare("INSERT OR REPLACE INTO app_meta (key, value) VALUES ('demo_seeded', '1')")
          .run();
      }
      return;
    }

    if (forceReset) {
      this.db.exec(`
        DELETE FROM grain_pickup_requests;
        DELETE FROM schedule_tasks;
        DELETE FROM field_plots;
        DELETE FROM landowners;
        DELETE FROM team_vehicles;
      `);
    }

    this.db
      .prepare("INSERT OR REPLACE INTO app_meta (key, value) VALUES ('demo_seeded', '1')")
      .run();

    const now = Date.now();
    const today = formatLocalDate(new Date());
    const yesterdayDate = new Date();
    yesterdayDate.setDate(yesterdayDate.getDate() - 1);
    const yesterday = formatLocalDate(yesterdayDate);

    const demoFields = [
      {
        id: 'demo-field-1',
        name: '大圳旁三角田',
        ownerName: '林阿伯',
        ownerPhone: '0912-345-678',
        entryLat: 23.7984,
        entryLng: 120.4622,
        polygon: [
          { lat: 23.7991, lng: 120.4622 },
          { lat: 23.7991, lng: 120.4631 },
          { lat: 23.7984, lng: 120.4631 },
          { lat: 23.7984, lng: 120.4622 }
        ],
        isAreaAutoCalculated: true,
        notes: '北側出入口較窄，運穀車請倒車進入；右下角水溝邊土較軟易陷車。',
        updatedAt: now
      },
      {
        id: 'demo-field-2',
        name: '廟口大塊田',
        ownerName: '陳叔公',
        ownerPhone: '0928-111-222',
        entryLat: 23.7964,
        entryLng: 120.4655,
        polygon: [
          { lat: 23.7972, lng: 120.4655 },
          { lat: 23.7973, lng: 120.4666 },
          { lat: 23.7965, lng: 120.4665 },
          { lat: 23.7964, lng: 120.4655 }
        ],
        isAreaAutoCalculated: true,
        notes: '路寬好會車，電線桿在西南角，割稻機轉彎注意。',
        updatedAt: now - 1000
      },
      {
        id: 'demo-field-3',
        name: '抽水站南側長條田',
        ownerName: '張大哥',
        ownerPhone: '0933-888-999',
        entryLat: 23.7941,
        entryLng: 120.4612,
        polygon: [
          { lat: 23.7948, lng: 120.4612 },
          { lat: 23.7948, lng: 120.4623 },
          { lat: 23.7941, lng: 120.4620 },
          { lat: 23.7941, lng: 120.4612 }
        ],
        isAreaAutoCalculated: true,
        notes: '稻穀需分開裝袋送西螺農會烘穀場。',
        updatedAt: now - 2000
      },
      {
        id: 'demo-field-4',
        name: '福安宮北邊田',
        ownerName: '王大姊',
        ownerPhone: '0955-666-777',
        entryLat: 23.8004,
        entryLng: 120.4678,
        polygon: [
          { lat: 23.8012, lng: 120.4678 },
          { lat: 23.8012, lng: 120.4689 },
          { lat: 23.8004, lng: 120.4689 },
          { lat: 23.8004, lng: 120.4678 }
        ],
        isAreaAutoCalculated: true,
        notes: '出入口在柏油產業道路旁，兩台車可並排接穀。',
        updatedAt: now - 3000
      }
    ];

    for (const f of demoFields) {
      this.upsertField(f);
    }

    const vehicles = [
      {
        id: 'local-self-vehicle',
        userId: 'user-admin',
        groupId: 'group-1',
        displayName: '1號割稻機（隊長）',
        role: 'HARVESTER',
        lat: 23.7985,
        lng: 120.4625,
        isSharingLocation: true,
        isLocalSelf: true
      },
      {
        id: 'sim-truck-1',
        userId: 'user-driver',
        groupId: 'group-1',
        displayName: '阿明載稻車',
        role: 'GRAIN_TRUCK',
        lat: 23.7958,
        lng: 120.4648,
        isSharingLocation: true,
        isLocalSelf: false
      },
      {
        id: 'sim-harvester-2',
        userId: null,
        groupId: 'group-2',
        displayName: '2號割稻機（尚未綁定帳號）',
        role: 'HARVESTER',
        lat: 23.7968,
        lng: 120.4660,
        isSharingLocation: true,
        isLocalSelf: false
      },
      {
        id: 'sim-tractor-1',
        userId: null,
        groupId: 'group-2',
        displayName: '阿忠耕耘機（尚未綁定帳號）',
        role: 'TRACTOR',
        lat: 23.8007,
        lng: 120.4682,
        isSharingLocation: true,
        isLocalSelf: false
      }
    ];

    for (const v of vehicles) {
      this.upsertVehicle(v);
    }

    const insertTask = this.db.prepare(`
      INSERT INTO schedule_tasks (
        id, fieldId, groupId, scheduledDate, cropSeason, workType, sortOrder,
        status, assignedVehicleId, assignedVehicleName, completedAt, completedByName, updatedAt
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
    `);

    insertTask.run('demo-task-1', 'demo-field-1', 'group-1', today, '2026 二期稻', 'HARVEST', 0, 'IN_PROGRESS', 'local-self-vehicle', '1號割稻機（隊長）', null, null, now);
    insertTask.run('demo-task-2', 'demo-field-2', 'group-1', today, '2026 二期稻', 'HARVEST', 1, 'PENDING', null, null, null, null, now);
    insertTask.run('demo-task-3', 'demo-field-3', 'group-2', today, '2026 二期稻', 'HARVEST', 2, 'PENDING', null, null, null, null, now);
    insertTask.run('demo-task-4', 'demo-field-4', 'group-2', today, '2026 二期稻', 'TILLING', 3, 'COMPLETED', 'sim-tractor-1', '阿忠耕耘機', now - 3600000, '阿忠耕耘機', now - 3600000);
    insertTask.run('demo-history-1', 'demo-field-1', 'group-1', yesterday, '2026 一期稻', 'HARVEST', 0, 'COMPLETED', 'local-self-vehicle', '1號割稻機（隊長）', now - 86400000, '1號割稻機（隊長）', now - 86400000);
  }

  checkpointForBackup() {
    try {
      this.db.exec('PRAGMA wal_checkpoint(TRUNCATE)');
    } catch {
      // non-WAL mode or ignore
    }
  }

  exportBackupJson() {
    return {
      format: 'FarmNavBackup',
      version: 1,
      exportedAt: Date.now(),
      groups: this.listGroups(),
      landowners: this.listLandowners(),
      fields: this.listFields(),
      tasks: this.listAllTasks(),
      pickups: this.listPickups()
    };
  }

  restoreBackupJson(backup) {
    if (!backup || typeof backup !== 'object' || !Array.isArray(backup.fields)) {
      throw new Error('無效的備份檔格式（找不到農地欄位 fields）');
    }
    const groups = Array.isArray(backup.groups) ? backup.groups : [];
    const landowners = Array.isArray(backup.landowners) ? backup.landowners : [];
    const fields = backup.fields;
    const tasks = Array.isArray(backup.tasks) ? backup.tasks : [];
    const pickups = Array.isArray(backup.pickups) ? backup.pickups : [];
    const now = Date.now();

    this.db.exec('BEGIN');
    try {
      this.db.exec(`
        DELETE FROM grain_pickup_requests;
        DELETE FROM schedule_tasks;
        DELETE FROM field_plots;
        DELETE FROM landowners;
        DELETE FROM team_groups;
      `);

      const insGroup = this.db.prepare(
        'INSERT INTO team_groups (id, name, colorHex, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)'
      );
      for (const g of groups) {
        insGroup.run(
          g.id || crypto.randomUUID(),
          String(g.name || '未命名群組').trim(),
          g.colorHex || '#EA580C',
          Number(g.createdAt || now),
          Number(g.updatedAt || now)
        );
      }

      const insOwner = this.db.prepare(
        'INSERT INTO landowners (id, name, phone, createdAt, updatedAt) VALUES (?, ?, ?, ?, ?)'
      );
      for (const o of landowners) {
        insOwner.run(
          o.id || crypto.randomUUID(),
          String(o.name || '未命名地主').trim(),
          String(o.phone || '').trim(),
          Number(o.createdAt || now),
          Number(o.updatedAt || now)
        );
      }

      const insField = this.db.prepare(`
        INSERT INTO field_plots (
          id, landownerId, name, ownerName, ownerPhone, entryLat, entryLng,
          polygonJson, areaFen, isAreaAutoCalculated, notes, photoUrisJson, updatedAt
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      `);
      for (const f of fields) {
        const poly = Array.isArray(f.polygon) ? f.polygon : [];
        const photos = Array.isArray(f.photoUris) ? f.photoUris : [];
        insField.run(
          f.id || crypto.randomUUID(),
          f.landownerId || null,
          String(f.name || '未命名農地').trim(),
          String(f.ownerName || '').trim(),
          String(f.ownerPhone || '').trim(),
          Number(f.entryLat ?? 23.7975),
          Number(f.entryLng ?? 120.464),
          poly.length > 0 ? JSON.stringify(poly) : null,
          Number(f.areaFen ?? 0),
          f.isAreaAutoCalculated ? 1 : 0,
          String(f.notes || ''),
          JSON.stringify(photos),
          Number(f.updatedAt || now)
        );
      }

      const insTask = this.db.prepare(`
        INSERT INTO schedule_tasks (
          id, fieldId, groupId, scheduledDate, cropSeason, workType, sortOrder,
          status, assignedVehicleId, assignedVehicleName, completedAt, completedByName, updatedAt
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      `);
      for (const t of tasks) {
        insTask.run(
          t.id || crypto.randomUUID(),
          t.fieldId,
          t.groupId || null,
          t.scheduledDate,
          t.cropSeason || '',
          t.workType || 'HARVEST',
          Number(t.sortOrder ?? 0),
          t.status || 'PENDING',
          t.assignedVehicleId || null,
          t.assignedVehicleName || null,
          t.completedAt ?? null,
          t.completedByName || null,
          Number(t.updatedAt || now)
        );
      }

      const insPickup = this.db.prepare(`
        INSERT INTO grain_pickup_requests (
          id, taskId, fieldId, groupId, urgency, requesterVehicleName,
          carrierVehicleName, status, note, createdAt, updatedAt
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      `);
      for (const p of pickups) {
        insPickup.run(
          p.id || crypto.randomUUID(),
          p.taskId || null,
          p.fieldId,
          p.groupId || null,
          p.urgency || 'FULL',
          p.requesterVehicleName || '',
          p.carrierVehicleName || null,
          p.status || 'WAITING',
          p.note || '',
          Number(p.createdAt || now),
          Number(p.updatedAt || now)
        );
      }

      this.db.prepare("INSERT OR REPLACE INTO app_meta (key, value) VALUES ('demo_seeded', '1')").run();
      this.db.exec('COMMIT');
      return {
        groups: groups.length,
        landowners: landowners.length,
        fields: fields.length,
        tasks: tasks.length,
        pickups: pickups.length
      };
    } catch (err) {
      this.db.exec('ROLLBACK');
      throw err;
    }
  }
}

function toSafeUser(row) {
  return {
    id: row.id,
    username: row.username,
    displayName: row.displayName,
    role: row.role,
    vehicleRole: row.vehicleRole,
    groupId: row.groupId || null,
    createdAt: row.createdAt,
    updatedAt: row.updatedAt
  };
}

function defaultCropSeason(dateStr) {
  const parts = String(dateStr).split('-');
  const year = Number(parts[0]) || new Date().getFullYear();
  const month = Number(parts[1]) || (new Date().getMonth() + 1);
  return `${year} ${month <= 6 ? '一期稻' : '二期稻'}`;
}

function safeJsonParse(str, fallback) {
  if (!str) return fallback;
  try {
    return JSON.parse(str);
  } catch {
    return fallback;
  }
}
