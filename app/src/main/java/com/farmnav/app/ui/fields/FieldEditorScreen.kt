package com.farmnav.app.ui.fields

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Point
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.ContextCompat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.farmnav.app.data.model.LatLngPoint
import com.farmnav.app.domain.GeoUtils
import com.farmnav.app.location.ExternalIntents
import com.farmnav.app.ui.FarmNavViewModel
import com.farmnav.app.ui.components.ApiKeyNoticeBanner
import com.farmnav.app.ui.components.FarmActionButton
import com.farmnav.app.ui.components.FarmOutlinedActionButton
import com.farmnav.app.ui.components.SingleLineButtonText
import com.farmnav.app.ui.components.FieldPhotoThumbnail
import com.farmnav.app.ui.components.isGoogleMapsApiKeyConfigured
import com.farmnav.app.ui.theme.FarmColors
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.UrlTileProvider
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapType
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polygon
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.TileOverlay
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.launch
import java.io.File
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldEditorScreen(
    fieldId: String?,
    autoGrabGpsOnOpen: Boolean,
    initialLandownerId: String? = null,
    viewModel: FarmNavViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val existingField by if (fieldId != null) {
        viewModel.observeFieldById(fieldId).collectAsStateWithLifecycle(initialValue = null)
    } else {
        remember { mutableStateOf(null) }
    }

    var initialized by remember(fieldId, initialLandownerId) { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var lastAutoSuggestedName by remember { mutableStateOf("") }
    var selectedLandownerId by remember { mutableStateOf<String?>(initialLandownerId) }
    var ownerName by remember { mutableStateOf("") }
    var ownerPhone by remember { mutableStateOf("") }
    var entryLat by remember { mutableDoubleStateOf(23.7975) }
    var entryLng by remember { mutableDoubleStateOf(120.4640) }
    var polygonPoints by remember { mutableStateOf<List<LatLngPoint>>(emptyList()) }
    var areaFenText by remember { mutableStateOf("") }
    var isAreaAuto by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }
    var photoPaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var consecutiveSavedCount by remember { mutableIntStateOf(0) }
    var sessionUsedNames by remember { mutableStateOf(setOf<String>()) }
    var showQuickAddLandowner by remember { mutableStateOf(false) }

    var showPolygonDrawer by remember { mutableStateOf(false) }
    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    val grabGpsNow: () -> Unit = {
        scope.launch {
            val pt = viewModel.fetchCurrentGpsOrFallback()
            entryLat = pt.lat
            entryLng = pt.lng
            Toast.makeText(
                context,
                String.format(Locale.US, "已記錄目前座標：%.5f, %.5f", pt.lat, pt.lng),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        grabGpsNow()
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val path = pendingCameraPath
        if (success && !path.isNullOrBlank()) {
            val file = File(path)
            if (file.exists() && file.length() > 0L) {
                photoPaths = photoPaths + file.absolutePath
            }
        }
        pendingCameraPath = null
    }

    val launchCameraSafely: () -> Unit = {
        try {
            val file = ExternalIntents.createCameraPhotoFile(context)
            pendingCameraPath = file.absolutePath
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            pendingCameraPath = null
            Toast.makeText(
                context,
                "無法開啟相機：${e.localizedMessage ?: "請改用相簿選取"}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraSafely()
        } else {
            Toast.makeText(context, "請允許相機權限才能現場拍照", Toast.LENGTH_LONG).show()
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val copied = ExternalIntents.copyUriToAppStorage(context, uri)
            if (copied != null) {
                photoPaths = photoPaths + copied
            }
        }
    }

    LaunchedEffect(existingField, fieldId, initialLandownerId, uiState.landowners) {
        if (!initialized) {
            if (fieldId == null) {
                if (!initialLandownerId.isNullOrBlank()) {
                    val preset = uiState.landowners.firstOrNull { it.id == initialLandownerId }
                    if (preset != null) {
                        selectedLandownerId = preset.id
                        ownerName = preset.name
                        ownerPhone = preset.phone
                        val suggested = viewModel.nextAutoFieldNameForOwner(preset.id, preset.name)
                        name = suggested
                        lastAutoSuggestedName = suggested
                    }
                }
                initialized = true
                if (autoGrabGpsOnOpen) {
                    val pt = viewModel.fetchCurrentGpsOrFallback()
                    entryLat = pt.lat
                    entryLng = pt.lng
                }
            } else if (existingField != null) {
                val f = existingField!!
                name = f.name
                selectedLandownerId = f.landownerId
                ownerName = f.ownerName
                ownerPhone = f.ownerPhone
                entryLat = f.entryLat
                entryLng = f.entryLng
                polygonPoints = f.polygon
                areaFenText = if (f.areaFen > 0.0) String.format(Locale.US, "%.2f", f.areaFen) else ""
                isAreaAuto = f.isAreaAutoCalculated
                notes = f.notes
                photoPaths = f.photoUris
                initialized = true
            }
        }
    }

    if (showPolygonDrawer) {
        PolygonDrawerFullScreen(
            initialEntry = LatLngPoint(entryLat, entryLng),
            initialPolygon = polygonPoints,
            onCancel = { showPolygonDrawer = false },
            onConfirm = { newEntry, newPoly ->
                entryLat = newEntry.lat
                entryLng = newEntry.lng
                polygonPoints = newPoly
                if (newPoly.size >= 3) {
                    val calcFen = GeoUtils.calculatePolygonAreaFen(newPoly)
                    areaFenText = String.format(Locale.US, "%.2f", calcFen)
                    isAreaAuto = true
                }
                showPolygonDrawer = false
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val baseTitle = if (fieldId == null) "記錄新農地" else "編輯農地資料"
                    Text(
                        text = if (consecutiveSavedCount > 0) "$baseTitle（本次已記 $consecutiveSavedCount 塊）" else baseTitle,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 快速選地主區塊（點一下自動帶入姓名、電話與建議編號）
            Surface(
                color = Color(0xFFF8FAFC),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.5.dp, Color(0xFFCBD5E1)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "👤 快速選擇地主（免重打資料）",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp,
                            color = FarmColors.InkBlack
                        )
                        TextButton(onClick = { showQuickAddLandowner = true }) {
                            Icon(Icons.Default.PersonAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(" 新地主", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                        }
                    }
                    if (uiState.landowners.isEmpty()) {
                        Text(
                            text = "尚無已建檔地主；可直接於下方輸入姓名，存檔時會自動建立地主分類。",
                            fontSize = 14.sp,
                            color = FarmColors.NeutralGray
                        )
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            uiState.landowners.forEach { owner ->
                                val isSelected = selectedLandownerId == owner.id
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        selectedLandownerId = owner.id
                                        ownerName = owner.name
                                        ownerPhone = owner.phone
                                        if (fieldId == null && (name.isBlank() || name == lastAutoSuggestedName)) {
                                            val suggested = viewModel.nextAutoFieldNameForOwner(
                                                landownerId = owner.id,
                                                ownerName = owner.name,
                                                extraExistingNames = sessionUsedNames
                                            )
                                            name = suggested
                                            lastAutoSuggestedName = suggested
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = owner.name,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 定位與畫框區塊
            Surface(
                color = FarmColors.FieldGreenLight,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, FarmColors.FieldGreen),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "農機出入口座標與田區外框",
                        fontWeight = FontWeight.Bold,
                        color = FarmColors.FieldGreenDark,
                        fontSize = 16.sp
                    )
                    Text(
                        text = String.format(Locale.US, "出入口 GPS：%.6f, %.6f", entryLat, entryLng),
                        fontWeight = FontWeight.Medium,
                        color = FarmColors.InkBlack
                    )
                    if (polygonPoints.size >= 3) {
                        val estimated = GeoUtils.calculatePolygonAreaFen(polygonPoints)
                        Text(
                            text = "已繪製 ${polygonPoints.size} 個角點外框（估算 ${GeoUtils.formatAreaFenJia(estimated)}）",
                            color = FarmColors.FieldGreenDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    } else {
                        Text(
                            text = "田區外框：選填（可隨時於衛星圖上補畫）",
                            color = FarmColors.NeutralGray,
                            fontSize = 13.sp
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FarmActionButton(
                            text = "抓目前 GPS",
                            icon = Icons.Default.MyLocation,
                            onClick = {
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                        FarmOutlinedActionButton(
                            text = "衛星圖畫外框",
                            icon = Icons.Default.EditLocationAlt,
                            onClick = { showPolygonDrawer = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("田區名稱／俗稱 *（如：大圳旁三角田）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = ownerName,
                    onValueChange = { typed ->
                        ownerName = typed
                        val currentOwner = uiState.landowners.firstOrNull { it.id == selectedLandownerId }
                        if (currentOwner != null && !currentOwner.name.equals(typed.trim(), ignoreCase = true)) {
                            selectedLandownerId = null
                        }
                    },
                    label = { Text("農友／地主姓名") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = ownerPhone,
                    onValueChange = { ownerPhone = it },
                    label = { Text("聯絡電話") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = areaFenText,
                onValueChange = {
                    areaFenText = it
                    isAreaAuto = false
                },
                label = { Text("農地面積（單位：分，例如 3.5）") },
                supportingText = {
                    val parsed = areaFenText.toDoubleOrNull() ?: 0.0
                    Text(
                        if (parsed > 0) "換算約 ${GeoUtils.formatAreaFenJia(parsed)}"
                        else "1 甲 = 10 分；若有畫外框會自動估算"
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("路況與現場備註（易陷車、窄入口、水溝／電線桿等）") },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth()
            )

            // 現場照片紀錄區
            Text("現場照片（存檔自動上傳至電腦伺服器同步）", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FarmOutlinedActionButton(
                    text = "現場拍照",
                    icon = Icons.Default.PhotoCamera,
                    onClick = {
                        val hasCamPerm = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasCamPerm) {
                            launchCameraSafely()
                        } else {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                FarmOutlinedActionButton(
                    text = "相簿選取",
                    icon = Icons.Default.PhotoLibrary,
                    onClick = { galleryLauncher.launch("image/*") },
                    modifier = Modifier.weight(1f)
                )
            }

            if (photoPaths.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    photoPaths.forEach { path ->
                        FieldPhotoThumbnail(
                            photoPath = path,
                            serverBaseUrl = uiState.syncStatus.serverUrl,
                            onClick = {},
                            onRemove = { photoPaths = photoPaths.filterNot { it == path } }
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (fieldId == null) {
                FarmActionButton(
                    text = "存檔並記同地主下一塊",
                    icon = Icons.Default.PlaylistAdd,
                    containerColor = FarmColors.FieldGreenDark,
                    onClick = {
                        val areaFen = areaFenText.toDoubleOrNull() ?: 0.0
                        val savedFieldName = name.trim().ifBlank { "未命名農地" }
                        val keepOwnerId = selectedLandownerId
                        val keepOwnerName = ownerName.trim()
                        val keepOwnerPhone = ownerPhone.trim()
                        viewModel.saveField(
                            existingId = null,
                            name = savedFieldName,
                            landownerId = keepOwnerId,
                            ownerName = keepOwnerName,
                            ownerPhone = keepOwnerPhone,
                            entryLat = entryLat,
                            entryLng = entryLng,
                            polygon = polygonPoints,
                            areaFen = areaFen,
                            isAreaAutoCalculated = isAreaAuto,
                            notes = notes,
                            photoUris = photoPaths,
                            onSaved = {
                                consecutiveSavedCount += 1
                                val nextUsed = sessionUsedNames + savedFieldName
                                sessionUsedNames = nextUsed
                                val suggested = viewModel.nextAutoFieldNameForOwner(
                                    landownerId = keepOwnerId,
                                    ownerName = keepOwnerName,
                                    extraExistingNames = nextUsed
                                )
                                name = suggested
                                lastAutoSuggestedName = suggested
                                polygonPoints = emptyList()
                                areaFenText = ""
                                isAreaAuto = false
                                notes = ""
                                photoPaths = emptyList()
                                scope.launch {
                                    scrollState.animateScrollTo(0)
                                    val pt = viewModel.fetchCurrentGpsOrFallback()
                                    entryLat = pt.lat
                                    entryLng = pt.lng
                                }
                                Toast.makeText(
                                    context,
                                    "已存「$savedFieldName」！已準備好記下一塊田",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                FarmOutlinedActionButton(
                    text = "儲存農地並返回",
                    icon = Icons.Default.Save,
                    onClick = {
                        val areaFen = areaFenText.toDoubleOrNull() ?: 0.0
                        viewModel.saveField(
                            existingId = null,
                            name = name,
                            landownerId = selectedLandownerId,
                            ownerName = ownerName,
                            ownerPhone = ownerPhone,
                            entryLat = entryLat,
                            entryLng = entryLng,
                            polygon = polygonPoints,
                            areaFen = areaFen,
                            isAreaAutoCalculated = isAreaAuto,
                            notes = notes,
                            photoUris = photoPaths,
                            onSaved = { onBack() }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                FarmActionButton(
                    text = "儲存農地資料",
                    icon = Icons.Default.Save,
                    onClick = {
                        val areaFen = areaFenText.toDoubleOrNull() ?: 0.0
                        viewModel.saveField(
                            existingId = fieldId,
                            name = name,
                            landownerId = selectedLandownerId,
                            ownerName = ownerName,
                            ownerPhone = ownerPhone,
                            entryLat = entryLat,
                            entryLng = entryLng,
                            polygon = polygonPoints,
                            areaFen = areaFen,
                            isAreaAutoCalculated = isAreaAuto,
                            notes = notes,
                            photoUris = photoPaths,
                            onSaved = { onBack() }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showQuickAddLandowner) {
        var newOwnerName by remember { mutableStateOf("") }
        var newOwnerPhone by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showQuickAddLandowner = false },
            title = { Text("快速建立新地主", fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newOwnerName,
                        onValueChange = { newOwnerName = it },
                        label = { Text("地主姓名／稱呼 *（如：林阿伯）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newOwnerPhone,
                        onValueChange = { newOwnerPhone = it },
                        label = { Text("聯絡電話（選填）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newOwnerName.trim().isNotBlank(),
                    onClick = {
                        val cleanName = newOwnerName.trim()
                        val cleanPhone = newOwnerPhone.trim()
                        showQuickAddLandowner = false
                        viewModel.saveLandowner(null, cleanName, cleanPhone) { saved ->
                            selectedLandownerId = saved.id
                            ownerName = saved.name
                            ownerPhone = saved.phone
                            if (fieldId == null && (name.isBlank() || name == lastAutoSuggestedName)) {
                                val suggested = viewModel.nextAutoFieldNameForOwner(
                                    landownerId = saved.id,
                                    ownerName = saved.name,
                                    extraExistingNames = sessionUsedNames
                                )
                                name = suggested
                                lastAutoSuggestedName = suggested
                            }
                        }
                    }
                ) {
                    Text("建立並套用", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { showQuickAddLandowner = false }) { Text("取消") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PolygonDrawerFullScreen(
    initialEntry: LatLngPoint,
    initialPolygon: List<LatLngPoint>,
    onCancel: () -> Unit,
    onConfirm: (LatLngPoint, List<LatLngPoint>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entryPoint by remember { mutableStateOf(initialEntry) }
    var points by remember { mutableStateOf(initialPolygon) }
    var strokeGeneration by remember { mutableIntStateOf(0) }
    var isFreehandDrawing by remember { mutableStateOf(false) }
    var modeSetEntry by remember { mutableStateOf(false) }
    var showCadastralLines by remember { mutableStateOf(true) }
    var activeStrokeOffsets by remember { mutableStateOf<List<Offset>>(emptyList()) }

    val cameraState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(
            LatLng(initialEntry.lat, initialEntry.lng),
            18.5f
        )
    }

    // 免費國土測繪中心段籍線圖磚（輔助看清台灣農田界線）
    val nlscTileProvider = remember {
        object : UrlTileProvider(256, 256) {
            override fun getTileUrl(x: Int, y: Int, zoom: Int): URL? {
                return try {
                    URL("https://wmts.nlsc.gov.tw/wmts/LANDSECT/default/GoogleMapsCompatible/$zoom/$y/$x")
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    val estimatedFen = remember(points) { GeoUtils.calculatePolygonAreaFen(points) }

    val jumpCameraTo: (LatLngPoint) -> Unit = { pt ->
        scope.launch {
            cameraState.animate(
                CameraUpdateFactory.newLatLngZoom(
                    LatLng(pt.lat, pt.lng),
                    maxOf(cameraState.position.zoom, 18.5f)
                )
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("手指畫一圈框農地", fontWeight = FontWeight.ExtraBold) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "取消")
                    }
                },
                actions = {
                    Button(
                        onClick = { onConfirm(entryPoint, points) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = FarmColors.FieldGreenDark,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                        Text(" 套用", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!isGoogleMapsApiKeyConfigured()) {
                ApiKeyNoticeBanner(modifier = Modifier.padding(10.dp))
            }

            // 頂部高對比大字指引列
            val bannerBg = when {
                isFreehandDrawing -> FarmColors.HarvestAmber
                modeSetEntry -> FarmColors.WorkingBlue
                else -> FarmColors.FieldGreenDark
            }
            Surface(color = bannerBg, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        text = when {
                            isFreehandDrawing ->
                                "👆 地圖已鎖定：請用手指沿著田埂畫一圈，放開自動變 4 個角點！"
                            modeSetEntry ->
                                "📍 請直接點一下衛星圖上的「農機出入口」位置"
                            points.size >= 3 ->
                                "✅ 已框好（${points.size} 個角點）• 長按並拖曳黃色角點即可微調"
                            else ->
                                "先滑動／縮放找到您的田，再按下方「👆 手指畫一圈」"
                        },
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = if (points.size >= 3) {
                            "估算面積：${GeoUtils.formatAreaFenJia(estimatedFen)}"
                        } else {
                            "畫完一圈會自動簡化成 4 個角點並換算分／甲，也能拖曳微調"
                        },
                        color = Color(0xFFFEF08A),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }

            // 地圖＋手指畫圈覆蓋層（僅在畫圈時鎖定地圖接收手勢）＋右上角工具
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                GoogleMap(
                    modifier = Modifier.fillMaxSize(),
                    cameraPositionState = cameraState,
                    properties = MapProperties(mapType = MapType.HYBRID),
                    uiSettings = MapUiSettings(
                        zoomControlsEnabled = !isFreehandDrawing,
                        scrollGesturesEnabled = !isFreehandDrawing,
                        zoomGesturesEnabled = !isFreehandDrawing,
                        compassEnabled = true,
                        mapToolbarEnabled = false
                    ),
                    onMapClick = { latLng ->
                        if (modeSetEntry) {
                            entryPoint = LatLngPoint(latLng.latitude, latLng.longitude)
                            modeSetEntry = false
                            Toast.makeText(context, "已更新農機出入口位置", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    if (showCadastralLines) {
                        TileOverlay(tileProvider = nlscTileProvider, transparency = 0.25f)
                    }

                    // 藍色農機出入口標記（可直接長按拖曳）
                    val entryMarkerState = remember(strokeGeneration) {
                        MarkerState(position = LatLng(entryPoint.lat, entryPoint.lng))
                    }
                    LaunchedEffect(entryPoint) {
                        val target = LatLng(entryPoint.lat, entryPoint.lng)
                        if (entryMarkerState.position != target) {
                            entryMarkerState.position = target
                        }
                    }
                    LaunchedEffect(entryMarkerState.position) {
                        val pos = entryMarkerState.position
                        if (pos.latitude != entryPoint.lat || pos.longitude != entryPoint.lng) {
                            entryPoint = LatLngPoint(pos.latitude, pos.longitude)
                        }
                    }
                    Marker(
                        state = entryMarkerState,
                        title = "農機出入口（長按可拖動）",
                        draggable = true,
                        icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)
                    )

                    // 4 個角點標記：長按並拖曳即可即時改變農地外框與分／甲數
                    key(strokeGeneration, points.size) {
                        points.forEachIndexed { idx, pt ->
                            val markerState = remember(strokeGeneration, idx) {
                                MarkerState(position = LatLng(pt.lat, pt.lng))
                            }
                            LaunchedEffect(markerState.position) {
                                val pos = markerState.position
                                val cur = points.getOrNull(idx)
                                if (cur != null && (pos.latitude != cur.lat || pos.longitude != cur.lng)) {
                                    points = points.toMutableList().apply {
                                        set(idx, LatLngPoint(pos.latitude, pos.longitude))
                                    }
                                }
                            }
                            Marker(
                                state = markerState,
                                title = "角點 ${idx + 1}（長按拖曳微調）",
                                draggable = true,
                                icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_YELLOW)
                            )
                        }
                    }

                    if (points.size >= 3) {
                        Polygon(
                            points = points.map { LatLng(it.lat, it.lng) },
                            fillColor = Color(0x5522C55E),
                            strokeColor = Color(0xFF4ADE80),
                            strokeWidth = 8f
                        )
                    }
                }

                // 手指一筆畫圈透明觸控畫布（僅在 isFreehandDrawing 為 true 時覆蓋於地圖上方）
                if (isFreehandDrawing) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        activeStrokeOffsets = listOf(startOffset)
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        activeStrokeOffsets = activeStrokeOffsets + change.position
                                    },
                                    onDragEnd = {
                                        val proj = cameraState.projection
                                        val rawStroke = if (proj != null && activeStrokeOffsets.size >= 4) {
                                            activeStrokeOffsets.mapNotNull { off ->
                                                runCatching {
                                                    val ll = proj.fromScreenLocation(
                                                        Point(off.x.roundToInt(), off.y.roundToInt())
                                                    )
                                                    LatLngPoint(ll.latitude, ll.longitude)
                                                }.getOrNull()
                                            }
                                        } else {
                                            emptyList()
                                        }
                                        val simplified = GeoUtils.simplifyStrokeToFourCorners(rawStroke)
                                        activeStrokeOffsets = emptyList()
                                        if (simplified.size >= 3) {
                                            points = simplified
                                            strokeGeneration++
                                            isFreehandDrawing = false
                                            Toast.makeText(
                                                context,
                                                "已自動簡化為 ${simplified.size} 個角點！長按黃色角點可微調",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            Toast.makeText(
                                                context,
                                                "畫的範圍太小，請沿著田埂畫大一點喔！",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    onDragCancel = {
                                        activeStrokeOffsets = emptyList()
                                    }
                                )
                            }
                    ) {
                        if (activeStrokeOffsets.size >= 2) {
                            val path = Path().apply {
                                moveTo(activeStrokeOffsets.first().x, activeStrokeOffsets.first().y)
                                for (i in 1 until activeStrokeOffsets.size) {
                                    lineTo(activeStrokeOffsets[i].x, activeStrokeOffsets[i].y)
                                }
                            }
                            drawPath(
                                path = path,
                                color = Color.White,
                                style = Stroke(width = 16f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                            drawPath(
                                path = path,
                                color = Color(0xFFFACC15),
                                style = Stroke(width = 10f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                    }
                }

                // 右上角輔助工具：疊加地籍界線開關 ＋ 回到出入口位置
                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Button(
                        onClick = { showCadastralLines = !showCadastralLines },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (showCadastralLines) FarmColors.FieldGreenDark else Color.White,
                            contentColor = if (showCadastralLines) Color.White else FarmColors.InkBlack
                        ),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.5.dp, FarmColors.FieldGreenDark),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        SingleLineButtonText(
                            text = if (showCadastralLines) "地籍線：開" else "地籍線：關",
                            fontSize = 14.sp
                        )
                    }
                    Button(
                        onClick = { jumpCameraTo(entryPoint) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = FarmColors.InkBlack
                        ),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.5.dp, Color(0xFFCBD5E1)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        SingleLineButtonText("回出入口", fontSize = 14.sp)
                    }
                }
            }

            // 底部控制面板（64dp 超大「手指畫一圈」主按鈕 ＋ 輔助工具）
            Surface(color = Color.White, shadowElevation = 10.dp) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isFreehandDrawing) {
                        FarmActionButton(
                            text = "取消畫圈（恢復滑動地圖）",
                            icon = Icons.AutoMirrored.Filled.Undo,
                            containerColor = FarmColors.HarvestAmber,
                            onClick = {
                                isFreehandDrawing = false
                                activeStrokeOffsets = emptyList()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        FarmActionButton(
                            text = if (points.size >= 3) "重畫一圈（自動轉 4 角點）" else "手指畫一圈框住農地",
                            icon = Icons.Default.Gesture,
                            containerColor = FarmColors.FieldGreenDark,
                            onClick = {
                                modeSetEntry = false
                                isFreehandDrawing = true
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { modeSetEntry = !modeSetEntry },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1.3f)
                            ) {
                                Icon(Icons.Default.EditLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                SingleLineButtonText(
                                    text = if (modeSetEntry) "取消設出入口" else "點地圖設出入口",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            OutlinedButton(
                                enabled = points.isNotEmpty(),
                                onClick = {
                                    points = emptyList()
                                    strokeGeneration++
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = FarmColors.AlertRed),
                                border = BorderStroke(1.dp, FarmColors.AlertRed),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(0.8f)
                            ) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                SingleLineButtonText("清除", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
