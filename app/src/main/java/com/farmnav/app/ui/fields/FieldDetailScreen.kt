package com.farmnav.app.ui.fields

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.farmnav.app.data.model.ScheduleTask
import com.farmnav.app.data.model.WorkType
import com.farmnav.app.domain.GeoUtils
import com.farmnav.app.location.ExternalIntents
import com.farmnav.app.ui.FarmNavViewModel
import com.farmnav.app.ui.components.FarmActionButton
import com.farmnav.app.ui.components.FarmOutlinedActionButton
import com.farmnav.app.ui.components.FieldPhotoThumbnail
import com.farmnav.app.ui.components.TaskStatusBadge
import com.farmnav.app.ui.components.rememberResolvedPhotoModel
import com.farmnav.app.ui.theme.FarmColors
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FieldDetailScreen(
    fieldId: String,
    isMaintainer: Boolean,
    viewModel: FarmNavViewModel,
    onBack: () -> Unit,
    onEdit: (String) -> Unit
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val field by viewModel.observeFieldById(fieldId).collectAsStateWithLifecycle(initialValue = null)
    val history by viewModel.observeFieldHistory(fieldId).collectAsStateWithLifecycle(initialValue = emptyList())

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showAddScheduleDialog by remember { mutableStateOf(false) }
    var previewPhotoPath by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(field?.name ?: "農地詳情", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (field != null && isMaintainer) {
                        IconButton(onClick = { onEdit(fieldId) }) {
                            Icon(Icons.Default.Edit, contentDescription = "編輯農地")
                        }
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "刪除農地", tint = FarmColors.AlertRed)
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        val currentField = field
        if (currentField == null) {
            Column(
                modifier = Modifier.fillMaxSize().padding(innerPadding).padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("找不到此農地資料")
            }
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 基本資料卡片
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(1.dp, Color(0xFFD1D5DB))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = currentField.name,
                        style = MaterialTheme.typography.headlineSmall,
                        color = FarmColors.InkBlack
                    )
                    Text(
                        text = "農友／地主：${currentField.ownerName.ifBlank { "未填寫" }}",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = "聯絡電話：${currentField.ownerPhone.ifBlank { "未填寫" }}",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = "農地面積：${GeoUtils.formatAreaFenJia(currentField.areaFen)}" +
                            if (currentField.isAreaAutoCalculated) "（外框自動估算）" else "",
                        style = MaterialTheme.typography.bodyLarge,
                        color = FarmColors.FieldGreenDark,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "出入口座標：%.6f, %.6f（外框頂點：%d 點）",
                            currentField.entryLat,
                            currentField.entryLng,
                            currentField.polygon.size
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = FarmColors.NeutralGray
                    )

                    if (currentField.notes.isNotBlank()) {
                        Surface(
                            color = FarmColors.AlertRedLight,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = FarmColors.AlertRed)
                                Text(
                                    text = currentField.notes,
                                    color = FarmColors.AlertRedDark,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }

            // 大按鈕快速操作列
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FarmActionButton(
                    text = "Google Maps 導航",
                    icon = Icons.Default.Navigation,
                    onClick = {
                        ExternalIntents.openGoogleMapsNavigation(
                            context,
                            currentField.entryLat,
                            currentField.entryLng,
                            currentField.name
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
                FarmOutlinedActionButton(
                    text = "撥號",
                    icon = Icons.Default.Call,
                    onClick = { ExternalIntents.dialPhone(context, currentField.ownerPhone) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isMaintainer) {
                    FarmActionButton(
                        text = "加入今日排程",
                        icon = Icons.Default.EventAvailable,
                        containerColor = FarmColors.WorkingBlue,
                        onClick = { showAddScheduleDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                }
                FarmActionButton(
                    text = "呼叫載穀",
                    icon = Icons.Default.LocalShipping,
                    containerColor = FarmColors.AlertRed,
                    onClick = {
                        viewModel.requestGrainPickup(
                            taskId = null,
                            fieldId = currentField.id,
                            note = "現場需要運穀車前來接穀"
                        )
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            // 現場照片區
            Text("現場照片紀錄（${currentField.photoUris.size} 張）", style = MaterialTheme.typography.titleMedium)
            if (currentField.photoUris.isEmpty()) {
                Text(
                    text = "尚未拍攝出入口或田況照片，點右上角編輯圖示即可補拍。",
                    color = FarmColors.NeutralGray,
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    currentField.photoUris.forEach { path ->
                        FieldPhotoThumbnail(
                            photoPath = path,
                            serverBaseUrl = uiState.syncStatus.serverUrl,
                            onClick = { previewPhotoPath = path }
                        )
                    }
                }
            }

            // 歷史期作作業紀錄
            Text("歷史作業與排程紀錄（${history.size} 筆）", style = MaterialTheme.typography.titleMedium)
            if (history.isEmpty()) {
                Text(
                    text = "此農地尚無作業歷史紀錄。",
                    color = FarmColors.NeutralGray,
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    history.forEach { task ->
                        HistoryTaskRow(task)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("確定刪除此農地？", fontWeight = FontWeight.Bold) },
            text = { Text("刪除後，與此農地關聯的排程與歷史紀錄也會一併移除。") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    viewModel.deleteField(fieldId, onDeleted = onBack)
                }) {
                    Text("確定刪除", color = FarmColors.AlertRed, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
            }
        )
    }

    if (showAddScheduleDialog) {
        var selectedWork by remember { mutableStateOf(WorkType.HARVEST) }
        val today = LocalDate.now()
        AlertDialog(
            onDismissRequest = { showAddScheduleDialog = false },
            title = { Text("加入排程（${today}）", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("請選擇這次的作業項目：")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkType.entries.forEach { wt ->
                            FilterChip(
                                selected = selectedWork == wt,
                                onClick = { selectedWork = wt },
                                label = { Text(wt.label) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showAddScheduleDialog = false
                    viewModel.addFieldsToSchedule(
                        fieldIds = listOf(fieldId),
                        date = today,
                        cropSeason = FarmNavViewModel.defaultCropSeason(today),
                        workType = selectedWork
                    )
                }) {
                    Text("加入排程", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddScheduleDialog = false }) { Text("取消") }
            }
        )
    }

    previewPhotoPath?.let { path ->
        val fullModel = rememberResolvedPhotoModel(path, uiState.syncStatus.serverUrl)
        Dialog(onDismissRequest = { previewPhotoPath = null }) {
            Surface(shape = RoundedCornerShape(14.dp), color = Color.Black) {
                AsyncImage(
                    model = fullModel,
                    contentDescription = "放大檢視農地照片",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().height(420.dp)
                )
            }
        }
    }
}

@Composable
private fun HistoryTaskRow(task: ScheduleTask) {
    val completedText = task.completedAt?.let { millis ->
        val dt = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm").format(dt)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color.White,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, Color(0xFFE5E7EB))
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "${task.scheduledDate}  •  ${task.workType.label}（${task.cropSeason}）",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                if (!task.completedByName.isNullOrBlank() || completedText != null) {
                    Text(
                        text = "完工：${task.completedByName ?: "--"} ${completedText ?: ""}",
                        color = FarmColors.NeutralGray,
                        fontSize = 13.sp
                    )
                }
            }
            TaskStatusBadge(task.status)
        }
    }
}
