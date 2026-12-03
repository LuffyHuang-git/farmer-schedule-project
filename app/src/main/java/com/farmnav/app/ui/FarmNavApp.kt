package com.farmnav.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Agriculture
import androidx.compose.material.icons.filled.Assignment
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.location.LocationSharingService
import com.farmnav.app.ui.auth.LoginScreen
import com.farmnav.app.ui.fields.FieldDetailScreen
import com.farmnav.app.ui.fields.FieldEditorScreen
import com.farmnav.app.ui.fields.FieldsListScreen
import com.farmnav.app.ui.map.MapOverviewScreen
import com.farmnav.app.ui.schedule.ScheduleScreen
import com.farmnav.app.ui.team.TeamSimScreen
import java.time.LocalDate

private enum class MainTab(
    val route: String,
    val maintainerLabel: String,
    val userLabel: String,
    val maintainerIcon: ImageVector,
    val userIcon: ImageVector
) {
    MAP("tab_map", "衛星地圖", "地圖", Icons.Default.Map, Icons.Default.Map),
    SCHEDULE("tab_schedule", "排程管理", "今天工作", Icons.Default.Assignment, Icons.Default.Assignment),
    FIELDS("tab_fields", "農地資料", "農地", Icons.Default.Agriculture, Icons.Default.Agriculture),
    TEAM("tab_team", "團隊設定", "設定", Icons.Default.Groups, Icons.Default.Settings)
}

@Composable
fun FarmNavApp(viewModel: FarmNavViewModel) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var promptedLocationForUid by remember { mutableStateOf<String?>(null) }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            LocationSharingService.start(context)
        }
    }

    // 登入或重開 App 時，只要有綁定車種即預設自動開啟即時位置共享（不需手動開關）
    val currentSession = uiState.authSession
    LaunchedEffect(currentSession?.userId, currentSession?.vehicleRole) {
        if (currentSession == null) {
            LocationSharingService.stop(context)
            promptedLocationForUid = null
            return@LaunchedEffect
        }
        val shouldShare = currentSession.vehicleRole != VehicleRole.NONE
        if (!shouldShare) {
            LocationSharingService.stop(context)
            return@LaunchedEffect
        }
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        if (hasPerm) {
            LocationSharingService.start(context)
        } else if (promptedLocationForUid != currentSession.userId) {
            promptedLocationForUid = currentSession.userId
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    if (currentSession == null) {
        LoginScreen(
            initialServerUrl = uiState.syncStatus.serverUrl,
            initialSyncEnabled = uiState.syncStatus.enabled,
            errorMessage = uiState.loginError,
            isLoading = uiState.isLoggingIn,
            onLogin = { user, pass, url, enableSync ->
                viewModel.login(user, pass, url, enableSync)
            }
        )
        return
    }

    // 一般使用者精簡為 3 顆超大底部按鈕（地圖 / 今天工作 / 設定）；維護者保留完整 4 頁籤
    val visibleTabs = remember(uiState.isMaintainer) {
        if (uiState.isMaintainer) {
            listOf(MainTab.MAP, MainTab.SCHEDULE, MainTab.FIELDS, MainTab.TEAM)
        } else {
            listOf(MainTab.MAP, MainTab.SCHEDULE, MainTab.TEAM)
        }
    }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val showBottomBar = MainTab.entries.any { it.route == currentRoute }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    visibleTabs.forEach { tab ->
                        val selected = currentRoute == tab.route
                        val label = if (uiState.isMaintainer) tab.maintainerLabel else tab.userLabel
                        val icon = if (uiState.isMaintainer) tab.maintainerIcon else tab.userIcon
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = label,
                                    modifier = Modifier.size(30.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = label,
                                    fontSize = if (uiState.isMaintainer) 13.sp else 15.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            NavHost(
                navController = navController,
                startDestination = MainTab.MAP.route,
                modifier = Modifier.weight(1f)
            ) {
                composable(MainTab.MAP.route) {
                    MapOverviewScreen(
                        uiState = uiState,
                        onQuickRecordField = {
                            navController.navigate("field_editor?autoGps=true")
                        },
                        onOpenFieldDetail = { fid ->
                            navController.navigate("field_detail/$fid")
                        },
                        onRequestGrainPickup = { taskId, fid, urgency ->
                            viewModel.requestGrainPickup(taskId, fid, urgency = urgency)
                        }
                    )
                }

                composable(MainTab.SCHEDULE.route) {
                    ScheduleScreen(
                        uiState = uiState,
                        onShiftDate = { viewModel.shiftDate(it) },
                        onSelectToday = { viewModel.selectDate(LocalDate.now()) },
                        onFilterWorkType = { viewModel.setWorkTypeFilter(it) },
                        onFilterGroup = { viewModel.setGroupFilter(it) },
                        onSortByDistance = { startFromFirst, preferSameOwner ->
                            viewModel.sortScheduleByDistance(
                                startFromFirstItem = startFromFirst,
                                preferSameOwner = preferSameOwner
                            )
                        },
                        onMoveTask = { from, to -> viewModel.moveTask(from, to) },
                        onUpdateTaskStatus = { tid, status -> viewModel.updateTaskStatus(tid, status) },
                        onDeleteTask = { viewModel.deleteTask(it) },
                        onRequestPickup = { tid, fid, urgency ->
                            viewModel.requestGrainPickup(tid, fid, urgency = urgency)
                        },
                        onAddTasks = { ids, season, workType, groupId ->
                            viewModel.addFieldsToSchedule(
                                fieldIds = ids,
                                date = uiState.selectedDate,
                                cropSeason = season,
                                workType = workType,
                                groupId = groupId
                            )
                        },
                        onOpenFieldDetail = { fid ->
                            navController.navigate("field_detail/$fid")
                        },
                        onAnnounceSpeech = { msg -> viewModel.announceSpeech(msg) }
                    )
                }

                composable(MainTab.FIELDS.route) {
                    FieldsListScreen(
                        landowners = uiState.landowners,
                        fields = uiState.fields,
                        isMaintainer = uiState.isMaintainer,
                        onAddField = {
                            navController.navigate("field_editor?autoGps=true")
                        },
                        onAddFieldForLandowner = { ownerId ->
                            navController.navigate("field_editor?autoGps=true&landownerId=$ownerId")
                        },
                        onSaveLandowner = { id, name, phone ->
                            viewModel.saveLandowner(id, name, phone)
                        },
                        onDeleteLandowner = { id ->
                            viewModel.deleteLandowner(id)
                        },
                        onOpenFieldDetail = { fid ->
                            navController.navigate("field_detail/$fid")
                        }
                    )
                }

                composable(MainTab.TEAM.route) {
                    TeamSimScreen(
                        uiState = uiState,
                        onLogout = { viewModel.logout() },
                        onToggleVoiceAlert = { viewModel.setVoiceAlertEnabled(it) },
                        onTestVoice = { viewModel.testVoiceAnnouncement() },
                        onSaveSelfProfile = { name, role, sharing ->
                            viewModel.updateSelfVehicleProfile(name, role, sharing)
                        },
                        onConfigureWebSync = { enabled, url ->
                            viewModel.configureWebSync(enabled, url)
                        },
                        onSyncNow = { viewModel.syncNow() },
                        onToggleSimMoving = { viewModel.toggleSimulatedVehicleMovement(it) },
                        onTriggerSimulatedPickup = { viewModel.triggerSimulatedPickup() },
                        onResetDemoData = { viewModel.resetTaiwanDemoData() }
                    )
                }

                composable(
                    route = "field_detail/{fieldId}",
                    arguments = listOf(navArgument("fieldId") { type = NavType.StringType })
                ) { entry ->
                    val fieldId = entry.arguments?.getString("fieldId") ?: return@composable
                    FieldDetailScreen(
                        fieldId = fieldId,
                        isMaintainer = uiState.isMaintainer,
                        viewModel = viewModel,
                        onBack = { navController.popBackStack() },
                        onEdit = { fid -> navController.navigate("field_editor?fieldId=$fid&autoGps=false") }
                    )
                }

                composable(
                    route = "field_editor?fieldId={fieldId}&autoGps={autoGps}&landownerId={landownerId}",
                    arguments = listOf(
                        navArgument("fieldId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("autoGps") {
                            type = NavType.BoolType
                            defaultValue = false
                        },
                        navArgument("landownerId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        }
                    )
                ) { entry ->
                    val fieldId = entry.arguments?.getString("fieldId")
                    val autoGps = entry.arguments?.getBoolean("autoGps") ?: false
                    val landownerId = entry.arguments?.getString("landownerId")
                    FieldEditorScreen(
                        fieldId = fieldId,
                        autoGrabGpsOnOpen = autoGps,
                        initialLandownerId = landownerId,
                        viewModel = viewModel,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
