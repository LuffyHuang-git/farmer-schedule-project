package com.farmnav.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.farmnav.app.BuildConfig
import com.farmnav.app.data.model.PickupStatus
import com.farmnav.app.data.model.TaskStatus
import com.farmnav.app.data.model.TeamGroup
import com.farmnav.app.data.model.VehicleRole
import com.farmnav.app.data.remote.FirestorePhotoCache
import com.farmnav.app.data.remote.SyncPreferences
import com.farmnav.app.ui.theme.FarmColors
import java.io.File

fun isGoogleMapsApiKeyConfigured(): Boolean {
    val key = BuildConfig.MAPS_API_KEY.trim()
    return key.isNotEmpty() && !key.startsWith("YOUR_")
}

@Composable
fun SingleLineButtonText(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 16.sp,
    minFontSize: TextUnit = 11.sp,
    fontWeight: FontWeight = FontWeight.ExtraBold,
    color: Color = Color.Unspecified
) {
    var currentSize by remember(text, fontSize) { mutableStateOf(fontSize) }
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = currentSize,
        fontWeight = fontWeight,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { result ->
            if (result.didOverflowWidth && currentSize.value > minFontSize.value) {
                currentSize = (currentSize.value - 1f).coerceAtLeast(minFontSize.value).sp
            }
        }
    )
}

@Composable
fun GroupBadge(group: TeamGroup, modifier: Modifier = Modifier) {
    val color = FarmColors.parseHexOrDefault(group.colorHex)
    Surface(
        modifier = modifier,
        color = color,
        shape = RoundedCornerShape(10.dp)
    ) {
        Text(
            text = group.name,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun TaskStatusBadge(status: TaskStatus, modifier: Modifier = Modifier) {
    val (bg, fg) = when (status) {
        TaskStatus.PENDING -> FarmColors.HarvestAmberLight to Color(0xFF92400E)
        TaskStatus.IN_PROGRESS -> FarmColors.WorkingBlueLight to FarmColors.WorkingBlue
        TaskStatus.COMPLETED -> FarmColors.FieldGreenLight to FarmColors.FieldGreenDark
    }
    Surface(
        modifier = modifier,
        color = bg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.5.dp, fg.copy(alpha = 0.5f))
    ) {
        Text(
            text = status.label,
            color = fg,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun PickupStatusBadge(status: PickupStatus, modifier: Modifier = Modifier) {
    val (bg, fg) = when (status) {
        PickupStatus.WAITING -> FarmColors.AlertRed to Color.White
        PickupStatus.EN_ROUTE -> FarmColors.HarvestAmber to Color.White
        PickupStatus.DONE -> FarmColors.FieldGreen to Color.White
    }
    Surface(
        modifier = modifier,
        color = bg,
        shape = RoundedCornerShape(10.dp)
    ) {
        Text(
            text = status.label,
            color = fg,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun VehicleRoleBadge(role: VehicleRole, modifier: Modifier = Modifier) {
    val (bg, fg) = when (role) {
        VehicleRole.NONE -> FarmColors.NeutralLight to FarmColors.NeutralGray
        VehicleRole.HARVESTER -> FarmColors.HarvestAmberLight to Color(0xFF92400E)
        VehicleRole.TRACTOR -> FarmColors.FieldGreenLight to FarmColors.FieldGreenDark
        VehicleRole.GRAIN_TRUCK -> FarmColors.WorkingBlueLight to FarmColors.WorkingBlue
    }
    Surface(
        modifier = modifier,
        color = bg,
        shape = RoundedCornerShape(10.dp)
    ) {
        Text(
            text = role.label,
            color = fg,
            fontSize = 14.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/**
 * 單行防換行清晰主按鈕（最小高度 52dp、16sp 粗體，寬度不足時自動微縮字體不換行）。
 */
@Composable
fun FarmActionButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = FarmColors.FieldGreenDark,
    contentColor: Color = Color.White,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = 52.dp),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        SingleLineButtonText(text = text, fontSize = 16.sp)
    }
}

@Composable
fun FarmOutlinedActionButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    borderColor: Color = FarmColors.FieldGreenDark,
    contentColor: Color = FarmColors.FieldGreenDark
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 52.dp),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.8.dp, borderColor),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        SingleLineButtonText(text = text, fontSize = 16.sp)
    }
}

fun resolvePhotoModel(photoPath: String, serverBaseUrl: String): Any {
    return when {
        photoPath.startsWith("http://") || photoPath.startsWith("https://") -> photoPath
        photoPath.startsWith("/uploads/") -> {
            val base = SyncPreferences.normalizeUrl(serverBaseUrl)
            if (base.isNotBlank()) "$base$photoPath" else photoPath
        }
        else -> File(photoPath)
    }
}

@Composable
fun rememberResolvedPhotoModel(photoPath: String, serverBaseUrl: String = ""): Any? {
    val context = LocalContext.current
    val resolved by produceState<Any?>(
        initialValue = if (photoPath.startsWith(FirestorePhotoCache.PREFIX)) null else resolvePhotoModel(photoPath, serverBaseUrl),
        key1 = photoPath,
        key2 = serverBaseUrl
    ) {
        value = if (photoPath.startsWith(FirestorePhotoCache.PREFIX)) {
            FirestorePhotoCache.resolveToLocalFile(context, photoPath)
        } else {
            resolvePhotoModel(photoPath, serverBaseUrl)
        }
    }
    return resolved
}

@Composable
fun FieldPhotoThumbnail(
    photoPath: String,
    serverBaseUrl: String = "",
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val photoModel = rememberResolvedPhotoModel(photoPath, serverBaseUrl)
    Box(
        modifier = modifier
            .size(112.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(FarmColors.NeutralLight)
            .clickable(onClick = onClick)
    ) {
        AsyncImage(
            model = photoModel,
            contentDescription = "農地現場照片",
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize()
        )
        if (onRemove != null) {
            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(30.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.7f))
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "刪除照片",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun ApiKeyNoticeBanner(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = FarmColors.HarvestAmberLight,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.5.dp, FarmColors.HarvestAmber)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "尚未設定 Google Maps API Key：請於 local.properties 填入 MAPS_API_KEY 後重新建置以啟用衛星底圖。",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF78350F),
                fontWeight = FontWeight.Bold
            )
        }
    }
}
