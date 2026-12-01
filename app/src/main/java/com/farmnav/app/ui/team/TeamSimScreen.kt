package com.farmnav.app.ui.team

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.farmnav.app.BuildConfig
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.data.remote.SyncSettings
import com.farmnav.app.location.LocationSharingService
import com.farmnav.app.ui.FarmUiState
import com.farmnav.app.ui.components.FarmActionButton
import com.farmnav.app.ui.components.FarmOutlinedActionButton
import com.farmnav.app.ui.components.GroupBadge
import com.farmnav.app.ui.components.VehicleRoleBadge
import com.farmnav.app.ui.theme.FarmColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun TeamSimScreen(
    uiState: FarmUiState,
    onLogout: () -> Unit,
    onToggleVoiceAlert: (Boolean) -> Unit,
    onTestVoice: () -> Unit,
    onSaveSelfProfile: (String, VehicleRole, Boolean) -> Unit,
    onConfigureWebSync: (Boolean, String) -> Unit,
    onSyncNow: () -> Unit,
    onToggleSimMoving: (Boolean) -> Unit,
    onTriggerSimulatedPickup: () -> Unit,
    onResetDemoData: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val self = uiState.selfVehicle
    val syncStatus = uiState.syncStatus

    var displayName by remember { mutableStateOf("") }
    var selectedRole by remember { mutableStateOf(VehicleRole.HARVESTER) }
    var isSharing by remember { mutableStateOf(true) }
    var initialized by remember { mutableStateOf(false) }

    var serverUrlInput by remember { mutableStateOf(syncStatus.serverUrl) }
    var syncUrlInitialized by remember { mutableStateOf(false) }

    LaunchedEffect(self) {
        if (!initialized && self != null) {
            displayName = self.displayName
            selectedRole = self.role
            isSharing = self.isSharingLocation
            initialized = true
        }
    }

    LaunchedEffect(syncStatus.serverUrl) {
        if (!syncUrlInitialized) {
            serverUrlInput = syncStatus.serverUrl
            syncUrlInitialized = true
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            LocationSharingService.start(context)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = if (uiState.isMaintainer) "團隊設定與同步管理" else "我的設定",
            style = MaterialTheme.typography.headlineSmall,
            color = FarmColors.InkBlack
        )

        // 1. 目前登入者大字身分卡片（姓名、所屬群組、車種）
        uiState.authSession?.let { session ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                border = BorderStroke(2.dp, FarmColors.FieldGreenDark)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        uiState.myGroup?.let { GroupBadge(it) }
                        VehicleRoleBadge(session.vehicleRole)
                    }
                    Text(
                        text = session.displayName,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = FarmColors.InkBlack
                    )
                    Text(
                        text = if (session.isMaintainer) "維護者（完整編輯與管理權限）" else "現場作業帳號（只看本組工作與通知）",
                        fontSize = 17.sp,
                        color = FarmColors.NeutralGray,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // 2. 中文語音播報大開關（50～60 歲長輩最核心功能）
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = FarmColors.FieldGreenLight),
            border = BorderStroke(2.dp, FarmColors.FieldGreen)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "🔊 中文語音播報提醒",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = FarmColors.FieldGreenDark
                        )
                        Text(
                            text = "同組呼叫「快滿了」或「滿了」時自動大聲唸出田名",
                            fontSize = 16.sp,
                            color = FarmColors.InkBlack
                        )
                    }
                    Switch(
                        checked = uiState.voiceAlertEnabled,
                        onCheckedChange = onToggleVoiceAlert
                    )
                }

                FarmOutlinedActionButton(
                    text = "點此測試語音聲音",
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    onClick = onTestVoice,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // 3. 即時位置共享大開關（一般使用者直接用大字開關即可，不需填複雜表單）
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            border = BorderStroke(1.5.dp, Color(0xFFD1D5DB))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "📍 開啟即時位置共享",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = FarmColors.InkBlack
                        )
                        Text(
                            text = "作業中開啟讓搭檔看得到你在哪；收工關閉省電",
                            fontSize = 16.sp,
                            color = FarmColors.NeutralGray
                        )
                    }
                    Switch(
                        checked = isSharing,
                        onCheckedChange = { checked ->
                            isSharing = checked
                            val nameToSave = displayName.ifBlank { uiState.authSession?.displayName ?: "我的農機" }
                            onSaveSelfProfile(nameToSave, selectedRole, checked)
                            if (checked) {
                                val perms = buildList {
                                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }
                                permissionLauncher.launch(perms.toTypedArray())
                            } else {
                                LocationSharingService.stop(context)
                            }
                        }
                    )
                }

                // 僅維護者顯示自訂本機名稱與車種選項
                if (uiState.isMaintainer) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("本機顯示名稱") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VehicleRole.entries.forEach { role ->
                            FilterChip(
                                selected = selectedRole == role,
                                onClick = { selectedRole = role },
                                label = { Text(role.label) }
                            )
                        }
                    }

                    FarmActionButton(
                        text = "儲存本機車輛設定",
                        icon = Icons.Default.Save,
                        onClick = { onSaveSelfProfile(displayName, selectedRole, isSharing) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // 4. 維護者專屬：團隊車輛狀態清單（Firebase 同步狀態與模擬工具已精簡移除，僅留網頁端）
        if (uiState.isMaintainer) {
            val groupMap = remember(uiState.groups) { uiState.groups.associateBy { it.id } }
            Text("團隊車輛狀態（共 ${uiState.vehicles.size} 台）", style = MaterialTheme.typography.titleMedium)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                uiState.vehicles.forEach { vehicle ->
                    val grp = vehicle.groupId?.let { groupMap[it] }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = Color.White,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFFD1D5DB))
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${grp?.let { "[${it.name}] " } ?: ""}${vehicle.displayName}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp
                                )
                                Text(
                                    text = when {
                                        !vehicle.isOnline -> "未登入（不顯示於地圖）"
                                        vehicle.isSharingLocation -> String.format(Locale.US, "在線：%.5f, %.5f", vehicle.lat, vehicle.lng)
                                        else -> "已登入（已關閉定位）"
                                    },
                                    fontSize = 14.sp,
                                    color = if (vehicle.isOnline && vehicle.isSharingLocation) FarmColors.FieldGreenDark else FarmColors.NeutralGray
                                )
                            }
                            VehicleRoleBadge(vehicle.role)
                        }
                    }
                }
            }
        }

        // 5. 登出／切換帳號大按鈕
        FarmOutlinedActionButton(
            text = "登出 / 切換帳號",
            icon = Icons.AutoMirrored.Filled.Logout,
            borderColor = FarmColors.AlertRed,
            contentColor = FarmColors.AlertRed,
            onClick = onLogout,
            modifier = Modifier.fillMaxWidth()
        )

        // 底部清楚顯示 App 目前版本號（給全體成員核對版本用）
        Text(
            text = "農地排程導航  v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
            fontSize = 14.sp,
            color = FarmColors.NeutralGray,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        Spacer(Modifier.height(24.dp))
    }
}
