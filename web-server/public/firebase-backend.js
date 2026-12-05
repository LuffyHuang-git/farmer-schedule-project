import { initializeApp } from 'https://www.gstatic.com/firebasejs/11.6.0/firebase-app.js';
import {
  getAuth,
  onAuthStateChanged,
  signInWithEmailAndPassword,
  createUserWithEmailAndPassword,
  signOut
} from 'https://www.gstatic.com/firebasejs/11.6.0/firebase-auth.js';
import {
  initializeFirestore,
  persistentLocalCache,
  persistentMultipleTabManager,
  collection,
  doc,
  getDoc,
  getDocs,
  setDoc,
  updateDoc,
  deleteDoc,
  onSnapshot,
  writeBatch,
  query,
  where
} from 'https://www.gstatic.com/firebasejs/11.6.0/firebase-firestore.js';

export const FIREBASE_CONFIG = {
  apiKey: 'AIzaSyDlEW8VW0TJJU9NM7_aF9e17pj13-cJBTY',
  authDomain: 'farmer-teams.firebaseapp.com',
  projectId: 'farmer-teams',
  storageBucket: 'farmer-teams.firebasestorage.app',
  messagingSenderId: '782176414052',
  appId: '1:782176414052:web:ae398ed07f19cd4a343271'
};

const app = initializeApp(FIREBASE_CONFIG);
const auth = getAuth(app);
const db = initializeFirestore(app, {
  localCache: persistentLocalCache({ tabManager: persistentMultipleTabManager() })
});

// 獨立次要 App：讓維護者新增成員帳號時不會登出自己
const secondaryApp = initializeApp(FIREBASE_CONFIG, 'user-creator');
const secondaryAuth = getAuth(secondaryApp);

const photoDataUrlCache = new Map();
let activeUnsubs = [];
let currentProfile = null;
let cachedSnapshot = {
  groups: [],
  landowners: [],
  fields: [],
  tasks: [],
  pickups: [],
  vehicles: [],
  users: []
};

export function usernameToEmail(username) {
  const clean = String(username || '').trim().toLowerCase();
  if (!clean) return '';
  return clean.includes('@') ? clean : `${clean}@farmnav.app`;
}

function makeUuid() {
  if (typeof crypto !== 'undefined' && crypto.randomUUID) return crypto.randomUUID();
  return `id_${Date.now()}_${Math.random().toString(36).slice(2, 10)}`;
}

function clearSubscriptions() {
  activeUnsubs.forEach((fn) => {
    try { fn(); } catch { /* ignore */ }
  });
  activeUnsubs = [];
}

async function ensureUserProfile(fbUser) {
  const userRef = doc(db, 'users', fbUser.uid);
  let snap = null;
  // 剛登入完成時 Firestore 連線可能晚數百毫秒才同步到新的 Auth Token，遇暫時性 permission-denied 自動重試
  for (let attempt = 0; attempt < 5; attempt++) {
    try {
      snap = await getDoc(userRef);
      break;
    } catch (err) {
      const msg = String(err?.message || '');
      const isPerm = err?.code === 'permission-denied' || msg.includes('Missing or insufficient permissions');
      if (!isPerm || attempt === 4) throw err;
      await fbUser.getIdToken(true).catch(() => {});
      await new Promise((r) => setTimeout(r, 250 * (attempt + 1)));
    }
  }
  if (snap && snap.exists()) {
    return { id: fbUser.uid, ...snap.data() };
  }
  const email = fbUser.email || '';
  const uname = email.endsWith('@farmnav.app') ? email.slice(0, -'@farmnav.app'.length) : email.split('@')[0] || 'user';
  const isDefaultAdmin = uname === 'admin';
  const now = Date.now();
  const profile = {
    id: fbUser.uid,
    username: uname,
    displayName: isDefaultAdmin ? '隊長（維護者）' : uname,
    role: isDefaultAdmin ? 'MAINTAINER' : 'USER',
    vehicleRole: isDefaultAdmin ? 'HARVESTER' : 'NONE',
    groupId: isDefaultAdmin ? 'group-1' : null,
    createdAt: now,
    updatedAt: now
  };
  await setDoc(userRef, profile);
  return profile;
}

async function setSelfVehicleOnlineState(profile, isOnline) {
  if (!profile || !profile.id) return;
  if (profile.vehicleRole === 'NONE') return;
  const vehId = `veh_${profile.id}`;
  const vehRef = doc(db, 'team_vehicles', vehId);
  const snap = await getDoc(vehRef);
  const now = Date.now();
  if (snap.exists()) {
    await updateDoc(vehRef, {
      displayName: profile.displayName,
      role: profile.vehicleRole,
      groupId: profile.groupId || null,
      isOnline,
      lastSeenAt: now
    });
  } else if (isOnline) {
    await setDoc(vehRef, {
      id: vehId,
      userId: profile.id,
      groupId: profile.groupId || null,
      displayName: profile.displayName,
      role: profile.vehicleRole,
      lat: 23.7975,
      lng: 120.464,
      isSharingLocation: true,
      isOnline: true,
      lastSeenAt: now
    });
  }
}

export function initFirebaseSync({ onAuthReady, onSnapshotUpdate, onConnectionStatus }) {
  onAuthStateChanged(auth, async (fbUser) => {
    clearSubscriptions();
    if (!fbUser) {
      currentProfile = null;
      cachedSnapshot = { groups: [], landowners: [], fields: [], tasks: [], pickups: [], vehicles: [], users: [] };
      onAuthReady(null);
      onConnectionStatus(false, '未登入');
      return;
    }

    try {
      const profile = await ensureUserProfile(fbUser);
      currentProfile = profile;
      await setSelfVehicleOnlineState(profile, true).catch(() => {});
      onAuthReady(profile);
      onConnectionStatus(true, 'Firebase 雲端即時同步中');

      const emit = () => onSnapshotUpdate({ ...cachedSnapshot, currentUser: currentProfile });

      const sub = (colNameOrQuery, key, sortFn, label = key) => {
        const ref = typeof colNameOrQuery === 'string' ? collection(db, colNameOrQuery) : colNameOrQuery;
        const unsub = onSnapshot(
          ref,
          (snap) => {
            const rows = snap.docs.map((d) => ({ id: d.id, ...d.data() }));
            if (sortFn) rows.sort(sortFn);
            cachedSnapshot[key] = rows;
            if (key === 'users' && currentProfile) {
              const latestMe = rows.find((u) => u.id === currentProfile.id);
              if (latestMe) currentProfile = latestMe;
            }
            onConnectionStatus(true, snap.metadata.fromCache ? '離線快取中（恢復網路自動同步）' : 'Firebase 雲端即時同步中');
            emit();
          },
          (err) => {
            console.error(`[Firestore ${label}]`, err);
            onConnectionStatus(false, `同步異常：${err.message}`);
          }
        );
        activeUnsubs.push(unsub);
      };

      // 僅監聽近 90 天起的排程（涵蓋完整期作與未來排程），避免隨歷史累積暴增讀取量
      const cutoff = new Date();
      cutoff.setDate(cutoff.getDate() - 90);
      const cutoffDateStr = `${cutoff.getFullYear()}-${String(cutoff.getMonth() + 1).padStart(2, '0')}-${String(cutoff.getDate()).padStart(2, '0')}`;
      const recentTasksQuery = query(
        collection(db, 'schedule_tasks'),
        where('scheduledDate', '>=', cutoffDateStr)
      );

      sub('team_groups', 'groups', (a, b) => (a.createdAt || 0) - (b.createdAt || 0));
      sub('landowners', 'landowners', (a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));
      sub('field_plots', 'fields', (a, b) => (b.updatedAt || 0) - (a.updatedAt || 0));
      sub(recentTasksQuery, 'tasks', (a, b) => {
        if (a.scheduledDate !== b.scheduledDate) return String(b.scheduledDate).localeCompare(String(a.scheduledDate));
        return (a.sortOrder || 0) - (b.sortOrder || 0);
      }, 'schedule_tasks');
      // 載穀呼叫介面已隱藏，停止背景監聽 grain_pickup_requests 以節省讀取額度
      cachedSnapshot.pickups = [];
      sub('team_vehicles', 'vehicles', (a, b) => String(a.displayName || '').localeCompare(String(b.displayName || '')));
      sub('users', 'users', (a, b) => String(a.role || '').localeCompare(String(b.role || '')));
    } catch (err) {
      console.error('[Auth Init Error]', err);
      onConnectionStatus(false, err.message);
    }
  });
}

export async function firebaseLogin(username, password) {
  const email = usernameToEmail(username);
  if (!email) throw new Error('請輸入帳號');
  try {
    const cred = await signInWithEmailAndPassword(auth, email, password);
    await cred.user.getIdToken(true);
    const profile = await ensureUserProfile(cred.user);
    currentProfile = profile;
    return profile;
  } catch (err) {
    const code = err?.code || '';
    if (code.includes('invalid-credential') || code.includes('wrong-password') || code.includes('user-not-found')) {
      throw new Error('帳號或密碼錯誤，請重新確認');
    }
    throw new Error(err?.message || '登入失敗');
  }
}

export async function firebaseLogout() {
  if (currentProfile) {
    await setSelfVehicleOnlineState(currentProfile, false).catch(() => {});
  }
  clearSubscriptions();
  await signOut(auth);
}

// ===== 群組 CRUD =====
export async function upsertGroup({ id, name, colorHex }) {
  const cleanName = String(name || '').trim();
  if (!cleanName) throw new Error('群組名稱不可為空');
  const gid = id || makeUuid();
  const now = Date.now();
  const existing = cachedSnapshot.groups.find((g) => g.id === gid);
  const record = {
    id: gid,
    name: cleanName,
    colorHex: colorHex || '#EA580C',
    createdAt: existing?.createdAt || now,
    updatedAt: now
  };
  await setDoc(doc(db, 'team_groups', gid), record);
  return record;
}

export async function deleteGroup(groupId) {
  const batch = writeBatch(db);
  batch.delete(doc(db, 'team_groups', groupId));
  cachedSnapshot.users.filter((u) => u.groupId === groupId).forEach((u) => {
    batch.update(doc(db, 'users', u.id), { groupId: null, updatedAt: Date.now() });
  });
  cachedSnapshot.tasks.filter((t) => t.groupId === groupId).forEach((t) => {
    batch.update(doc(db, 'schedule_tasks', t.id), { groupId: null, updatedAt: Date.now() });
  });
  await batch.commit();
}

// ===== 地主主檔 CRUD =====
export async function upsertLandowner({ id, name, phone = '' }) {
  const cleanName = String(name || '').trim();
  if (!cleanName) throw new Error('地主姓名不可為空');
  const cleanPhone = String(phone || '').trim();
  const oid = id || makeUuid();
  const now = Date.now();
  const existing = cachedSnapshot.landowners.find((o) => o.id === oid);
  const record = {
    id: oid,
    name: cleanName,
    phone: cleanPhone,
    createdAt: existing?.createdAt || now,
    updatedAt: now
  };
  const batch = writeBatch(db);
  batch.set(doc(db, 'landowners', oid), record);
  if (existing) {
    cachedSnapshot.fields.filter((f) => f.landownerId === oid).forEach((f) => {
      batch.update(doc(db, 'field_plots', f.id), {
        ownerName: cleanName,
        ownerPhone: cleanPhone,
        updatedAt: now
      });
    });
  }
  await batch.commit();
  return record;
}

export async function deleteLandowner(ownerId) {
  const batch = writeBatch(db);
  cachedSnapshot.fields.filter((f) => f.landownerId === ownerId).forEach((f) => {
    batch.update(doc(db, 'field_plots', f.id), { landownerId: null, updatedAt: Date.now() });
  });
  batch.delete(doc(db, 'landowners', ownerId));
  await batch.commit();
}

// ===== 農地 CRUD =====
export async function upsertField(input) {
  const now = Date.now();
  const id = input.id || makeUuid();
  let resolvedOwnerId = input.landownerId || null;
  let resolvedOwnerName = String(input.ownerName || '').trim();
  let resolvedOwnerPhone = String(input.ownerPhone || '').trim();

  if (resolvedOwnerId) {
    const found = cachedSnapshot.landowners.find((o) => o.id === resolvedOwnerId);
    if (found) {
      resolvedOwnerName = found.name;
      resolvedOwnerPhone = found.phone || '';
    } else {
      resolvedOwnerId = null;
    }
  }
  if (!resolvedOwnerId && resolvedOwnerName) {
    const byName = cachedSnapshot.landowners.find(
      (o) => o.name.trim().toLowerCase() === resolvedOwnerName.toLowerCase()
    );
    if (byName) {
      resolvedOwnerId = byName.id;
      resolvedOwnerName = byName.name;
      if (!resolvedOwnerPhone) resolvedOwnerPhone = byName.phone || '';
    } else {
      const createdOwner = await upsertLandowner({ name: resolvedOwnerName, phone: resolvedOwnerPhone });
      resolvedOwnerId = createdOwner.id;
      resolvedOwnerName = createdOwner.name;
      resolvedOwnerPhone = createdOwner.phone || '';
    }
  }

  const record = {
    id,
    landownerId: resolvedOwnerId,
    name: String(input.name || '未命名農地').trim() || '未命名農地',
    ownerName: resolvedOwnerName,
    ownerPhone: resolvedOwnerPhone,
    entryLat: Number(input.entryLat ?? 23.7975),
    entryLng: Number(input.entryLng ?? 120.464),
    polygon: Array.isArray(input.polygon) ? input.polygon : [],
    areaFen: Number(input.areaFen || 0),
    isAreaAutoCalculated: Boolean(input.isAreaAutoCalculated),
    notes: String(input.notes || '').trim(),
    photoUris: Array.isArray(input.photoUris) ? input.photoUris : [],
    updatedAt: now
  };
  await setDoc(doc(db, 'field_plots', id), record);
  return record;
}

export async function deleteField(fieldId) {
  const batch = writeBatch(db);
  batch.delete(doc(db, 'field_plots', fieldId));
  cachedSnapshot.tasks.filter((t) => t.fieldId === fieldId).forEach((t) => {
    batch.delete(doc(db, 'schedule_tasks', t.id));
  });
  cachedSnapshot.pickups.filter((p) => p.fieldId === fieldId).forEach((p) => {
    batch.delete(doc(db, 'grain_pickup_requests', p.id));
  });
  await batch.commit();
}

// ===== 現場照片（免綁卡：壓縮成輕量 JPEG 存入 Firestore field_photos 集合） =====
function compressImageFileToBase64(file, maxDim = 1280, quality = 0.75) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error('讀取照片失敗'));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error('圖片格式無法解析'));
      img.onload = () => {
        let { width, height } = img;
        const longest = Math.max(width, height);
        if (longest > maxDim) {
          const ratio = maxDim / longest;
          width = Math.max(1, Math.round(width * ratio));
          height = Math.max(1, Math.round(height * ratio));
        }
        const canvas = document.createElement('canvas');
        canvas.width = width;
        canvas.height = height;
        const ctx = canvas.getContext('2d');
        ctx.drawImage(img, 0, 0, width, height);
        const dataUrl = canvas.toDataURL('image/jpeg', quality);
        const base64 = dataUrl.split(',')[1] || '';
        resolve({ base64, dataUrl });
      };
      img.src = reader.result;
    };
    reader.readAsDataURL(file);
  });
}

export async function uploadFieldPhotoToFirestore(file) {
  const { base64, dataUrl } = await compressImageFileToBase64(file, 1280, 0.75);
  if (!base64 || base64.length > 900_000) {
    // 若仍偏大再降一點畫質，確保永遠低於 Firestore 1MB 單檔限制
    const smaller = await compressImageFileToBase64(file, 960, 0.65);
    const photoId = `p_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
    await setDoc(doc(db, 'field_photos', photoId), {
      id: photoId,
      mimeType: 'image/jpeg',
      dataBase64: smaller.base64,
      createdAt: Date.now()
    });
    const uri = `fsphoto://${photoId}`;
    photoDataUrlCache.set(uri, smaller.dataUrl);
    return uri;
  }
  const photoId = `p_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
  await setDoc(doc(db, 'field_photos', photoId), {
    id: photoId,
    mimeType: 'image/jpeg',
    dataBase64: base64,
    createdAt: Date.now()
  });
  const uri = `fsphoto://${photoId}`;
  photoDataUrlCache.set(uri, dataUrl);
  return uri;
}

export async function resolvePhotoDataUrl(uri) {
  if (!uri) return null;
  if (uri.startsWith('http://') || uri.startsWith('https://') || uri.startsWith('data:')) return uri;
  if (!uri.startsWith('fsphoto://')) return null;
  if (photoDataUrlCache.has(uri)) return photoDataUrlCache.get(uri);
  const photoId = uri.slice('fsphoto://'.length);
  const snap = await getDoc(doc(db, 'field_photos', photoId));
  if (!snap.exists()) return null;
  const d = snap.data();
  const dataUrl = `data:${d.mimeType || 'image/jpeg'};base64,${d.dataBase64}`;
  photoDataUrlCache.set(uri, dataUrl);
  return dataUrl;
}

// ===== 排程 CRUD =====
export async function addTasksBatch({ fieldIds, scheduledDate, cropSeason, workType, groupId }) {
  const dayTasks = cachedSnapshot.tasks.filter((t) => t.scheduledDate === scheduledDate);
  let nextOrder = dayTasks.reduce((m, t) => Math.max(m, t.sortOrder || 0), -1) + 1;
  const now = Date.now();
  const batch = writeBatch(db);
  for (const fid of fieldIds || []) {
    const id = makeUuid();
    batch.set(doc(db, 'schedule_tasks', id), {
      id,
      fieldId: fid,
      groupId: groupId || null,
      scheduledDate,
      cropSeason: cropSeason || '',
      workType: workType || 'HARVEST',
      sortOrder: nextOrder++,
      status: 'PENDING',
      assignedVehicleId: null,
      assignedVehicleName: null,
      completedAt: null,
      completedByName: null,
      updatedAt: now
    });
  }
  await batch.commit();
}

export async function updateTaskStatus(taskId, { status, actorVehicleName }) {
  const existing = cachedSnapshot.tasks.find((t) => t.id === taskId);
  if (!existing) return;
  const now = Date.now();
  await updateDoc(doc(db, 'schedule_tasks', taskId), {
    status,
    assignedVehicleName: status === 'PENDING' ? null : (actorVehicleName || existing.assignedVehicleName || null),
    completedAt: status === 'COMPLETED' ? now : null,
    completedByName: status === 'COMPLETED' ? (actorVehicleName || currentProfile?.displayName || '現場人員') : null,
    updatedAt: now
  });
}

export async function updateTaskOrder(orderedTaskIds) {
  const now = Date.now();
  const batch = writeBatch(db);
  orderedTaskIds.forEach((id, idx) => {
    batch.update(doc(db, 'schedule_tasks', id), { sortOrder: idx, updatedAt: now });
  });
  await batch.commit();
}

export async function deleteTask(taskId) {
  await deleteDoc(doc(db, 'schedule_tasks', taskId));
}

// ===== 呼叫載穀 CRUD =====
export async function createPickup({ fieldId, taskId = null, urgency = 'FULL', note = '', requesterVehicleName, groupId = null }) {
  const id = makeUuid();
  const now = Date.now();
  const taskObj = taskId ? cachedSnapshot.tasks.find((t) => t.id === taskId) : null;
  await setDoc(doc(db, 'grain_pickup_requests', id), {
    id,
    taskId,
    fieldId,
    groupId: groupId || taskObj?.groupId || currentProfile?.groupId || null,
    urgency,
    requesterVehicleName: requesterVehicleName || currentProfile?.displayName || '網頁調度台',
    carrierVehicleName: null,
    status: 'WAITING',
    note,
    createdAt: now,
    updatedAt: now
  });
}

export async function updatePickupStatus(reqId, { status, carrierVehicleName }) {
  const patch = { status, updatedAt: Date.now() };
  if (carrierVehicleName) patch.carrierVehicleName = carrierVehicleName;
  await updateDoc(doc(db, 'grain_pickup_requests', reqId), patch);
}

// ===== 團隊車輛與成員帳號管理 =====
export async function upsertVehicle(input) {
  const id = input.id || makeUuid();
  const existing = cachedSnapshot.vehicles.find((v) => v.id === id);
  const now = Date.now();
  await setDoc(doc(db, 'team_vehicles', id), {
    id,
    userId: existing?.userId || input.userId || null,
    groupId: input.groupId !== undefined ? input.groupId : (existing?.groupId || null),
    displayName: String(input.displayName || '農機車輛').trim(),
    role: input.role || existing?.role || 'GRAIN_TRUCK',
    lat: Number(input.lat ?? existing?.lat ?? 23.7975),
    lng: Number(input.lng ?? existing?.lng ?? 120.464),
    isSharingLocation: input.isSharingLocation ?? true,
    isOnline: existing?.isOnline ?? false,
    lastSeenAt: now
  });
}

export async function deleteVehicle(vehicleId) {
  await deleteDoc(doc(db, 'team_vehicles', vehicleId));
}

export async function createMemberAccount({ username, displayName, password, role = 'USER', vehicleRole = 'NONE', groupId = null }) {
  const cleanUser = String(username || '').trim().toLowerCase();
  if (!cleanUser) throw new Error('登入帳號不可為空');
  if (!password || String(password).length < 6) throw new Error('Firebase 帳號密碼至少需 6 碼');

  const email = usernameToEmail(cleanUser);
  const now = Date.now();
  const profilePayload = (uid) => ({
    id: uid,
    username: cleanUser,
    displayName: String(displayName || cleanUser).trim(),
    role: role === 'MAINTAINER' ? 'MAINTAINER' : 'USER',
    vehicleRole: vehicleRole || 'NONE',
    groupId: groupId || null,
    createdAt: now,
    updatedAt: now
  });

  const ensureOfflineVehicle = async (uid) => {
    const vRole = vehicleRole || 'NONE';
    if (vRole === 'NONE') return;
    const vehId = `veh_${uid}`;
    await setDoc(doc(db, 'team_vehicles', vehId), {
      id: vehId,
      userId: uid,
      groupId: groupId || null,
      displayName: String(displayName || cleanUser).trim(),
      role: vRole,
      lat: 23.7975,
      lng: 120.4640,
      isSharingLocation: true,
      isOnline: false,
      lastSeenAt: now
    });
  };

  try {
    const cred = await createUserWithEmailAndPassword(secondaryAuth, email, password);
    const uid = cred.user.uid;
    await signOut(secondaryAuth);
    await setDoc(doc(db, 'users', uid), profilePayload(uid));
    await ensureOfflineVehicle(uid);
  } catch (err) {
    if (err?.code === 'auth/email-already-in-use') {
      // 若為先前在網頁刪除、但仍留在 Firebase Auth 的舊帳號且密碼相符，自動復活並重建成員資料
      try {
        const existingCred = await signInWithEmailAndPassword(secondaryAuth, email, password);
        const uid = existingCred.user.uid;
        await signOut(secondaryAuth);
        const userSnap = await getDoc(doc(db, 'users', uid));
        if (userSnap.exists()) {
          throw new Error(`帳號「${cleanUser}」已存在，請改用其他帳號名稱`);
        }
        await setDoc(doc(db, 'users', uid), profilePayload(uid));
        await ensureOfflineVehicle(uid);
        return;
      } catch (reviveErr) {
        if (reviveErr?.message?.includes('已存在')) throw reviveErr;
        throw new Error(
          `帳號「${cleanUser}」的登入憑證仍留在 Firebase Authentication。若要重用此名稱，請至 Firebase 主控台（Authentication → Users）刪除 ${email}，或輸入原密碼以復活該帳號。`
        );
      }
    }
    throw new Error(err?.message || '建立帳號失敗');
  }
}

export async function updateMemberAccount(userId, { displayName, role, vehicleRole, groupId }) {
  const now = Date.now();
  const nextRole = role === 'MAINTAINER' ? 'MAINTAINER' : 'USER';
  const nextVehRole = vehicleRole || 'NONE';
  await updateDoc(doc(db, 'users', userId), {
    displayName: String(displayName || '').trim(),
    role: nextRole,
    vehicleRole: nextVehRole,
    groupId: groupId || null,
    updatedAt: now
  });
  const vehId = `veh_${userId}`;
  if (nextVehRole === 'NONE') {
    await deleteDoc(doc(db, 'team_vehicles', vehId)).catch(() => {});
  } else {
    const existingVeh = cachedSnapshot.vehicles.find((v) => v.id === vehId);
    if (existingVeh) {
      await updateDoc(doc(db, 'team_vehicles', vehId), {
        displayName: String(displayName || '').trim(),
        role: nextVehRole,
        groupId: groupId || null,
        lastSeenAt: now
      });
    } else {
      await setDoc(doc(db, 'team_vehicles', vehId), {
        id: vehId,
        userId,
        groupId: groupId || null,
        displayName: String(displayName || '').trim(),
        role: nextVehRole,
        lat: 23.7975,
        lng: 120.4640,
        isSharingLocation: true,
        isOnline: false,
        lastSeenAt: now
      });
    }
  }
}

export async function deleteMemberAccount(userId) {
  if (userId === currentProfile?.id) throw new Error('無法刪除目前正在登入中的帳號');
  await deleteDoc(doc(db, 'users', userId));
  await deleteDoc(doc(db, 'team_vehicles', `veh_${userId}`)).catch(() => {});
}

export async function stepSimulatedVehicles() {
  const now = Date.now();
  const batch = writeBatch(db);
  cachedSnapshot.vehicles.filter((v) => v.isSharingLocation).forEach((v, idx) => {
    const angle = (now / 5000) + idx * 1.3;
    batch.update(doc(db, 'team_vehicles', v.id), {
      lat: Number(v.lat) + Math.sin(angle) * 0.0002,
      lng: Number(v.lng) + Math.cos(angle) * 0.0002,
      lastSeenAt: now
    });
  });
  await batch.commit();
}

// ===== 純前端一鍵匯出 Excel（3 工作表 .xls）與 JSON 備份／還原 =====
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

export function buildExcelXmlFromState(st) {
  const groupMap = Object.fromEntries((st.groups || []).map((g) => [g.id, g.name]));
  const fieldMap = Object.fromEntries((st.fields || []).map((f) => [f.id, f]));
  const ownerMap = Object.fromEntries((st.landowners || []).map((o) => [o.id, o]));

  const ownerStats = new Map();
  (st.landowners || []).forEach((o) => {
    ownerStats.set(o.id, { name: o.name, phone: o.phone || '', count: 0, totalFen: 0 });
  });
  (st.fields || []).forEach((f) => {
    const key = f.landownerId && ownerStats.has(f.landownerId)
      ? f.landownerId
      : `name:${f.ownerName || '未分類地主'}`;
    if (!ownerStats.has(key)) {
      ownerStats.set(key, { name: f.ownerName || '未分類地主', phone: f.ownerPhone || '', count: 0, totalFen: 0 });
    }
    const stat = ownerStats.get(key);
    stat.count += 1;
    stat.totalFen += Number(f.areaFen || 0);
  });

  const ownerRows = [
    buildXmlRow(['地主姓名', '聯絡電話', '名下農地塊數', '合計面積（分）', '合計面積（甲）'], true),
    ...Array.from(ownerStats.values()).map((s) =>
      buildXmlRow([s.name, s.phone, s.count, Number(s.totalFen.toFixed(2)), Number((s.totalFen / 10).toFixed(2))])
    )
  ];

  const fieldRows = [
    buildXmlRow(
      ['地主姓名', '聯絡電話', '田區名稱／俗稱', '面積（分）', '面積（甲）', '外框角點數', '現場照片張數', '出入口緯度', '出入口經度', 'Google Maps 導航連結', '路況與現場備註'],
      true
    ),
    ...(st.fields || []).map((f) => {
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

  const workLabel = { HARVEST: '割稻', TILLING: '耕田／打田', OTHER: '其他農務' };
  const statusLabel = { PENDING: '待作業', IN_PROGRESS: '作業中', COMPLETED: '已完成' };
  const taskRows = [
    buildXmlRow(['排程日期', '作業群組', '期作標籤', '作業項目', '田區名稱', '地主姓名', '狀態', '執行車輛／人員', '完工時間'], true),
    ...(st.tasks || []).map((t) => {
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

export function buildBackupJsonFromState(st) {
  return {
    format: 'FarmNavBackup',
    version: 1,
    exportedAt: Date.now(),
    groups: st.groups || [],
    landowners: st.landowners || [],
    fields: st.fields || [],
    tasks: st.tasks || [],
    pickups: st.pickups || []
  };
}

export async function restoreBackupJsonToFirestore(backup) {
  if (!backup || typeof backup !== 'object' || !Array.isArray(backup.fields)) {
    throw new Error('無效的備份檔格式（找不到 fields 陣列）');
  }
  const clearCol = async (colName) => {
    const snap = await getDocs(collection(db, colName));
    if (snap.empty) return;
    const batch = writeBatch(db);
    snap.docs.forEach((d) => batch.delete(d.ref));
    await batch.commit();
  };

  await clearCol('grain_pickup_requests');
  await clearCol('schedule_tasks');
  await clearCol('field_plots');
  await clearCol('landowners');
  await clearCol('team_groups');

  const writeList = async (colName, list) => {
    if (!Array.isArray(list) || list.length === 0) return;
    for (let i = 0; i < list.length; i += 400) {
      const batch = writeBatch(db);
      list.slice(i, i + 400).forEach((item) => {
        const id = item.id || makeUuid();
        batch.set(doc(db, colName, id), { ...item, id });
      });
      await batch.commit();
    }
  };

  await writeList('team_groups', backup.groups || []);
  await writeList('landowners', backup.landowners || []);
  await writeList('field_plots', backup.fields || []);
  await writeList('schedule_tasks', backup.tasks || []);
  await writeList('grain_pickup_requests', backup.pickups || []);

  return {
    groups: (backup.groups || []).length,
    landowners: (backup.landowners || []).length,
    fields: (backup.fields || []).length,
    tasks: (backup.tasks || []).length,
    pickups: (backup.pickups || []).length
  };
}

window.FarmFirebase = {
  FIREBASE_CONFIG,
  initFirebaseSync,
  firebaseLogin,
  firebaseLogout,
  upsertGroup,
  deleteGroup,
  upsertLandowner,
  deleteLandowner,
  upsertField,
  deleteField,
  uploadFieldPhotoToFirestore,
  resolvePhotoDataUrl,
  addTasksBatch,
  updateTaskStatus,
  updateTaskOrder,
  deleteTask,
  createPickup,
  updatePickupStatus,
  upsertVehicle,
  deleteVehicle,
  createMemberAccount,
  updateMemberAccount,
  deleteMemberAccount,
  stepSimulatedVehicles,
  buildExcelXmlFromState,
  buildBackupJsonFromState,
  restoreBackupJsonToFirestore
};

window.dispatchEvent(new Event('farm-firebase-ready'));
