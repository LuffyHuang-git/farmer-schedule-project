import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { FarmNavStore } from './db.mjs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const PUBLIC_DIR = path.join(__dirname, 'public');

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.gif': 'image/gif'
};

export function getLanAddresses() {
  const nets = os.networkInterfaces();
  const ips = [];
  for (const list of Object.values(nets)) {
    for (const net of list || []) {
      if (net.family === 'IPv4' && !net.internal) {
        ips.push(net.address);
      }
    }
  }
  return ips;
}

function detectCloudflarePublicUrl() {
  const logPath = path.join(os.homedir(), 'Library', 'Logs', 'farmnav-tunnel.log');
  try {
    if (!fs.existsSync(logPath)) return null;
    const content = fs.readFileSync(logPath, 'utf8');
    const matches = content.match(/https:\/\/[a-z0-9-]+\.trycloudflare\.com/g);
    if (!matches || matches.length === 0) return null;
    return matches[matches.length - 1];
  } catch {
    return null;
  }
}

export function createFarmNavServer({
  dbPath = path.join(__dirname, 'data', 'farmnav.sqlite'),
  port = Number(process.env.PORT || 3000)
} = {}) {
  const store = new FarmNavStore(dbPath);
  const uploadsDir = dbPath === ':memory:'
    ? path.join(os.tmpdir(), 'farmnav-memory-uploads')
    : path.join(path.dirname(dbPath), 'uploads');
  fs.mkdirSync(uploadsDir, { recursive: true });
  const sseClients = new Set();

  function broadcastUpdate(reason = 'update') {
    const payload = `data: ${JSON.stringify({ type: reason, time: Date.now() })}\n\n`;
    for (const res of sseClients) {
      try {
        res.write(payload);
      } catch {
        sseClients.delete(res);
      }
    }
  }

  function extractToken(req, url) {
    const authHeader = req.headers.authorization || '';
    if (authHeader.startsWith('Bearer ')) {
      return authHeader.slice(7).trim();
    }
    return url.searchParams.get('token') || '';
  }

  function requireAuth(req, res, url) {
    const token = extractToken(req, url);
    const user = store.getUserByToken(token);
    if (!user) {
      sendJson(res, 401, { error: '請先登入帳號密碼' });
      return null;
    }
    return { user, token };
  }

  function requireMaintainer(req, res, url) {
    const auth = requireAuth(req, res, url);
    if (!auth) return null;
    if (auth.user.role !== 'MAINTAINER') {
      sendJson(res, 403, { error: '權限不足：此操作僅限「維護者」執行' });
      return null;
    }
    return auth;
  }

  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
    const pathname = url.pathname;
    const method = req.method || 'GET';

    res.setHeader('Access-Control-Allow-Origin', '*');
    res.setHeader('Access-Control-Allow-Methods', 'GET, POST, PUT, PATCH, DELETE, OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Content-Type, Authorization');

    if (method === 'OPTIONS') {
      res.writeHead(204);
      res.end();
      return;
    }

    try {
      // ===== 公開端點 =====
      if (method === 'GET' && pathname === '/api/health') {
        const lanIps = getLanAddresses();
        return sendJson(res, 200, {
          ok: true,
          service: 'FarmNav Sync Server',
          port,
          publicUrl: detectCloudflarePublicUrl(),
          lanUrls: lanIps.map((ip) => `http://${ip}:${port}`),
          emulatorUrl: `http://10.0.2.2:${port}`,
          serverTime: Date.now()
        });
      }

      if (method === 'POST' && pathname === '/api/auth/login') {
        const body = await readJsonBody(req);
        const result = store.authenticateUser(body.username, body.password);
        if (!result) {
          return sendJson(res, 401, { error: '帳號或密碼錯誤，請重新確認' });
        }
        broadcastUpdate('vehicles');
        return sendJson(res, 200, result);
      }

      if (method === 'GET' && pathname === '/api/auth/me') {
        const auth = requireAuth(req, res, url);
        if (!auth) return;
        return sendJson(res, 200, { user: auth.user });
      }

      if (method === 'POST' && pathname === '/api/auth/logout') {
        const token = extractToken(req, url);
        store.logoutToken(token);
        broadcastUpdate('vehicles');
        return sendJson(res, 200, { ok: true });
      }

      // ===== SSE 即時推播（需登入） =====
      if (method === 'GET' && pathname === '/api/events') {
        const auth = requireAuth(req, res, url);
        if (!auth) return;
        res.writeHead(200, {
          'Content-Type': 'text/event-stream; charset=utf-8',
          'Cache-Control': 'no-cache',
          Connection: 'keep-alive'
        });
        res.write(`data: ${JSON.stringify({ type: 'connected', time: Date.now() })}\n\n`);
        sseClients.add(res);
        req.on('close', () => sseClients.delete(res));
        return;
      }

      // ===== 快照讀取（所有已登入成員皆可讀） =====
      if (method === 'GET' && pathname === '/api/snapshot') {
        const auth = requireAuth(req, res, url);
        if (!auth) return;
        return sendJson(res, 200, {
          ...store.getSnapshot(),
          currentUser: auth.user
        });
      }

      // ===== 作業群組管理（讀取開放，增刪改限維護者） =====
      if (method === 'GET' && pathname === '/api/groups') {
        if (!requireAuth(req, res, url)) return;
        return sendJson(res, 200, store.listGroups());
      }
      if (method === 'POST' && pathname === '/api/groups') {
        if (!requireMaintainer(req, res, url)) return;
        const body = await readJsonBody(req);
        try {
          const saved = store.upsertGroup(body);
          broadcastUpdate('groups');
          return sendJson(res, 201, saved);
        } catch (e) {
          return sendJson(res, 400, { error: e.message });
        }
      }
      if (pathname.startsWith('/api/groups/')) {
        const groupId = decodeURIComponent(pathname.slice('/api/groups/'.length));
        if (method === 'PUT') {
          if (!requireMaintainer(req, res, url)) return;
          const body = await readJsonBody(req);
          try {
            const saved = store.upsertGroup({ ...body, id: groupId });
            broadcastUpdate('groups');
            return sendJson(res, 200, saved);
          } catch (e) {
            return sendJson(res, 400, { error: e.message });
          }
        }
        if (method === 'DELETE') {
          if (!requireMaintainer(req, res, url)) return;
          store.deleteGroup(groupId);
          broadcastUpdate('groups');
          return sendJson(res, 200, { deleted: true, id: groupId });
        }
      }

      // ===== 地主主檔管理（讀取開放，增刪改限維護者） =====
      if (method === 'GET' && pathname === '/api/landowners') {
        if (!requireAuth(req, res, url)) return;
        return sendJson(res, 200, store.listLandowners());
      }
      if (method === 'POST' && pathname === '/api/landowners') {
        if (!requireMaintainer(req, res, url)) return;
        const body = await readJsonBody(req);
        try {
          const saved = store.upsertLandowner(body);
          broadcastUpdate('landowners');
          return sendJson(res, 201, saved);
        } catch (e) {
          return sendJson(res, 400, { error: e.message });
        }
      }
      if (pathname.startsWith('/api/landowners/')) {
        const ownerId = decodeURIComponent(pathname.slice('/api/landowners/'.length));
        if (method === 'PUT') {
          if (!requireMaintainer(req, res, url)) return;
          const body = await readJsonBody(req);
          try {
            const saved = store.upsertLandowner({ ...body, id: ownerId });
            broadcastUpdate('landowners');
            return sendJson(res, 200, saved);
          } catch (e) {
            return sendJson(res, 400, { error: e.message });
          }
        }
        if (method === 'DELETE') {
          if (!requireMaintainer(req, res, url)) return;
          store.deleteLandowner(ownerId);
          broadcastUpdate('landowners');
          return sendJson(res, 200, { deleted: true, id: ownerId });
        }
      }

      // ===== 農地（讀取開放，增刪改限維護者） =====
      if (method === 'GET' && pathname === '/api/fields') {
        if (!requireAuth(req, res, url)) return;
        return sendJson(res, 200, store.listFields());
      }
      if ((method === 'POST' || method === 'PUT') && pathname === '/api/fields') {
        if (!requireMaintainer(req, res, url)) return;
        const body = await readJsonBody(req);
        const saved = store.upsertField(body);
        broadcastUpdate('fields');
        return sendJson(res, 200, saved);
      }
      if (pathname.startsWith('/api/fields/')) {
        const fieldId = decodeURIComponent(pathname.slice('/api/fields/'.length));
        if (method === 'PUT') {
          if (!requireMaintainer(req, res, url)) return;
          const body = await readJsonBody(req);
          const saved = store.upsertField({ ...body, id: fieldId });
          broadcastUpdate('fields');
          return sendJson(res, 200, saved);
        }
        if (method === 'DELETE') {
          if (!requireMaintainer(req, res, url)) return;
          store.deleteField(fieldId);
          broadcastUpdate('fields');
          return sendJson(res, 200, { deleted: true, id: fieldId });
        }
      }

      // ===== 排程（讀取與進度回報開放；新增、調序、刪除限維護者） =====
      if (method === 'GET' && pathname === '/api/tasks') {
        if (!requireAuth(req, res, url)) return;
        const date = url.searchParams.get('date');
        return sendJson(res, 200, date ? store.listTasksByDate(date) : store.listAllTasks());
      }
      if (method === 'POST' && pathname === '/api/tasks/batch') {
        if (!requireMaintainer(req, res, url)) return;
        const body = await readJsonBody(req);
        const tasks = store.addTasksForDate(body);
        broadcastUpdate('tasks');
        return sendJson(res, 200, tasks);
      }
      if (method === 'PUT' && pathname === '/api/tasks/order') {
        if (!requireMaintainer(req, res, url)) return;
        const body = await readJsonBody(req);
        store.updateTaskOrder(body.orderedTaskIds || []);
        broadcastUpdate('tasks');
        return sendJson(res, 200, { ok: true });
      }
      if (pathname.startsWith('/api/tasks/')) {
        const rest = pathname.slice('/api/tasks/'.length);
        if (method === 'PATCH' && rest.endsWith('/status')) {
          const auth = requireAuth(req, res, url);
          if (!auth) return;
          const taskId = decodeURIComponent(rest.slice(0, -'/status'.length));
          const body = await readJsonBody(req);
          const updated = store.updateTaskStatus(taskId, {
            ...body,
            actorVehicleName: body.actorVehicleName || auth.user.displayName
          });
          if (!updated) return sendJson(res, 404, { error: '找不到排程任務' });
          broadcastUpdate('tasks');
          return sendJson(res, 200, updated);
        }
        if (method === 'DELETE' && !rest.includes('/')) {
          if (!requireMaintainer(req, res, url)) return;
          const taskId = decodeURIComponent(rest);
          store.deleteTask(taskId);
          broadcastUpdate('tasks');
          return sendJson(res, 200, { deleted: true, id: taskId });
        }
      }

      // ===== 呼叫載穀（所有已登入成員皆可呼叫、接單、回報已載畢） =====
      if (method === 'GET' && pathname === '/api/pickups') {
        if (!requireAuth(req, res, url)) return;
        return sendJson(res, 200, store.listPickups());
      }
      if (method === 'POST' && pathname === '/api/pickups') {
        const auth = requireAuth(req, res, url);
        if (!auth) return;
        const body = await readJsonBody(req);
        const created = store.createPickup({
          ...body,
          groupId: body.groupId || auth.user.groupId || null,
          urgency: body.urgency || 'FULL',
          requesterVehicleName: body.requesterVehicleName || auth.user.displayName
        });
        broadcastUpdate('pickups');
        return sendJson(res, 201, created);
      }
      if (method === 'PATCH' && pathname.startsWith('/api/pickups/') && pathname.endsWith('/status')) {
        const auth = requireAuth(req, res, url);
        if (!auth) return;
        const reqId = decodeURIComponent(pathname.slice('/api/pickups/'.length, -'/status'.length));
        const body = await readJsonBody(req);
        const updated = store.updatePickupStatus(reqId, {
          ...body,
          carrierVehicleName: body.carrierVehicleName || auth.user.displayName
        });
        if (!updated) return sendJson(res, 404, { error: '找不到呼叫單' });
        broadcastUpdate('pickups');
        return sendJson(res, 200, updated);
      }

      // ===== 團隊車輛（一般使用者僅可更新自己手機回報的車輛座標，其餘管理限維護者） =====
      if (method === 'GET' && pathname === '/api/vehicles') {
        if (!requireAuth(req, res, url)) return;
        return sendJson(res, 200, store.listVehicles());
      }
      if ((method === 'POST' || method === 'PUT') && pathname === '/api/vehicles') {
        const auth = requireAuth(req, res, url);
        if (!auth) return;
        const body = await readJsonBody(req);
        const isSelfUpdate = body.id === 'local-self-vehicle' || body.isLocalSelf === true;
        if (auth.user.role !== 'MAINTAINER' && !isSelfUpdate) {
          return sendJson(res, 403, { error: '權限不足：新增或管理團隊車輛僅限維護者' });
        }
        const payload = isSelfUpdate
          ? { ...body, id: undefined, userId: auth.user.id, groupId: auth.user.groupId || null, isLocalSelf: false }
          : body;
        const saved = store.upsertVehicle(payload);
        broadcastUpdate('vehicles');
        return sendJson(res, 200, saved);
      }
      if (pathname.startsWith('/api/vehicles/')) {
        const vehicleId = decodeURIComponent(pathname.slice('/api/vehicles/'.length));
        if (method === 'PUT') {
          if (!requireMaintainer(req, res, url)) return;
          const body = await readJsonBody(req);
          const saved = store.upsertVehicle({ ...body, id: vehicleId });
          broadcastUpdate('vehicles');
          return sendJson(res, 200, saved);
        }
        if (method === 'DELETE') {
          if (!requireMaintainer(req, res, url)) return;
          store.deleteVehicle(vehicleId);
          broadcastUpdate('vehicles');
          return sendJson(res, 200, { deleted: true, id: vehicleId });
        }
      }

      // ===== 成員帳號管理（嚴格僅限維護者） =====
      if (method === 'GET' && pathname === '/api/users') {
        if (!requireMaintainer(req, res, url)) return;
        return sendJson(res, 200, store.listUsers());
      }
      if (method === 'POST' && pathname === '/api/users') {
        if (!requireMaintainer(req, res, url)) return;
        const body = await readJsonBody(req);
        try {
          const created = store.createUser(body);
          broadcastUpdate('users');
          return sendJson(res, 201, created);
        } catch (e) {
          return sendJson(res, 400, { error: e.message });
        }
      }
      if (pathname.startsWith('/api/users/')) {
        const userId = decodeURIComponent(pathname.slice('/api/users/'.length));
        if (method === 'PUT') {
          if (!requireMaintainer(req, res, url)) return;
          const body = await readJsonBody(req);
          try {
            const updated = store.updateUser(userId, body);
            broadcastUpdate('users');
            return sendJson(res, 200, updated);
          } catch (e) {
            return sendJson(res, 400, { error: e.message });
          }
        }
        if (method === 'DELETE') {
          const auth = requireMaintainer(req, res, url);
          if (!auth) return;
          try {
            store.deleteUser(userId, auth.user.id);
            broadcastUpdate('users');
            return sendJson(res, 200, { deleted: true, id: userId });
          } catch (e) {
            return sendJson(res, 400, { error: e.message });
          }
        }
      }

      // ===== 現場照片上傳與靜態讀取 =====
      if (method === 'POST' && pathname === '/api/photos') {
        if (!requireMaintainer(req, res, url)) return;
        const contentType = String(req.headers['content-type'] || '').toLowerCase();
        let buffer;
        let ext = '.jpg';

        if (contentType.includes('application/json')) {
          const body = await readJsonBody(req, 20 * 1024 * 1024);
          const rawB64 = String(body.dataBase64 || '').replace(/^data:image\/[a-z0-9+.-]+;base64,/i, '');
          if (!rawB64) return sendJson(res, 400, { error: '缺少照片內容' });
          buffer = Buffer.from(rawB64, 'base64');
          const mime = String(body.mimeType || 'image/jpeg').toLowerCase();
          if (mime.includes('png')) ext = '.png';
          else if (mime.includes('webp')) ext = '.webp';
        } else {
          buffer = await readRawBody(req, 15 * 1024 * 1024);
          if (contentType.includes('png')) ext = '.png';
          else if (contentType.includes('webp')) ext = '.webp';
        }

        if (!buffer || buffer.length === 0) {
          return sendJson(res, 400, { error: '上傳的照片檔案為空' });
        }
        const filename = `photo_${Date.now()}_${crypto.randomBytes(6).toString('hex')}${ext}`;
        fs.writeFileSync(path.join(uploadsDir, filename), buffer);
        return sendJson(res, 201, {
          url: `/uploads/${filename}`,
          filename,
          size: buffer.length
        });
      }

      if (method === 'GET' && pathname.startsWith('/uploads/')) {
        const rawName = decodeURIComponent(pathname.slice('/uploads/'.length));
        const safeName = path.basename(rawName);
        if (!safeName || safeName !== rawName || safeName.startsWith('.')) {
          res.writeHead(403);
          res.end('Forbidden');
          return;
        }
        const filePath = path.join(uploadsDir, safeName);
        if (fs.existsSync(filePath) && fs.statSync(filePath).isFile()) {
          const ext = path.extname(filePath).toLowerCase();
          res.writeHead(200, {
            'Content-Type': MIME_TYPES[ext] || 'image/jpeg',
            'Cache-Control': 'public, max-age=31536000, immutable'
          });
          fs.createReadStream(filePath).pipe(res);
          return;
        }
        res.writeHead(404);
        res.end('Photo Not Found');
        return;
      }

      // ===== 一鍵匯出 Excel（多工作表 .xls）與資料庫備份／還原 =====
      if (method === 'GET' && pathname === '/api/export/excel') {
        if (!requireAuth(req, res, url)) return;
        const dateTag = formatTodayTag();
        const xml = buildExcelXmlWorkbook(store);
        const utf8Name = encodeURIComponent(`農地排程報表_${dateTag}.xls`);
        res.writeHead(200, {
          'Content-Type': 'application/vnd.ms-excel; charset=utf-8',
          'Content-Disposition': `attachment; filename="farmnav_report_${dateTag}.xls"; filename*=UTF-8''${utf8Name}`
        });
        res.end('\uFEFF' + xml);
        return;
      }

      if (method === 'GET' && pathname === '/api/backup/json') {
        if (!requireMaintainer(req, res, url)) return;
        const dateTag = formatTodayTag();
        const backup = store.exportBackupJson();
        const utf8Name = encodeURIComponent(`農地系統備份_${dateTag}.json`);
        res.writeHead(200, {
          'Content-Type': 'application/json; charset=utf-8',
          'Content-Disposition': `attachment; filename="farmnav_backup_${dateTag}.json"; filename*=UTF-8''${utf8Name}`
        });
        res.end(JSON.stringify(backup, null, 2));
        return;
      }

      if (method === 'GET' && pathname === '/api/backup/sqlite') {
        if (!requireMaintainer(req, res, url)) return;
        if (dbPath === ':memory:' || !fs.existsSync(dbPath)) {
          return sendJson(res, 400, { error: '目前為記憶體資料庫模式，無法下載實體 SQLite 檔案' });
        }
        store.checkpointForBackup();
        const dateTag = formatTodayTag();
        const utf8Name = encodeURIComponent(`農地資料庫原檔_${dateTag}.sqlite`);
        res.writeHead(200, {
          'Content-Type': 'application/x-sqlite3',
          'Content-Disposition': `attachment; filename="farmnav_db_${dateTag}.sqlite"; filename*=UTF-8''${utf8Name}`
        });
        fs.createReadStream(dbPath).pipe(res);
        return;
      }

      if (method === 'POST' && pathname === '/api/backup/restore') {
        if (!requireMaintainer(req, res, url)) return;
        const body = await readJsonBody(req, 20 * 1024 * 1024);
        try {
          const restored = store.restoreBackupJson(body);
          broadcastUpdate('restore');
          return sendJson(res, 200, { ok: true, restored });
        } catch (e) {
          return sendJson(res, 400, { error: e.message });
        }
      }

      // ===== 模擬與重設範例資料（限維護者） =====
      if (method === 'POST' && pathname === '/api/demo/reset') {
        if (!requireMaintainer(req, res, url)) return;
        store.seedDemoIfEmpty(true);
        broadcastUpdate('reset');
        return sendJson(res, 200, store.getSnapshot());
      }
      if (method === 'POST' && pathname === '/api/demo/sim-step') {
        if (!requireMaintainer(req, res, url)) return;
        const vehicles = store.stepSimulatedVehicles();
        broadcastUpdate('vehicles');
        return sendJson(res, 200, vehicles);
      }

      // ===== 靜態網頁檔案服務 =====
      if (method === 'GET' && !pathname.startsWith('/api/')) {
        const rel = pathname === '/' ? 'index.html' : pathname.replace(/^\/+/, '');
        const safePath = path.normalize(path.join(PUBLIC_DIR, rel));
        if (!safePath.startsWith(PUBLIC_DIR)) {
          res.writeHead(403);
          res.end('Forbidden');
          return;
        }
        if (fs.existsSync(safePath) && fs.statSync(safePath).isFile()) {
          const ext = path.extname(safePath);
          res.writeHead(200, { 'Content-Type': MIME_TYPES[ext] || 'application/octet-stream' });
          fs.createReadStream(safePath).pipe(res);
          return;
        }
        const indexPath = path.join(PUBLIC_DIR, 'index.html');
        if (fs.existsSync(indexPath)) {
          res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
          fs.createReadStream(indexPath).pipe(res);
          return;
        }
      }

      sendJson(res, 404, { error: 'Not Found' });
    } catch (err) {
      console.error('[API Error]', err);
      sendJson(res, 500, { error: err?.message || 'Internal Server Error' });
    }
  });

  return { server, store, broadcastUpdate };
}

function sendJson(res, status, data) {
  res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8' });
  res.end(JSON.stringify(data));
}

function readJsonBody(req, maxBytes = 5 * 1024 * 1024) {
  return new Promise((resolve, reject) => {
    let raw = '';
    let size = 0;
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > maxBytes) {
        reject(new Error('Request body too large'));
        return;
      }
      raw += chunk.toString('utf8');
    });
    req.on('end', () => {
      if (!raw.trim()) return resolve({});
      try {
        resolve(JSON.parse(raw));
      } catch {
        reject(new Error('Invalid JSON body'));
      }
    });
    req.on('error', reject);
  });
}

function readRawBody(req, maxBytes = 15 * 1024 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > maxBytes) {
        reject(new Error('上傳檔案過大（上限 15MB）'));
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => resolve(Buffer.concat(chunks)));
    req.on('error', reject);
  });
}

function formatTodayTag() {
  const d = new Date();
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

function xmlEscape(val) {
  return String(val ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&apos;');
}

function buildXmlRow(cells, isHeader = false) {
  const styleAttr = isHeader ? ' ss:StyleID="header"' : '';
  const body = cells
    .map((c) => {
      const isNum = typeof c === 'number' && Number.isFinite(c);
      const type = isNum ? 'Number' : 'String';
      return `<Cell${styleAttr}><Data ss:Type="${type}">${xmlEscape(c)}</Data></Cell>`;
    })
    .join('');
  return `<Row>${body}</Row>`;
}

function buildExcelXmlWorkbook(store) {
  const landowners = store.listLandowners();
  const fields = store.listFields();
  const tasks = store.listAllTasks();
  const groups = store.listGroups();

  const groupMap = Object.fromEntries(groups.map((g) => [g.id, g.name]));
  const fieldMap = Object.fromEntries(fields.map((f) => [f.id, f]));
  const ownerMap = Object.fromEntries(landowners.map((o) => [o.id, o]));

  // 工作表 1：地主彙總
  const ownerStats = new Map();
  landowners.forEach((o) => {
    ownerStats.set(o.id, { name: o.name, phone: o.phone || '', count: 0, totalFen: 0 });
  });
  fields.forEach((f) => {
    const key = f.landownerId && ownerStats.has(f.landownerId)
      ? f.landownerId
      : `name:${f.ownerName || '未分類地主'}`;
    if (!ownerStats.has(key)) {
      ownerStats.set(key, {
        name: f.ownerName || '未分類地主',
        phone: f.ownerPhone || '',
        count: 0,
        totalFen: 0
      });
    }
    const stat = ownerStats.get(key);
    stat.count += 1;
    stat.totalFen += Number(f.areaFen || 0);
  });

  const ownerRows = [
    buildXmlRow(['地主姓名', '聯絡電話', '名下農地塊數', '合計面積（分）', '合計面積（甲）'], true),
    ...Array.from(ownerStats.values()).map((s) =>
      buildXmlRow([
        s.name,
        s.phone,
        s.count,
        Number(s.totalFen.toFixed(2)),
        Number((s.totalFen / 10).toFixed(2))
      ])
    )
  ];

  // 工作表 2：農地明細
  const fieldRows = [
    buildXmlRow(
      [
        '地主姓名',
        '聯絡電話',
        '田區名稱／俗稱',
        '面積（分）',
        '面積（甲）',
        '外框角點數',
        '現場照片張數',
        '出入口緯度',
        '出入口經度',
        'Google Maps 導航連結',
        '路況與現場備註'
      ],
      true
    ),
    ...fields.map((f) => {
      const owner = f.landownerId ? ownerMap[f.landownerId] : null;
      const fen = Number(f.areaFen || 0);
      return buildXmlRow([
        owner?.name || f.ownerName || '未分類',
        owner?.phone || f.ownerPhone || '',
        f.name,
        Number(fen.toFixed(2)),
        Number((fen / 10).toFixed(2)),
        Array.isArray(f.polygon) ? f.polygon.length : 0,
        Array.isArray(f.photoUris) ? f.photoUris.length : 0,
        Number(f.entryLat || 0),
        Number(f.entryLng || 0),
        `https://www.google.com/maps/dir/?api=1&destination=${f.entryLat},${f.entryLng}`,
        (f.notes || '').replaceAll('\n', ' ')
      ]);
    })
  ];

  // 工作表 3：排程與完工紀錄
  const workLabel = { HARVEST: '割稻', TILLING: '耕田／打田', OTHER: '其他農務' };
  const statusLabel = { PENDING: '待作業', IN_PROGRESS: '作業中', COMPLETED: '已完成' };
  const taskRows = [
    buildXmlRow(
      ['排程日期', '作業群組', '期作標籤', '作業項目', '田區名稱', '地主姓名', '狀態', '執行車輛／人員', '完工時間'],
      true
    ),
    ...tasks.map((t) => {
      const f = fieldMap[t.fieldId];
      const completedTime = t.completedAt ? new Date(t.completedAt).toLocaleString('zh-TW') : '';
      return buildXmlRow([
        t.scheduledDate,
        t.groupId ? (groupMap[t.groupId] || t.groupId) : '未分組',
        t.cropSeason || '',
        workLabel[t.workType] || t.workType,
        f?.name || t.fieldId,
        f?.ownerName || '',
        statusLabel[t.status] || t.status,
        t.completedByName || t.assignedVehicleName || '',
        completedTime
      ]);
    })
  ];

  return `<?xml version="1.0" encoding="UTF-8"?>
<?mso-application progid="Excel.Sheet"?>
<Workbook xmlns="urn:schemas-microsoft-com:office:spreadsheet"
  xmlns:o="urn:schemas-microsoft-com:office:office"
  xmlns:x="urn:schemas-microsoft-com:office:excel"
  xmlns:ss="urn:schemas-microsoft-com:office:spreadsheet">
  <Styles>
    <Style ss:ID="header">
      <Font ss:Bold="1" ss:Color="#FFFFFF"/>
      <Interior ss:Color="#15803D" ss:Pattern="Solid"/>
    </Style>
  </Styles>
  <Worksheet ss:Name="地主彙總"><Table>${ownerRows.join('')}</Table></Worksheet>
  <Worksheet ss:Name="農地明細"><Table>${fieldRows.join('')}</Table></Worksheet>
  <Worksheet ss:Name="排程與完工紀錄"><Table>${taskRows.join('')}</Table></Worksheet>
</Workbook>`;
}

if (process.argv[1] && path.resolve(process.argv[1]) === __filename) {
  const port = Number(process.env.PORT || 3000);
  const { server } = createFarmNavServer({ port });
  server.listen(port, '0.0.0.0', () => {
    const lanIps = getLanAddresses();
    console.log('\n=================================================');
    console.log('🌾 農地排程導航 — 網頁管理後台＆App 同步伺服器已啟動');
    console.log('=================================================');
    console.log(`💻 電腦網頁開啟：  http://localhost:${port}`);
    console.log(`📱 Android 模擬器：http://10.0.2.2:${port}`);
    if (lanIps.length > 0) {
      lanIps.forEach((ip) => {
        console.log(`📶 同 Wi-Fi 手機： http://${ip}:${port}`);
      });
    }
    console.log('-------------------------------------------------');
    console.log('👑 預設維護者帳號：admin  / admin123');
    console.log('🚜 預設一般使用者：driver / driver123');
    console.log('=================================================\n');
  });
}
