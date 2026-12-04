const SQ_METERS_PER_FEN = 969.917355;
const EARTH_RADIUS_METERS = 6371000.0;
const AUTH_TOKEN_KEY = 'farmnav_auth_token';

const state = {
  authToken: localStorage.getItem(AUTH_TOKEN_KEY) || '',
  currentUser: null,
  groups: [],
  landowners: [],
  users: [],
  fields: [],
  tasks: [],
  pickups: [],
  vehicles: [],
  selectedDate: getTodayStr(),
  workTypeFilter: 'ALL',
  groupFilter: 'ALL',
  onlyMyGroupOnMap: false,
  groupFieldsByOwner: true,
  expandedOwnerKeys: new Set(),
  selectedFieldId: null,
  mapMode: 'view', // 'view' | 'set_entry' | 'draw_polygon'
  draftEntry: { lat: 23.7975, lng: 120.464 },
  draftPolygon: [],
  draftPhotos: []
};

let map;
let baseLayers = {};
let currentBaseLayer;
let cadastralLayer;
let fieldLayerGroup;
let routeLayerGroup;
let vehicleLayerGroup;
let draftLayerGroup;
let eventSource = null;

let pendingPickupTarget = null;
let pendingDeleteFieldId = null;

function isMaintainer() {
  return state.currentUser?.role === 'MAINTAINER';
}

function getTodayStr() {
  const d = new Date();
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

function defaultCropSeason(dateStr) {
  const [y, m] = dateStr.split('-').map(Number);
  return `${y} ${m <= 6 ? '一期稻' : '二期稻'}`;
}

function calcPolygonAreaFen(points) {
  if (!points || points.length < 3) return 0;
  const refLatRad = (points.reduce((s, p) => s + p.lat, 0) / points.length) * Math.PI / 180;
  const cosLat = Math.cos(refLatRad);
  const proj = points.map((p) => [
    (p.lng * Math.PI / 180) * EARTH_RADIUS_METERS * cosLat,
    (p.lat * Math.PI / 180) * EARTH_RADIUS_METERS
  ]);
  let sum = 0;
  for (let i = 0; i < proj.length; i++) {
    const [x1, y1] = proj[i];
    const [x2, y2] = proj[(i + 1) % proj.length];
    sum += x1 * y2 - x2 * y1;
  }
  return Math.abs(sum) / 2 / SQ_METERS_PER_FEN;
}

function formatArea(fen) {
  if (!fen || fen <= 0) return '未填面積';
  const jia = fen / 10;
  return fen >= 10
    ? `${jia.toFixed(2)} 甲（${fen.toFixed(1)} 分）`
    : `${fen.toFixed(1)} 分（${jia.toFixed(2)} 甲）`;
}

function formatAreaFenOnly(fen) {
  if (!fen || fen <= 0) return '未填面積';
  return `${Number(fen).toFixed(1)} 分`;
}

function distanceKm(lat1, lng1, lat2, lng2) {
  const dLat = (lat2 - lat1) * Math.PI / 180;
  const dLng = (lng2 - lng1) * Math.PI / 180;
  const a =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(lat1 * Math.PI / 180) * Math.cos(lat2 * Math.PI / 180) * Math.sin(dLng / 2) ** 2;
  return (EARTH_RADIUS_METERS * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))) / 1000;
}

function showToast(msg) {
  const el = document.getElementById('toast');
  el.textContent = msg;
  el.classList.remove('hidden');
  clearTimeout(showToast._timer);
  showToast._timer = setTimeout(() => el.classList.add('hidden'), 3000);
}

async function api(path, options = {}) {
  const fb = window.FarmFirebase;
  if (!fb) throw new Error('Firebase 模組尚未載入，請重新整理頁面');
  const method = (options.method || 'GET').toUpperCase();
  const body = options.body ? JSON.parse(options.body) : {};

  if (method === 'POST' && path === '/api/auth/login') {
    const user = await fb.firebaseLogin(body.username, body.password);
    return { token: 'firebase-session', user };
  }
  if (method === 'POST' && path === '/api/auth/logout') {
    await fb.firebaseLogout();
    return { ok: true };
  }
  if (method === 'POST' && path === '/api/groups') return fb.upsertGroup(body);
  if (method === 'PUT' && path.startsWith('/api/groups/')) {
    return fb.upsertGroup({ ...body, id: decodeURIComponent(path.slice('/api/groups/'.length)) });
  }
  if (method === 'DELETE' && path.startsWith('/api/groups/')) {
    await fb.deleteGroup(decodeURIComponent(path.slice('/api/groups/'.length)));
    return { deleted: true };
  }

  if (method === 'POST' && path === '/api/landowners') return fb.upsertLandowner(body);
  if (method === 'PUT' && path.startsWith('/api/landowners/')) {
    return fb.upsertLandowner({ ...body, id: decodeURIComponent(path.slice('/api/landowners/'.length)) });
  }
  if (method === 'DELETE' && path.startsWith('/api/landowners/')) {
    await fb.deleteLandowner(decodeURIComponent(path.slice('/api/landowners/'.length)));
    return { deleted: true };
  }

  if (method === 'POST' && path === '/api/fields') return fb.upsertField(body);
  if (method === 'DELETE' && path.startsWith('/api/fields/')) {
    await fb.deleteField(decodeURIComponent(path.slice('/api/fields/'.length)));
    return { deleted: true };
  }

  if (method === 'POST' && path === '/api/tasks/batch') {
    await fb.addTasksBatch(body);
    return { ok: true };
  }
  if (method === 'PUT' && path === '/api/tasks/order') {
    await fb.updateTaskOrder(body.orderedTaskIds || []);
    return { ok: true };
  }
  if (method === 'PATCH' && path.startsWith('/api/tasks/') && path.endsWith('/status')) {
    const tid = decodeURIComponent(path.slice('/api/tasks/'.length, -'/status'.length));
    await fb.updateTaskStatus(tid, body);
    return { ok: true };
  }
  if (method === 'DELETE' && path.startsWith('/api/tasks/')) {
    await fb.deleteTask(decodeURIComponent(path.slice('/api/tasks/'.length)));
    return { deleted: true };
  }

  if (method === 'POST' && path === '/api/pickups') {
    await fb.createPickup(body);
    return { ok: true };
  }
  if (method === 'PATCH' && path.startsWith('/api/pickups/') && path.endsWith('/status')) {
    const pid = decodeURIComponent(path.slice('/api/pickups/'.length, -'/status'.length));
    await fb.updatePickupStatus(pid, body);
    return { ok: true };
  }

  if (method === 'POST' && path === '/api/vehicles') {
    await fb.upsertVehicle(body);
    return { ok: true };
  }
  if (method === 'DELETE' && path.startsWith('/api/vehicles/')) {
    await fb.deleteVehicle(decodeURIComponent(path.slice('/api/vehicles/'.length)));
    return { deleted: true };
  }

  if (method === 'POST' && path === '/api/users') {
    await fb.createMemberAccount(body);
    return { ok: true };
  }
  if (method === 'PUT' && path.startsWith('/api/users/')) {
    await fb.updateMemberAccount(decodeURIComponent(path.slice('/api/users/'.length)), body);
    return { ok: true };
  }
  if (method === 'DELETE' && path.startsWith('/api/users/')) {
    await fb.deleteMemberAccount(decodeURIComponent(path.slice('/api/users/'.length)));
    return { deleted: true };
  }

  if (method === 'POST' && path === '/api/demo/sim-step') {
    await fb.stepSimulatedVehicles();
    return { ok: true };
  }
  if (method === 'POST' && path === '/api/demo/reset') {
    throw new Error('Firebase 雲端正式版已停用重設範例資料，以免覆蓋真實農地；如需還原請使用備份還原功能');
  }
  if (method === 'POST' && path === '/api/backup/restore') {
    const restored = await fb.restoreBackupJsonToFirestore(body);
    return { ok: true, restored };
  }

  throw new Error(`未支援的 Firebase 操作：${method} ${path}`);
}

function applyRoleUiState() {
  const user = state.currentUser;
  const overlay = document.getElementById('loginOverlay');
  const pill = document.getElementById('currentUserPill');
  const badge = document.getElementById('currentUserBadge');
  const nameEl = document.getElementById('currentUserName');
  const logoutBtn = document.getElementById('btnLogout');

  if (!user) {
    overlay.classList.remove('hidden');
    pill.classList.add('hidden');
    logoutBtn.classList.add('hidden');
    document.body.classList.add('role-user');
    return;
  }

  overlay.classList.add('hidden');
  pill.classList.remove('hidden');
  logoutBtn.classList.remove('hidden');
  nameEl.textContent = `${user.displayName} (@${user.username})`;

  if (user.role === 'MAINTAINER') {
    document.body.classList.remove('role-user');
    badge.className = 'badge badge-amber';
    badge.textContent = '👑 維護者';
  } else {
    document.body.classList.add('role-user');
    badge.className = 'badge badge-blue';
    badge.textContent = '🚜 一般使用者';
    closeFieldEditor();
    document.getElementById('vehicleEditorCard').classList.add('hidden');
    document.getElementById('userEditorCard').classList.add('hidden');
  }
  setMapMode('view');
}

function handleForceLogout() {
  if (eventSource) {
    eventSource.close();
    eventSource = null;
  }
  state.authToken = '';
  state.currentUser = null;
  state.vehicles = [];
  state.fields = [];
  state.tasks = [];
  state.pickups = [];
  localStorage.removeItem(AUTH_TOKEN_KEY);
  fieldLayerGroup?.clearLayers();
  routeLayerGroup?.clearLayers();
  vehicleLayerGroup?.clearLayers();
  draftLayerGroup?.clearLayers();
  applyRoleUiState();
}

function initMap() {
  map = L.map('map', { zoomControl: true }).setView([23.7975, 120.464], 16);

  baseLayers.nlsc_photo = L.tileLayer(
    'https://wmts.nlsc.gov.tw/wmts/PHOTO2/default/GoogleMapsCompatible/{z}/{y}/{x}',
    { maxZoom: 20, attribution: '© 內政部國土測繪中心 NLSC' }
  );
  baseLayers.esri_sat = L.tileLayer(
    'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}',
    { maxZoom: 19, attribution: '© Esri World Imagery' }
  );
  baseLayers.nlsc_emap = L.tileLayer(
    'https://wmts.nlsc.gov.tw/wmts/EMAP/default/GoogleMapsCompatible/{z}/{y}/{x}',
    { maxZoom: 20, attribution: '© 內政部國土測繪中心 EMAP' }
  );
  cadastralLayer = L.tileLayer(
    'https://wmts.nlsc.gov.tw/wmts/LANDSECT/default/GoogleMapsCompatible/{z}/{y}/{x}',
    { maxZoom: 20, opacity: 0.75, attribution: '© NLSC 段籍圖' }
  );

  currentBaseLayer = baseLayers.nlsc_photo.addTo(map);
  fieldLayerGroup = L.layerGroup().addTo(map);
  routeLayerGroup = L.layerGroup().addTo(map);
  vehicleLayerGroup = L.layerGroup().addTo(map);
  draftLayerGroup = L.layerGroup().addTo(map);

  map.on('click', (e) => {
    if (!isMaintainer()) return;
    const lat = Number(e.latlng.lat.toFixed(6));
    const lng = Number(e.latlng.lng.toFixed(6));
    if (state.mapMode === 'set_entry') {
      state.draftEntry = { lat, lng };
      document.getElementById('editEntryLat').value = lat;
      document.getElementById('editEntryLng').value = lng;
      renderDraftOverlay();
      showToast(`已更新出入口座標：${lat}, ${lng}`);
    } else if (state.mapMode === 'draw_polygon') {
      state.draftPolygon.push({ lat, lng });
      updateDraftAreaPreview(true);
      renderDraftOverlay();
    }
  });
}

function setMapMode(mode) {
  state.mapMode = isMaintainer() ? mode : 'view';
  const banner = document.getElementById('mapModeBanner');
  document.getElementById('btnModeEntry')?.classList.toggle('active-tool', state.mapMode === 'set_entry');
  document.getElementById('btnModePolygon')?.classList.toggle('active-tool', state.mapMode === 'draw_polygon');

  if (state.mapMode === 'set_entry') {
    banner.className = 'map-mode-banner drawing';
    banner.innerHTML = '📍 <strong>設出入口模式</strong>：請點擊地圖或直接拖曳紅色出入口標記';
  } else if (state.mapMode === 'draw_polygon') {
    banner.className = 'map-mode-banner drawing';
    banner.innerHTML = `✏️ <strong>畫田框／微調模式</strong>：點擊地圖加角點，或<strong>直接拖動橘色編號角點</strong>微調範圍（目前 ${state.draftPolygon.length} 點；右鍵點角點可刪除）`;
  } else {
    banner.className = 'map-mode-banner';
    banner.innerHTML = isMaintainer()
      ? '目前模式：<strong>維護者總覽</strong>（點選任一農地即可編輯，編輯時可直接拖動橘色角點微調外框）'
      : '目前模式：<strong>現場執行檢視（唯讀）</strong>（點選農地查看資訊與導航）';
  }
}

function renderDraftOverlay() {
  draftLayerGroup.clearLayers();
  if (!isMaintainer() || document.getElementById('fieldEditorCard').classList.contains('hidden')) return;

  // 先畫半透明編輯外框（拖動角點時會即時 setLatLngs 變形）
  let draftPolyLayer = null;
  if (state.draftPolygon.length >= 2) {
    draftPolyLayer = L.polygon(
      state.draftPolygon.map((p) => [p.lat, p.lng]),
      {
        color: '#f59e0b',
        weight: 3,
        dashArray: '6 4',
        fillColor: '#fbbf24',
        fillOpacity: 0.35
      }
    ).addTo(draftLayerGroup);
  }

  // 可直接拖曳的紅色農機出入口標記
  const { lat, lng } = state.draftEntry;
  if (Number.isFinite(lat) && Number.isFinite(lng)) {
    const entryIcon = L.divIcon({
      className: 'draft-entry-handle',
      html: '<div style="width:22px;height:22px;border-radius:50%;background:#ef4444;border:3px solid #fff;box-shadow:0 2px 6px rgba(0,0,0,0.45);display:flex;align-items:center;justify-content:center;color:#fff;font-size:11px;font-weight:900;">入</div>',
      iconSize: [22, 22],
      iconAnchor: [11, 11]
    });
    L.marker([lat, lng], { draggable: true, icon: entryIcon })
      .bindTooltip('農機出入口（按住可拖曳微調）', { permanent: false })
      .on('drag', (ev) => {
        const ll = ev.target.getLatLng();
        const nLat = Number(ll.lat.toFixed(6));
        const nLng = Number(ll.lng.toFixed(6));
        state.draftEntry = { lat: nLat, lng: nLng };
        document.getElementById('editEntryLat').value = nLat;
        document.getElementById('editEntryLng').value = nLng;
      })
      .addTo(draftLayerGroup);
  }

  // 可直接拖曳的編號角點標記（拖動時多邊形與分／甲數即時重算）
  if (state.draftPolygon.length > 0) {
    state.draftPolygon.forEach((p, idx) => {
      const vertexIcon = L.divIcon({
        className: 'draft-vertex-handle',
        html: `<div style="width:24px;height:24px;border-radius:50%;background:#f59e0b;border:3px solid #fff;box-shadow:0 2px 6px rgba(0,0,0,0.45);display:flex;align-items:center;justify-content:center;color:#fff;font-size:12px;font-weight:900;cursor:grab;">${idx + 1}</div>`,
        iconSize: [24, 24],
        iconAnchor: [12, 12]
      });
      L.marker([p.lat, p.lng], { draggable: true, icon: vertexIcon })
        .bindTooltip(`角點 ${idx + 1}（按住拖曳微調；右鍵刪除）`)
        .on('drag', (ev) => {
          const ll = ev.target.getLatLng();
          state.draftPolygon[idx] = {
            lat: Number(ll.lat.toFixed(6)),
            lng: Number(ll.lng.toFixed(6))
          };
          if (draftPolyLayer) {
            draftPolyLayer.setLatLngs(state.draftPolygon.map((pt) => [pt.lat, pt.lng]));
          }
          updateDraftAreaPreview(true);
        })
        .on('contextmenu', (ev) => {
          L.DomEvent.stopPropagation(ev);
          state.draftPolygon.splice(idx, 1);
          updateDraftAreaPreview(state.draftPolygon.length >= 3);
          renderDraftOverlay();
          showToast(`已刪除角點 ${idx + 1}（剩餘 ${state.draftPolygon.length} 點）`);
        })
        .addTo(draftLayerGroup);
    });
  }
  if (state.mapMode === 'draw_polygon') {
    setMapMode('draw_polygon');
  }
}

function updateDraftAreaPreview(autoOverwriteInput = false) {
  const preview = document.getElementById('editAreaPreview');
  const input = document.getElementById('editAreaFen');
  if (state.draftPolygon.length >= 3) {
    const fen = calcPolygonAreaFen(state.draftPolygon);
    if (autoOverwriteInput) {
      input.value = fen.toFixed(2);
    }
    preview.textContent = `${formatArea(fen)}（${state.draftPolygon.length} 角點）`;
  } else {
    const manual = Number(input.value || 0);
    preview.textContent =
      manual > 0
        ? `${formatArea(manual)}（手動輸入）`
        : `已點 ${state.draftPolygon.length} 點（至少 3 點成框）`;
  }
}

async function refreshSnapshot() {
  // Firebase Firestore onSnapshot 已自動即時推播最新狀態
}

function getLandownerById(ownerId) {
  return state.landowners.find((o) => o.id === ownerId) || null;
}

function nextAutoFieldNameForOwner(ownerId, ownerName) {
  const cleanName = (ownerName || '').trim();
  if (!cleanName) return '';
  const count = state.fields.filter(
    (f) => (ownerId && f.landownerId === ownerId) || (!ownerId && f.ownerName === cleanName)
  ).length;
  return `${cleanName}-${count + 1}`;
}

function populateLandownerSelector() {
  const sel = document.getElementById('editFieldLandownerSelect');
  if (!sel) return;
  const prev = sel.value;
  sel.innerHTML =
    '<option value="">＋ 直接填寫新地主／未分類</option>' +
    state.landowners
      .map(
        (o) =>
          `<option value="${o.id}">${escapeHtml(o.name)}${o.phone ? `（${escapeHtml(o.phone)}）` : ''}</option>`
      )
      .join('');
  if (prev && state.landowners.some((o) => o.id === prev)) {
    sel.value = prev;
  }
}

function getGroupById(groupId) {
  return state.groups.find((g) => g.id === groupId) || null;
}

function populateGroupSelectors() {
  const optionsHtml =
    '<option value="">不指派群組</option>' +
    state.groups.map((g) => `<option value="${g.id}">${escapeHtml(g.name)}</option>`).join('');

  const userGroupSel = document.getElementById('editUserGroupId');
  if (userGroupSel) {
    const prev = userGroupSel.value;
    userGroupSel.innerHTML = optionsHtml;
    userGroupSel.value = prev;
  }

  const batchGroupSel = document.getElementById('batchGroupId');
  if (batchGroupSel) {
    const prev = batchGroupSel.value;
    batchGroupSel.innerHTML = optionsHtml;
    if (prev) batchGroupSel.value = prev;
    else if (state.groups[0]) batchGroupSel.value = state.groups[0].id;
  }

  const filterSel = document.getElementById('groupFilterSelect');
  if (filterSel) {
    const prev = state.groupFilter;
    filterSel.innerHTML =
      '<option value="ALL">全部組別</option>' +
      state.groups.map((g) => `<option value="${g.id}">${escapeHtml(g.name)}</option>`).join('');
    filterSel.value = prev;
  }
}

function renderAll() {
  renderPickupBanners();
  renderFieldList();
  renderScheduleList();
  renderGroupList();
  renderTeamAndPickups();
  renderUserList();
  renderMapEntities();
}

function renderGroupList() {
  const el = document.getElementById('groupList');
  if (!el || !isMaintainer()) return;
  if (state.groups.length === 0) {
    el.innerHTML = '<div class="item-card"><div class="item-meta">尚未建立作業群組。</div></div>';
    return;
  }
  el.innerHTML = state.groups
    .map((g) => {
      const members = state.users.filter((u) => u.groupId === g.id);
      return `
        <div class="item-card" onclick="openGroupEditor('${g.id}')">
          <div class="item-header">
            <span class="item-title">
              <i class="swatch" style="background:${escapeHtml(g.colorHex)};"></i>
              ${escapeHtml(g.name)}
            </span>
            <span class="badge badge-gray">${members.length} 位成員</span>
          </div>
          <div class="item-meta">
            成員：${members.length > 0 ? members.map((m) => escapeHtml(m.displayName)).join('、') : '尚無指派成員'}
          </div>
        </div>
      `;
    })
    .join('');
}

window.openGroupEditor = function (groupId) {
  if (!isMaintainer()) return;
  const card = document.getElementById('groupEditorCard');
  card.classList.remove('hidden');
  const delBtn = document.getElementById('btnDeleteGroup');
  if (!groupId) {
    document.getElementById('groupEditorTitle').textContent = '新增作業群組';
    document.getElementById('editGroupId').value = '';
    document.getElementById('editGroupName').value = '';
    document.getElementById('editGroupColor').value = '#7C3AED';
    delBtn.classList.add('hidden');
  } else {
    const g = getGroupById(groupId);
    if (!g) return;
    document.getElementById('groupEditorTitle').textContent = `編輯群組：${g.name}`;
    document.getElementById('editGroupId').value = g.id;
    document.getElementById('editGroupName').value = g.name;
    document.getElementById('editGroupColor').value = g.colorHex || '#EA580C';
    delBtn.classList.remove('hidden');
  }
};

function renderPickupBanners() {
  const container = document.getElementById('pickupBannerContainer');
  if (!container) return;
  container.classList.add('hidden');
  container.innerHTML = '';
}

function renderSingleFieldCardHtml(f, maintainer) {
  const selected = f.id === state.selectedFieldId ? 'selected' : '';
  const gmapsUrl = `https://www.google.com/maps/dir/?api=1&destination=${f.entryLat},${f.entryLng}`;
  const cardAction = maintainer
    ? `openFieldEditor('${f.id}', true)`
    : `openReadOnlyField('${f.id}', true)`;
  return `
    <div class="item-card ${selected}" onclick="${cardAction}">
      <div class="item-header">
        <span class="item-title">${escapeHtml(f.name)}</span>
        <span class="badge badge-green">${formatArea(f.areaFen)}</span>
      </div>
      <div class="item-meta">
        農友：${escapeHtml(f.ownerName || '未填')} ${f.ownerPhone ? `• ${escapeHtml(f.ownerPhone)}` : ''}
        ${f.polygon && f.polygon.length >= 3 ? ' • 已畫外框' : ' • 未畫框'}
        ${Array.isArray(f.photoUris) && f.photoUris.length > 0 ? ` • 📷 ${f.photoUris.length} 張` : ''}
      </div>
      ${f.notes ? `<div class="note-box">⚠ ${escapeHtml(f.notes)}</div>` : ''}
      <div class="item-actions" onclick="event.stopPropagation()">
        ${
          maintainer
            ? `<button class="btn btn-sm btn-outline" onclick="openFieldEditor('${f.id}', true)">✏️ 編輯／畫框</button>`
            : `<button class="btn btn-sm btn-outline" onclick="openReadOnlyField('${f.id}', true)">👁 詳情</button>`
        }
        <a class="btn btn-sm btn-outline" href="${gmapsUrl}" target="_blank" style="text-decoration:none;">🧭 Google 導航</a>
      </div>
    </div>
  `;
}

window.toggleOwnerExpand = function (ownerKey) {
  if (state.expandedOwnerKeys.has(ownerKey)) {
    state.expandedOwnerKeys.delete(ownerKey);
  } else {
    state.expandedOwnerKeys.add(ownerKey);
  }
  renderFieldList();
};

window.openLandownerEditor = function (ownerId) {
  if (!isMaintainer()) return;
  const card = document.getElementById('landownerEditorCard');
  card.classList.remove('hidden');
  const delBtn = document.getElementById('btnDeleteLandowner');
  if (!ownerId) {
    document.getElementById('landownerEditorTitle').textContent = '新增地主';
    document.getElementById('editLandownerId').value = '';
    document.getElementById('editLandownerName').value = '';
    document.getElementById('editLandownerPhone').value = '';
    delBtn.classList.add('hidden');
  } else {
    const o = getLandownerById(ownerId);
    if (!o) return;
    document.getElementById('landownerEditorTitle').textContent = `編輯地主：${o.name}`;
    document.getElementById('editLandownerId').value = o.id;
    document.getElementById('editLandownerName').value = o.name;
    document.getElementById('editLandownerPhone').value = o.phone || '';
    delBtn.classList.remove('hidden');
  }
};

window.openNewFieldForLandowner = function (ownerId) {
  if (!isMaintainer()) return;
  openFieldEditor(null, false, ownerId);
};

function renderFieldList() {
  const query = (document.getElementById('fieldSearchInput').value || '').trim().toLowerCase();
  const toggleBtn = document.getElementById('btnToggleFieldView');
  if (toggleBtn) {
    toggleBtn.textContent = state.groupFieldsByOwner ? '👤 依地主分類' : '📋 全部農地';
  }

  const list = state.fields.filter((f) => {
    if (!query) return true;
    return (
      f.name.toLowerCase().includes(query) ||
      (f.ownerName || '').toLowerCase().includes(query) ||
      (f.ownerPhone || '').includes(query) ||
      (f.notes || '').toLowerCase().includes(query)
    );
  });

  const el = document.getElementById('fieldList');
  const maintainer = isMaintainer();

  if (!state.groupFieldsByOwner) {
    if (list.length === 0) {
      el.innerHTML = '<div class="item-card"><div class="item-meta">找不到符合條件的農地。</div></div>';
      return;
    }
    el.innerHTML = list.map((f) => renderSingleFieldCardHtml(f, maintainer)).join('');
    return;
  }

  // 依地主主檔摺疊分類（也包含尚無農地的已建立地主，方便直接點「＋ 新增田地」）
  const buckets = [];
  const fieldsByOwnerId = new Map();
  const uncategorizedFields = [];

  list.forEach((f) => {
    if (f.landownerId && getLandownerById(f.landownerId)) {
      if (!fieldsByOwnerId.has(f.landownerId)) fieldsByOwnerId.set(f.landownerId, []);
      fieldsByOwnerId.get(f.landownerId).push(f);
    } else {
      uncategorizedFields.push(f);
    }
  });

  state.landowners.forEach((owner) => {
    const ownerFields = fieldsByOwnerId.get(owner.id) || [];
    const ownerMatchesQuery =
      !query ||
      owner.name.toLowerCase().includes(query) ||
      (owner.phone || '').includes(query) ||
      ownerFields.length > 0;
    if (ownerMatchesQuery) {
      buckets.push({
        key: owner.id,
        ownerId: owner.id,
        name: owner.name,
        phone: owner.phone || '',
        fields: ownerFields
      });
    }
  });

  if (uncategorizedFields.length > 0) {
    buckets.push({
      key: '__uncategorized__',
      ownerId: null,
      name: '未分類地主',
      phone: '',
      fields: uncategorizedFields
    });
  }

  if (buckets.length === 0) {
    el.innerHTML = '<div class="item-card"><div class="item-meta">尚無地主與農地資料，點上方「＋ 新地主」或「＋ 新增農地」開始建立。</div></div>';
    return;
  }

  el.innerHTML = buckets
    .map((b) => {
      const totalFen = b.fields.reduce((sum, f) => sum + (Number(f.areaFen) || 0), 0);
      const isExpanded = Boolean(query) || state.expandedOwnerKeys.has(b.key);
      return `
        <div class="owner-group-card">
          <div class="owner-group-header" onclick="toggleOwnerExpand('${b.key}')">
            <div class="item-header">
              <span class="item-title">${isExpanded ? '▾' : '▸'} 👤 ${escapeHtml(b.name)}</span>
              <span class="badge badge-green">${b.fields.length} 塊 • ${formatArea(totalFen)}</span>
            </div>
            <div class="item-meta">
              ${b.phone ? `📞 ${escapeHtml(b.phone)}` : '未填聯絡電話'}
            </div>
            <div class="item-actions" onclick="event.stopPropagation()">
              ${
                maintainer && b.ownerId
                  ? `<button class="btn btn-sm btn-primary" onclick="openNewFieldForLandowner('${b.ownerId}')">＋ 新增田地</button>
                     <button class="btn btn-sm btn-outline" onclick="openLandownerEditor('${b.ownerId}')">✏️ 改地主資料</button>`
                  : ''
              }
              ${
                b.phone
                  ? `<a class="btn btn-sm btn-outline" href="tel:${escapeHtml(b.phone)}" style="text-decoration:none;">📞 撥號</a>`
                  : ''
              }
            </div>
          </div>
          ${
            isExpanded
              ? `<div class="owner-group-children">
                  ${
                    b.fields.length === 0
                      ? '<div class="item-meta">這位地主尚未記錄農地，請點「＋ 新增田地」。</div>'
                      : b.fields.map((f) => renderSingleFieldCardHtml(f, maintainer)).join('')
                  }
                </div>`
              : ''
          }
        </div>
      `;
    })
    .join('');
}

function renderScheduleList() {
  document.getElementById('scheduleDateInput').value = state.selectedDate;
  const fieldMap = Object.fromEntries(state.fields.map((f) => [f.id, f]));
  const activePickupByField = {};
  state.pickups
    .filter((p) => p.status !== 'DONE')
    .forEach((p) => {
      activePickupByField[p.fieldId] = p;
    });

  const selfVeh = state.vehicles.find((v) => v.isLocalSelf) || state.vehicles[0];
  const maintainer = isMaintainer();
  const myGroupId = state.currentUser?.groupId || null;

  let dayTasks = state.tasks
    .filter((t) => t.scheduledDate === state.selectedDate)
    .sort((a, b) => a.sortOrder - b.sortOrder);

  // 一般使用者嚴格只看自己所屬群組的排程，不互相干擾
  if (!maintainer && myGroupId) {
    dayTasks = dayTasks.filter((t) => t.groupId === myGroupId);
  } else if (maintainer && state.groupFilter !== 'ALL') {
    dayTasks = dayTasks.filter((t) => t.groupId === state.groupFilter);
  }

  if (state.workTypeFilter !== 'ALL') {
    dayTasks = dayTasks.filter((t) => {
      if (state.workTypeFilter === 'SOWING') return t.workType === 'SOWING' || t.workType === 'TILLING';
      return t.workType === 'HARVEST' || t.workType === 'OTHER';
    });
  }

  const el = document.getElementById('scheduleList');
  if (dayTasks.length === 0) {
    el.innerHTML = `<div class="item-card"><div class="item-meta">${state.selectedDate} 目前沒有指派的農地排程。</div></div>`;
    return;
  }

  const workLabel = { SOWING: '播種', TILLING: '播種', HARVEST: '割稻', OTHER: '割稻' };
  const statusMap = {
    PENDING: { label: '待作業', cls: 'badge-amber' },
    IN_PROGRESS: { label: '作業中', cls: 'badge-blue' },
    COMPLETED: { label: '已完成', cls: 'badge-green' }
  };

  el.innerHTML = dayTasks
    .map((t, idx) => {
      const f = fieldMap[t.fieldId];
      if (!f) return '';
      const st = statusMap[t.status] || statusMap.PENDING;
      const grp = getGroupById(t.groupId);
      const distText = selfVeh
        ? `${distanceKm(selfVeh.lat, selfVeh.lng, f.entryLat, f.entryLng).toFixed(2)} km`
        : '--';
      const gmapsUrl = `https://www.google.com/maps/dir/?api=1&destination=${f.entryLat},${f.entryLng}`;

      return `
        <div class="item-card" onclick="focusFieldOnMap('${f.id}')">
          <div class="item-header">
            <span class="item-title">
              ${grp ? `<span class="badge" style="background:${escapeHtml(grp.colorHex)}; color:#fff; margin-right:6px;">${escapeHtml(grp.name)}</span>` : ''}
              #${idx + 1} ${escapeHtml(f.name)}
            </span>
            <span class="badge ${st.cls}">${st.label}</span>
          </div>
          <div class="item-meta">
            ${workLabel[t.workType] || t.workType} • ${escapeHtml(t.cropSeason || '')} • ${formatAreaFenOnly(f.areaFen)} • 距 ${distText}
          </div>
          ${t.assignedVehicleName ? `<div class="item-meta">執行人員／車輛：${escapeHtml(t.assignedVehicleName)}</div>` : ''}
          <div class="item-actions" onclick="event.stopPropagation()">
            ${
              maintainer
                ? `<button class="btn btn-sm btn-outline" ${idx === 0 ? 'disabled' : ''} onclick="handleMoveTask(${idx}, ${idx - 1})">↑</button>
                   <button class="btn btn-sm btn-outline" ${idx === dayTasks.length - 1 ? 'disabled' : ''} onclick="handleMoveTask(${idx}, ${idx + 1})">↓</button>
                   <button class="btn btn-sm btn-danger-outline" onclick="handleDeleteTask('${t.id}')">刪</button>`
                : `${
                    t.status !== 'COMPLETED'
                      ? `<button class="btn btn-sm btn-primary" onclick="handleTaskStatus('${t.id}', 'COMPLETED')">✓ 完工</button>`
                      : `<button class="btn btn-sm btn-outline" onclick="handleTaskStatus('${t.id}', 'PENDING')">↺ 復原</button>`
                  }
                  <a class="btn btn-sm btn-outline" href="${gmapsUrl}" target="_blank" style="text-decoration:none;">🧭 導航</a>`
            }
          </div>
        </div>
      `;
    })
    .join('');
}

function renderUserList() {
  const el = document.getElementById('userList');
  if (!el || !isMaintainer()) return;
  const vRoleLabel = {
    NONE: '管理者',
    TRACTOR: '播稻機',
    HARVESTER: '割稻機',
    GRAIN_TRUCK: '載稻車'
  };
  el.innerHTML = state.users
    .map(
      (u) => {
        const grp = getGroupById(u.groupId);
        return `
      <div class="item-card" onclick="openUserEditor('${u.id}')">
        <div class="item-header">
          <span class="item-title">${escapeHtml(u.displayName)}（@${escapeHtml(u.username)}）</span>
          <span class="badge ${u.role === 'MAINTAINER' ? 'badge-amber' : 'badge-blue'}">
            ${u.role === 'MAINTAINER' ? '👑 維護者' : '🚜 一般使用者'}
          </span>
        </div>
        <div class="item-meta">
          群組：${grp ? `<strong style="color:${escapeHtml(grp.colorHex)};">${escapeHtml(grp.name)}</strong>` : '未指派'}
          • 車種：${vRoleLabel[u.vehicleRole] || u.vehicleRole}
          ${u.id === state.currentUser?.id ? ' • 目前登入中' : ''}
        </div>
      </div>
    `;
      }
    )
    .join('');
}

function renderTeamAndPickups() {
  const roleLabel = { NONE: '管理者', TRACTOR: '播稻機', HARVESTER: '割稻機', GRAIN_TRUCK: '載稻車' };
  const roleBadge = { HARVESTER: 'badge-amber', TRACTOR: 'badge-green', GRAIN_TRUCK: 'badge-blue' };
  const maintainer = isMaintainer();

  document.getElementById('vehicleList').innerHTML = state.vehicles
    .map(
      (v) => {
        const onlineBadge = v.isOnline
          ? (v.isSharingLocation
              ? '<span class="badge badge-green">🟢 已登入上線（地圖顯示中）</span>'
              : '<span class="badge badge-amber">🟡 已登入（未開定位）</span>')
          : '<span class="badge badge-gray">⚫ 未登入（不顯示於地圖）</span>';
        return `
      <div class="item-card" ${maintainer ? `onclick="openVehicleEditor('${v.id}')"` : ''}>
        <div class="item-header">
          <span class="item-title">${escapeHtml(v.displayName)}</span>
          <span class="badge ${roleBadge[v.role] || 'badge-gray'}">${roleLabel[v.role] || v.role}</span>
        </div>
        <div class="item-actions" style="margin-top:0;">${onlineBadge}</div>
        <div class="item-meta">
          ${v.isOnline && v.isSharingLocation ? `即時定位：${v.lat.toFixed(5)}, ${v.lng.toFixed(5)}` : '登入並開啟定位後才會在衛星地圖顯示'}
        </div>
      </div>
    `;
      }
    )
    .join('');

  const fieldMap = Object.fromEntries(state.fields.map((f) => [f.id, f]));
  const statusText = { WAITING: '呼叫中', EN_ROUTE: '前往中', DONE: '已載畢' };
  const statusCls = { WAITING: 'badge-red', EN_ROUTE: 'badge-amber', DONE: 'badge-green' };

  const pEl = document.getElementById('pickupHistoryList');
  if (!pEl) return;
  if (state.pickups.length === 0) {
    pEl.innerHTML = '<div class="item-card"><div class="item-meta">尚無載穀呼叫紀錄。</div></div>';
  } else {
    pEl.innerHTML = state.pickups
      .slice(0, 15)
      .map((p) => {
        const f = fieldMap[p.fieldId];
        return `
          <div class="item-card">
            <div class="item-header">
              <span class="item-title">${escapeHtml(f ? f.name : '已刪農地')}</span>
              <span class="badge ${statusCls[p.status] || 'badge-gray'}">${statusText[p.status] || p.status}</span>
            </div>
            <div class="item-meta">呼叫：${escapeHtml(p.requesterVehicleName)} ${p.carrierVehicleName ? `→ 接單：${escapeHtml(p.carrierVehicleName)}` : ''}</div>
            ${p.note ? `<div class="item-meta">備註：${escapeHtml(p.note)}</div>` : ''}
          </div>
        `;
      })
      .join('');
  }
}

function renderMapEntities() {
  fieldLayerGroup.clearLayers();
  routeLayerGroup.clearLayers();
  vehicleLayerGroup.clearLayers();

  const myGroupId = state.currentUser?.groupId || null;
  const fieldMap = Object.fromEntries(state.fields.map((f) => [f.id, f]));
  const dayTasksAll = state.tasks
    .filter((t) => t.scheduledDate === state.selectedDate)
    .sort((a, b) => a.sortOrder - b.sortOrder);

  const todayTasks = Object.fromEntries(dayTasksAll.map((t) => [t.fieldId, t]));
  const activePickupFields = new Set(
    state.pickups.filter((p) => p.status !== 'DONE').map((p) => p.fieldId)
  );
  const isEditing =
    isMaintainer() && !document.getElementById('fieldEditorCard').classList.contains('hidden');

  state.fields.forEach((f) => {
    if (isEditing && f.id === state.selectedFieldId) return;

    const task = todayTasks[f.id];
    if (state.onlyMyGroupOnMap && myGroupId && task && task.groupId && task.groupId !== myGroupId) {
      return;
    }
    const grp = task ? getGroupById(task.groupId) : null;
    const hasAlert = activePickupFields.has(f.id);

    let color = '#9ca3af';
    if (hasAlert) color = '#dc2626';
    else if (grp) color = grp.colorHex;
    else if (task?.status === 'IN_PROGRESS') color = '#2563eb';
    else if (task?.status === 'PENDING') color = '#f59e0b';
    else if (task?.status === 'COMPLETED') color = '#16a34a';

    const onSelect = (ev) => {
      if (state.mapMode === 'view') {
        L.DomEvent.stopPropagation(ev);
        if (isMaintainer()) openFieldEditor(f.id, false);
        else openReadOnlyField(f.id, false);
      }
    };

    if (f.polygon && f.polygon.length >= 3) {
      L.polygon(
        f.polygon.map((p) => [p.lat, p.lng]),
        {
          color,
          weight: f.id === state.selectedFieldId || hasAlert ? 4 : 2.5,
          fillColor: color,
          fillOpacity: hasAlert ? 0.45 : 0.28
        }
      )
        .on('click', onSelect)
        .bindTooltip(`${grp ? `[${grp.name}] ` : ''}${f.name}（${formatArea(f.areaFen)}）`)
        .addTo(fieldLayerGroup);
    }

    L.circleMarker([f.entryLat, f.entryLng], {
      radius: 8,
      color: '#ffffff',
      weight: 2.5,
      fillColor: color,
      fillOpacity: 1
    })
      .on('click', onSelect)
      .bindTooltip(`出入口：${f.name}`)
      .addTo(fieldLayerGroup);
  });

  // 繪製各組今日「預定排程路徑」（#1 → #2 → #3）：本組粗實線、其他組虛線
  const tasksByGroup = new Map();
  dayTasksAll.forEach((t) => {
    const key = t.groupId || '__unassigned__';
    if (state.onlyMyGroupOnMap && myGroupId && t.groupId !== myGroupId) return;
    if (!tasksByGroup.has(key)) tasksByGroup.set(key, []);
    tasksByGroup.get(key).push(t);
  });

  tasksByGroup.forEach((tasks, groupKey) => {
    const grp = groupKey === '__unassigned__' ? null : getGroupById(groupKey);
    const routeColor = grp?.colorHex || '#475569';
    const isMine = myGroupId && groupKey === myGroupId;
    const latlngs = [];

    tasks.forEach((t, idx) => {
      const f = fieldMap[t.fieldId];
      if (!f) return;
      latlngs.push([f.entryLat, f.entryLng]);
      const isDone = t.status === 'COMPLETED';
      const badgeBg = isDone ? '#16A34A' : routeColor;
      const badgeText = isDone ? '✓' : String(idx + 1);
      const seqIcon = L.divIcon({
        className: '',
        html: `<div style="width:32px;height:32px;border-radius:50%;background:${badgeBg};color:#fff;border:3px solid #fff;box-shadow:0 2px 6px rgba(0,0,0,.45);display:flex;align-items:center;justify-content:center;font-size:15px;font-weight:900;">${badgeText}</div>`,
        iconSize: [32, 32],
        iconAnchor: [16, 16]
      });
      L.marker([f.entryLat, f.entryLng], { icon: seqIcon, interactive: false, zIndexOffset: 300 }).addTo(routeLayerGroup);
    });

    if (latlngs.length >= 2) {
      L.polyline(latlngs, {
        color: routeColor,
        weight: isMine ? 5 : 3.5,
        opacity: isMine ? 0.95 : 0.72,
        dashArray: isMine ? null : '8 8'
      })
        .bindTooltip(`${grp ? grp.name : '未分組'} 今日預定路線（共 ${latlngs.length} 塊田）`)
        .addTo(routeLayerGroup);

      // 每段連線中點加上方向箭頭（➤）清楚呈現先後順序
      for (let i = 0; i < latlngs.length - 1; i++) {
        const [lat1, lng1] = latlngs[i];
        const [lat2, lng2] = latlngs[i + 1];
        if (distanceKm(lat1, lng1, lat2, lng2) * 1000 < 15) continue;
        const p1 = (lat1 * Math.PI) / 180;
        const p2 = (lat2 * Math.PI) / 180;
        const dL = ((lng2 - lng1) * Math.PI) / 180;
        const y = Math.sin(dL) * Math.cos(p2);
        const x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dL);
        const bearing = ((Math.atan2(y, x) * 180) / Math.PI + 360) % 360;
        const arrowIcon = L.divIcon({
          className: '',
          html: `<div style="width:24px;height:24px;display:flex;align-items:center;justify-content:center;transform:rotate(${bearing.toFixed(1)}deg);">
                   <svg width="22" height="22" viewBox="0 0 24 24">
                     <path d="M12 2 L21 20 L12 15.5 L3 20 Z" fill="${routeColor}" stroke="#FFFFFF" stroke-width="2.5" stroke-linejoin="round"/>
                   </svg>
                 </div>`,
          iconSize: [24, 24],
          iconAnchor: [12, 12]
        });
        L.marker([(lat1 + lat2) / 2, (lng1 + lng2) / 2], { icon: arrowIcon, interactive: false, zIndexOffset: 250 }).addTo(routeLayerGroup);
      }
    }
  });

  // 僅顯示「已登入上線」、「有綁定車種」且「開啟定位共享」的團隊車輛（與 Android 同步高對比圓形車種徽章＋車名標籤）
  const vehicleVisual = {
    HARVESTER: { bg: '#EA580C', emoji: '🌾' },
    TRACTOR: { bg: '#15803D', emoji: '🚜' },
    GRAIN_TRUCK: { bg: '#0284C7', emoji: '🚛' }
  };
  state.vehicles
    .filter((v) => v.isOnline && v.isSharingLocation && v.role !== 'NONE')
    .filter((v) => !state.onlyMyGroupOnMap || !myGroupId || v.groupId === myGroupId)
    .forEach((v) => {
      const grp = getGroupById(v.groupId);
      const vis = vehicleVisual[v.role] || { bg: '#64748B', emoji: '🚗' };
      const labelText = `${grp ? `[${escapeHtml(grp.name)}] ` : ''}${escapeHtml(v.displayName)}`;
      const icon = L.divIcon({
        className: '',
        html: `<div style="display:flex;flex-direction:column;align-items:center;gap:3px;pointer-events:auto;">
                 <div style="width:40px;height:40px;border-radius:50%;background:${vis.bg};border:3px solid #fff;box-shadow:0 3px 8px rgba(0,0,0,.45);display:flex;align-items:center;justify-content:center;font-size:20px;">${vis.emoji}</div>
                 <div style="background:rgba(17,24,39,.92);color:#fff;border:1.5px solid #fff;border-radius:999px;padding:2px 8px;font-size:12px;font-weight:700;white-space:nowrap;box-shadow:0 2px 6px rgba(0,0,0,.35);">${labelText}</div>
               </div>`,
        iconSize: [120, 68],
        iconAnchor: [60, 22]
      });
      L.marker([v.lat, v.lng], { icon, zIndexOffset: 500 }).addTo(vehicleLayerGroup);
    });
}

window.focusFieldOnMap = function (fieldId) {
  const f = state.fields.find((x) => x.id === fieldId);
  if (f) {
    map.setView([f.entryLat, f.entryLng], Math.max(map.getZoom(), 17));
  }
};

window.openReadOnlyField = function (fieldId, panToField = false) {
  switchTab('fields');
  const f = state.fields.find((x) => x.id === fieldId);
  if (!f) return;
  state.selectedFieldId = f.id;
  const card = document.getElementById('fieldReadOnlyCard');
  card.classList.remove('hidden');
  document.getElementById('roFieldTitle').textContent = `農地資訊（唯讀）：${f.name}`;
  const gmapsUrl = `https://www.google.com/maps/dir/?api=1&destination=${f.entryLat},${f.entryLng}`;
  const history = state.tasks.filter((t) => t.fieldId === f.id);
  const workLabel = { SOWING: '播種', TILLING: '播種', HARVEST: '割稻', OTHER: '割稻' };

  document.getElementById('roFieldBody').innerHTML = `
    <div><strong>農友／地主：</strong>${escapeHtml(f.ownerName || '未填')}</div>
    <div><strong>聯絡電話：</strong>${escapeHtml(f.ownerPhone || '未填')}</div>
    <div><strong>面積：</strong>${formatArea(f.areaFen)}</div>
    <div><strong>出入口 GPS：</strong>${f.entryLat.toFixed(6)}, ${f.entryLng.toFixed(6)}</div>
    ${f.notes ? `<div class="note-box">⚠ ${escapeHtml(f.notes)}</div>` : ''}
    ${renderPhotoGalleryHtml(f.photoUris || [], false)}
    <div class="item-actions">
      <a class="btn btn-sm btn-primary" href="${gmapsUrl}" target="_blank" style="text-decoration:none;">🧭 Google Maps 導航</a>
    </div>
    <div class="history-section">
      <h4>📜 歷史作業紀錄</h4>
      <div class="history-list">
        ${
          history.length === 0
            ? '<div class="item-meta">尚無紀錄</div>'
            : history
                .map(
                  (h) => `
                <div class="history-row">
                  <span>${h.scheduledDate} • ${workLabel[h.workType] || h.workType}</span>
                  <strong>${h.status === 'COMPLETED' ? `✓ ${escapeHtml(h.completedByName || '完工')}` : h.status}</strong>
                </div>`
                )
                .join('')
        }
      </div>
    </div>
  `;

  if (panToField) {
    map.setView([f.entryLat, f.entryLng], Math.max(map.getZoom(), 17));
  }
  hydrateFsPhotoImages(document.getElementById('roFieldBody'));
  renderFieldList();
  renderMapEntities();
};

function isWebPhotoUrl(uri) {
  return (
    typeof uri === 'string' &&
    (uri.startsWith('fsphoto://') ||
      uri.startsWith('/uploads/') ||
      uri.startsWith('http://') ||
      uri.startsWith('https://') ||
      uri.startsWith('data:'))
  );
}

window.openPhotoPreview = async function (url) {
  const img = document.getElementById('photoPreviewImg');
  img.src = '';
  document.getElementById('photoPreviewModal').classList.remove('hidden');
  if (url.startsWith('fsphoto://') && window.FarmFirebase) {
    const resolved = await window.FarmFirebase.resolvePhotoDataUrl(url);
    img.src = resolved || '';
  } else {
    img.src = url;
  }
};

window.removeDraftPhoto = function (index) {
  state.draftPhotos.splice(index, 1);
  renderDraftPhotos();
};

function hydrateFsPhotoImages(rootEl = document) {
  if (!window.FarmFirebase) return;
  rootEl.querySelectorAll('img[data-fsphoto]').forEach(async (img) => {
    const uri = img.getAttribute('data-fsphoto');
    if (!uri) return;
    const resolved = await window.FarmFirebase.resolvePhotoDataUrl(uri);
    if (resolved) img.src = resolved;
  });
}

function renderPhotoGalleryHtml(photoUris, editable) {
  const valid = (photoUris || []).filter(isWebPhotoUrl);
  if (valid.length === 0) {
    return editable
      ? '<div class="item-meta">尚無現場照片（手機拍照存檔後會自動壓縮存入 Firebase 同步到此，也可從電腦補傳）</div>'
      : '';
  }
  return `
    <div class="photo-grid">
      ${valid
        .map((url, idx) => {
          const isFs = url.startsWith('fsphoto://');
          const imgTag = isFs
            ? `<img data-fsphoto="${escapeHtml(url)}" src="" alt="現場照片" loading="lazy" />`
            : `<img src="${escapeHtml(url)}" alt="現場照片" loading="lazy" />`;
          return `
          <div class="photo-thumb-wrap" onclick="openPhotoPreview('${escapeHtml(url)}')">
            ${imgTag}
            ${
              editable
                ? `<button type="button" class="photo-thumb-del" title="移除照片" onclick="event.stopPropagation(); removeDraftPhoto(${idx})">✕</button>`
                : ''
            }
          </div>
        `;
        })
        .join('')}
    </div>
  `;
}

function renderDraftPhotos() {
  const el = document.getElementById('editFieldPhotoGallery');
  if (!el) return;
  el.innerHTML = renderPhotoGalleryHtml(state.draftPhotos, true);
  hydrateFsPhotoImages(el);
}

window.openFieldEditor = function (fieldId, panToField = false, presetLandownerId = null) {
  if (!isMaintainer()) {
    if (fieldId) openReadOnlyField(fieldId, panToField);
    return;
  }
  switchTab('fields');
  document.getElementById('fieldReadOnlyCard').classList.add('hidden');
  document.getElementById('landownerEditorCard').classList.add('hidden');
  const card = document.getElementById('fieldEditorCard');
  card.classList.remove('hidden');
  const histSection = document.getElementById('fieldHistorySection');
  const deleteBtn = document.getElementById('btnDeleteField');
  const ownerSel = document.getElementById('editFieldLandownerSelect');

  if (!fieldId) {
    state.selectedFieldId = null;
    const center = map.getCenter();
    state.draftEntry = { lat: Number(center.lat.toFixed(6)), lng: Number(center.lng.toFixed(6)) };
    state.draftPolygon = [];
    state.draftPhotos = [];
    const presetOwner = presetLandownerId ? getLandownerById(presetLandownerId) : null;
    document.getElementById('editorTitle').textContent = presetOwner
      ? `新增「${presetOwner.name}」的農地`
      : '新增農地';
    document.getElementById('editFieldId').value = '';
    ownerSel.value = presetOwner ? presetOwner.id : '';
    document.getElementById('editOwnerName').value = presetOwner ? presetOwner.name : '';
    document.getElementById('editOwnerPhone').value = presetOwner ? (presetOwner.phone || '') : '';
    document.getElementById('editFieldName').value = presetOwner
      ? nextAutoFieldNameForOwner(presetOwner.id, presetOwner.name)
      : '';
    document.getElementById('editEntryLat').value = state.draftEntry.lat;
    document.getElementById('editEntryLng').value = state.draftEntry.lng;
    document.getElementById('editAreaFen').value = '';
    document.getElementById('editFieldNotes').value = '';
    deleteBtn.classList.add('hidden');
    histSection.classList.add('hidden');
  } else {
    const f = state.fields.find((x) => x.id === fieldId);
    if (!f) return;
    state.selectedFieldId = f.id;
    state.draftEntry = { lat: f.entryLat, lng: f.entryLng };
    state.draftPolygon = (f.polygon || []).map((p) => ({ lat: p.lat, lng: p.lng }));
    state.draftPhotos = Array.isArray(f.photoUris) ? [...f.photoUris] : [];
    document.getElementById('editorTitle').textContent = `編輯農地：${f.name}`;
    document.getElementById('editFieldId').value = f.id;
    ownerSel.value = f.landownerId || '';
    document.getElementById('editFieldName').value = f.name;
    document.getElementById('editOwnerName').value = f.ownerName || '';
    document.getElementById('editOwnerPhone').value = f.ownerPhone || '';
    document.getElementById('editEntryLat').value = f.entryLat;
    document.getElementById('editEntryLng').value = f.entryLng;
    document.getElementById('editAreaFen').value = f.areaFen > 0 ? f.areaFen.toFixed(2) : '';
    document.getElementById('editFieldNotes').value = f.notes || '';
    deleteBtn.classList.remove('hidden');

    const history = state.tasks.filter((t) => t.fieldId === f.id);
    histSection.classList.remove('hidden');
    const workLabel = { SOWING: '播種', TILLING: '播種', HARVEST: '割稻', OTHER: '割稻' };
    document.getElementById('fieldHistoryList').innerHTML =
      history.length === 0
        ? '<div class="item-meta">尚無歷史作業紀錄</div>'
        : history
            .map(
              (h) => `
              <div class="history-row">
                <span>${h.scheduledDate} • ${workLabel[h.workType] || h.workType}（${escapeHtml(h.cropSeason || '')}）</span>
                <strong>${h.status === 'COMPLETED' ? `✓ ${escapeHtml(h.completedByName || '完工')}` : h.status}</strong>
              </div>
            `
            )
            .join('');

    if (panToField) {
      map.setView([f.entryLat, f.entryLng], Math.max(map.getZoom(), 17));
    }
  }

  updateDraftAreaPreview(false);
  renderDraftPhotos();
  setMapMode('view');
  renderDraftOverlay();
  renderFieldList();
  renderMapEntities();
};

function closeFieldEditor() {
  document.getElementById('fieldEditorCard').classList.add('hidden');
  document.getElementById('fieldReadOnlyCard').classList.add('hidden');
  state.selectedFieldId = null;
  state.draftPolygon = [];
  state.draftPhotos = [];
  setMapMode('view');
  draftLayerGroup?.clearLayers();
  if (state.currentUser) {
    renderFieldList();
    renderMapEntities();
  }
}

window.openUserEditor = function (userId) {
  if (!isMaintainer()) return;
  const card = document.getElementById('userEditorCard');
  card.classList.remove('hidden');
  const usernameInput = document.getElementById('editUserUsername');
  const delBtn = document.getElementById('btnDeleteUser');
  const pwdLabel = document.getElementById('editUserPasswordLabel');

  const pwdWrap = document.getElementById('editUserPasswordWrap');
  const pwdHint = document.getElementById('editUserPasswordHint');
  const pwdInput = document.getElementById('editUserPassword');
  const pwdToggle = document.getElementById('btnToggleUserPwd');

  if (!userId) {
    document.getElementById('userEditorTitle').textContent = '新增成員帳號';
    document.getElementById('editUserId').value = '';
    usernameInput.value = '';
    usernameInput.disabled = false;
    document.getElementById('editUserDisplayName').value = '';
    document.getElementById('editUserRole').value = 'USER';
    document.getElementById('editUserVehicleRole').value = 'NONE';
    document.getElementById('editUserGroupId').value = '';
    pwdInput.value = '';
    pwdInput.type = 'text';
    if (pwdToggle) pwdToggle.textContent = '🙈 隱藏';
    pwdWrap?.classList.remove('hidden');
    pwdHint?.classList.add('hidden');
    pwdLabel.textContent = '登入密碼 *（至少 6 碼，預設明文防打錯）';
    delBtn.classList.add('hidden');
  } else {
    const u = state.users.find((x) => x.id === userId);
    if (!u) return;
    document.getElementById('userEditorTitle').textContent = `編輯成員：${u.displayName}`;
    document.getElementById('editUserId').value = u.id;
    usernameInput.value = u.username;
    usernameInput.disabled = true;
    document.getElementById('editUserDisplayName').value = u.displayName;
    document.getElementById('editUserRole').value = u.role;
    document.getElementById('editUserVehicleRole').value = u.vehicleRole || 'NONE';
    document.getElementById('editUserGroupId').value = u.groupId || '';
    pwdInput.value = '';
    pwdWrap?.classList.add('hidden');
    pwdHint?.classList.remove('hidden');
    delBtn.classList.toggle('hidden', u.id === state.currentUser?.id);
  }
};

window.handleQuickPickup = function (fieldId, taskId, defaultUrgency = 'FULL') {
  const f = state.fields.find((x) => x.id === fieldId);
  pendingPickupTarget = { fieldId, taskId };
  document.getElementById('pickupFieldLabel').textContent = `目標農地：${f ? f.name : fieldId}`;
  document.getElementById('pickupUrgencySelect').value = defaultUrgency;
  document.getElementById('pickupNoteInput').value =
    defaultUrgency === 'ALMOST_FULL'
      ? '快滿了，請先準備出發過來'
      : '穀槽已滿！請從出入口進來接穀';
  document.getElementById('pickupNoteModal').classList.remove('hidden');
};

window.handleAcceptPickup = async function (reqId) {
  try {
    await api(`/api/pickups/${encodeURIComponent(reqId)}/status`, {
      method: 'PATCH',
      body: JSON.stringify({
        status: 'EN_ROUTE',
        carrierVehicleName: state.currentUser?.displayName || '運穀車'
      })
    });
    showToast('已更新為「載稻車前往中」');
    await refreshSnapshot();
  } catch (e) {
    showToast(e.message);
  }
};

window.handleCompletePickup = async function (reqId) {
  try {
    await api(`/api/pickups/${encodeURIComponent(reqId)}/status`, {
      method: 'PATCH',
      body: JSON.stringify({ status: 'DONE' })
    });
    showToast('已標記為「已載畢」');
    await refreshSnapshot();
  } catch (e) {
    showToast(e.message);
  }
};

window.handleTaskStatus = async function (taskId, status) {
  try {
    await api(`/api/tasks/${encodeURIComponent(taskId)}/status`, {
      method: 'PATCH',
      body: JSON.stringify({
        status,
        actorVehicleName: state.currentUser?.displayName || '現場人員'
      })
    });
    showToast('排程進度已更新並同步');
    await refreshSnapshot();
  } catch (e) {
    showToast(e.message);
  }
};

window.handleDeleteTask = async function (taskId) {
  if (!isMaintainer()) return showToast('權限不足：僅維護者可刪除排程');
  try {
    await api(`/api/tasks/${encodeURIComponent(taskId)}`, { method: 'DELETE' });
    showToast('已移除排程項目');
    await refreshSnapshot();
  } catch (e) {
    showToast(e.message);
  }
};

window.handleMoveTask = async function (fromIdx, toIdx) {
  if (!isMaintainer()) return;
  let dayTasks = state.tasks
    .filter((t) => t.scheduledDate === state.selectedDate)
    .sort((a, b) => a.sortOrder - b.sortOrder);
  if (state.workTypeFilter !== 'ALL') {
    dayTasks = dayTasks.filter((t) => t.workType === state.workTypeFilter);
  }
  const ids = dayTasks.map((t) => t.id);
  if (fromIdx < 0 || toIdx < 0 || fromIdx >= ids.length || toIdx >= ids.length) return;
  const [moved] = ids.splice(fromIdx, 1);
  ids.splice(toIdx, 0, moved);
  await api('/api/tasks/order', { method: 'PUT', body: JSON.stringify({ orderedTaskIds: ids }) });
  await refreshSnapshot();
};

window.openVehicleEditor = function (vehicleId) {
  if (!isMaintainer()) return;
  const card = document.getElementById('vehicleEditorCard');
  card.classList.remove('hidden');
  const delBtn = document.getElementById('btnDeleteVehicle');
  if (!vehicleId) {
    document.getElementById('vehicleEditorTitle').textContent = '新增團隊車輛';
    document.getElementById('editVehicleId').value = '';
    document.getElementById('editVehicleName').value = '';
    document.getElementById('editVehicleRole').value = 'GRAIN_TRUCK';
    document.getElementById('editVehicleSharing').checked = true;
    delBtn.classList.add('hidden');
  } else {
    const v = state.vehicles.find((x) => x.id === vehicleId);
    if (!v) return;
    document.getElementById('vehicleEditorTitle').textContent = `編輯車輛：${v.displayName}`;
    document.getElementById('editVehicleId').value = v.id;
    document.getElementById('editVehicleName').value = v.displayName;
    document.getElementById('editVehicleRole').value = v.role;
    document.getElementById('editVehicleSharing').checked = v.isSharingLocation;
    delBtn.classList.toggle('hidden', v.isLocalSelf);
  }
};

function switchTab(tabName) {
  document.querySelectorAll('.tab-btn').forEach((b) => b.classList.toggle('active', b.dataset.tab === tabName));
  document.querySelectorAll('.tab-panel').forEach((p) => p.classList.toggle('active', p.id === `panel-${tabName}`));
}

function escapeHtml(str) {
  return String(str ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;');
}

function connectSse() {
  // Firebase Firestore onSnapshot 已接管即時推播，無須 SSE
}

function bindEvents() {
  // 登入表單與預設測試帳號快速填入
  document.getElementById('btnFillAdmin').addEventListener('click', () => {
    document.getElementById('loginUsername').value = 'admin';
    document.getElementById('loginPassword').value = 'admin123';
  });
  document.getElementById('btnFillDriver').addEventListener('click', () => {
    document.getElementById('loginUsername').value = 'driver';
    document.getElementById('loginPassword').value = 'driver123';
  });

  document.getElementById('loginForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    const errBox = document.getElementById('loginErrorBox');
    errBox.classList.add('hidden');
    try {
      const username = document.getElementById('loginUsername').value.trim();
      const password = document.getElementById('loginPassword').value;
      const result = await api('/api/auth/login', {
        method: 'POST',
        body: JSON.stringify({ username, password })
      });
      state.authToken = result.token;
      state.currentUser = result.user;
      localStorage.setItem(AUTH_TOKEN_KEY, result.token);
      applyRoleUiState();
      await refreshSnapshot();
      connectSse();
      showToast(`歡迎回來，${result.user.displayName}！`);
    } catch (err) {
      errBox.textContent = err.message || '登入失敗';
      errBox.classList.remove('hidden');
    }
  });

  document.getElementById('btnLogout').addEventListener('click', async () => {
    try {
      await api('/api/auth/logout', { method: 'POST' });
    } catch {
      // ignore
    }
    handleForceLogout();
    showToast('已登出系統');
  });

  document.querySelectorAll('.tab-btn').forEach((btn) => {
    btn.addEventListener('click', () => switchTab(btn.dataset.tab));
  });

  document.getElementById('fieldSearchInput').addEventListener('input', renderFieldList);
  document.getElementById('btnToggleFieldView').addEventListener('click', () => {
    state.groupFieldsByOwner = !state.groupFieldsByOwner;
    renderFieldList();
  });
  document.getElementById('btnNewLandowner').addEventListener('click', () => openLandownerEditor(null));
  document.getElementById('btnCloseLandownerEditor').addEventListener('click', () => {
    document.getElementById('landownerEditorCard').classList.add('hidden');
  });
  document.getElementById('landownerForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    try {
      const id = document.getElementById('editLandownerId').value;
      const payload = {
        name: document.getElementById('editLandownerName').value.trim(),
        phone: document.getElementById('editLandownerPhone').value.trim()
      };
      if (!id) {
        const created = await api('/api/landowners', { method: 'POST', body: JSON.stringify(payload) });
        state.expandedOwnerKeys.add(created.id);
        showToast(`已新增地主「${payload.name}」`);
      } else {
        await api(`/api/landowners/${encodeURIComponent(id)}`, { method: 'PUT', body: JSON.stringify(payload) });
        showToast(`已更新地主「${payload.name}」並同步名下全部農地`);
      }
      document.getElementById('landownerEditorCard').classList.add('hidden');
      await refreshSnapshot();
    } catch (err) {
      showToast(err.message);
    }
  });
  document.getElementById('btnDeleteLandowner').addEventListener('click', async () => {
    const id = document.getElementById('editLandownerId').value;
    if (!id) return;
    try {
      await api(`/api/landowners/${encodeURIComponent(id)}`, { method: 'DELETE' });
      document.getElementById('landownerEditorCard').classList.add('hidden');
      showToast('已刪除地主分類（名下農地已保留於未分類）');
      await refreshSnapshot();
    } catch (err) {
      showToast(err.message);
    }
  });

  document.getElementById('editFieldLandownerSelect').addEventListener('change', (e) => {
    const owner = getLandownerById(e.target.value);
    if (owner) {
      document.getElementById('editOwnerName').value = owner.name;
      document.getElementById('editOwnerPhone').value = owner.phone || '';
      const nameInput = document.getElementById('editFieldName');
      if (!document.getElementById('editFieldId').value && (!nameInput.value.trim() || nameInput.value.includes('-'))) {
        nameInput.value = nextAutoFieldNameForOwner(owner.id, owner.name);
      }
    }
  });

  document.getElementById('btnNewField').addEventListener('click', () => openFieldEditor(null));
  document.getElementById('btnCloseEditor').addEventListener('click', closeFieldEditor);
  document.getElementById('btnCloseReadOnly').addEventListener('click', closeFieldEditor);

  document.getElementById('btnModeEntry').addEventListener('click', () => {
    setMapMode(state.mapMode === 'set_entry' ? 'view' : 'set_entry');
  });
  document.getElementById('btnModePolygon').addEventListener('click', () => {
    setMapMode(state.mapMode === 'draw_polygon' ? 'view' : 'draw_polygon');
  });
  document.getElementById('btnUndoVertex').addEventListener('click', () => {
    if (state.draftPolygon.length > 0) {
      state.draftPolygon.pop();
      updateDraftAreaPreview(state.draftPolygon.length >= 3);
      renderDraftOverlay();
      showToast(`已退回一點（目前剩餘 ${state.draftPolygon.length} 點）`);
    } else {
      showToast('目前沒有可退回的角點');
    }
  });
  document.getElementById('btnClearPolygon').addEventListener('click', () => {
    state.draftPolygon = [];
    updateDraftAreaPreview(false);
    renderDraftOverlay();
    renderMapEntities();
    showToast('已清除地圖外框！請記得點擊「💾 儲存並同步到 App」套用變更');
  });
  document.getElementById('editAreaFen').addEventListener('input', () => updateDraftAreaPreview(false));
  const syncEntryFromInputs = () => {
    const lat = Number(document.getElementById('editEntryLat').value);
    const lng = Number(document.getElementById('editEntryLng').value);
    if (Number.isFinite(lat) && Number.isFinite(lng)) {
      state.draftEntry = { lat, lng };
      renderDraftOverlay();
    }
  };
  document.getElementById('editEntryLat').addEventListener('input', syncEntryFromInputs);
  document.getElementById('editEntryLng').addEventListener('input', syncEntryFromInputs);

  const submitFieldForm = async (continueSameOwner = false) => {
    try {
      const id = document.getElementById('editFieldId').value || undefined;
      const selectedOwnerId = document.getElementById('editFieldLandownerSelect').value || null;
      const payload = {
        id,
        landownerId: selectedOwnerId,
        name: document.getElementById('editFieldName').value,
        ownerName: document.getElementById('editOwnerName').value,
        ownerPhone: document.getElementById('editOwnerPhone').value,
        entryLat: Number(document.getElementById('editEntryLat').value),
        entryLng: Number(document.getElementById('editEntryLng').value),
        polygon: state.draftPolygon,
        areaFen: Number(document.getElementById('editAreaFen').value || 0),
        isAreaAutoCalculated: state.draftPolygon.length >= 3 && !document.getElementById('editAreaFen').value,
        notes: document.getElementById('editFieldNotes').value,
        photoUris: state.draftPhotos
      };
      const saved = await api('/api/fields', { method: 'POST', body: JSON.stringify(payload) });
      if (saved.landownerId) state.expandedOwnerKeys.add(saved.landownerId);
      await refreshSnapshot();
      if (continueSameOwner) {
        showToast(`已存檔「${saved.name}」，請直接繼續標記同地主下一塊田！`);
        openFieldEditor(null, false, saved.landownerId || selectedOwnerId);
      } else {
        showToast(`已儲存農地「${saved.name}」並同步！`);
        closeFieldEditor();
      }
    } catch (err) {
      showToast(err.message);
    }
  };

  document.getElementById('fieldForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    await submitFieldForm(false);
  });
  document.getElementById('btnSaveAndNextField').addEventListener('click', async () => {
    if (!document.getElementById('editFieldName').value.trim()) {
      return showToast('請先填寫田區名稱');
    }
    await submitFieldForm(true);
  });

  // 刪除農地防誤刪 Modal
  document.getElementById('btnDeleteField').addEventListener('click', () => {
    const id = document.getElementById('editFieldId').value;
    if (!id) return;
    const f = state.fields.find((x) => x.id === id);
    pendingDeleteFieldId = id;
    document.getElementById('deleteFieldSummary').innerHTML =
      `您即將刪除農地「<strong>${escapeHtml(f ? f.name : id)}</strong>」（農友：${escapeHtml(f?.ownerName || '未填')}）。`;
    const cb = document.getElementById('confirmDeleteCheckbox');
    cb.checked = false;
    document.getElementById('btnConfirmDeleteField').disabled = true;
    document.getElementById('deleteFieldModal').classList.remove('hidden');
  });

  const closeDeleteModal = () => {
    pendingDeleteFieldId = null;
    document.getElementById('deleteFieldModal').classList.add('hidden');
  };
  document.getElementById('confirmDeleteCheckbox').addEventListener('change', (e) => {
    document.getElementById('btnConfirmDeleteField').disabled = !e.target.checked;
  });
  document.getElementById('btnCloseDeleteModal').addEventListener('click', closeDeleteModal);
  document.getElementById('btnCancelDeleteField').addEventListener('click', closeDeleteModal);
  document.getElementById('btnConfirmDeleteField').addEventListener('click', async () => {
    if (!pendingDeleteFieldId) return;
    try {
      await api(`/api/fields/${encodeURIComponent(pendingDeleteFieldId)}`, { method: 'DELETE' });
      closeDeleteModal();
      closeFieldEditor();
      showToast('已永久刪除農地資料並同步至 App');
      await refreshSnapshot();
    } catch (err) {
      showToast(err.message);
    }
  });

  // 呼叫載穀 Modal
  const closePickupModal = () => {
    pendingPickupTarget = null;
    document.getElementById('pickupNoteModal').classList.add('hidden');
  };
  document.getElementById('btnClosePickupModal').addEventListener('click', closePickupModal);
  document.getElementById('btnCancelSendPickup').addEventListener('click', closePickupModal);
  document.getElementById('btnConfirmSendPickup').addEventListener('click', async () => {
    if (!pendingPickupTarget) return;
    try {
      const { fieldId, taskId } = pendingPickupTarget;
      const urgency = document.getElementById('pickupUrgencySelect').value || 'FULL';
      const note = document.getElementById('pickupNoteInput').value.trim();
      await api('/api/pickups', {
        method: 'POST',
        body: JSON.stringify({
          fieldId,
          taskId,
          urgency,
          requesterVehicleName: state.currentUser?.displayName || '網頁調度台',
          note
        })
      });
      closePickupModal();
      showToast(urgency === 'ALMOST_FULL' ? '已通知同組運穀車「快滿了」' : '已緊急呼叫同組運穀車！');
      await refreshSnapshot();
    } catch (err) {
      showToast(err.message);
    }
  });

  // 排程事件
  document.getElementById('scheduleDateInput').addEventListener('change', (e) => {
    state.selectedDate = e.target.value || getTodayStr();
    renderScheduleList();
    renderMapEntities();
  });
  document.getElementById('btnPrevDay').addEventListener('click', () => shiftScheduleDate(-1));
  document.getElementById('btnNextDay').addEventListener('click', () => shiftScheduleDate(1));
  document.getElementById('btnToday').addEventListener('click', () => {
    state.selectedDate = getTodayStr();
    renderScheduleList();
    renderMapEntities();
  });
  document.getElementById('groupFilterSelect')?.addEventListener('change', (e) => {
    state.groupFilter = e.target.value;
    renderScheduleList();
  });
  document.getElementById('workTypeFilter').addEventListener('change', (e) => {
    state.workTypeFilter = e.target.value;
    renderScheduleList();
  });
  document.getElementById('toggleOnlyMyGroup')?.addEventListener('change', (e) => {
    state.onlyMyGroupOnMap = e.target.checked;
    renderMapEntities();
  });
  document.getElementById('btnSortDistance').addEventListener('click', async () => {
    const fieldMap = Object.fromEntries(state.fields.map((f) => [f.id, f]));
    let dayTasks = state.tasks
      .filter((t) => t.scheduledDate === state.selectedDate)
      .sort((a, b) => a.sortOrder - b.sortOrder);

    if (dayTasks.length <= 1) {
      showToast('排程至少需要 2 塊農地才能規劃最短路線');
      return;
    }

    const completed = dayTasks.filter((t) => t.status === 'COMPLETED');
    const remaining = dayTasks.filter((t) => t.status !== 'COMPLETED');
    if (remaining.length <= 1) {
      showToast('未完工農地不足 2 塊，無需重排');
      return;
    }

    const isSameOwner = (a, b) => {
      if (!a || !b) return false;
      if (a.landownerId && a.landownerId === b.landownerId) return true;
      const na = (a.ownerName || '').trim().toLowerCase();
      const nb = (b.ownerName || '').trim().toLowerCase();
      return na !== '' && na === nb;
    };
    const realDist = (ta, tb) => {
      const fa = fieldMap[ta.fieldId];
      const fb = fieldMap[tb.fieldId];
      if (!fa || !fb) return 9999;
      return distanceKm(fa.entryLat, fa.entryLng, fb.entryLat, fb.entryLng);
    };
    const effCost = (ta, tb) => {
      const d = realDist(ta, tb);
      return isSameOwner(fieldMap[ta.fieldId], fieldMap[tb.fieldId]) ? Math.max(0, d - 0.15) : d;
    };
    const totalReal = (seq) => {
      let s = 0;
      for (let i = 0; i < seq.length - 1; i++) s += realDist(seq[i], seq[i + 1]);
      return s;
    };
    const totalEff = (seq) => {
      let s = 0;
      for (let i = 0; i < seq.length - 1; i++) s += effCost(seq[i], seq[i + 1]);
      return s;
    };

    const beforeKm = totalReal(remaining);
    // 1. 固定首站 #1，連鎖找最近點（Nearest Neighbor）
    const unvisited = [...remaining];
    const path = [unvisited.shift()];
    while (unvisited.length > 0) {
      const cur = path[path.length - 1];
      let bestIdx = 0;
      let bestC = Infinity;
      for (let i = 0; i < unvisited.length; i++) {
        const c = effCost(cur, unvisited[i]);
        if (c < bestC) {
          bestC = c;
          bestIdx = i;
        }
      }
      path.push(unvisited.splice(bestIdx, 1)[0]);
    }
    // 2. 2-opt 消除折返交叉（固定 path[0] 首站不動）
    let improved = true;
    let guard = 0;
    while (improved && guard < 100) {
      improved = false;
      guard++;
      let bestC = totalEff(path);
      for (let i = 1; i < path.length - 1; i++) {
        for (let k = i + 1; k < path.length; k++) {
          const cand = [
            ...path.slice(0, i),
            ...path.slice(i, k + 1).reverse(),
            ...path.slice(k + 1)
          ];
          const c = totalEff(cand);
          if (c + 1e-6 < bestC) {
            path.splice(0, path.length, ...cand);
            bestC = c;
            improved = true;
          }
        }
      }
    }

    const afterKm = totalReal(path);
    const orderedIds = [...completed, ...path].map((t) => t.id);
    await api('/api/tasks/order', {
      method: 'PUT',
      body: JSON.stringify({ orderedTaskIds: orderedIds })
    });
    const saved = beforeKm - afterKm;
    if (saved >= 0.05) {
      showToast(`已排好最短路線！總移動距離由 ${beforeKm.toFixed(1)} 公里縮短為 ${afterKm.toFixed(1)} 公里`);
    } else {
      showToast(`已是最佳最短路線！（預估總移動 ${afterKm.toFixed(1)} 公里）`);
    }
    await refreshSnapshot();
  });

  // 批次加入排程 Modal（依地主分組＋一鍵全選該地主名下全部農地）
  window.toggleBatchOwnerAll = function (ownerKey) {
    const boxes = Array.from(
      document.querySelectorAll(`#batchFieldCheckboxes input[data-owner-key="${ownerKey}"]`)
    );
    const allChecked = boxes.length > 0 && boxes.every((b) => b.checked);
    boxes.forEach((b) => {
      b.checked = !allChecked;
    });
  };

  document.getElementById('btnOpenBatchAdd').addEventListener('click', () => {
    document.getElementById('batchCropSeason').value = defaultCropSeason(state.selectedDate);
    const byOwner = new Map();
    state.fields.forEach((f) => {
      const key = f.landownerId || (f.ownerName ? `name_${f.ownerName}` : '__none__');
      const label = f.ownerName || '未分類地主';
      if (!byOwner.has(key)) byOwner.set(key, { key, label, fields: [] });
      byOwner.get(key).fields.push(f);
    });

    const container = document.getElementById('batchFieldCheckboxes');
    if (byOwner.size === 0) {
      container.innerHTML = '<div class="item-meta">目前尚未建立任何農地。</div>';
    } else {
      container.innerHTML = Array.from(byOwner.values())
        .map(
          (grp) => `
          <div class="batch-owner-header">
            <span>👤 ${escapeHtml(grp.label)}（${grp.fields.length} 塊）</span>
            <button type="button" class="btn btn-sm btn-outline" onclick="toggleBatchOwnerAll('${escapeHtml(grp.key)}')">全選／取消</button>
          </div>
          ${grp.fields
            .map(
              (f) => `
            <label class="checkbox-row" style="padding-left:8px;">
              <input type="checkbox" value="${f.id}" data-owner-key="${escapeHtml(grp.key)}" />
              <span><strong>${escapeHtml(f.name)}</strong>（${formatArea(f.areaFen)}）</span>
            </label>
          `
            )
            .join('')}
        `
        )
        .join('');
    }
    document.getElementById('batchModal').classList.remove('hidden');
  });
  const closeBatch = () => document.getElementById('batchModal').classList.add('hidden');
  document.getElementById('btnCloseBatchModal').addEventListener('click', closeBatch);
  document.getElementById('btnCancelBatchAdd').addEventListener('click', closeBatch);
  document.getElementById('btnConfirmBatchAdd').addEventListener('click', async () => {
    const ids = Array.from(document.querySelectorAll('#batchFieldCheckboxes input:checked')).map((i) => i.value);
    if (ids.length === 0) return showToast('請至少勾選一塊農地');
    await api('/api/tasks/batch', {
      method: 'POST',
      body: JSON.stringify({
        fieldIds: ids,
        scheduledDate: state.selectedDate,
        cropSeason: document.getElementById('batchCropSeason').value,
        workType: document.getElementById('batchWorkType').value,
        groupId: document.getElementById('batchGroupId').value || null
      })
    });
    closeBatch();
    showToast(`已將 ${ids.length} 塊農地加入 ${state.selectedDate} 排程`);
    await refreshSnapshot();
  });

  // 作業群組管理事件（維護者）
  document.getElementById('btnAddGroup').addEventListener('click', () => openGroupEditor(null));
  document.getElementById('btnCloseGroupEditor').addEventListener('click', () => {
    document.getElementById('groupEditorCard').classList.add('hidden');
  });
  document.getElementById('groupForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    try {
      const id = document.getElementById('editGroupId').value;
      const payload = {
        name: document.getElementById('editGroupName').value.trim(),
        colorHex: document.getElementById('editGroupColor').value
      };
      if (!id) {
        await api('/api/groups', { method: 'POST', body: JSON.stringify(payload) });
        showToast(`已新增作業群組「${payload.name}」`);
      } else {
        await api(`/api/groups/${encodeURIComponent(id)}`, { method: 'PUT', body: JSON.stringify(payload) });
        showToast(`已更新群組「${payload.name}」`);
      }
      document.getElementById('groupEditorCard').classList.add('hidden');
      await refreshSnapshot();
    } catch (err) {
      showToast(err.message);
    }
  });
  document.getElementById('btnDeleteGroup').addEventListener('click', async () => {
    const id = document.getElementById('editGroupId').value;
    if (!id) return;
    try {
      await api(`/api/groups/${encodeURIComponent(id)}`, { method: 'DELETE' });
      document.getElementById('groupEditorCard').classList.add('hidden');
      showToast('已刪除作業群組');
      await refreshSnapshot();
    } catch (err) {
      showToast(err.message);
    }
  });

  // 成員帳號管理事件（維護者）
  document.getElementById('btnAddUser').addEventListener('click', () => openUserEditor(null));
  document.getElementById('btnToggleUserPwd')?.addEventListener('click', () => {
    const input = document.getElementById('editUserPassword');
    const btn = document.getElementById('btnToggleUserPwd');
    if (!input || !btn) return;
    const isText = input.type === 'text';
    input.type = isText ? 'password' : 'text';
    btn.textContent = isText ? '👁 顯示' : '🙈 隱藏';
  });
  document.getElementById('btnCloseUserEditor').addEventListener('click', () => {
    document.getElementById('userEditorCard').classList.add('hidden');
  });
  document.getElementById('userForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    try {
      const id = document.getElementById('editUserId').value;
      const payload = {
        username: document.getElementById('editUserUsername').value.trim(),
        displayName: document.getElementById('editUserDisplayName').value.trim(),
        role: document.getElementById('editUserRole').value,
        vehicleRole: document.getElementById('editUserVehicleRole').value,
        groupId: document.getElementById('editUserGroupId').value || null,
        password: document.getElementById('editUserPassword').value
      };
      if (!id) {
        await api('/api/users', { method: 'POST', body: JSON.stringify(payload) });
        showToast(`已新增成員帳號「${payload.displayName}」`);
      } else {
        await api(`/api/users/${encodeURIComponent(id)}`, { method: 'PUT', body: JSON.stringify(payload) });
        showToast(`已更新成員「${payload.displayName}」設定`);
      }
      document.getElementById('userEditorCard').classList.add('hidden');
      await refreshSnapshot();
    } catch (err) {
      showToast(err.message);
    }
  });
  document.getElementById('btnDeleteUser').addEventListener('click', async () => {
    const id = document.getElementById('editUserId').value;
    if (!id) return;
    try {
      await api(`/api/users/${encodeURIComponent(id)}`, { method: 'DELETE' });
      document.getElementById('userEditorCard').classList.add('hidden');
      showToast('已刪除成員帳號');
      await refreshSnapshot();
    } catch (err) {
      showToast(err.message);
    }
  });

  // 團隊車輛與模擬
  document.getElementById('btnAddVehicle').addEventListener('click', () => openVehicleEditor(null));
  document.getElementById('btnCloseVehicleEditor').addEventListener('click', () => {
    document.getElementById('vehicleEditorCard').classList.add('hidden');
  });
  document.getElementById('vehicleForm').addEventListener('submit', async (e) => {
    e.preventDefault();
    try {
      const id = document.getElementById('editVehicleId').value || undefined;
      await api('/api/vehicles', {
        method: 'POST',
        body: JSON.stringify({
          id,
          displayName: document.getElementById('editVehicleName').value,
          role: document.getElementById('editVehicleRole').value,
          isSharingLocation: document.getElementById('editVehicleSharing').checked
        })
      });
      document.getElementById('vehicleEditorCard').classList.add('hidden');
      showToast('已儲存車輛資訊並同步！');
      await refreshSnapshot();
    } catch (err) {
      showToast(err.message);
    }
  });
  document.getElementById('btnDeleteVehicle').addEventListener('click', async () => {
    const id = document.getElementById('editVehicleId').value;
    if (!id) return;
    await api(`/api/vehicles/${encodeURIComponent(id)}`, { method: 'DELETE' });
    document.getElementById('vehicleEditorCard').classList.add('hidden');
    showToast('已移除車輛');
    await refreshSnapshot();
  });
  document.getElementById('btnSimStep').addEventListener('click', async () => {
    await api('/api/demo/sim-step', { method: 'POST' });
    showToast('已更新團隊農機模擬座標');
    await refreshSnapshot();
  });
  document.getElementById('btnResetDemo').addEventListener('click', () => {
    document.getElementById('resetDemoModal').classList.remove('hidden');
  });
  const closeResetModal = () => document.getElementById('resetDemoModal').classList.add('hidden');
  document.getElementById('btnCloseResetModal').addEventListener('click', closeResetModal);
  document.getElementById('btnCancelResetDemo').addEventListener('click', closeResetModal);
  document.getElementById('btnConfirmResetDemo').addEventListener('click', async () => {
    await api('/api/demo/reset', { method: 'POST' });
    closeResetModal();
    showToast('已重設台灣農地範例資料');
    await refreshSnapshot();
  });

  // 圖層切換
  document.getElementById('baseLayerSelect').addEventListener('change', (e) => {
    const next = baseLayers[e.target.value];
    if (next && next !== currentBaseLayer) {
      map.removeLayer(currentBaseLayer);
      currentBaseLayer = next.addTo(map);
    }
  });
  document.getElementById('toggleCadastral').addEventListener('change', (e) => {
    if (e.target.checked) cadastralLayer.addTo(map);
    else map.removeLayer(cadastralLayer);
  });

  // 網頁端上傳現場照片（壓縮後直接存入 Firebase Firestore，免綁信用卡）
  document.getElementById('btnUploadFieldPhoto').addEventListener('click', () => {
    document.getElementById('fieldPhotoUploadInput').click();
  });
  document.getElementById('fieldPhotoUploadInput').addEventListener('change', async (e) => {
    const files = Array.from(e.target.files || []);
    if (files.length === 0) return;
    try {
      showToast('正在壓縮並上傳照片至 Firebase...');
      for (const file of files) {
        const uri = await window.FarmFirebase.uploadFieldPhotoToFirestore(file);
        state.draftPhotos.push(uri);
      }
      renderDraftPhotos();
      showToast(`已上傳 ${files.length} 張照片，請按「💾 儲存並同步」套用`);
    } catch (err) {
      showToast(err.message);
    } finally {
      e.target.value = '';
    }
  });

  // 照片放大預覽 Modal
  document.getElementById('btnClosePhotoPreview').addEventListener('click', () => {
    document.getElementById('photoPreviewModal').classList.add('hidden');
  });
  document.getElementById('photoPreviewModal').addEventListener('click', (e) => {
    if (e.target.id === 'photoPreviewModal') {
      document.getElementById('photoPreviewModal').classList.add('hidden');
    }
  });

  // 匯出 Excel 與資料庫備份／還原 Modal（純前端執行，不需本機伺服器）
  const backupModal = document.getElementById('backupModal');
  const restoreFileInput = document.getElementById('restoreBackupFileInput');
  const restoreCheckbox = document.getElementById('confirmRestoreCheckbox');
  const restoreBtn = document.getElementById('btnConfirmRestoreBackup');

  const updateRestoreButtonState = () => {
    restoreBtn.disabled = !(restoreFileInput.files?.length > 0 && restoreCheckbox.checked);
  };
  restoreFileInput.addEventListener('change', updateRestoreButtonState);
  restoreCheckbox.addEventListener('change', updateRestoreButtonState);

  document.getElementById('btnOpenBackupModal').addEventListener('click', () => {
    restoreFileInput.value = '';
    restoreCheckbox.checked = false;
    restoreBtn.disabled = true;
    backupModal.classList.remove('hidden');
  });
  document.getElementById('btnCloseBackupModal').addEventListener('click', () => {
    backupModal.classList.add('hidden');
  });

  document.getElementById('btnExportExcel').addEventListener('click', () => {
    const xml = window.FarmFirebase.buildExcelXmlFromState(state);
    const blob = new Blob(['\uFEFF' + xml], { type: 'application/vnd.ms-excel;charset=utf-8;' });
    const filename = `農地排程報表_${getTodayStr()}.xls`;
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = filename;
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 2000);
    showToast(`已下載：${filename}`);
  });

  document.getElementById('btnDownloadJsonBackup').addEventListener('click', () => {
    const backup = window.FarmFirebase.buildBackupJsonFromState(state);
    const blob = new Blob([JSON.stringify(backup, null, 2)], { type: 'application/json;charset=utf-8;' });
    const filename = `農地系統備份_${getTodayStr()}.json`;
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = filename;
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 2000);
    showToast(`已下載完整備份：${filename}`);
  });

  restoreBtn.addEventListener('click', async () => {
    const file = restoreFileInput.files?.[0];
    if (!file) return showToast('請先選擇 JSON 備份檔');
    try {
      const text = await file.text();
      const parsed = JSON.parse(text);
      const result = await api('/api/backup/restore', {
        method: 'POST',
        body: JSON.stringify(parsed)
      });
      backupModal.classList.add('hidden');
      const c = result.restored || {};
      showToast(`還原成功！共還原 ${c.landowners || 0} 位地主、${c.fields || 0} 塊農地、${c.tasks || 0} 筆排程`);
    } catch (err) {
      showToast(`還原失敗：${err.message}`);
    }
  });

  // 匯出 CSV
  document.getElementById('btnExportCsv').addEventListener('click', () => {
    const header = ['地主姓名', '電話', '田區名稱', '面積(分)', '面積(甲)', '照片數', '出入口緯度', '出入口經度', '備註'];
    const rows = state.fields.map((f) => [
      f.ownerName,
      f.ownerPhone,
      f.name,
      Number(f.areaFen || 0).toFixed(2),
      (Number(f.areaFen || 0) / 10).toFixed(2),
      Array.isArray(f.photoUris) ? f.photoUris.length : 0,
      f.entryLat,
      f.entryLng,
      (f.notes || '').replaceAll('\n', ' ')
    ]);
    const csv =
      '\uFEFF' +
      [header, ...rows]
        .map((r) => r.map((v) => `"${String(v ?? '').replaceAll('"', '""')}"`).join(','))
        .join('\n');
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = `農地清單_${getTodayStr()}.csv`;
    a.click();
    showToast('已下載農地清單 CSV 檔案');
  });

  // 雲端同步狀態 Modal
  document.getElementById('btnShowConnectInfo').addEventListener('click', () => {
    const hostingUrl = 'https://farmer-teams.web.app';
    document.getElementById('connectUrlList').innerHTML = `
      <div class="url-box">
        <div><small>☁️ Firebase 雲端專案 ID</small><br /><strong>farmer-teams（台灣機房 asia-east1）</strong></div>
      </div>
      <div class="url-box">
        <div><small>🌐 電腦網頁版永久固定網址（部署後生效）</small><br /><strong>${hostingUrl}</strong></div>
        <button class="btn btn-sm btn-outline" onclick="copyText('${hostingUrl}')">複製</button>
      </div>
      <div class="url-box">
        <div><small>📱 Android 手機連線方式</small><br /><strong>免填任何網址！開啟 App 直接輸入帳號密碼即可同步</strong></div>
      </div>
    `;
    document.getElementById('connectModal').classList.remove('hidden');
  });
  document.getElementById('btnCloseConnectModal').addEventListener('click', () => {
    document.getElementById('connectModal').classList.add('hidden');
  });
}

window.copyText = async function (text) {
  try {
    await navigator.clipboard.writeText(text);
    showToast(`已複製：${text}`);
  } catch {
    showToast(`請複製：${text}`);
  }
};

function shiftScheduleDate(deltaDays) {
  const [y, m, d] = state.selectedDate.split('-').map(Number);
  const dt = new Date(y, m - 1, d + deltaDays);
  const yy = dt.getFullYear();
  const mm = String(dt.getMonth() + 1).padStart(2, '0');
  const dd = String(dt.getDate()).padStart(2, '0');
  state.selectedDate = `${yy}-${mm}-${dd}`;
  renderScheduleList();
  renderMapEntities();
}

function startFirebaseApp() {
  initMap();
  bindEvents();

  const pill = document.getElementById('syncStatusPill');
  const txt = document.getElementById('syncStatusText');

  window.FarmFirebase.initFirebaseSync({
    onAuthReady: (profile) => {
      state.currentUser = profile;
      state.authToken = profile ? 'firebase-session' : '';
      applyRoleUiState();
      if (!profile) {
        state.groups = [];
        state.landowners = [];
        state.fields = [];
        state.tasks = [];
        state.pickups = [];
        state.vehicles = [];
        state.users = [];
        fieldLayerGroup?.clearLayers();
        routeLayerGroup?.clearLayers();
        vehicleLayerGroup?.clearLayers();
        draftLayerGroup?.clearLayers();
      }
    },
    onSnapshotUpdate: (snap) => {
      state.groups = snap.groups || [];
      state.landowners = snap.landowners || [];
      state.fields = snap.fields || [];
      state.tasks = snap.tasks || [];
      state.pickups = snap.pickups || [];
      state.vehicles = snap.vehicles || [];
      state.users = isMaintainer() ? (snap.users || []) : [];
      if (snap.currentUser) {
        state.currentUser = snap.currentUser;
        applyRoleUiState();
      }
      populateGroupSelectors();
      populateLandownerSelector();
      renderAll();
    },
    onConnectionStatus: (connected, message) => {
      pill.classList.toggle('offline', !connected);
      txt.textContent = message;
    }
  });
}

if (window.FarmFirebase) {
  startFirebaseApp();
} else {
  window.addEventListener('farm-firebase-ready', startFirebaseApp, { once: true });
}
