package com.farmnav.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.farmnav.app.data.model.ActivePickupBanner
import com.farmnav.app.data.model.PickupStatus
import com.farmnav.app.data.model.PickupUrgency
import com.farmnav.app.location.ExternalIntents
import com.farmnav.app.ui.theme.FarmColors

/**
 * 50～60 歲以上高齡特大字「同組呼叫載穀」警示橫幅。
 * 支援兩段式色票：🟡 快滿了（琥珀黃底）vs 🔴 滿了！馬上來（鮮紅底），並附一鍵語音靜音切換。
 */
@Composable
fun PickupAlertBannerStack(
    activePickups: List<ActivePickupBanner>,
    voiceEnabled: Boolean,
    onToggleVoice: (Boolean) -> Unit,
    onAcceptAndNavigate: (ActivePickupBanner) -> Unit,
    onCompletePickup: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (activePickups.isEmpty()) return
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        activePickups.forEach { item ->
            val isWaiting = item.request.status == PickupStatus.WAITING
            val isAlmostFull = item.request.urgency == PickupUrgency.ALMOST_FULL
            val bgColor = when {
                !isWaiting -> FarmColors.WorkingBlue
                isAlmostFull -> FarmColors.HarvestAmber
                else -> FarmColors.AlertRed
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = bgColor,
                shape = RoundedCornerShape(16.dp),
                shadowElevation = 8.dp,
                border = BorderStroke(2.5.dp, Color.White)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isWaiting) Icons.Default.NotificationsActive else Icons.Default.LocalShipping,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(30.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            val groupPrefix = item.group?.let { "[${it.name}] " } ?: ""
                            Text(
                                text = when {
                                    !isWaiting -> "${groupPrefix}運穀車出發中"
                                    isAlmostFull -> "${groupPrefix}快滿了！請準備出發"
                                    else -> "${groupPrefix}滿了！馬上來接穀"
                                },
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = item.field.name,
                                color = Color(0xFFFEF08A),
                                fontSize = 24.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        IconButton(onClick = { onToggleVoice(!voiceEnabled) }) {
                            Icon(
                                imageVector = if (voiceEnabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                contentDescription = if (voiceEnabled) "關閉語音播報" else "開啟語音播報",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = buildString {
                            append("呼叫：${item.request.requesterVehicleName}")
                            if (!item.request.carrierVehicleName.isNullOrBlank()) {
                                append(" • 接單：${item.request.carrierVehicleName}")
                            }
                            if (item.request.note.isNotBlank()) {
                                append("\n${item.request.note}")
                            }
                        },
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                if (isWaiting) onAcceptAndNavigate(item)
                                ExternalIntents.openGoogleMapsNavigation(
                                    context = context,
                                    lat = item.field.entryLat,
                                    lng = item.field.entryLng,
                                    label = item.field.name
                                )
                            },
                            modifier = Modifier
                                .weight(1.3f)
                                .defaultMinSize(minHeight = 64.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = FarmColors.InkBlack
                            ),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isWaiting) "我出發＋導航" else "開啟導航",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        Button(
                            onClick = { onCompletePickup(item.request.id) },
                            modifier = Modifier
                                .weight(0.9f)
                                .defaultMinSize(minHeight = 64.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.Black.copy(alpha = 0.32f),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(24.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("載好了", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    }
}
