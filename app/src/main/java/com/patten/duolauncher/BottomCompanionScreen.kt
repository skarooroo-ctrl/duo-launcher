package com.patten.duolauncher

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

private val CompanionBgTop = Color(0xFF101622)
private val CompanionBgBottom = Color(0xFF0A0E17)
private val SurfaceCardBg = Color(0xFF172033)
private val AccentSky = Color(0xFF7DD3FC)
private val AccentMint = Color(0xFF8BE28B)
private val AccentAmber = Color(0xFFFFD166)
private val DangerRed = Color(0xFFE05A64)

private data class CardDraft(
    val editingCardId: String?, // null means creating a new card
    val title: String,
    val actionType: CardActionType,
    val packageName: String?,
    val builtinDrawableName: String?,
    val accentHex: Long,
    val pendingImageUri: Uri? = null,
    val clearExistingCustomImage: Boolean = false
)

@Composable
fun BottomCompanionRoot(
    onOpenDefaultLauncherPicker: () -> Unit,
    onBackToMain: () -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        LauncherStore.ensureInitialized(context)
    }

    var activeDraft by remember { mutableStateOf<CardDraft?>(null) }
    var pickingAppLink by remember { mutableStateOf(false) }
    var pendingDeleteCard by remember { mutableStateOf<LauncherCard?>(null) }

    BackHandler(enabled = activeDraft != null) {
        if (pickingAppLink) {
            pickingAppLink = false
        } else {
            activeDraft = null
        }
    }

    val onImageSelected: (Uri?) -> Unit = { uri ->
        if (uri != null) {
            activeDraft = activeDraft?.copy(
                pendingImageUri = uri,
                clearExistingCustomImage = false
            )
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = onImageSelected
    )
    val fallbackPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
        onResult = onImageSelected
    )

    val launchImagePicker: () -> Unit = {
        runCatching {
            mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure {
            fallbackPicker.launch("image/*")
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(CompanionBgTop, CompanionBgBottom)))
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact status bar with battery, RAM, storage, dual-screen indicator & quick actions
            CompanionTopStatusBar(
                onOpenDefaultLauncherPicker = onOpenDefaultLauncherPicker,
                onBackToMain = onBackToMain
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color.White.copy(alpha = 0.08f))
            )

            val draft = activeDraft
            when {
                draft != null && pickingAppLink -> {
                    AppLinkPickerScreen(
                        currentActionType = draft.actionType,
                        currentPackageName = draft.packageName,
                        onBack = { pickingAppLink = false },
                        onSelectAllApps = {
                            val updatedTitle = draft.title.ifBlank { "全部 App" }
                            activeDraft = draft.copy(
                                title = updatedTitle,
                                actionType = CardActionType.ALL_APPS,
                                packageName = null
                            )
                            pickingAppLink = false
                        },
                        onSelectApp = { app ->
                            val updatedTitle = draft.title.ifBlank { app.label }
                            activeDraft = draft.copy(
                                title = updatedTitle,
                                actionType = CardActionType.APP,
                                packageName = app.packageName
                            )
                            pickingAppLink = false
                        },
                        onClearBinding = {
                            activeDraft = draft.copy(
                                actionType = CardActionType.APP,
                                packageName = null
                            )
                            pickingAppLink = false
                        }
                    )
                }

                draft != null -> {
                    CardEditorScreen(
                        draft = draft,
                        artworkVersion = LauncherStore.artworkVersion,
                        onDraftChange = { activeDraft = it },
                        onPickImage = launchImagePicker,
                        onPickAppLink = { pickingAppLink = true },
                        onCancel = {
                            activeDraft = null
                            pickingAppLink = false
                        },
                        onSave = { finalDraft ->
                            val editingId = finalDraft.editingCardId
                            if (editingId == null) {
                                LauncherStore.addCard(
                                    context = context,
                                    title = finalDraft.title,
                                    actionType = finalDraft.actionType,
                                    packageName = finalDraft.packageName,
                                    imageUri = finalDraft.pendingImageUri
                                )
                                Toast.makeText(context, "已添加标签卡", Toast.LENGTH_SHORT).show()
                            } else {
                                LauncherStore.updateCard(
                                    context = context,
                                    cardId = editingId,
                                    title = finalDraft.title,
                                    actionType = finalDraft.actionType,
                                    packageName = finalDraft.packageName,
                                    newImageUri = finalDraft.pendingImageUri,
                                    clearCustomImage = finalDraft.clearExistingCustomImage
                                )
                                Toast.makeText(context, "已保存修改", Toast.LENGTH_SHORT).show()
                            }
                            activeDraft = null
                            pickingAppLink = false
                        },
                        onRequestDelete = draft.editingCardId?.let { editId ->
                            {
                                pendingDeleteCard = LauncherStore.cards.firstOrNull { it.id == editId }
                            }
                        }
                    )
                }

                else -> {
                    CardManagementScreen(
                        cards = LauncherStore.cards,
                        artworkVersion = LauncherStore.artworkVersion,
                        onAddCard = {
                            val nextAccent = CARD_ACCENT_PALETTE[LauncherStore.cards.size % CARD_ACCENT_PALETTE.size]
                            activeDraft = CardDraft(
                                editingCardId = null,
                                title = "",
                                actionType = CardActionType.APP,
                                packageName = null,
                                builtinDrawableName = null,
                                accentHex = nextAccent
                            )
                        },
                        onEditCard = { card ->
                            activeDraft = CardDraft(
                                editingCardId = card.id,
                                title = card.title,
                                actionType = card.actionType,
                                packageName = card.packageName,
                                builtinDrawableName = card.builtinDrawableName,
                                accentHex = card.accentHex
                            )
                        },
                        onMoveUp = { card -> LauncherStore.moveCard(context, card.id, -1) },
                        onMoveDown = { card -> LauncherStore.moveCard(context, card.id, +1) },
                        onRequestDelete = { card -> pendingDeleteCard = card }
                    )
                }
            }
        }

        val toDelete = pendingDeleteCard
        if (toDelete != null) {
            AlertDialog(
                onDismissRequest = { pendingDeleteCard = null },
                containerColor = Color(0xFF1A2336),
                titleContentColor = Color.White,
                textContentColor = Color.White.copy(alpha = 0.8f),
                title = { Text("删除标签卡", fontWeight = FontWeight.Bold) },
                text = { Text("确定要删除「${toDelete.title}」吗？主屏会立即同步移除。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            LauncherStore.deleteCard(context, toDelete.id)
                            if (activeDraft?.editingCardId == toDelete.id) {
                                activeDraft = null
                                pickingAppLink = false
                            }
                            pendingDeleteCard = null
                            Toast.makeText(context, "已删除「${toDelete.title}」", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text("删除", color = DangerRed, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteCard = null }) {
                        Text("取消", color = Color.White.copy(alpha = 0.78f))
                    }
                }
            )
        }
    }
}

@Composable
private fun CompanionTopStatusBar(
    onOpenDefaultLauncherPicker: () -> Unit,
    onBackToMain: () -> Unit
) {
    val context = LocalContext.current

    var batteryPct by remember { mutableIntStateOf(-1) }
    var isCharging by remember { mutableStateOf(false) }
    var ramText by remember { mutableStateOf("--") }
    var storageText by remember { mutableStateOf("--") }
    var displayCount by remember { mutableIntStateOf(1) }
    var isDefaultHome by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val updateBattery: (Intent?) -> Unit = { intent ->
            if (intent != null) {
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (level >= 0 && scale > 0) batteryPct = (level * 100) / scale
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        }
        updateBattery(context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                updateBattery(intent)
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    LaunchedEffect(context) {
        while (true) {
            val (ram, storage, displays, defaultHome) = withContext(Dispatchers.IO) {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                am.getMemoryInfo(memInfo)
                val availRam = memInfo.availMem / (1024f * 1024f * 1024f)
                val totalRam = memInfo.totalMem / (1024f * 1024f * 1024f)
                val ramStr = String.format(Locale.US, "%.1f/%.0fG", availRam, totalRam)

                val stat = StatFs(context.filesDir.absolutePath)
                val availDisk = stat.availableBytes / (1024f * 1024f * 1024f)
                val diskStr = String.format(Locale.US, "余%.0fG", availDisk)

                val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                val count = dm.displays.size
                val isDef = isCurrentDefaultLauncher(context)
                StatusSnapshot(ramStr, diskStr, count, isDef)
            }
            ramText = ram
            storageText = storage
            displayCount = displays
            isDefaultHome = defaultHome
            delay(5000L)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0C111C))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left compact metrics
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState())
        ) {
            val batteryColor = when {
                isCharging -> AccentMint
                batteryPct in 0..20 -> DangerRed
                batteryPct in 21..40 -> AccentAmber
                else -> AccentMint
            }
            StatusChip(
                text = if (batteryPct >= 0) {
                    if (isCharging) "⚡$batteryPct%" else "$batteryPct%"
                } else {
                    "--%"
                },
                dotColor = batteryColor
            )
            StatusChip(text = "RAM $ramText", dotColor = AccentAmber)
            StatusChip(text = storageText, dotColor = Color(0xFFB39DDB))
            StatusChip(
                text = if (displayCount > 1) "双屏" else "单屏",
                dotColor = if (displayCount > 1) AccentSky else Color.White.copy(alpha = 0.45f)
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Right quick buttons
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(
                        if (isDefaultHome) AccentMint.copy(alpha = 0.16f)
                        else AccentSky.copy(alpha = 0.22f)
                    )
                    .border(
                        1.dp,
                        if (isDefaultHome) AccentMint.copy(alpha = 0.45f) else AccentSky.copy(alpha = 0.45f),
                        RoundedCornerShape(8.dp)
                    )
                    .clickable { onOpenDefaultLauncherPicker() }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            ) {
                Text(
                    text = if (isDefaultHome) "默认桌面✓" else "设默认",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable { onBackToMain() }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "主屏",
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

private data class StatusSnapshot(
    val ram: String,
    val storage: String,
    val displayCount: Int,
    val isDefaultHome: Boolean
)

@Composable
private fun StatusChip(
    text: String,
    dotColor: Color
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = text,
            color = Color.White.copy(alpha = 0.88f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun CardManagementScreen(
    cards: List<LauncherCard>,
    artworkVersion: Int,
    onAddCard: () -> Unit,
    onEditCard: (LauncherCard) -> Unit,
    onMoveUp: (LauncherCard) -> Unit,
    onMoveDown: (LauncherCard) -> Unit,
    onRequestDelete: (LauncherCard) -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "标签卡设置",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "${cards.size} 张",
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 11.sp
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(AccentSky)
                    .clickable { onAddCard() }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "+ 新增标签卡",
                    color = Color(0xFF0A1220),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (cards.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "还没有任何标签卡",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "点击下方按钮添加卡片，主屏会实时更新",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(AccentSky)
                            .clickable { onAddCard() }
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "+ 添加第一张标签卡",
                            color = Color(0xFF0A1220),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(cards, key = { _, card -> card.id }) { index, card ->
                    val customBitmap = remember(card.id, artworkVersion) {
                        LauncherStore.getCachedCardBitmap(context, card.id)
                    }
                    val targetDesc = remember(card.actionType, card.packageName) {
                        when (card.actionType) {
                            CardActionType.ALL_APPS -> "功能：全部 App 抽屉"
                            CardActionType.APP -> {
                                val pkg = card.packageName
                                if (pkg.isNullOrBlank()) {
                                    "未绑定 App"
                                } else {
                                    val label = resolveAppLabel(context, pkg)
                                    if (label != null) "应用：$label" else "应用：$pkg"
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(SurfaceCardBg)
                            .border(1.dp, card.accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                            .clickable { onEditCard(card) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Mini card thumbnail
                        MiniCardThumbnail(
                            card = card,
                            customBitmap = customBitmap,
                            modifier = Modifier.size(width = 44.dp, height = 56.dp)
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = card.title,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = targetDesc,
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OrderButton(
                                symbol = "↑",
                                enabled = index > 0,
                                onClick = { onMoveUp(card) }
                            )
                            OrderButton(
                                symbol = "↓",
                                enabled = index < cards.lastIndex,
                                onClick = { onMoveDown(card) }
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AccentSky.copy(alpha = 0.22f))
                                    .clickable { onEditCard(card) }
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Text("编辑", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(DangerRed.copy(alpha = 0.22f))
                                    .clickable { onRequestDelete(card) }
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Text("删除", color = Color(0xFFFFB4BA), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OrderButton(
    symbol: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = if (enabled) 0.11f else 0.04f))
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = symbol,
            color = Color.White.copy(alpha = if (enabled) 0.9f else 0.28f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun MiniCardThumbnail(
    card: LauncherCard,
    customBitmap: ImageBitmap?,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(9.dp)
    val builtinRes = card.builtinDrawableRes()
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(card.accent.copy(alpha = 0.28f), Color(0xFF0E1420))
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.16f), shape),
        contentAlignment = Alignment.Center
    ) {
        when {
            customBitmap != null -> {
                Image(
                    bitmap = customBitmap,
                    contentDescription = card.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            builtinRes != null -> {
                Image(
                    painter = painterResource(builtinRes),
                    contentDescription = card.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                Text(
                    text = if (card.actionType == CardActionType.ALL_APPS) "⊞"
                    else card.title.trim().take(2).uppercase().ifEmpty { "?" },
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun CardEditorScreen(
    draft: CardDraft,
    artworkVersion: Int,
    onDraftChange: (CardDraft) -> Unit,
    onPickImage: () -> Unit,
    onPickAppLink: () -> Unit,
    onCancel: () -> Unit,
    onSave: (CardDraft) -> Unit,
    onRequestDelete: (() -> Unit)?
) {
    val context = LocalContext.current
    val isEditing = draft.editingCardId != null

    val pendingBitmapState = produceState<ImageBitmap?>(initialValue = null, key1 = draft.pendingImageUri) {
        value = draft.pendingImageUri?.let { uri ->
            withContext(Dispatchers.IO) { decodePreviewBitmap(context, uri) }
        }
    }
    val pendingBitmap = pendingBitmapState.value
    val existingCustomBitmap = remember(draft.editingCardId, artworkVersion, draft.clearExistingCustomImage) {
        val id = draft.editingCardId
        if (id != null && !draft.clearExistingCustomImage) LauncherStore.getCachedCardBitmap(context, id) else null
    }
    val previewCard = remember(draft) {
        LauncherCard(
            id = draft.editingCardId ?: "draft_preview",
            title = draft.title.ifBlank { "标签名预览" },
            actionType = draft.actionType,
            packageName = draft.packageName,
            builtinDrawableName = draft.builtinDrawableName,
            accentHex = draft.accentHex
        )
    }

    val hasCustomOrPendingImage = draft.pendingImageUri != null ||
        (draft.editingCardId != null && !draft.clearExistingCustomImage && hasCustomCardImage(context, draft.editingCardId))

    val targetSummary = remember(draft.actionType, draft.packageName) {
        when (draft.actionType) {
            CardActionType.ALL_APPS -> "全部 App 抽屉" to "在主屏打开所有已安装应用"
            CardActionType.APP -> {
                val pkg = draft.packageName
                if (pkg.isNullOrBlank()) {
                    "未绑定 App" to "点击右侧按钮选择要启动的应用"
                } else {
                    val label = resolveAppLabel(context, pkg) ?: pkg
                    label to pkg
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Editor Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isEditing) "编辑标签卡" else "新增标签卡",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable { onCancel() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("取消", color = Color.White, fontSize = 13.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(AccentSky)
                        .clickable { onSave(draft) }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("保存", color = Color(0xFF0A1220), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Option 1: Select Image + Live Card Preview
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceCardBg)
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Live preview matching main screen's 192:248 card ratio & bottom title scrim
                val previewShape = RoundedCornerShape(14.dp)
                val builtinRes = previewCard.builtinDrawableRes()
                Box(
                    modifier = Modifier
                        .size(width = 88.dp, height = 114.dp)
                        .clip(previewShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(previewCard.accent.copy(alpha = 0.25f), Color(0xFF0E1420))
                            )
                        )
                        .border(1.5.dp, Color.White.copy(alpha = 0.55f), previewShape)
                        .clickable { onPickImage() }
                ) {
                    when {
                        pendingBitmap != null -> {
                            Image(
                                bitmap = pendingBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        existingCustomBitmap != null -> {
                            Image(
                                bitmap = existingCustomBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        builtinRes != null -> {
                            Image(
                                painter = painterResource(builtinRes),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        else -> {
                            CardPlaceholderGraphic(
                                card = previewCard,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(bottom = 14.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(0.45f)
                            .align(Alignment.BottomCenter)
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, Color(0xDD070B14))
                                )
                            )
                    )
                    Text(
                        text = previewCard.title,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "1. 选择图片",
                        color = AccentSky,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = when {
                            draft.pendingImageUri != null -> "已选新封面（点击保存生效）"
                            hasCustomOrPendingImage -> "当前：自定义图片"
                            draft.builtinDrawableName != null -> "当前：内置默认图片"
                            else -> "未设置图片（显示默认卡片样式）"
                        },
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(AccentSky.copy(alpha = 0.24f))
                                .border(1.dp, AccentSky.copy(alpha = 0.5f), RoundedCornerShape(9.dp))
                                .clickable { onPickImage() }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text("选择图片", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                        if (hasCustomOrPendingImage) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Color.White.copy(alpha = 0.10f))
                                    .clickable {
                                        onDraftChange(
                                            draft.copy(
                                                pendingImageUri = null,
                                                clearExistingCustomImage = true
                                            )
                                        )
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = if (draft.builtinDrawableName != null) "还原默认" else "清除图片",
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }

            // Option 2: Custom Label Name
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceCardBg)
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                    .padding(14.dp)
            ) {
                Text(
                    text = "2. 自定义标签名",
                    color = AccentSky,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { onDraftChange(draft.copy(title = it)) },
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "输入卡片名称（例如：Switch、PSP、原神）",
                            color = Color.White.copy(alpha = 0.4f),
                            fontSize = 13.sp
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = AccentSky,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.22f),
                        focusedContainerColor = Color(0xFF0E1524),
                        unfocusedContainerColor = Color(0xFF0E1524),
                        cursorColor = AccentSky
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Option 3: Select App Link
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(SurfaceCardBg)
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                    .clickable { onPickAppLink() }
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "3. 选择 App 链接",
                        color = AccentSky,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = targetSummary.first,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = targetSummary.second,
                        color = Color.White.copy(alpha = 0.56f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(AccentSky.copy(alpha = 0.24f))
                        .border(1.dp, AccentSky.copy(alpha = 0.5f), RoundedCornerShape(9.dp))
                        .clickable { onPickAppLink() }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Text("选择 App", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }

            if (onRequestDelete != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(DangerRed.copy(alpha = 0.16f))
                        .border(1.dp, DangerRed.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .clickable { onRequestDelete() }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "删除这张标签卡",
                        color = Color(0xFFFFB4BA),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun AppLinkPickerScreen(
    currentActionType: CardActionType,
    currentPackageName: String?,
    onBack: () -> Unit,
    onSelectAllApps: () -> Unit,
    onSelectApp: (InstalledAppItem) -> Unit,
    onClearBinding: () -> Unit
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledAppItem>?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { queryLaunchableApps(context) }
    }

    val filteredApps = remember(apps, searchQuery) {
        val list = apps ?: return@remember emptyList()
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) list
        else list.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "选择 App 链接",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(DangerRed.copy(alpha = 0.24f))
                        .clickable { onClearBinding() }
                        .padding(horizontal = 11.dp, vertical = 7.dp)
                ) {
                    Text("清除绑定", color = Color(0xFFFFB4BA), fontSize = 12.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { onBack() }
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                ) {
                    Text("返回", color = Color.White, fontSize = 12.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            singleLine = true,
            placeholder = {
                Text("搜索应用名称或包名...", color = Color.White.copy(alpha = 0.42f), fontSize = 13.sp)
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                focusedBorderColor = AccentSky,
                unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                focusedContainerColor = Color(0xFF0E1524),
                unfocusedContainerColor = Color(0xFF0E1524),
                cursorColor = AccentSky
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Special option: All Apps Drawer
        val allAppsSelected = currentActionType == CardActionType.ALL_APPS
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(
                    if (allAppsSelected) Color(0xFF282246)
                    else Color(0xFF1D1B30)
                )
                .border(
                    width = if (allAppsSelected) 1.5.dp else 1.dp,
                    color = Color(0xFFB39DDB).copy(alpha = if (allAppsSelected) 0.85f else 0.4f),
                    shape = RoundedCornerShape(12.dp)
                )
                .clickable { onSelectAllApps() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "⊞ 全部 App 抽屉",
                    color = Color(0xFFD6C7F7),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "内置功能：点击卡片在主屏展开全部已安装应用",
                    color = Color.White.copy(alpha = 0.65f),
                    fontSize = 11.sp
                )
            }
            if (allAppsSelected) {
                Text("已选", color = AccentMint, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (apps == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在读取已安装应用...", color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
            }
        } else if (filteredApps.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("未找到匹配的应用", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(7.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filteredApps, key = { it.packageName }) { item ->
                    val isSelected = currentActionType == CardActionType.APP && currentPackageName == item.packageName
                    val bitmap = remember(item.packageName) {
                        item.icon?.toBitmap(width = 72, height = 72)?.asImageBitmap()
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) AccentSky.copy(alpha = 0.16f)
                                else Color.White.copy(alpha = 0.06f)
                            )
                            .border(
                                width = if (isSelected) 1.2.dp else 0.dp,
                                color = if (isSelected) AccentSky.copy(alpha = 0.7f) else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelectApp(item) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap,
                                contentDescription = item.label,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.label,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.packageName,
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (isSelected) {
                            Text("已选", color = AccentMint, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
