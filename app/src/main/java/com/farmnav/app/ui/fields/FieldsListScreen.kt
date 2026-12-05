package com.farmnav.app.ui.fields

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.farmnav.app.data.model.FieldPlot
import com.farmnav.app.data.model.Landowner
import com.farmnav.app.domain.GeoUtils
import com.farmnav.app.location.ExternalIntents
import com.farmnav.app.ui.components.FarmActionButton
import com.farmnav.app.ui.components.FarmOutlinedActionButton
import com.farmnav.app.ui.components.SingleLineButtonText
import com.farmnav.app.ui.theme.FarmColors

private data class OwnerBucket(
    val key: String,
    val landowner: Landowner?,
    val displayName: String,
    val phone: String,
    val fields: List<FieldPlot>
) {
    val totalFen: Double get() = fields.sumOf { it.areaFen }
}

@Composable
fun FieldsListScreen(
    landowners: List<Landowner>,
    fields: List<FieldPlot>,
    isMaintainer: Boolean,
    onAddField: () -> Unit,
    onAddFieldForLandowner: (String) -> Unit,
    onSaveLandowner: (existingId: String?, name: String, phone: String) -> Unit,
    onDeleteLandowner: (String) -> Unit,
    onOpenFieldDetail: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var groupByOwner by remember { mutableStateOf(true) }
    var expandedKeys by remember { mutableStateOf(setOf<String>()) }
    var editingLandowner by remember { mutableStateOf<Landowner?>(null) }
    var showCreateLandownerDialog by remember { mutableStateOf(false) }

    val cleanQuery = query.trim().lowercase()

    val filteredFields = remember(fields, cleanQuery) {
        if (cleanQuery.isEmpty()) fields
        else fields.filter {
            it.name.lowercase().contains(cleanQuery) ||
                it.ownerName.lowercase().contains(cleanQuery) ||
                it.notes.lowercase().contains(cleanQuery) ||
                it.ownerPhone.contains(cleanQuery)
        }
    }

    val ownerBuckets = remember(landowners, fields, cleanQuery) {
        val ownerById = landowners.associateBy { it.id }
        val ownerByName = landowners.associateBy { it.name.trim().lowercase() }
        val bucketMap = linkedMapOf<String, MutableList<FieldPlot>>()
        val bucketMeta = linkedMapOf<String, Pair<Landowner?, Pair<String, String>>>()

        // 先放入全部已建檔地主（就算名下暫時 0 塊田也看得到，方便點「新增田地」）
        landowners.forEach { owner ->
            val key = "id:${owner.id}"
            bucketMap[key] = mutableListOf()
            bucketMeta[key] = owner to (owner.name to owner.phone)
        }

        // 將農地歸戶至對應地主
        fields.forEach { f ->
            val matchedOwner = f.landownerId?.let { ownerById[it] }
                ?: f.ownerName.trim().lowercase().takeIf { it.isNotBlank() }?.let { ownerByName[it] }
            val key = when {
                matchedOwner != null -> "id:${matchedOwner.id}"
                f.ownerName.trim().isNotBlank() -> "name:${f.ownerName.trim().lowercase()}"
                else -> "unassigned"
            }
            if (!bucketMap.containsKey(key)) {
                bucketMap[key] = mutableListOf()
                val label = f.ownerName.trim().ifBlank { "未歸類地主" }
                bucketMeta[key] = matchedOwner to (label to f.ownerPhone.trim())
            }
            bucketMap[key]?.add(f)
        }

        bucketMap.entries.mapNotNull { (key, ownerFields) ->
            val (ownerObj, namePhone) = bucketMeta[key] ?: (null to ("未歸類地主" to ""))
            val (displayName, phone) = namePhone
            val matchedFields = if (cleanQuery.isEmpty()) {
                ownerFields
            } else {
                ownerFields.filter {
                    it.name.lowercase().contains(cleanQuery) ||
                        it.ownerName.lowercase().contains(cleanQuery) ||
                        it.notes.lowercase().contains(cleanQuery) ||
                        it.ownerPhone.contains(cleanQuery)
                }
            }
            val ownerMatches = cleanQuery.isEmpty() ||
                displayName.lowercase().contains(cleanQuery) ||
                phone.contains(cleanQuery)

            if (cleanQuery.isNotEmpty() && !ownerMatches && matchedFields.isEmpty()) {
                null
            } else {
                OwnerBucket(
                    key = key,
                    landowner = ownerObj,
                    displayName = displayName,
                    phone = phone,
                    fields = if (ownerMatches && cleanQuery.isNotEmpty() && matchedFields.isEmpty()) {
                        ownerFields
                    } else {
                        matchedFields
                    }
                )
            }
        }.sortedWith(
            compareBy<OwnerBucket> { it.key == "unassigned" }
                .thenByDescending { it.fields.size }
                .thenBy { it.displayName }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "農地與地主（${fields.size} 塊）",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = FarmColors.InkBlack
                )
                Text(
                    text = "共 ${landowners.size} 位地主 • 點地主即可展開名下農地",
                    fontSize = 14.sp,
                    color = FarmColors.NeutralGray,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (isMaintainer) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FarmOutlinedActionButton(
                    text = "新增地主",
                    icon = Icons.Default.PersonAdd,
                    onClick = { showCreateLandownerDialog = true },
                    modifier = Modifier.weight(1f)
                )
                FarmActionButton(
                    text = "新增農地",
                    icon = Icons.Default.AddLocationAlt,
                    onClick = onAddField,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜尋地主姓名、電話、田區俗稱或路況備註") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = groupByOwner,
                onClick = { groupByOwner = true },
                label = { Text("👤 依地主分類", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false) }
            )
            FilterChip(
                selected = !groupByOwner,
                onClick = { groupByOwner = false },
                label = { Text("📋 全部農地", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false) }
            )
        }

        Spacer(Modifier.height(8.dp))

        if (groupByOwner) {
            if (ownerBuckets.isEmpty()) {
                EmptyFieldsHintCard(query = query)
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 84.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(ownerBuckets, key = { it.key }) { bucket ->
                        val isExpanded = cleanQuery.isNotEmpty() || bucket.key in expandedKeys
                        LandownerGroupCard(
                            bucket = bucket,
                            isExpanded = isExpanded,
                            isMaintainer = isMaintainer,
                            onToggleExpand = {
                                expandedKeys = if (bucket.key in expandedKeys) {
                                    expandedKeys - bucket.key
                                } else {
                                    expandedKeys + bucket.key
                                }
                            },
                            onAddFieldForOwner = {
                                val ownerId = bucket.landowner?.id
                                if (ownerId != null) {
                                    onAddFieldForLandowner(ownerId)
                                } else {
                                    onAddField()
                                }
                            },
                            onEditOwner = {
                                bucket.landowner?.let { editingLandowner = it }
                            },
                            onDialOwner = {
                                if (bucket.phone.isNotBlank()) {
                                    ExternalIntents.dialPhone(context, bucket.phone)
                                }
                            },
                            onOpenFieldDetail = onOpenFieldDetail,
                            onNavigateField = { f ->
                                ExternalIntents.openGoogleMapsNavigation(
                                    context,
                                    f.entryLat,
                                    f.entryLng,
                                    f.name
                                )
                            },
                            onDialField = { f -> ExternalIntents.dialPhone(context, f.ownerPhone) }
                        )
                    }
                }
            }
        } else {
            if (filteredFields.isEmpty()) {
                EmptyFieldsHintCard(query = query)
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 84.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(filteredFields, key = { it.id }) { field ->
                        FieldCardItem(
                            field = field,
                            onClick = { onOpenFieldDetail(field.id) },
                            onNavigate = {
                                ExternalIntents.openGoogleMapsNavigation(
                                    context,
                                    field.entryLat,
                                    field.entryLng,
                                    field.name
                                )
                            },
                            onDial = { ExternalIntents.dialPhone(context, field.ownerPhone) }
                        )
                    }
                }
            }
        }
    }

    if (showCreateLandownerDialog) {
        LandownerEditDialog(
            existing = null,
            onDismiss = { showCreateLandownerDialog = false },
            onSave = { name, phone ->
                showCreateLandownerDialog = false
                onSaveLandowner(null, name, phone)
            },
            onDelete = null
        )
    }

    editingLandowner?.let { owner ->
        LandownerEditDialog(
            existing = owner,
            onDismiss = { editingLandowner = null },
            onSave = { name, phone ->
                editingLandowner = null
                onSaveLandowner(owner.id, name, phone)
            },
            onDelete = {
                editingLandowner = null
                onDeleteLandowner(owner.id)
            }
        )
    }
}

@Composable
private fun EmptyFieldsHintCard(query: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 24.dp),
        color = Color.White,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color(0xFFE5E7EB))
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (query.isBlank()) "目前還沒有記錄任何地主或農地" else "找不到符合「$query」的資料",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "建議先點「新增地主」建立農友，再點地主卡片上的「新增田地」一次連續記下多塊土地。",
                style = MaterialTheme.typography.bodyMedium,
                color = FarmColors.NeutralGray
            )
        }
    }
}

@Composable
private fun LandownerGroupCard(
    bucket: OwnerBucket,
    isExpanded: Boolean,
    isMaintainer: Boolean,
    onToggleExpand: () -> Unit,
    onAddFieldForOwner: () -> Unit,
    onEditOwner: () -> Unit,
    onDialOwner: () -> Unit,
    onOpenFieldDetail: (String) -> Unit,
    onNavigateField: (FieldPlot) -> Unit,
    onDialField: (FieldPlot) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = BorderStroke(if (isExpanded) 2.dp else 1.5.dp, FarmColors.FieldGreenDark),
        elevation = CardDefaults.cardElevation(defaultElevation = if (isExpanded) 4.dp else 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 地主摺疊標題列（明顯淡綠標頭＋地主徽章，與底下展開的白底農地卡片強烈區隔）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (isExpanded) Color(0xFFDCFCE7) else Color(0xFFECFDF5))
                    .clickable(onClick = onToggleExpand)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                color = FarmColors.FieldGreenDark,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "地主",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                text = bucket.displayName,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = FarmColors.InkBlack
                            )
                        }
                        if (bucket.phone.isNotBlank()) {
                            Text(
                                text = "📞 ${bucket.phone}",
                                fontSize = 16.sp,
                                color = FarmColors.FieldGreenDark,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, FarmColors.FieldGreenDark.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = "${bucket.fields.size} 塊 • ${GeoUtils.formatAreaFenJia(bucket.totalFen)}",
                            color = FarmColors.FieldGreenDark,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isExpanded) "收合" else "展開",
                        tint = FarmColors.FieldGreenDark,
                        modifier = Modifier.size(30.dp)
                    )
                }

                // 地主快捷操作列（新增田地 / 撥號 / 編輯地主）
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isMaintainer && bucket.landowner != null) {
                        Button(
                            onClick = onAddFieldForOwner,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = FarmColors.FieldGreenDark,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1.25f)
                        ) {
                            Icon(Icons.Default.AddLocationAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            SingleLineButtonText("新增田地", fontSize = 15.sp)
                        }
                    }
                    if (bucket.phone.isNotBlank()) {
                        OutlinedButton(
                            onClick = onDialOwner,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, FarmColors.FieldGreenDark),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(0.9f)
                        ) {
                            Icon(Icons.Default.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            SingleLineButtonText("撥號", fontSize = 15.sp)
                        }
                    }
                    if (isMaintainer && bucket.landowner != null) {
                        OutlinedButton(
                            onClick = onEditOwner,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.5.dp, Color(0xFF94A3B8)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = "編輯地主", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }

            if (isExpanded) {
                HorizontalDivider(thickness = 2.dp, color = FarmColors.FieldGreenDark.copy(alpha = 0.35f))
                // 展開後農地清單區：淺灰底色凹槽 ＋ 左側綠色垂直階層線與縮排，主從界線清晰分明
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFF1F5F9))
                        .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "▼ 名下農地（共 ${bucket.fields.size} 塊）",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = FarmColors.FieldGreenDark
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .fillMaxHeight()
                                .background(
                                    FarmColors.FieldGreenDark.copy(alpha = 0.55f),
                                    shape = RoundedCornerShape(2.dp)
                                )
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (bucket.fields.isEmpty()) {
                                Text(
                                    text = "這位地主目前還沒有農地，點上方「新增田地」即可直接建立並自動帶入資料。",
                                    fontSize = 15.sp,
                                    color = FarmColors.NeutralGray
                                )
                            } else {
                                bucket.fields.forEach { field ->
                                    FieldCardItem(
                                        field = field,
                                        onClick = { onOpenFieldDetail(field.id) },
                                        onNavigate = { onNavigateField(field) },
                                        onDial = { onDialField(field) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LandownerEditDialog(
    existing: Landowner?,
    onDismiss: () -> Unit,
    onSave: (name: String, phone: String) -> Unit,
    onDelete: (() -> Unit)?
) {
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var phone by remember(existing) { mutableStateOf(existing?.phone.orEmpty()) }
    var confirmDelete by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (existing == null) "新增地主" else "編輯地主資料",
                fontWeight = FontWeight.ExtraBold,
                fontSize = 20.sp
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "修改地主姓名或電話後，名下全部農地都會自動同步更新。",
                    fontSize = 14.sp,
                    color = FarmColors.NeutralGray
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("地主姓名／稱呼 *（如：林阿伯）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("聯絡電話（選填）") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (existing != null && onDelete != null) {
                    if (!confirmDelete) {
                        TextButton(onClick = { confirmDelete = true }) {
                            Text("移除此地主分類（不刪除農地）", color = FarmColors.AlertRed)
                        }
                    } else {
                        Surface(
                            color = FarmColors.AlertRedLight,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "確定要移除地主「${existing.name}」？原本的農地資料會全部保留，不會遺失。",
                                    color = FarmColors.AlertRedDark,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { onDelete() }) {
                                        Text("確定移除", color = FarmColors.AlertRed, fontWeight = FontWeight.ExtraBold)
                                    }
                                    TextButton(onClick = { confirmDelete = false }) {
                                        Text("取消")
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
                enabled = name.trim().isNotBlank(),
                onClick = { onSave(name.trim(), phone.trim()) }
            ) {
                Text("儲存", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", fontSize = 16.sp)
            }
        }
    )
}

@Composable
private fun FieldCardItem(
    field: FieldPlot,
    onClick: () -> Unit,
    onNavigate: () -> Unit,
    onDial: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFAFAFA)),
        border = BorderStroke(1.dp, Color(0xFFD1D5DB)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = field.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = FarmColors.InkBlack,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = FarmColors.FieldGreenLight,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = GeoUtils.formatAreaFenJia(field.areaFen),
                        color = FarmColors.FieldGreenDark,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "農友：${field.ownerName.ifBlank { "未填寫" }}",
                    style = MaterialTheme.typography.bodyLarge,
                    color = FarmColors.NeutralGray
                )
                if (field.polygon.size >= 3) {
                    Text(
                        text = "• 已畫外框",
                        color = FarmColors.FieldGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
                if (field.photoUris.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.PhotoCamera,
                            contentDescription = null,
                            tint = FarmColors.WorkingBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(3.dp))
                        Text(
                            text = "${field.photoUris.size} 張",
                            color = FarmColors.WorkingBlue,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            if (field.notes.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = FarmColors.AlertRedLight,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = FarmColors.AlertRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = field.notes,
                            color = FarmColors.AlertRedDark,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FarmActionButton(
                    text = "Google 導航",
                    icon = Icons.Default.Navigation,
                    onClick = onNavigate,
                    modifier = Modifier.weight(1f)
                )
                if (field.ownerPhone.isNotBlank()) {
                    FarmOutlinedActionButton(
                        text = "撥號",
                        icon = Icons.Default.Call,
                        onClick = onDial
                    )
                }
            }
        }
    }
}
