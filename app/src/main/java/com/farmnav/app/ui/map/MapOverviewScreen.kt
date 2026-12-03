package com.farmnav.app.ui.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.farmnav.app.data.model.FieldPlot
import com.farmnav.app.data.model.PickupUrgency
import com.farmnav.app.data.model.ScheduleItemWithField
import com.farmnav.app.data.model.ScheduleTask
import com.farmnav.app.data.model.TaskStatus
import com.farmnav.app.data.model.TeamGroup
import com.farmnav.app.data.model.TeamVehicle
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.domain.GeoUtils
import com.farmnav.app.location.ExternalIntents
import com.farmnav.app.ui.FarmUiState
import com.farmnav.app.ui.components.ApiKeyNoticeBanner
import com.farmnav.app.ui.components.FarmActionButton
import com.farmnav.app.ui.components.FarmOutlinedActionButton
import com.farmnav.app.ui.components.GroupBadge
import com.farmnav.app.ui.components.TaskStatusBadge
import com.farmnav.app.ui.components.isGoogleMapsApiKeyConfigured
import com.farmnav.app.ui.theme.FarmColors
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapType
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polygon
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import java.util.Locale

@Composable
fun MapOverviewScreen(
    uiState: FarmUiState,
    onQuickRecordField: () -> Unit,
    onOpenFieldDetail: (String) -> Unit,
    onRequestGrainPickup: (taskId: String?, fieldId: String, urgency: PickupUrgency) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var selectedFieldId by remember { mutableStateOf<String?>(null) }
    var useHybridMap by remember { mutableStateOf(true) }
    var onlyMyGroup by remember { mutableStateOf(false) }

    val myGroupId = uiState.myGroupId
    val groupMap = remember(uiState.groups) { uiState.groups.associateBy { it.id } }
    val selectedField = uiState.fields.firstOrNull { it.id == selectedFieldId }
    val todayTaskByField = remember(uiState.allTasksForToday) {
        uiState.allTasksForToday.associateBy { it.fieldId }
    }
    val activePickupFieldIds = remember(uiState.activePickups) {
        uiState.activePickups.map { it.field.id }.toSet()
    }

    // 依群組分好今日預定排程路徑（#1 → #2 → #3）
    val groupedTodayRoutes = remember(uiState.allTodayItemsWithField, onlyMyGroup, myGroupId) {
        uiState.allTodayItemsWithField
            .filter { item ->
                !onlyMyGroup || myGroupId == null || item.task.groupId == myGroupId
            }
            .groupBy { it.task.groupId ?: "__unassigned__" }
    }

    val onlineVehicles = remember(uiState.vehicles, onlyMyGroup, myGroupId) {
        uiState.vehicles
            .filter { it.isOnline && it.isSharingLocation && it.role != VehicleRole.NONE }
            .filter { !onlyMyGroup || myGroupId == null || it.groupId == myGroupId }
    }

    val initialCenter = remember(uiState.fields) {
        uiState.fields.firstOrNull()?.let { LatLng(it.entryLat, it.entryLng) }
            ?: LatLng(23.7975, 120.4640)
    }

    val cameraState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(initialCenter, 15.6f)
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (isGoogleMapsApiKeyConfigured()) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraState,
                properties = MapProperties(
                    mapType = if (useHybridMap) MapType.HYBRID else MapType.NORMAL
                ),
                uiSettings = MapUiSettings(
                    zoomControlsEnabled = false,
                    compassEnabled = true,
                    mapToolbarEnabled = false
                ),
                onMapClick = { selectedFieldId = null }
            ) {
                val density = LocalDensity.current.density

                // 1. 繪製每塊農地外框與出入口標記（今日有排程的農地顯示「大字編號圓牌／完工 ✓」，未排程維持低調圖釘）
                uiState.fields.forEach { field ->
                    val task = todayTaskByField[field.id]
                    if (onlyMyGroup && myGroupId != null && task != null && task.groupId != null && task.groupId != myGroupId) {
                        return@forEach
                    }
                    val group = task?.groupId?.let { groupMap[it] }
                    val (stroke, fill, markerHue) = fieldVisualStyle(task, group, false)

                    if (field.polygon.size >= 3) {
                        Polygon(
                            points = field.polygon.map { LatLng(it.lat, it.lng) },
                            fillColor = fill,
                            strokeColor = stroke,
                            strokeWidth = 7f,
                            clickable = true,
                            onClick = { selectedFieldId = field.id }
                        )
                    }

                    val seqNum = task?.let { t ->
                        groupedTodayRoutes[t.groupId ?: "__unassigned__"]
                            ?.indexOfFirst { it.task.id == t.id }
                            ?.takeIf { it >= 0 }
                            ?.plus(1)
                    }
                    val markerTitle = buildString {
                        if (group != null) append("[${group.name}] ")
                        if (seqNum != null) append("#$seqNum ")
                        append(field.name)
                    }

                    if (seqNum != null) {
                        val isCompleted = task?.status == TaskStatus.COMPLETED
                        val badgeColorInt = if (isCompleted) {
                            android.graphics.Color.parseColor("#16A34A")
                        } else {
                            FarmColors.parseHexOrDefault(group?.colorHex, FarmColors.HarvestAmber).toArgb()
                        }
                        val seqIcon = remember(seqNum, isCompleted, badgeColorInt, density) {
                            createSequenceMarkerBitmap(
                                density = density,
                                text = if (isCompleted) "✓" else seqNum.toString(),
                                bgColor = badgeColorInt
                            )
                        }
                        Marker(
                            state = MarkerState(position = LatLng(field.entryLat, field.entryLng)),
                            title = markerTitle,
                            snippet = "${field.ownerName} • ${GeoUtils.formatAreaFenOnly(field.areaFen)}",
                            icon = seqIcon,
                            anchor = Offset(0.5f, 0.5f),
                            zIndex = 1.5f,
                            onClick = {
                                selectedFieldId = field.id
                                false
                            }
                        )
                    } else {
                        Marker(
                            state = MarkerState(position = LatLng(field.entryLat, field.entryLng)),
                            title = markerTitle,
                            snippet = "${field.ownerName} • ${GeoUtils.formatAreaFenOnly(field.areaFen)}",
                            icon = BitmapDescriptorFactory.defaultMarker(markerHue),
                            alpha = 0.72f,
                            onClick = {
                                selectedFieldId = field.id
                                false
                            }
                        )
                    }
                }

                // 2. 繪製各組今日「預定排程路徑」Polyline ＋ 每段中點方向箭頭（➤）
                groupedTodayRoutes.forEach { (groupKey, items) ->
                    if (items.size >= 2) {
                        val grp = groupMap[groupKey]
                        val lineColor = FarmColors.parseHexOrDefault(grp?.colorHex, FarmColors.HarvestAmber)
                        val isMine = myGroupId != null && groupKey == myGroupId
                        Polyline(
                            points = items.map { LatLng(it.field.entryLat, it.field.entryLng) },
                            color = if (isMine) lineColor else lineColor.copy(alpha = 0.75f),
                            width = if (isMine) 14f else 10f,
                            pattern = if (isMine) null else listOf(Dash(24f), Gap(16f))
                        )

                        val arrowColorInt = lineColor.toArgb()
                        val arrowIcon = remember(arrowColorInt, density) {
                            createRouteArrowBitmap(density = density, fillColor = arrowColorInt)
                        }
                        for (i in 0 until items.lastIndex) {
                            val a = items[i].field
                            val b = items[i + 1].field
                            val segMeters = GeoUtils.distanceKm(a.entryLat, a.entryLng, b.entryLat, b.entryLng) * 1000.0
                            if (segMeters >= 15.0) {
                                val midLat = (a.entryLat + b.entryLat) / 2.0
                                val midLng = (a.entryLng + b.entryLng) / 2.0
                                val bearing = computeBearingDegrees(a.entryLat, a.entryLng, b.entryLat, b.entryLng)
                                Marker(
                                    state = MarkerState(position = LatLng(midLat, midLng)),
                                    icon = arrowIcon,
                                    flat = true,
                                    rotation = bearing,
                                    anchor = Offset(0.5f, 0.5f),
                                    zIndex = 1.2f,
                                    onClick = { true }
                                )
                            }
                        }
                    }
                }

                // 3. 僅繪製「已登入上線」、「有綁定車種」且「開啟定位共享」的團隊車輛（客製圓形高對比車種徽章＋車名標籤）
                onlineVehicles.forEach { vehicle ->
                    val grp = vehicle.groupId?.let { groupMap[it] }
                    val vehicleIcon = remember(vehicle.role, vehicle.displayName, density) {
                        createVehicleMarkerBitmap(
                            density = density,
                            role = vehicle.role,
                            label = vehicle.displayName
                        )
                    }
                    Marker(
                        state = MarkerState(position = LatLng(vehicle.lat, vehicle.lng)),
                        title = "${grp?.let { "[${it.name}] " } ?: ""}${vehicle.displayName}",
                        snippet = "${vehicle.role.label} • 即時定位中",
                        icon = vehicleIcon,
                        anchor = Offset(0.5f, 0.42f),
                        zIndex = 2f
                    )
                }
            }
        } else {
            MapNoKeyFallbackView(
                fields = uiState.fields,
                vehicles = onlineVehicles,
                groups = groupMap,
                todayTaskByField = todayTaskByField,
                activePickupFieldIds = activePickupFieldIds,
                selectedFieldId = selectedFieldId,
                onSelectField = { selectedFieldId = it }
            )
        }

        // 頂部精簡大字群組圖例＋「只看本組／看全部組」一鍵切換
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MapGroupLegendBar(
                groups = uiState.groups,
                onlineVehicleCount = onlineVehicles.size
            )
            if (myGroupId != null) {
                Button(
                    onClick = { onlyMyGroup = !onlyMyGroup },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (onlyMyGroup) FarmColors.FieldGreenDark else Color.White,
                        contentColor = if (onlyMyGroup) Color.White else FarmColors.InkBlack
                    ),
                    border = BorderStroke(1.5.dp, FarmColors.FieldGreenDark),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.FilterAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (onlyMyGroup) "目前：只看本組" else "目前：看全部組別",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // 右上角圖層切換鈕
        if (isGoogleMapsApiKeyConfigured()) {
            SmallFloatingActionButton(
                onClick = { useHybridMap = !useHybridMap },
                containerColor = Color.White,
                contentColor = FarmColors.InkBlack,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
            ) {
                Icon(Icons.Default.Layers, contentDescription = "切換衛星圖層")
            }
        }

        // 底部特大字快速農地操作卡片
        if (selectedField != null) {
            val task = todayTaskByField[selectedField.id]
            SelectedFieldBottomCard(
                field = selectedField,
                todayTask = task,
                group = task?.groupId?.let { groupMap[it] },
                hasActivePickup = selectedField.id in activePickupFieldIds,
                onClose = { selectedFieldId = null },
                onNavigate = {
                    ExternalIntents.openGoogleMapsNavigation(
                        context,
                        selectedField.entryLat,
                        selectedField.entryLng,
                        selectedField.name
                    )
                },
                onDial = { ExternalIntents.dialPhone(context, selectedField.ownerPhone) },
                onRequestPickup = { urgency ->
                    onRequestGrainPickup(task?.id, selectedField.id, urgency)
                },
                onOpenDetail = { onOpenFieldDetail(selectedField.id) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
            )
        } else if (uiState.isMaintainer) {
            ExtendedFloatingActionButton(
                onClick = onQuickRecordField,
                containerColor = FarmColors.FieldGreenDark,
                contentColor = Color.White,
                icon = { Icon(Icons.Default.AddLocationAlt, contentDescription = null, modifier = Modifier.size(26.dp)) },
                text = { Text("記下這塊田", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            )
        }
    }
}

private fun fieldVisualStyle(
    task: ScheduleTask?,
    group: TeamGroup?,
    hasAlert: Boolean
): Triple<Color, Color, Float> {
    if (hasAlert) {
        return Triple(Color(0xFFDC2626), Color(0x77EF4444), BitmapDescriptorFactory.HUE_RED)
    }
    if (group != null) {
        val gc = FarmColors.parseHexOrDefault(group.colorHex, FarmColors.HarvestAmber)
        val hue = when {
            group.colorHex.contains("2563", ignoreCase = true) -> BitmapDescriptorFactory.HUE_AZURE
            group.colorHex.contains("7C3A", ignoreCase = true) -> BitmapDescriptorFactory.HUE_VIOLET
            group.colorHex.contains("16A3", ignoreCase = true) -> BitmapDescriptorFactory.HUE_GREEN
            else -> BitmapDescriptorFactory.HUE_ORANGE
        }
        return Triple(gc, gc.copy(alpha = 0.35f), hue)
    }
    return when (task?.status) {
        TaskStatus.IN_PROGRESS -> Triple(Color(0xFF2563EB), Color(0x553B82F6), BitmapDescriptorFactory.HUE_BLUE)
        TaskStatus.PENDING -> Triple(Color(0xFFD97706), Color(0x55F59E0B), BitmapDescriptorFactory.HUE_YELLOW)
        TaskStatus.COMPLETED -> Triple(Color(0xFF16A34A), Color(0x5522C55E), BitmapDescriptorFactory.HUE_GREEN)
        null -> Triple(Color(0xFFFFFFFF), Color(0x44CBD5E1), BitmapDescriptorFactory.HUE_VIOLET)
    }
}

@Composable
private fun MapGroupLegendBar(
    groups: List<TeamGroup>,
    onlineVehicleCount: Int,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = Color.White.copy(alpha = 0.96f),
        shape = RoundedCornerShape(12.dp),
        shadowElevation = 4.dp,
        border = BorderStroke(1.5.dp, Color(0xFFD1D5DB))
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            groups.forEach { g ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(13.dp)
                            .background(FarmColors.parseHexOrDefault(g.colorHex), shape = RoundedCornerShape(50))
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(g.name, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = FarmColors.InkBlack)
                }
            }
            Text(
                text = "| 在線 $onlineVehicleCount 台",
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                color = FarmColors.FieldGreenDark
            )
        }
    }
}

@Composable
private fun SelectedFieldBottomCard(
    field: FieldPlot,
    todayTask: ScheduleTask?,
    group: TeamGroup?,
    hasActivePickup: Boolean,
    onClose: () -> Unit,
    onNavigate: () -> Unit,
    onDial: () -> Unit,
    onRequestPickup: (PickupUrgency) -> Unit,
    onOpenDetail: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
        border = BorderStroke(2.dp, FarmColors.FieldGreenDark)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (group != null) GroupBadge(group)
                        if (todayTask != null) TaskStatusBadge(todayTask.status)
                    }
                    Text(
                        text = field.name,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = FarmColors.InkBlack
                    )
                    Text(
                        text = "${field.ownerName.ifBlank { "未填農友" }}  •  ${GeoUtils.formatAreaFenJia(field.areaFen)}",
                        fontSize = 18.sp,
                        color = FarmColors.NeutralGray,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "關閉卡片", modifier = Modifier.size(28.dp))
                }
            }

            if (field.notes.isNotBlank()) {
                Surface(
                    color = FarmColors.AlertRedLight,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = FarmColors.AlertRed,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = field.notes,
                            color = FarmColors.AlertRedDark,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            // 第一排超大按鈕：導航 ＋ 撥號/詳情
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FarmActionButton(
                    text = "開導航",
                    icon = Icons.Default.Navigation,
                    onClick = onNavigate,
                    modifier = Modifier.weight(1f)
                )
                if (field.ownerPhone.isNotBlank()) {
                    FarmOutlinedActionButton(
                        text = "打給農友",
                        icon = Icons.Default.Call,
                        onClick = onDial,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    FarmOutlinedActionButton(
                        text = "看詳情",
                        icon = Icons.Default.Info,
                        onClick = onOpenDetail,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun MapNoKeyFallbackView(
    fields: List<FieldPlot>,
    vehicles: List<TeamVehicle>,
    groups: Map<String, TeamGroup>,
    todayTaskByField: Map<String, ScheduleTask>,
    activePickupFieldIds: Set<String>,
    selectedFieldId: String?,
    onSelectField: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFE9F0EC))
            .padding(top = 112.dp, start = 14.dp, end = 14.dp, bottom = 90.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ApiKeyNoticeBanner()

        Text(
            text = "團隊即時車輛定位（${vehicles.size} 台已登入上線）",
            style = MaterialTheme.typography.titleMedium,
            color = FarmColors.InkBlack
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            vehicles.forEach { v ->
                val grp = v.groupId?.let { groups[it] }
                Surface(
                    color = Color.White,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(2.dp, FarmColors.parseHexOrDefault(grp?.colorHex, FarmColors.WorkingBlue))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "${grp?.let { "[${it.name}] " } ?: ""}${v.displayName}",
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp
                        )
                        Text(
                            text = String.format(Locale.US, "%.5f, %.5f", v.lat, v.lng),
                            color = FarmColors.NeutralGray,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            fields.forEach { field ->
                val task = todayTaskByField[field.id]
                val hasAlert = field.id in activePickupFieldIds
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectField(field.id) },
                    color = Color.White,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(2.dp, if (hasAlert) FarmColors.AlertRed else FarmColors.FieldGreenDark)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(field.name, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                            Text(
                                text = "${field.ownerName} • ${GeoUtils.formatAreaFenJia(field.areaFen)}",
                                fontSize = 16.sp,
                                color = FarmColors.NeutralGray
                            )
                        }
                        if (task != null) TaskStatusBadge(task.status)
                    }
                }
            }
        }
    }
}

/**
 * 繪製衛星地圖專用「高對比圓形車種徽章＋車名標籤」圖樣，
 * 與農地的水滴圖釘清楚區隔（割稻機橘圓 🌾／耕耘機綠圓 🚜／載稻車藍圓 🚛）。
 */
private fun createVehicleMarkerBitmap(
    density: Float,
    role: VehicleRole,
    label: String
): BitmapDescriptor {
    val bgColor = when (role) {
        VehicleRole.HARVESTER -> android.graphics.Color.parseColor("#EA580C")
        VehicleRole.TRACTOR -> android.graphics.Color.parseColor("#15803D")
        VehicleRole.GRAIN_TRUCK -> android.graphics.Color.parseColor("#0284C7")
        VehicleRole.NONE -> android.graphics.Color.parseColor("#64748B")
    }
    val emoji = when (role) {
        VehicleRole.HARVESTER -> "🌾"
        VehicleRole.TRACTOR -> "🚜"
        VehicleRole.GRAIN_TRUCK -> "🚛"
        VehicleRole.NONE -> "🚗"
    }
    val cleanLabel = label.trim().ifBlank { role.label }
        .let { if (it.length > 8) it.take(7) + "…" else it }

    val circleRadius = 22f * density
    val borderWidth = 3f * density
    val shadowPad = 4f * density

    val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 12f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    val pillPadH = 8f * density
    val pillPadV = 4f * density
    val textWidth = labelPaint.measureText(cleanLabel)
    val textMetrics = labelPaint.fontMetrics
    val textHeight = textMetrics.descent - textMetrics.ascent

    val pillWidth = (textWidth + pillPadH * 2f).coerceAtLeast(circleRadius * 2f)
    val pillHeight = textHeight + pillPadV * 2f
    val gap = 4f * density

    val totalWidth = (maxOf(circleRadius * 2f + borderWidth * 2f, pillWidth) + shadowPad * 2f).toInt().coerceAtLeast(1)
    val totalHeight = (circleRadius * 2f + borderWidth * 2f + gap + pillHeight + shadowPad * 2f).toInt().coerceAtLeast(1)

    val bitmap = Bitmap.createBitmap(totalWidth, totalHeight, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = totalWidth / 2f
    val cy = shadowPad + borderWidth + circleRadius

    // 1. 圓形徽章底色與陰影
    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(95, 0, 0, 0)
    }
    canvas.drawCircle(cx, cy + 2f * density, circleRadius + borderWidth, shadowPaint)

    val whiteRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
    }
    canvas.drawCircle(cx, cy, circleRadius + borderWidth, whiteRingPaint)

    val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = bgColor
    }
    canvas.drawCircle(cx, cy, circleRadius, circlePaint)

    // 2. 車種 Emoji 置中繪製
    val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 22f * density
        textAlign = Paint.Align.CENTER
    }
    val em = emojiPaint.fontMetrics
    val emojiBaseline = cy - (em.ascent + em.descent) / 2f
    canvas.drawText(emoji, cx, emojiBaseline, emojiPaint)

    // 3. 底部高對比深色車名膠囊標籤
    val pillTop = cy + circleRadius + borderWidth + gap
    val pillRect = RectF(
        cx - pillWidth / 2f,
        pillTop,
        cx + pillWidth / 2f,
        pillTop + pillHeight
    )
    val cornerRadius = pillHeight / 2f
    val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(235, 17, 24, 39)
    }
    val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillBgPaint)
    canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillStrokePaint)

    val labelBaseline = pillRect.centerY() - (textMetrics.ascent + textMetrics.descent) / 2f
    canvas.drawText(cleanLabel, cx, labelBaseline, labelPaint)

    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

/**
 * 繪製今日排程農地「大字編號圓牌（1、2、3…／完工 ✓）」，在衛星圖上一眼看清作業順序。
 */
private fun createSequenceMarkerBitmap(
    density: Float,
    text: String,
    bgColor: Int
): BitmapDescriptor {
    val radius = 17f * density
    val border = 3f * density
    val shadowPad = 3f * density
    val size = ((radius + border + shadowPad) * 2f).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f
    val cy = size / 2f

    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(95, 0, 0, 0)
    }
    canvas.drawCircle(cx, cy + 1.5f * density, radius + border, shadowPaint)

    val whiteRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    canvas.drawCircle(cx, cy, radius + border, whiteRing)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }
    canvas.drawCircle(cx, cy, radius, fillPaint)

    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = (if (text.length >= 2) 15f else 18f) * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    val fm = textPaint.fontMetrics
    val baseline = cy - (fm.ascent + fm.descent) / 2f
    canvas.drawText(text, cx, baseline, textPaint)

    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

/**
 * 繪製指向正北（0°）的路線方向箭頭，配合 Marker(flat=true, rotation=bearing) 標示行進方向。
 */
private fun createRouteArrowBitmap(
    density: Float,
    fillColor: Int
): BitmapDescriptor {
    val size = (26f * density).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size / 2f
    val cy = size / 2f
    val halfW = 8.5f * density
    val tipY = cy - 9.5f * density
    val baseY = cy + 7.5f * density
    val notchY = cy + 3.0f * density

    val path = Path().apply {
        moveTo(cx, tipY)
        lineTo(cx + halfW, baseY)
        lineTo(cx, notchY)
        lineTo(cx - halfW, baseY)
        close()
    }

    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        strokeJoin = Paint.Join.ROUND
    }
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillColor
        style = Paint.Style.FILL
    }
    canvas.drawPath(path, strokePaint)
    canvas.drawPath(path, fillPaint)
    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

private fun computeBearingDegrees(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Float {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val dLambda = Math.toRadians(lng2 - lng1)
    val y = kotlin.math.sin(dLambda) * kotlin.math.cos(phi2)
    val x = kotlin.math.cos(phi1) * kotlin.math.sin(phi2) -
        kotlin.math.sin(phi1) * kotlin.math.cos(phi2) * kotlin.math.cos(dLambda)
    val deg = Math.toDegrees(kotlin.math.atan2(y, x))
    return ((deg + 360.0) % 360.0).toFloat()
}
