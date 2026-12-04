package com.farmnav.app.ui.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.farmnav.app.BuildConfig
import com.farmnav.app.data.remote.SyncSettings
import com.farmnav.app.ui.components.FarmActionButton
import com.farmnav.app.ui.theme.FarmColors

@Composable
fun LoginScreen(
    initialServerUrl: String,
    initialSyncEnabled: Boolean,
    errorMessage: String?,
    isLoading: Boolean,
    onLogin: (username: String, password: String, serverUrl: String, enableWebSync: Boolean) -> Unit
) {
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var serverUrl by remember { mutableStateOf(initialServerUrl.ifBlank { SyncSettings.DEFAULT_PUBLIC_URL }) }
    var enableWebSync by remember { mutableStateOf(initialSyncEnabled) }
    var showServerSettings by remember { mutableStateOf(false) }

    val submitLogin = {
        if (!isLoading && username.isNotBlank() && password.isNotBlank()) {
            onLogin(username, password, serverUrl, enableWebSync)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FarmColors.FieldGreenDark)
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "🌾 農地排程導航",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = FarmColors.FieldGreenDark
                )

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("登入帳號", fontSize = 17.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密碼", fontSize = 17.sp) },
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (passwordVisible) "隱藏密碼" else "顯示密碼"
                            )
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitLogin() }),
                    modifier = Modifier.fillMaxWidth()
                )

                if (!errorMessage.isNullOrBlank()) {
                    Surface(
                        color = FarmColors.AlertRedLight,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = errorMessage,
                            color = FarmColors.AlertRedDark,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // 超大綠色登入主按鈕：緊貼密碼框正下方，開啟 App 一眼就看得到
                FarmActionButton(
                    text = if (isLoading) "登入驗證中..." else "登入系統",
                    icon = Icons.AutoMirrored.Filled.Login,
                    enabled = !isLoading && username.isNotBlank() && password.isNotBlank(),
                    onClick = submitLogin,
                    modifier = Modifier.fillMaxWidth()
                )

                // Firebase 雲端自動同步提示（長輩完全不用填伺服器網址）
                Surface(
                    color = FarmColors.FieldGreenLight,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, FarmColors.FieldGreen),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "☁️ Google Firebase 雲端即時同步（免設網址，田間斷網自動暫存）",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = FarmColors.FieldGreenDark,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                // 僅在 Debug 開發版顯示快速填入按鈕；Google Play 正式版自動隱藏
                if (BuildConfig.DEBUG) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        TextButton(onClick = {
                            username = "admin"
                            password = "admin123"
                        }) {
                            Text("快速填入 admin 帳號", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // 底部清楚顯示 App 版本號，方便團隊核對是否為最新版
                Text(
                    text = "版本 v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                    fontSize = 13.sp,
                    color = FarmColors.NeutralGray,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
            }
        }
    }
}
