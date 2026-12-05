package com.farmnav.app.ui.schedule

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.farmnav.app.data.model.FieldPlot
import com.farmnav.app.data.model.PickupUrgency
import com.farmnav.app.data.model.ScheduleItemWithField
import com.farmnav.app.data.model.TaskStatus
import com.farmnav.app.data.model.TeamGroup
import com.farmnav.app.data.model.WorkType
import com.farmnav.app.domain.GeoUtils
import com.farmnav.app.location.ExternalIntents
import com.farmnav.app.ui.FarmNavViewModel
import com.farmnav.app.ui.FarmUiState
import com.farmnav.app.ui.components.FarmActionButton
import com.farmnav.app.ui.components.FarmOutlinedActionButton
import com.farmnav.app.ui.components.GroupBadge
import com.farmnav.app.ui.components.PickupStatusBadge
import com.farmnav.app.ui.components.SingleLineButtonText
import com.farmnav.app.ui.components.TaskStatusBadge
import com.farmnav.app.ui.theme.FarmColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale

@Composable
fun ScheduleScreen(
    uiState: FarmUiState,
    onShiftDate: (Long) -> Unit,
    onSelectToday: () -> Unit,
    onFilterWorkType: (WorkType?) -> Unit,
    onFilterGroup: (String?) -> Unit,
    onSortByDistance: (startFromFirstItem: Boolean, preferSameOwner: Boolean) -> Unit,
    onMoveTask: (Int, Int) -> Unit,
    onUpdateTaskStatus: (String, TaskStatus) -> Unit,
    onDeleteTask: (String) -> Unit,
    onRequestPickup: (taskId: String, fieldId: String, urgency: PickupUrgency) -> Unit,
    onAddTasks: (fieldIds: List<String>, cropSeason: String, workType: WorkType, groupId: String?) -> Unit,
    onOpenFieldDetail: (String) -> Unit,
    onAnnounceSpeech: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAddDialog by remember { mutableStateOf(false) }
    var showRouteOptDialog by remember { mutableStateOf(false) }
    // 一般使用者使用 Uber 式「一次一張工作卡」（全部完工時可切去看完工紀錄）；管控者固定顯示簡潔「排程清單」
    var isSingleCardMode by remember(uiState.isMaintainer) { mutableStateOf(!uiState.isMaintainer) }
    var focusedTaskId by remember(uiState.selectedDate) { mutableStateOf<String?>(null) }
    var confirmCompleteItem by remember { mutableStateOf<ScheduleItemWithField?>(null) }
    var stampingTaskId by remember { mutableStateOf<String?>(null) }
    var showSwitchTaskDialog by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            // 頂部固定大字日期與所屬群組標題列（其餘控制列與篩選併入下方可捲動區，大幅釋放卡片可視空間）
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, FarmColors.FieldGreenDark),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = { onShiftDate(-1) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                            contentDescription = "前一天",
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectToday() }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            uiState.myGroup?.let { GroupBadge(it) }
                            SingleLineButtonText(
                                text = "${uiState.selectedDate}（${dayOfWeekZh(uiState.selectedDate.dayOfWeek)}）",
                                fontSize = 18.sp,
                                color = FarmColors.InkBlack
                            )
                        }
                        SingleLineButtonText(
                            text = if (uiState.isMaintainer) {
                                "今日排程共 ${uiState.scheduleItems.size} 塊田"
                            } else {
                                "本組今天共 ${uiState.scheduleItems.size} 塊田"
                            },
                            fontSize = 14.sp,
                            color = FarmColors.FieldGreenDark
                        )
                    }
                    IconButton(onClick = { onShiftDate(1) }) {
                        Icon(
                            Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "後一天",
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            if (uiState.scheduleItems.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (uiState.isMaintainer) {
                        MaintainerScheduleControls(
                            uiState = uiState,
                            onFilterGroup = onFilterGroup,
                            onFilterWorkType = onFilterWorkType,
                            onSortByDistance = { showRouteOptDialog = true }
                        )
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        color = Color.White,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.5.dp, Color(0xFFD1D5DB))
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "這一天沒有排定工作",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (uiState.isMaintainer) {
                                    "點擊右下角「加入農地」指派各組今日田地。"
                                } else {
                                    "目前本組今天尚無排程，或請點左右箭頭切換日期。"
                                },
                                color = FarmColors.NeutralGray,
                                fontSize = 17.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(88.dp))
                }
            } else if (isSingleCardMode) {
                val incompleteItems = uiState.scheduleItems.filter { it.task.status != TaskStatus.COMPLETED }
                val completedItems = uiState.scheduleItems.filter { it.task.status == TaskStatus.COMPLETED }
                val completedCount = completedItems.size
                val totalCount = uiState.scheduleItems.size
                val completedAreaFen = completedItems.sumOf { it.field.areaFen }
                val remainingAreaFen = incompleteItems.sumOf { it.field.areaFen }

                // 若正在蓋章動畫中，先穩住顯示剛完工的那張卡（避免還沒播完就瞬間跳掉）
                val activeItem = stampingTaskId?.let { sid -> uiState.scheduleItems.firstOrNull { it.task.id == sid } }
                    ?: incompleteItems.firstOrNull { it.task.id == focusedTaskId }
                    ?: incompleteItems.firstOrNull { it.task.status == TaskStatus.IN_PROGRESS }
                    ?: incompleteItems.firstOrNull()

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (uiState.isMaintainer) {
                        MaintainerScheduleControls(
                            uiState = uiState,
                            onFilterGroup = onFilterGroup,
                            onFilterWorkType = onFilterWorkType,
                            onSortByDistance = { showRouteOptDialog = true }
                        )
                    }
                    // 頂部進度列：第幾塊 ＋ 平滑進度條 ＋ 已完成／未完成面積（分）
                    DailyProgressSummaryCard(
                        completedCount = completedCount,
                        totalCount = totalCount,
                        remainingCount = incompleteItems.size,
                        completedAreaFen = completedAreaFen,
                        remainingAreaFen = remainingAreaFen
                    )

                // 舊卡片往左滑出、下一塊新卡片從右邊滑入的平滑轉場動畫
                AnimatedContent(
                    targetState = activeItem?.task?.id ?: "__ALL_DONE__",
                    transitionSpec = {
                        (slideInHorizontally(animationSpec = tween(420)) { fullWidth -> fullWidth } + fadeIn(tween(300)))
                            .togetherWith(
                                slideOutHorizontally(animationSpec = tween(380)) { fullWidth -> -fullWidth } + fadeOut(tween(240))
                            )
                    },
                    label = "SingleJobCardSlideTransition"
                ) { targetTaskId ->
                    val cardItem = if (targetTaskId == "__ALL_DONE__") {
                        null
                    } else {
                        uiState.scheduleItems.firstOrNull { it.task.id == targetTaskId }
                    }

                    if (cardItem == null) {
                        // 今日全部完工慶祝卡片
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = FarmColors.FieldGreenLight,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(2.dp, FarmColors.FieldGreenDark)
                        ) {
                            Column(
                                modifier = Modifier.padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = "🎉 今日工作全部完成！",
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = FarmColors.FieldGreenDark
                                )
                                Text(
                                    text = "今天共完成 $totalCount 塊農地（合計 ${String.format(Locale.TAIWAN, "%.1f", completedAreaFen)} 分），辛苦了！",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = FarmColors.InkBlack
                                )
                                OutlinedButton(onClick = { isSingleCardMode = false }) {
                                    Text("查看今日完工紀錄", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else {
                        val isStamping = stampingTaskId == cardItem.task.id
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SingleFocusJobCard(
                                item = cardItem,
                                showCompletedStamp = isStamping,
                                onOpenDetail = { onOpenFieldDetail(cardItem.field.id) },
                                onNavigate = {
                                    ExternalIntents.openGoogleMapsNavigation(
                                        context,
                                        cardItem.field.entryLat,
                                        cardItem.field.entryLng,
                                        cardItem.field.name
                                    )
                                },
                                onStartWork = { onUpdateTaskStatus(cardItem.task.id, TaskStatus.IN_PROGRESS) },
                                onRequestComplete = {
                                    if (!isStamping) confirmCompleteItem = cardItem
                                },
                                onRequestPickup = { urgency ->
                                    onRequestPickup(cardItem.task.id, cardItem.field.id, urgency)
                                }
                            )

                            // 卡片最下方低調的「先跳過／換別塊田」按鈕（平常不干擾超大操作鈕）
                            if (incompleteItems.size > 1 && !isStamping) {
                                OutlinedButton(
                                    onClick = { showSwitchTaskDialog = true },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "先跳過這塊／換別塊田（還有 ${incompleteItems.size - 1} 塊）",
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
            }

            // 完工防誤按確認視窗 → 綠色大勾勾蓋章（0.6 秒）→ 左滑換下一塊＋中文語音播報
            confirmCompleteItem?.let { finishing ->
                val nextItem = incompleteItems.firstOrNull { it.task.id != finishing.task.id }
                AlertDialog(
                    onDismissRequest = { confirmCompleteItem = null },
                    title = {
                        Text(
                            text = "確定「${finishing.field.name}」已完工？",
                            fontSize = 21.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    },
                    text = {
                        Text(
                            text = if (nextItem != null) {
                                "確認後會自動切換到下一塊田：\n👉 ${nextItem.field.name}（${nextItem.field.ownerName.ifBlank { "未填農友" }} • ${String.format(Locale.TAIWAN, "%.1f", nextItem.field.areaFen)} 分）"
                            } else {
                                "這是今天最後一塊田，確認後今日工作就全部完工囉！"
                            },
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                confirmCompleteItem = null
                                scope.launch {
                                    stampingTaskId = finishing.task.id
                                    val speech = if (nextItem != null) {
                                        "${finishing.field.name}已完工！下一塊田是，${nextItem.field.name}，地主${nextItem.field.ownerName}。"
                                    } else {
                                        "${finishing.field.name}已完工！太棒了，今天排定的農地全部完成了！"
                                    }
                                    onAnnounceSpeech(speech)
                                    delay(2_000L)
                                    onUpdateTaskStatus(finishing.task.id, TaskStatus.COMPLETED)
                                    focusedTaskId = nextItem?.task?.id
                                    stampingTaskId = null
                                }
                            }
                        ) {
                            Text("✓ 確定完工", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = FarmColors.FieldGreenDark)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmCompleteItem = null }) {
                            Text("取消", fontSize = 17.sp)
                        }
                    }
                )
            }

            // 跳過／換別塊田選擇視窗
            if (showSwitchTaskDialog) {
                val otherItems = incompleteItems.filter { it.task.id != activeItem?.task?.id }
                AlertDialog(
                    onDismissRequest = { showSwitchTaskDialog = false },
                    title = { Text("切換到其他待做農地", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("點選要馬上切換過去的農地：", fontSize = 15.sp, color = FarmColors.NeutralGray)
                            otherItems.forEach { candidate ->
                                Surface(
                                    color = FarmColors.FieldGreenLight,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            focusedTaskId = candidate.task.id
                                            showSwitchTaskDialog = false
                                            onAnnounceSpeech("已切換到，${candidate.field.name}")
                                        }
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Text(
                                            text = candidate.field.name,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = FarmColors.InkBlack
                                        )
                                        Text(
                                            text = "${candidate.field.ownerName.ifBlank { "未填農友" }} • ${String.format(Locale.TAIWAN, "%.1f", candidate.field.areaFen)} 分 • ${GeoUtils.formatDistance(candidate.distanceKm)}",
                                            fontSize = 15.sp,
                                            color = FarmColors.FieldGreenDark,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showSwitchTaskDialog = false }) {
                            Text("取消", fontSize = 16.sp)
                        }
                    }
                )
            }
            } else {
                val completedItems = uiState.scheduleItems.filter { it.task.status == TaskStatus.COMPLETED }
                val incompleteItems = uiState.scheduleItems.filter { it.task.status != TaskStatus.COMPLETED }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 100.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (uiState.isMaintainer) {
                        item(key = "maintainer_controls") {
                            MaintainerScheduleControls(
                                uiState = uiState,
                                onFilterGroup = onFilterGroup,
                                onFilterWorkType = onFilterWorkType,
                                onSortByDistance = { showRouteOptDialog = true }
                            )
                        }
                    }
                    item(key = "progress_summary") {
                        DailyProgressSummaryCard(
                            completedCount = completedItems.size,
                            totalCount = uiState.scheduleItems.size,
                            remainingCount = incompleteItems.size,
                            completedAreaFen = completedItems.sumOf { it.field.areaFen },
                            remainingAreaFen = incompleteItems.sumOf { it.field.areaFen }
                        )
                    }
                    itemsIndexed(uiState.scheduleItems, key = { _, item -> item.task.id }) { index, item ->
                        ScheduleTaskCard(
                            index = index,
                            totalCount = uiState.scheduleItems.size,
                            isMaintainer = uiState.isMaintainer,
                            item = item,
                            onOpenDetail = { onOpenFieldDetail(item.field.id) },
                            onMoveUp = { onMoveTask(index, index - 1) },
                            onMoveDown = { onMoveTask(index, index + 1) },
                            onNavigate = {
                                ExternalIntents.openGoogleMapsNavigation(
                                    context,
                                    item.field.entryLat,
                                    item.field.entryLng,
                                    item.field.name
                                )
                            },
                            onChangeStatus = { newStatus -> onUpdateTaskStatus(item.task.id, newStatus) },
                            onRequestPickup = { urgency -> onRequestPickup(item.task.id, item.field.id, urgency) },
                            onDelete = { onDeleteTask(item.task.id) }
                        )
                    }
                }
            }
        }

        // 維護者右下角浮動「加入農地」按鈕，不佔用上方卡片閱讀與滑動高度
        if (uiState.isMaintainer) {
            ExtendedFloatingActionButton(
                onClick = { showAddDialog = true },
                containerColor = FarmColors.FieldGreenDark,
                contentColor = Color.White,
                icon = { Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(24.dp)) },
                text = { Text("加入農地", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            )
        }
    }

    if (showRouteOptDialog) {
        var startFromFirst by remember { mutableStateOf(true) }
        var preferSameOwner by remember { mutableStateOf(true) }
        val firstFieldName = uiState.scheduleItems
            .firstOrNull { it.task.status != TaskStatus.COMPLETED }
            ?.field?.name

        AlertDialog(
            onDismissRequest = { showRouteOptDialog = false },
            title = { Text("一鍵排最短路線", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "系統會自動用「連鎖最近點＋解交叉」算出整天移動公里數最短的順序（已完工農地不動）。",
                        fontSize = 14.sp,
                        color = FarmColors.NeutralGray
                    )
                    Text("出發起點：", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                    Surface(
                        color = if (startFromFirst) FarmColors.FieldGreenLight else Color(0xFFF8FAFC),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            if (startFromFirst) 2.dp else 1.dp,
                            if (startFromFirst) FarmColors.FieldGreenDark else Color(0xFFCBD5E1)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { startFromFirst = true }
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "🚩 從目前第 1 塊田出發（推薦）",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp,
                                color = FarmColors.InkBlack
                            )
                            Text(
                                text = if (firstFieldName != null) "固定「$firstFieldName」為首站，其餘順路串接" else "固定首站，其餘順路串接",
                                fontSize = 13.sp,
                                color = FarmColors.NeutralGray
                            )
                        }
                    }
                    Surface(
                        color = if (!startFromFirst) FarmColors.FieldGreenLight else Color(0xFFF8FAFC),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            if (!startFromFirst) 2.dp else 1.dp,
                            if (!startFromFirst) FarmColors.FieldGreenDark else Color(0xFFCBD5E1)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { startFromFirst = false }
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "📍 從我目前位置出發",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 15.sp,
                                color = FarmColors.InkBlack
                            )
                            Text(
                                text = "以手機目前 GPS 當起點，從最近那塊一路排下去",
                                fontSize = 13.sp,
                                color = FarmColors.NeutralGray
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { preferSameOwner = !preferSameOwner }
                    ) {
                        Checkbox(checked = preferSameOwner, onCheckedChange = { preferSameOwner = it })
                        Text("優先把同地主的鄰近農地連在一起", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRouteOptDialog = false
                        onSortByDistance(startFromFirst, preferSameOwner)
                    }
                ) {
                    Text("開始排最短路線", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = FarmColors.FieldGreenDark)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRouteOptDialog = false }) {
                    Text("取消", fontSize = 15.sp)
                }
            }
        )
    }

    if (showAddDialog) {
        BatchAddScheduleDialog(
            fields = uiState.fields,
            groups = uiState.groups,
            defaultGroupId = uiState.groupFilterId ?: uiState.myGroupId ?: uiState.groups.firstOrNull()?.id,
            date = uiState.selectedDate,
            onDismiss = { showAddDialog = false },
            onConfirm = { ids, season, workType, gid ->
                showAddDialog = false
                onAddTasks(ids, season, workType, gid)
            }
        )
    }
}

@Composable
private fun MaintainerScheduleControls(
    uiState: FarmUiState,
    onFilterGroup: (String?) -> Unit,
    onFilterWorkType: (WorkType?) -> Unit,
    onSortByDistance: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = uiState.groupFilterId == null,
                onClick = { onFilterGroup(null) },
                label = { Text("全部組別", fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
            )
            uiState.groups.forEach { g ->
                FilterChip(
                    selected = uiState.groupFilterId == g.id,
                    onClick = { onFilterGroup(g.id) },
                    label = { Text(g.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
                )
            }
            OutlinedButton(
                onClick = onSortByDistance,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.5.dp, FarmColors.FieldGreenDark),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.NearMe, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("最短路線", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = uiState.workTypeFilter == null,
                onClick = { onFilterWorkType(null) },
                label = { Text("全部作業", fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
            )
            WorkType.entries.forEach { wt ->
                FilterChip(
                    selected = uiState.workTypeFilter == wt,
                    onClick = { onFilterWorkType(wt) },
                    label = { Text(wt.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
                )
            }
        }
    }
}

@Composable
private fun DailyProgressSummaryCard(
    completedCount: Int,
    totalCount: Int,
    remainingCount: Int,
    completedAreaFen: Double,
    remainingAreaFen: Double
) {
    val targetProgress = if (totalCount == 0) 0f else completedCount.toFloat() / totalCount.toFloat()
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(durationMillis = 550),
        label = "DailyProgressBar"
    )

    Surface(
        color = Color.White,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.5.dp, Color(0xFFD1D5DB)),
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
                SingleLineButtonText(
                    text = if (remainingCount > 0) {
                        "目前第 ${completedCount + 1} / $totalCount 塊"
                    } else {
                        "全部 $totalCount 塊皆已完工"
                    },
                    fontSize = 16.sp,
                    color = FarmColors.FieldGreenDark
                )
                SingleLineButtonText(
                    text = if (remainingCount > 0) "還剩 $remainingCount 塊" else "🎉 收工！",
                    fontSize = 15.sp,
                    color = FarmColors.InkBlack
                )
            }

            LinearProgressIndicator(
                progress = { animatedProgress },
                color = FarmColors.FieldGreen,
                trackColor = FarmColors.FieldGreenLight,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(6.dp))
            )

            // 單行並排顯示：已完成（分）｜ 未完成（分），自動微縮不換行
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = FarmColors.FieldGreenLight,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    SingleLineButtonText(
                        text = "✅ 已完成 ${String.format(Locale.TAIWAN, "%.1f", completedAreaFen)} 分",
                        fontSize = 15.sp,
                        color = FarmColors.FieldGreenDark,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                    )
                }
                Surface(
                    color = FarmColors.HarvestAmberLight,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    SingleLineButtonText(
                        text = "⏳ 未完成 ${String.format(Locale.TAIWAN, "%.1f", remainingAreaFen)} 分",
                        fontSize = 15.sp,
                        color = Color(0xFF92400E),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SingleFocusJobCard(
    item: ScheduleItemWithField,
    showCompletedStamp: Boolean = false,
    onOpenDetail: () -> Unit,
    onNavigate: () -> Unit,
    onStartWork: () -> Unit,
    onRequestComplete: () -> Unit,
    onRequestPickup: (PickupUrgency) -> Unit
) {
    val groupColor = FarmColors.parseHexOrDefault(item.group?.colorHex, FarmColors.FieldGreenDark)
    val borderColor = groupColor

    Box(modifier = Modifier.fillMaxWidth()) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(3.dp, borderColor),
            elevation = CardDefaults.cardElevation(defaultElevation = 5.dp)
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item.group?.let { GroupBadge(it) }
                TaskStatusBadge(item.task.status)
                Spacer(Modifier.weight(1f))
                Text(
                    text = GeoUtils.formatDistance(item.distanceKm),
                    fontWeight = FontWeight.ExtraBold,
                    color = FarmColors.WorkingBlue,
                    fontSize = 20.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenDetail),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.field.name,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = FarmColors.InkBlack
                )
                Text(
                    text = "農友：${item.field.ownerName.ifBlank { "未填寫" }}  •  ${GeoUtils.formatAreaFenOnly(item.field.areaFen)}",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = FarmColors.NeutralGray
                )
                Text(
                    text = "作業項目：${item.task.workType.label}（點此看農地照片與詳情）",
                    fontSize = 15.sp,
                    color = FarmColors.FieldGreenDark,
                    fontWeight = FontWeight.Bold
                )
            }

            if (item.field.notes.isNotBlank()) {
                Surface(
                    color = FarmColors.AlertRedLight,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = FarmColors.AlertRed,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = item.field.notes,
                            color = FarmColors.AlertRedDark,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            // 第一顆超大主動作按鈕：Google Maps 導航
            FarmOutlinedActionButton(
                text = "開啟 Google 導航到這塊田",
                icon = Icons.Default.Navigation,
                onClick = onNavigate,
                modifier = Modifier.fillMaxWidth()
            )

            // 第二顆超大主動作按鈕：直接顯示完工打卡（開始作業已改由到達農地 120 公尺內滿 3 分鐘自動切換）
            FarmActionButton(
                text = "完工打卡（跳下一塊）",
                icon = Icons.Default.CheckCircle,
                containerColor = FarmColors.FieldGreenDark,
                onClick = onRequestComplete,
                modifier = Modifier.fillMaxWidth()
            )
        }
        }

        // 綠色「✓ 已完工」大勾勾蓋章覆蓋動畫（蓋章後再左滑切換至下一塊田）
        AnimatedVisibility(
            visible = showCompletedStamp,
            enter = scaleIn(
                initialScale = 1.55f,
                animationSpec = spring(dampingRatio = 0.55f, stiffness = 420f)
            ) + fadeIn(tween(150)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.matchParentSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xDE15803D)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "已完工",
                        tint = Color.White,
                        modifier = Modifier.size(88.dp)
                    )
                    Text(
                        text = "✓ 已完工！",
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White
                    )
                    Text(
                        text = "正在切換下一塊田...",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFFEF08A)
                    )
                }
            }
        }
    }
}

@Composable
private fun ScheduleTaskCard(
    index: Int,
    totalCount: Int,
    isMaintainer: Boolean,
    item: ScheduleItemWithField,
    onOpenDetail: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onNavigate: () -> Unit,
    onChangeStatus: (TaskStatus) -> Unit,
    onRequestPickup: (PickupUrgency) -> Unit,
    onDelete: () -> Unit
) {
    val groupColor = FarmColors.parseHexOrDefault(item.group?.colorHex, FarmColors.FieldGreenDark)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(2.dp, groupColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f).clickable(onClick = onOpenDetail)
                ) {
                    Surface(
                        color = groupColor,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "#${index + 1}",
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 20.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                        )
                    }
                    Column {
                        Text(
                            text = item.field.name,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = FarmColors.InkBlack,
                            maxLines = 2
                        )
                        SingleLineButtonText(
                            text = "${item.field.ownerName.ifBlank { "未填農友" }}  •  ${GeoUtils.formatAreaFenOnly(item.field.areaFen)}",
                            fontSize = 16.sp,
                            color = FarmColors.NeutralGray,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (isMaintainer) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onMoveUp, enabled = index > 0, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = "上移順序")
                        }
                        IconButton(onClick = onMoveDown, enabled = index < totalCount - 1, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.ArrowDownward, contentDescription = "下移順序")
                        }
                        IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "移除排程", tint = FarmColors.NeutralGray)
                        }
                    }
                }
            }

            // 群組、狀態與距離列（大字）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item.group?.let { GroupBadge(it) }
                TaskStatusBadge(item.task.status)
                Spacer(Modifier.weight(1f))
                Text(
                    text = GeoUtils.formatDistance(item.distanceKm),
                    fontWeight = FontWeight.ExtraBold,
                    color = FarmColors.WorkingBlue,
                    fontSize = 18.sp,
                    maxLines = 1,
                    softWrap = false
                )
            }

            if (item.field.notes.isNotBlank()) {
                Surface(
                    color = FarmColors.AlertRedLight,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = FarmColors.AlertRed, modifier = Modifier.size(22.dp))
                        Text(
                            text = item.field.notes,
                            color = FarmColors.AlertRedDark,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 僅非管控者顯示操作按鈕；管控者清單卡片保持精簡，專注於排程檢視、排序與管理
            if (!isMaintainer) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    when (item.task.status) {
                        TaskStatus.PENDING -> {
                            FarmActionButton(
                                text = "開始作業",
                                icon = Icons.Default.PlayArrow,
                                containerColor = FarmColors.WorkingBlue,
                                onClick = { onChangeStatus(TaskStatus.IN_PROGRESS) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        TaskStatus.IN_PROGRESS -> {
                            FarmActionButton(
                                text = "完工打卡",
                                icon = Icons.Default.CheckCircle,
                                containerColor = FarmColors.FieldGreen,
                                onClick = { onChangeStatus(TaskStatus.COMPLETED) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        TaskStatus.COMPLETED -> {
                            FarmOutlinedActionButton(
                                text = "復原待做",
                                icon = Icons.Default.Replay,
                                onClick = { onChangeStatus(TaskStatus.PENDING) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    FarmOutlinedActionButton(
                        text = "開導航",
                        icon = Icons.Default.Navigation,
                        onClick = onNavigate,
                        modifier = Modifier.weight(0.9f)
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchAddScheduleDialog(
    fields: List<FieldPlot>,
    groups: List<TeamGroup>,
    defaultGroupId: String?,
    date: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (List<String>, String, WorkType, String?) -> Unit
) {
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var workType by remember { mutableStateOf(WorkType.HARVEST) }
    var selectedGroupId by remember { mutableStateOf(defaultGroupId) }
    var cropSeason by remember { mutableStateOf(FarmNavViewModel.defaultCropSeason(date)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("加入農地至 $date 排程", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = cropSeason,
                    onValueChange = { cropSeason = it },
                    label = { Text("期作標籤") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("指派作業群組：", fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    groups.forEach { g ->
                        FilterChip(
                            selected = selectedGroupId == g.id,
                            onClick = { selectedGroupId = g.id },
                            label = { Text(g.name) }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WorkType.entries.forEach { wt ->
                        FilterChip(
                            selected = workType == wt,
                            onClick = { workType = wt },
                            label = { Text(wt.label) }
                        )
                    }
                }

                Text("勾選要加入的農地（可依地主一鍵全選）：", fontWeight = FontWeight.Bold)
                if (fields.isEmpty()) {
                    Text("目前尚未建立任何農地資料。", color = FarmColors.NeutralGray)
                } else {
                    val groupedByOwner = remember(fields) {
                        fields.groupBy { it.ownerName.trim().ifBlank { "未歸類地主" } }
                            .entries
                            .sortedWith(
                                compareBy<Map.Entry<String, List<FieldPlot>>> { it.key == "未歸類地主" }
                                    .thenByDescending { it.value.size }
                                    .thenBy { it.key }
                            )
                    }
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        groupedByOwner.forEach { (ownerLabel, ownerFields) ->
                            val ownerIds = ownerFields.map { it.id }.toSet()
                            val allSelected = ownerIds.isNotEmpty() && ownerIds.all { it in selectedIds }
                            val totalFen = ownerFields.sumOf { it.areaFen }

                            item(key = "owner-header-$ownerLabel") {
                                Surface(
                                    color = FarmColors.FieldGreenLight,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "👤 $ownerLabel（${ownerFields.size} 塊）",
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 15.sp,
                                                color = FarmColors.FieldGreenDark
                                            )
                                            Text(
                                                text = "合計 ${GeoUtils.formatAreaFenOnly(totalFen)}",
                                                fontSize = 13.sp,
                                                color = FarmColors.NeutralGray
                                            )
                                        }
                                        TextButton(
                                            onClick = {
                                                selectedIds = if (allSelected) {
                                                    selectedIds - ownerIds
                                                } else {
                                                    selectedIds + ownerIds
                                                }
                                            }
                                        ) {
                                            Text(
                                                text = if (allSelected) "取消全選" else "全選",
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 14.sp,
                                                color = FarmColors.FieldGreenDark
                                            )
                                        }
                                    }
                                }
                            }

                            items(ownerFields, key = { it.id }) { field ->
                                val checked = field.id in selectedIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedIds = if (checked) selectedIds - field.id else selectedIds + field.id
                                        }
                                        .padding(start = 6.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked ->
                                            selectedIds = if (isChecked) selectedIds + field.id else selectedIds - field.id
                                        }
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Column {
                                        Text(field.name, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                        Text(
                                            text = GeoUtils.formatAreaFenOnly(field.areaFen),
                                            fontSize = 13.sp,
                                            color = FarmColors.NeutralGray
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selectedIds.isNotEmpty(),
                onClick = { onConfirm(selectedIds.toList(), cropSeason.trim(), workType, selectedGroupId) }
            ) {
                Text("加入（${selectedIds.size}）", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", fontSize = 16.sp) }
        }
    )
}

private fun dayOfWeekZh(dow: DayOfWeek): String = when (dow) {
    DayOfWeek.MONDAY -> "週一"
    DayOfWeek.TUESDAY -> "週二"
    DayOfWeek.WEDNESDAY -> "週三"
    DayOfWeek.THURSDAY -> "週四"
    DayOfWeek.FRIDAY -> "週五"
    DayOfWeek.SATURDAY -> "週六"
    DayOfWeek.SUNDAY -> "週日"
}
