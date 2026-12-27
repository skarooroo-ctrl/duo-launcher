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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private val CompanionBgTop = Color(0xFF0F1522)
private val CompanionBgBottom = Color(0xFF090D16)
private val SurfaceCardBg = Color(0xFF161F31)
private val SurfaceCardBgAlt = Color(0xFF1A253A)
private val AccentSky = Color(0xFF7DD3FC)
private val AccentMint = Color(0xFF8BE28B)
private val AccentAmber = Color(0xFFFFD166)
private val AccentLavender = Color(0xFFB39DDB)
private val DangerRed = Color(0xFFE05A64)

private val COMPANION_SLOT_NAMES = listOf("右侧大卡", "快捷 1", "快捷 2", "快捷 3")

private enum class SettingsTab(val label: String) {
    MAIN_CARDS("主屏卡片"),
    COMPANION_CARDS("副屏卡片"),
    SOUND_SYSTEM("声音与系统")
}

private enum class ImagePickTarget {
    MAIN_CARD_DRAFT,
    COMPANION_SLOT_DRAFT
}

private enum class AppPickTarget {
    MAIN_CARD_DRAFT,
    COMPANION_SLOT_DRAFT
}

private data class MainCardDraft(
    val editingCardId: String?,
    val title: String,
    val actionType: CardActionType,
    val packageName: String?,
    val builtinDrawableName: String?,
    val accentHex: Long,
    val pendingImageUri: Uri? = null,
    val clearExistingCustomImage: Boolean = false
)

private data class CompanionSlotDraft(
    val slotIndex: Int,
    val title: String,
    val packageName: String?,
    val launchTarget: LaunchDisplayTarget = LaunchDisplayTarget.BOTTOM,
    val pendingImageUri: Uri? = null,
    val clearExistingCustomImage: Boolean = false
)

private data class DeviceMetrics(
    val batteryPct: Int = -1,
    val isCharging: Boolean = false,
    val ramUsedPct: Int = 0,
    val ramUsedFraction: Float = 0f,
    val ramAvailText: String = "--",
    val storageUsedPct: Int = 0,
    val storageUsedFraction: Float = 0f,
    val storageAvailText: String = "--",
    val displayCount: Int = 1,
    val isDefaultHome: Boolean = false
)

@Composable
fun BottomCompanionRoot(
    onOpenDefaultLauncherPicker: () -> Unit,
    onLaunchCompanionApp: (String, LaunchDisplayTarget) -> Unit
) {
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        LauncherStore.ensureInitialized(context)
    }

    var inSettings by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(SettingsTab.MAIN_CARDS) }
    var mainCardDraft by remember { mutableStateOf<MainCardDraft?>(null) }
    var companionSlotDraft by remember {
        val slot0 = LauncherStore.companionSlots.getOrElse(0) { CompanionQuickCard() }
        mutableStateOf(
            CompanionSlotDraft(
                slotIndex = 0,
                title = slot0.title,
                packageName = slot0.packageName,
                launchTarget = slot0.launchTarget
            )
        )
    }
    var appPickTarget by remember { mutableStateOf<AppPickTarget?>(null) }
    var pendingImageTarget by remember { mutableStateOf<ImagePickTarget?>(null) }
    var pendingDeleteCard by remember { mutableStateOf<LauncherCard?>(null) }

    DisposableEffect(Unit) {
        LauncherControlBridge.registerBottomDashboardReset {
            LauncherControlBridge.isBottomTextInputFocused = false
            appPickTarget = null
            mainCardDraft = null
            pendingDeleteCard = null
            inSettings = false
        }
        onDispose { LauncherControlBridge.unregisterBottomDashboardReset() }
    }

    val deviceMetrics = rememberDeviceMetrics(context)

    val loadCompanionSlotDraft: (Int) -> Unit = { slotIndex ->
        val slot = LauncherStore.companionSlots.getOrElse(slotIndex) { CompanionQuickCard() }
        companionSlotDraft = CompanionSlotDraft(
            slotIndex = slotIndex,
            title = slot.title,
            packageName = slot.packageName,
            launchTarget = slot.launchTarget
        )
    }

    val onImageSelected: (Uri?) -> Unit = { uri ->
        val target = pendingImageTarget
        pendingImageTarget = null
        if (uri != null) {
            when (target) {
                ImagePickTarget.MAIN_CARD_DRAFT -> {
                    mainCardDraft = mainCardDraft?.copy(
                        pendingImageUri = uri,
                        clearExistingCustomImage = false
                    )
                }
                ImagePickTarget.COMPANION_SLOT_DRAFT -> {
                    companionSlotDraft = companionSlotDraft.copy(
                        pendingImageUri = uri,
                        clearExistingCustomImage = false
                    )
                }
                null -> Unit
            }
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

    val requestImagePick: (ImagePickTarget) -> Unit = { target ->
        pendingImageTarget = target
        runCatching {
            mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }.onFailure {
            fallbackPicker.launch("image/*")
        }
    }

    val openSettingsAt: (SettingsTab, Int?) -> Unit = { tab, companionSlotIdx ->
        loadCompanionSlotDraft(companionSlotIdx ?: 0)
        mainCardDraft = null
        appPickTarget = null
        activeTab = tab
        inSettings = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(CompanionBgTop, CompanionBgBottom)))
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        when {
            !inSettings -> {
                BottomDashboardScreen(
                    metrics = deviceMetrics,
                    companionSlots = LauncherStore.companionSlots,
                    artworkVersion = LauncherStore.artworkVersion,
                    onClickCompanionSlot = { slotIndex ->
                        val slot = LauncherStore.companionSlots.getOrElse(slotIndex) { CompanionQuickCard() }
                        val pkg = slot.packageName
                        if (pkg.isNullOrBlank()) {
                            val name = COMPANION_SLOT_NAMES.getOrElse(slotIndex) { "快捷卡片" }
                            Toast.makeText(context, "请先设置「$name」", Toast.LENGTH_SHORT).show()
                            openSettingsAt(SettingsTab.COMPANION_CARDS, slotIndex)
                        } else {
                            onLaunchCompanionApp(pkg, slot.launchTarget)
                        }
                    },
                    onOpenSettings = { openSettingsAt(SettingsTab.MAIN_CARDS, 0) }
                )
            }

            appPickTarget != null -> {
                val target = appPickTarget!!
                val curAction = if (target == AppPickTarget.MAIN_CARD_DRAFT) {
                    mainCardDraft?.actionType ?: CardActionType.APP
                } else {
                    CardActionType.APP
                }
                val curPkg = if (target == AppPickTarget.MAIN_CARD_DRAFT) {
                    mainCardDraft?.packageName
                } else {
                    companionSlotDraft.packageName
                }
                AppLinkPickerScreen(
                    allowAllApps = target == AppPickTarget.MAIN_CARD_DRAFT,
                    currentActionType = curAction,
                    currentPackageName = curPkg,
                    onBack = { appPickTarget = null },
                    onSelectAllApps = {
                        val draft = mainCardDraft
                        if (draft != null) {
                            mainCardDraft = draft.copy(
                                title = draft.title.ifBlank { "全部 App" },
                                actionType = CardActionType.ALL_APPS,
                                packageName = null
                            )
                        }
                        appPickTarget = null
                    },
                    onSelectApp = { app ->
                        when (target) {
                            AppPickTarget.MAIN_CARD_DRAFT -> {
                                val draft = mainCardDraft
                                if (draft != null) {
                                    mainCardDraft = draft.copy(
                                        title = draft.title.ifBlank { app.label },
                                        actionType = CardActionType.APP,
                                        packageName = app.packageName
                                    )
                                }
                            }
                            AppPickTarget.COMPANION_SLOT_DRAFT -> {
                                companionSlotDraft = companionSlotDraft.copy(
                                    title = companionSlotDraft.title.ifBlank { app.label },
                                    packageName = app.packageName
                                )
                            }
                        }
                        appPickTarget = null
                    },
                    onClearBinding = {
                        when (target) {
                            AppPickTarget.MAIN_CARD_DRAFT -> {
                                mainCardDraft = mainCardDraft?.copy(
                                    actionType = CardActionType.APP,
                                    packageName = null
                                )
                            }
                            AppPickTarget.COMPANION_SLOT_DRAFT -> {
                                companionSlotDraft = companionSlotDraft.copy(packageName = null)
                            }
                        }
                        appPickTarget = null
                    }
                )
            }

            mainCardDraft != null -> {
                val draft = mainCardDraft!!
                MainCardEditorScreen(
                    draft = draft,
                    artworkVersion = LauncherStore.artworkVersion,
                    onDraftChange = { mainCardDraft = it },
                    onPickImage = { requestImagePick(ImagePickTarget.MAIN_CARD_DRAFT) },
                    onPickAppLink = { appPickTarget = AppPickTarget.MAIN_CARD_DRAFT },
                    onCancel = { mainCardDraft = null },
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
                            Toast.makeText(context, "已添加主屏标签卡", Toast.LENGTH_SHORT).show()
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
                            Toast.makeText(context, "已保存主屏标签卡", Toast.LENGTH_SHORT).show()
                        }
                        mainCardDraft = null
                    },
                    onRequestDelete = draft.editingCardId?.let { editId ->
                        {
                            pendingDeleteCard = LauncherStore.cards.firstOrNull { it.id == editId }
                        }
                    }
                )
            }

            else -> {
                SettingsHubScreen(
                    activeTab = activeTab,
                    onSelectTab = { activeTab = it },
                    onExitSettings = {
                        LauncherControlBridge.isBottomTextInputFocused = false
                        inSettings = false
                    },
                    cards = LauncherStore.cards,
                    artworkVersion = LauncherStore.artworkVersion,
                    onAddMainCard = {
                        val nextAccent = CARD_ACCENT_PALETTE[LauncherStore.cards.size % CARD_ACCENT_PALETTE.size]
                        mainCardDraft = MainCardDraft(
                            editingCardId = null,
                            title = "",
                            actionType = CardActionType.APP,
                            packageName = null,
                            builtinDrawableName = null,
                            accentHex = nextAccent
                        )
                    },
                    onEditMainCard = { card ->
                        mainCardDraft = MainCardDraft(
                            editingCardId = card.id,
                            title = card.title,
                            actionType = card.actionType,
                            packageName = card.packageName,
                            builtinDrawableName = card.builtinDrawableName,
                            accentHex = card.accentHex
                        )
                    },
                    onMoveMainCardUp = { card -> LauncherStore.moveCard(context, card.id, -1) },
                    onMoveMainCardDown = { card -> LauncherStore.moveCard(context, card.id, +1) },
                    onRequestDeleteMainCard = { card -> pendingDeleteCard = card },
                    companionSlotDraft = companionSlotDraft,
                    onSelectCompanionSlot = { idx -> loadCompanionSlotDraft(idx) },
                    onCompanionDraftChange = { companionSlotDraft = it },
                    onPickCompanionImage = { requestImagePick(ImagePickTarget.COMPANION_SLOT_DRAFT) },
                    onPickCompanionApp = { appPickTarget = AppPickTarget.COMPANION_SLOT_DRAFT },
                    onSaveCompanionSlot = { draftToSave ->
                        LauncherStore.updateCompanionSlot(
                            context = context,
                            slotIndex = draftToSave.slotIndex,
                            title = draftToSave.title,
                            packageName = draftToSave.packageName,
                            launchTarget = draftToSave.launchTarget,
                            newImageUri = draftToSave.pendingImageUri,
                            clearCustomImage = draftToSave.clearExistingCustomImage
                        )
                        loadCompanionSlotDraft(draftToSave.slotIndex)
                        val slotName = COMPANION_SLOT_NAMES.getOrElse(draftToSave.slotIndex) { "快捷卡片" }
                        Toast.makeText(context, "已保存「$slotName」", Toast.LENGTH_SHORT).show()
                    },
                    isDefaultHome = deviceMetrics.isDefaultHome,
                    onOpenDefaultLauncherPicker = onOpenDefaultLauncherPicker,
                    sfxEnabled = LauncherStore.sfxEnabled,
                    onToggleSfx = { LauncherStore.setSfxEnabled(context, it) },
                    snowBgmEnabled = LauncherStore.snowBgmEnabled,
                    onToggleSnowBgm = { LauncherStore.setSnowBgmEnabled(context, it) }
                )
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
                            if (mainCardDraft?.editingCardId == toDelete.id) {
                                mainCardDraft = null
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
private fun rememberDeviceMetrics(context: Context): DeviceMetrics {
    var batteryPct by remember { mutableIntStateOf(-1) }
    var isCharging by remember { mutableStateOf(false) }
    var ramUsedPct by remember { mutableIntStateOf(0) }
    var ramUsedFraction by remember { mutableFloatStateOf(0f) }
    var ramAvailText by remember { mutableStateOf("--") }
    var storageUsedPct by remember { mutableIntStateOf(0) }
    var storageUsedFraction by remember { mutableFloatStateOf(0f) }
    var storageAvailText by remember { mutableStateOf("--") }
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
            val snap = withContext(Dispatchers.IO) {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                am.getMemoryInfo(memInfo)
                val totalRamBytes = memInfo.totalMem.coerceAtLeast(1L)
                val usedRamBytes = (totalRamBytes - memInfo.availMem).coerceAtLeast(0L)
                val ramFrac = (usedRamBytes.toFloat() / totalRamBytes.toFloat()).coerceIn(0f, 1f)
                val ramPct = (ramFrac * 100f).toInt().coerceIn(0, 100)
                val availRamGb = memInfo.availMem / (1024f * 1024f * 1024f)
                val totalRamGb = totalRamBytes / (1024f * 1024f * 1024f)
                val ramAvail = String.format(Locale.US, "余 %.1f/%.0fG", availRamGb, totalRamGb)

                val stat = StatFs(context.filesDir.absolutePath)
                val totalDiskBytes = stat.totalBytes.coerceAtLeast(1L)
                val usedDiskBytes = (totalDiskBytes - stat.availableBytes).coerceAtLeast(0L)
                val diskFrac = (usedDiskBytes.toFloat() / totalDiskBytes.toFloat()).coerceIn(0f, 1f)
                val diskPct = (diskFrac * 100f).toInt().coerceIn(0, 100)
                val availDiskGb = stat.availableBytes / (1024f * 1024f * 1024f)
                val totalDiskGb = totalDiskBytes / (1024f * 1024f * 1024f)
                val diskAvail = String.format(Locale.US, "余 %.0f/%.0fG", availDiskGb, totalDiskGb)

                val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                val count = dm.displays.size
                val defHome = isCurrentDefaultLauncher(context)
                DeviceMetrics(
                    ramUsedPct = ramPct,
                    ramUsedFraction = ramFrac,
                    ramAvailText = ramAvail,
                    storageUsedPct = diskPct,
                    storageUsedFraction = diskFrac,
                    storageAvailText = diskAvail,
                    displayCount = count,
                    isDefaultHome = defHome
                )
            }
            ramUsedPct = snap.ramUsedPct
            ramUsedFraction = snap.ramUsedFraction
            ramAvailText = snap.ramAvailText
            storageUsedPct = snap.storageUsedPct
            storageUsedFraction = snap.storageUsedFraction
            storageAvailText = snap.storageAvailText
            displayCount = snap.displayCount
            isDefaultHome = snap.isDefaultHome
            delay(5000L)
        }
    }

    return DeviceMetrics(
        batteryPct = batteryPct,
        isCharging = isCharging,
        ramUsedPct = ramUsedPct,
        ramUsedFraction = ramUsedFraction,
        ramAvailText = ramAvailText,
        storageUsedPct = storageUsedPct,
        storageUsedFraction = storageUsedFraction,
        storageAvailText = storageAvailText,
        displayCount = displayCount,
        isDefaultHome = isDefaultHome
    )
}

@Composable
private fun BottomDashboardScreen(
    metrics: DeviceMetrics,
    companionSlots: List<CompanionQuickCard>,
    artworkVersion: Int,
    onClickCompanionSlot: (Int) -> Unit,
    onOpenSettings: () -> Unit
) {
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1000L)
        }
    }

    val timeFormat = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dateFormat = remember { SimpleDateFormat("M月d日", Locale.CHINA) }
    val timeText = remember(nowMillis / 1000L) { timeFormat.format(Date(nowMillis)) }
    val dateText = remember(nowMillis / 60000L) {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val week = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> "周日"
            Calendar.MONDAY -> "周一"
            Calendar.TUESDAY -> "周二"
            Calendar.WEDNESDAY -> "周三"
            Calendar.THURSDAY -> "周四"
            Calendar.FRIDAY -> "周五"
            Calendar.SATURDAY -> "周六"
            else -> ""
        }
        "${dateFormat.format(Date(nowMillis))} · $week"
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Left Column: Compact Clock Card + 3 Quick Custom Cards + 3 Liquid Status Tiles
        Column(
            modifier = Modifier
                .weight(1.32f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Compact Date & Time Card (weather removed)
            val clockShape = RoundedCornerShape(18.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.54f)
                    .clip(clockShape)
                    .border(1.dp, Color.White.copy(alpha = 0.13f), clockShape)
            ) {
                ClockAuroraBackdrop()

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = timeText,
                        color = Color.White,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = dateText,
                            color = Color.White.copy(alpha = 0.88f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (metrics.displayCount > 1) AccentMint else AccentAmber)
                            )
                            Text(
                                text = if (metrics.displayCount > 1) "双屏在线" else "单屏模式",
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            // 2. Three Customizable Quick Cards directly below the Date & Time card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.76f),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (slotIndex in 1..3) {
                    val slot = companionSlots.getOrElse(slotIndex) { CompanionQuickCard() }
                    CompanionQuickCardTile(
                        slotIndex = slotIndex,
                        card = slot,
                        artworkVersion = artworkVersion,
                        compact = true,
                        onClick = { onClickCompanionSlot(slotIndex) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            }

            // 3. Liquid-Filled Percentage Tiles (Battery / RAM / Storage)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.70f),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val batteryFraction = if (metrics.batteryPct >= 0) metrics.batteryPct / 100f else 0f
                val batteryLiquidColor = when {
                    metrics.isCharging -> Color(0xFF34D399)
                    metrics.batteryPct in 0..20 -> Color(0xFFF87171)
                    metrics.batteryPct in 21..40 -> Color(0xFFFBBF24)
                    else -> Color(0xFF4ADE80)
                }
                LiquidMetricTile(
                    label = "电量",
                    value = if (metrics.batteryPct >= 0) "${metrics.batteryPct}%" else "--",
                    sub = if (metrics.isCharging) "⚡ 充电中" else "剩余电量",
                    fillFraction = batteryFraction,
                    liquidColor = batteryLiquidColor,
                    showBubbles = metrics.isCharging,
                    phaseOffset = 0.0f,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                LiquidMetricTile(
                    label = "内存",
                    value = "${metrics.ramUsedPct}%",
                    sub = metrics.ramAvailText,
                    fillFraction = metrics.ramUsedFraction,
                    liquidColor = Color(0xFFF59E0B),
                    showBubbles = false,
                    phaseOffset = 2.1f,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                LiquidMetricTile(
                    label = "空间",
                    value = "${metrics.storageUsedPct}%",
                    sub = metrics.storageAvailText,
                    fillFraction = metrics.storageUsedFraction,
                    liquidColor = Color(0xFFA78BFA),
                    showBubbles = false,
                    phaseOffset = 4.2f,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        }

        // Right Column: Primary Large Custom Card (slot 0) + Settings Entry
        Column(
            modifier = Modifier
                .weight(0.74f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val slot0 = companionSlots.getOrElse(0) { CompanionQuickCard() }
            CompanionQuickCardTile(
                slotIndex = 0,
                card = slot0,
                artworkVersion = artworkVersion,
                compact = false,
                onClick = { onClickCompanionSlot(0) },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.42f)
            )

            // Dedicated Settings Entry Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.58f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(SurfaceCardBgAlt)
                    .border(1.dp, AccentSky.copy(alpha = 0.34f), RoundedCornerShape(18.dp))
                    .clickable { onOpenSettings() }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                CompanionGearIcon(tint = AccentSky, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "设置",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "卡片 · 声音 · 系统",
                        color = Color.White.copy(alpha = 0.56f),
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun CompanionQuickCardTile(
    slotIndex: Int,
    card: CompanionQuickCard,
    artworkVersion: Int,
    compact: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val artId = remember(slotIndex) { companionSlotArtworkId(slotIndex) }
    val bitmap = remember(artId, artworkVersion) {
        LauncherStore.getCachedCardBitmap(context, artId)
    }
    val defaultName = COMPANION_SLOT_NAMES.getOrElse(slotIndex) { "快捷卡片" }
    val resolvedLabel = remember(card.title, card.packageName, defaultName) {
        when {
            card.title.isNotBlank() -> card.title
            !card.packageName.isNullOrBlank() -> resolveAppLabel(context, card.packageName) ?: card.packageName
            else -> defaultName
        }
    }

    val shape = RoundedCornerShape(if (compact) 16.dp else 20.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF1E2B43), Color(0xFF111827))
                )
            )
            .border(
                width = 1.2.dp,
                color = if (card.packageName != null) AccentSky.copy(alpha = 0.45f)
                else Color.White.copy(alpha = 0.13f),
                shape = shape
            )
            .clickable { onClick() }
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = resolvedLabel,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(bottom = if (compact) 16.dp else 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 34.dp else 48.dp)
                        .clip(CircleShape)
                        .background(AccentSky.copy(alpha = 0.18f))
                        .border(1.dp, AccentSky.copy(alpha = 0.42f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (card.packageName != null) {
                            resolvedLabel.take(2).uppercase()
                        } else {
                            "+"
                        },
                        color = Color.White,
                        fontSize = if (compact) 14.sp else 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (!compact && card.packageName == null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "点此设置副屏卡片",
                        color = Color.White.copy(alpha = 0.60f),
                        fontSize = 11.sp
                    )
                }
            }
        }

        // Bottom subtle dark gradient scrim + label
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(if (compact) 0.50f else 0.44f)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xD9070B14))
                    )
                )
        )

        Text(
            text = resolvedLabel,
            color = Color.White.copy(alpha = 0.94f),
            fontSize = if (compact) 11.sp else 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = if (compact) 8.dp else 12.dp, vertical = if (compact) 7.dp else 10.dp)
        )
    }
}

@Composable
private fun CompanionGearIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outerR = size.minDimension * 0.44f
        val innerR = size.minDimension * 0.29f
        val teeth = 8
        val path = Path()

        for (i in 0 until teeth * 4) {
            val angle = Math.toRadians((i * 360.0) / (teeth * 4))
            val r = when (i % 4) {
                0, 1 -> outerR
                else -> innerR
            }
            val x = cx + (r * cos(angle)).toFloat()
            val y = cy + (r * sin(angle)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()

        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = 1.8.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round)
        )
        drawCircle(
            color = tint,
            radius = size.minDimension * 0.14f,
            center = Offset(cx, cy),
            style = Stroke(width = 1.8.dp.toPx())
        )
    }
}

@Composable
private fun SettingsHubScreen(
    activeTab: SettingsTab,
    onSelectTab: (SettingsTab) -> Unit,
    onExitSettings: () -> Unit,
    cards: List<LauncherCard>,
    artworkVersion: Int,
    onAddMainCard: () -> Unit,
    onEditMainCard: (LauncherCard) -> Unit,
    onMoveMainCardUp: (LauncherCard) -> Unit,
    onMoveMainCardDown: (LauncherCard) -> Unit,
    onRequestDeleteMainCard: (LauncherCard) -> Unit,
    companionSlotDraft: CompanionSlotDraft,
    onSelectCompanionSlot: (Int) -> Unit,
    onCompanionDraftChange: (CompanionSlotDraft) -> Unit,
    onPickCompanionImage: () -> Unit,
    onPickCompanionApp: () -> Unit,
    onSaveCompanionSlot: (CompanionSlotDraft) -> Unit,
    isDefaultHome: Boolean,
    onOpenDefaultLauncherPicker: () -> Unit,
    sfxEnabled: Boolean,
    onToggleSfx: (Boolean) -> Unit,
    snowBgmEnabled: Boolean,
    onToggleSnowBgm: (Boolean) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Settings Top Navigation Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF0C111C))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SettingsTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(
                                if (selected) AccentSky else Color.White.copy(alpha = 0.08f)
                            )
                            .clickable { onSelectTab(tab) }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = tab.label,
                            color = if (selected) Color(0xFF0A1220) else Color.White.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable { onExitSettings() }
                    .padding(horizontal = 13.dp, vertical = 7.dp)
            ) {
                Text("返回看板", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color.White.copy(alpha = 0.08f))
        )

        when (activeTab) {
            SettingsTab.MAIN_CARDS -> {
                MainCardManagementSection(
                    cards = cards,
                    artworkVersion = artworkVersion,
                    onAddCard = onAddMainCard,
                    onEditCard = onEditMainCard,
                    onMoveUp = onMoveMainCardUp,
                    onMoveDown = onMoveMainCardDown,
                    onRequestDelete = onRequestDeleteMainCard
                )
            }

            SettingsTab.COMPANION_CARDS -> {
                CompanionSlotsSettingsSection(
                    draft = companionSlotDraft,
                    artworkVersion = artworkVersion,
                    onSelectSlot = onSelectCompanionSlot,
                    onDraftChange = onCompanionDraftChange,
                    onPickImage = onPickCompanionImage,
                    onPickApp = onPickCompanionApp,
                    onSave = { onSaveCompanionSlot(companionSlotDraft) }
                )
            }

            SettingsTab.SOUND_SYSTEM -> {
                SoundAndSystemSection(
                    isDefaultHome = isDefaultHome,
                    onOpenDefaultLauncherPicker = onOpenDefaultLauncherPicker,
                    sfxEnabled = sfxEnabled,
                    onToggleSfx = onToggleSfx,
                    snowBgmEnabled = snowBgmEnabled,
                    onToggleSnowBgm = onToggleSnowBgm
                )
            }
        }
    }
}

@Composable
private fun MainCardManagementSection(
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
            .padding(horizontal = 16.dp, vertical = 12.dp)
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
                    text = "主屏标签卡",
                    color = Color.White,
                    fontSize = 16.sp,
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
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (cards.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "主屏还没有任何标签卡",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(AccentSky)
                            .clickable { onAddCard() }
                            .padding(horizontal = 18.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = "+ 添加第一张标签卡",
                            color = Color(0xFF0A1220),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(9.dp),
                contentPadding = PaddingValues(bottom = 14.dp),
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
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MiniCardThumbnail(
                            card = card,
                            customBitmap = customBitmap,
                            modifier = Modifier.size(width = 42.dp, height = 54.dp)
                        )

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = card.title,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = targetDesc,
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OrderButton(symbol = "↑", enabled = index > 0, onClick = { onMoveUp(card) })
                            OrderButton(symbol = "↓", enabled = index < cards.lastIndex, onClick = { onMoveDown(card) })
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
private fun CompanionSlotsSettingsSection(
    draft: CompanionSlotDraft,
    artworkVersion: Int,
    onSelectSlot: (Int) -> Unit,
    onDraftChange: (CompanionSlotDraft) -> Unit,
    onPickImage: () -> Unit,
    onPickApp: () -> Unit,
    onSave: () -> Unit
) {
    val context = LocalContext.current
    val artId = remember(draft.slotIndex) { companionSlotArtworkId(draft.slotIndex) }

    DisposableEffect(Unit) {
        onDispose { LauncherControlBridge.isBottomTextInputFocused = false }
    }

    val pendingBitmapState = produceState<ImageBitmap?>(initialValue = null, key1 = draft.pendingImageUri) {
        value = draft.pendingImageUri?.let { uri ->
            withContext(Dispatchers.IO) { decodePreviewBitmap(context, uri) }
        }
    }
    val pendingBitmap = pendingBitmapState.value

    val existingBitmap = remember(artId, artworkVersion, draft.clearExistingCustomImage) {
        if (!draft.clearExistingCustomImage) LauncherStore.getCachedCardBitmap(context, artId)
        else null
    }
    val hasImage = draft.pendingImageUri != null ||
        (!draft.clearExistingCustomImage && hasCustomCardImage(context, artId))

    val appLabel = remember(draft.packageName) {
        val pkg = draft.packageName
        if (pkg.isNullOrBlank()) null else resolveAppLabel(context, pkg) ?: pkg
    }
    val slotDisplayName = COMPANION_SLOT_NAMES.getOrElse(draft.slotIndex) { "快捷卡片" }
    val previewTitle = draft.title.ifBlank { appLabel ?: slotDisplayName }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 4-Slot Selector Row + Save Button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                COMPANION_SLOT_NAMES.forEachIndexed { idx, name ->
                    val isCurrent = idx == draft.slotIndex
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (isCurrent) AccentSky.copy(alpha = 0.28f)
                                else Color.White.copy(alpha = 0.07f)
                            )
                            .border(
                                1.dp,
                                if (isCurrent) AccentSky else Color.White.copy(alpha = 0.12f),
                                RoundedCornerShape(8.dp)
                            )
                            .clickable { onSelectSlot(idx) }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = name,
                            color = if (isCurrent) Color.White else Color.White.copy(alpha = 0.72f),
                            fontSize = 12.sp,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(AccentSky)
                    .clickable { onSave() }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text("保存", color = Color(0xFF0A1220), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Image selection + live preview
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SurfaceCardBg)
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val previewShape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .size(width = 88.dp, height = if (draft.slotIndex == 0) 110.dp else 88.dp)
                    .clip(previewShape)
                    .background(Brush.verticalGradient(listOf(Color(0xFF1F2D46), Color(0xFF101726))))
                    .border(1.2.dp, AccentSky.copy(alpha = 0.5f), previewShape)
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
                    existingBitmap != null -> {
                        Image(
                            bitmap = existingBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    else -> {
                        Text(
                            text = "+",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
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
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD070B14))))
                )
                Text(
                    text = previewTitle,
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
                Text("1. 选择「$slotDisplayName」图片", color = AccentSky, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = when {
                        draft.pendingImageUri != null -> "已选新图片（点右上角保存生效）"
                        hasImage -> "当前：已设置自定义图片"
                        else -> "未设置图片（使用默认样式）"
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
                    if (hasImage) {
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
                            Text("清除图片", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // Custom Label
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SurfaceCardBg)
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                .padding(14.dp)
        ) {
            Text("2. 卡片名称（选填）", color = AccentSky, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = draft.title,
                onValueChange = { onDraftChange(draft.copy(title = it)) },
                singleLine = true,
                placeholder = {
                    Text("留空则显示已绑定的 App 名称", color = Color.White.copy(alpha = 0.4f), fontSize = 13.sp)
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
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { LauncherControlBridge.isBottomTextInputFocused = it.isFocused }
            )
        }

        // App Link
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SurfaceCardBg)
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                .clickable { onPickApp() }
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("3. 选择链接 App", color = AccentSky, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = appLabel ?: "未绑定 App",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = draft.packageName ?: "点击右侧选择要打开的应用",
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
                    .clickable { onPickApp() }
                    .padding(horizontal = 14.dp, vertical = 9.dp)
            ) {
                Text("选择 App", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        // Launch Display Target Selector
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SurfaceCardBg)
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                .padding(14.dp)
        ) {
            Text("4. 默认打开屏幕", color = AccentSky, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val isBottom = draft.launchTarget == LaunchDisplayTarget.BOTTOM
                val isMain = draft.launchTarget == LaunchDisplayTarget.MAIN
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isBottom) AccentSky else Color.White.copy(alpha = 0.08f))
                        .clickable { onDraftChange(draft.copy(launchTarget = LaunchDisplayTarget.BOTTOM)) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "在副屏打开",
                        color = if (isBottom) Color(0xFF0A1220) else Color.White.copy(alpha = 0.82f),
                        fontSize = 13.sp,
                        fontWeight = if (isBottom) FontWeight.Bold else FontWeight.Medium
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isMain) AccentSky else Color.White.copy(alpha = 0.08f))
                        .clickable { onDraftChange(draft.copy(launchTarget = LaunchDisplayTarget.MAIN)) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "在主屏打开",
                        color = if (isMain) Color(0xFF0A1220) else Color.White.copy(alpha = 0.82f),
                        fontSize = 13.sp,
                        fontWeight = if (isMain) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun SoundAndSystemSection(
    isDefaultHome: Boolean,
    onOpenDefaultLauncherPicker: () -> Unit,
    sfxEnabled: Boolean,
    onToggleSfx: (Boolean) -> Unit,
    snowBgmEnabled: Boolean,
    onToggleSnowBgm: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Audio & Lo-Fi BGM Settings Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SurfaceCardBg)
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("声音与氛围设置", color = AccentSky, fontSize = 15.sp, fontWeight = FontWeight.Bold)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleSfx(!sfxEnabled) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("主屏操作音效", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "切换卡片、确认启动、返回时播放轻脆提示音",
                        color = Color.White.copy(alpha = 0.56f),
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = sfxEnabled,
                    onCheckedChange = onToggleSfx,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF0A1220),
                        checkedTrackColor = AccentSky,
                        uncheckedThumbColor = Color.White.copy(alpha = 0.72f),
                        uncheckedTrackColor = Color.White.copy(alpha = 0.16f)
                    )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color.White.copy(alpha = 0.08f))
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleSnowBgm(!snowBgmEnabled) },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("冬日 Lo-Fi 背景音乐", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "舒缓循环的 Lo-Fi 氛围电钢音乐，进入游戏自动暂停",
                        color = Color.White.copy(alpha = 0.56f),
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = snowBgmEnabled,
                    onCheckedChange = onToggleSnowBgm,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF0A1220),
                        checkedTrackColor = AccentSky,
                        uncheckedThumbColor = Color.White.copy(alpha = 0.72f),
                        uncheckedTrackColor = Color.White.copy(alpha = 0.16f)
                    )
                )
            }
        }

        // Default Launcher Card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SurfaceCardBg)
                .border(
                    1.dp,
                    if (isDefaultHome) AccentMint.copy(alpha = 0.45f) else AccentSky.copy(alpha = 0.35f),
                    RoundedCornerShape(14.dp)
                )
                .clickable { onOpenDefaultLauncherPicker() }
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "系统默认启动器",
                    color = if (isDefaultHome) AccentMint else AccentSky,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = if (isDefaultHome) "Patten Launcher 当前已是系统默认桌面" else "点按打开系统默认主屏幕设置",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(
                        if (isDefaultHome) AccentMint.copy(alpha = 0.22f)
                        else AccentSky.copy(alpha = 0.24f)
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (isDefaultHome) "已设为默认✓" else "去设置",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // Control Tip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.04f))
                .padding(14.dp)
        ) {
            Text("按键说明", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "方向键左右 / L1 / R1 切换主屏卡片，A 键直接启动主屏应用；副屏全程使用触控操作，不再抢占实体按键。",
                color = Color.White.copy(alpha = 0.56f),
                fontSize = 12.sp
            )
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
private fun MainCardEditorScreen(
    draft: MainCardDraft,
    artworkVersion: Int,
    onDraftChange: (MainCardDraft) -> Unit,
    onPickImage: () -> Unit,
    onPickAppLink: () -> Unit,
    onCancel: () -> Unit,
    onSave: (MainCardDraft) -> Unit,
    onRequestDelete: (() -> Unit)?
) {
    val context = LocalContext.current
    val isEditing = draft.editingCardId != null

    DisposableEffect(Unit) {
        onDispose { LauncherControlBridge.isBottomTextInputFocused = false }
    }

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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isEditing) "编辑主屏标签卡" else "新增主屏标签卡",
                color = Color.White,
                fontSize = 17.sp,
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
                    Text("1. 选择图片", color = AccentSky, fontSize = 14.sp, fontWeight = FontWeight.Bold)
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
                Text("2. 自定义标签名", color = AccentSky, fontSize = 14.sp, fontWeight = FontWeight.Bold)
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { LauncherControlBridge.isBottomTextInputFocused = it.isFocused }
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
                    Text("3. 选择 App 链接", color = AccentSky, fontSize = 14.sp, fontWeight = FontWeight.Bold)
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
    allowAllApps: Boolean,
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

    DisposableEffect(Unit) {
        onDispose { LauncherControlBridge.isBottomTextInputFocused = false }
    }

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
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { LauncherControlBridge.isBottomTextInputFocused = it.isFocused }
        )

        Spacer(modifier = Modifier.height(10.dp))

        if (allowAllApps) {
            val allAppsSelected = currentActionType == CardActionType.ALL_APPS
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (allAppsSelected) Color(0xFF282246) else Color(0xFF1D1B30))
                    .border(
                        width = if (allAppsSelected) 1.5.dp else 1.dp,
                        color = AccentLavender.copy(alpha = if (allAppsSelected) 0.85f else 0.4f),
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
        }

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
