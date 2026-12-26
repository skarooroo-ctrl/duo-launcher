package com.patten.duolauncher

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.StatFs
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

private const val PREFS_NAME = "duo_launcher_bindings"

data class ConsoleCard(
    val id: String,
    val title: String,
    val accent: Color,
    val bgTop: Color,
    val bgBottom: Color,
    val drawableRes: Int? = null,
    val defaultPackage: String? = null,
    val opensAllApps: Boolean = false
)

data class InstalledAppItem(
    val label: String,
    val packageName: String,
    val icon: Drawable?
)

private val CONSOLE_CARDS = listOf(
    ConsoleCard("gba", "GBA", Color(0xFF8BE28B), Color(0xFF1A3A22), Color(0xFF0A160D), R.drawable.card_gba, "com.retroarch.aarch64"),
    ConsoleCard("3ds", "3DS", Color(0xFFFF6B6B), Color(0xFF3E161B), Color(0xFF140709), R.drawable.card_3ds, "io.github.rfandango.azahar"),
    ConsoleCard("switch", "Switch", Color(0xFF6CE5E8), Color(0xFF11383C), Color(0xFF071517), R.drawable.card_switch, null),
    ConsoleCard("psp", "PSP", Color(0xFFFFD166), Color(0xFF3F3010), Color(0xFF151005), R.drawable.card_psp, "org.ppsspp.ppsspp"),
    ConsoleCard("app", "Android", Color(0xFFB39DDB), Color(0xFF271C42), Color(0xFF0E0A19), null, null, opensAllApps = true)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent {
            LauncherRoot(
                onLaunchBottomCompanion = { launchCompanionOnSecondDisplay(this) },
                onOpenDefaultLauncherPicker = { openDefaultLauncherChooser(this) }
            )
        }
    }
}

class BottomCompanionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        setContent {
            CompanionStatusScreen(
                onBackToMain = {
                    val intent = Intent(this, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
                    startActivity(intent, options.toBundle())
                }
            )
        }
    }
}

private fun openDefaultLauncherChooser(context: Context) {
    val roleIntent = Intent(Settings.ACTION_HOME_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val selectorIntent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_HOME)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val launched = runCatching {
        context.startActivity(roleIntent)
        true
    }.getOrDefault(false)
    if (!launched) {
        runCatching { context.startActivity(selectorIntent) }
            .onFailure { Toast.makeText(context, "无法打开默认启动器设置", Toast.LENGTH_SHORT).show() }
    }
}

private fun isCurrentDefaultLauncher(context: Context): Boolean {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
    return resolved?.activityInfo?.packageName == context.packageName
}

private fun launchCompanionOnSecondDisplay(context: Context) {
    val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    val targetDisplay = displayManager.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
    if (targetDisplay == null) {
        Toast.makeText(context, "未检测到副屏", Toast.LENGTH_SHORT).show()
        return
    }
    val intent = Intent(context, BottomCompanionActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
    }
    val options = ActivityOptions.makeBasic().setLaunchDisplayId(targetDisplay.displayId)
    context.startActivity(intent, options.toBundle())
}

private fun loadBoundPackage(context: Context, card: ConsoleCard): String? {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return if (prefs.contains(card.id)) prefs.getString(card.id, null) else card.defaultPackage
}

private fun saveBoundPackage(context: Context, cardId: String, packageName: String?) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(cardId, packageName)
        .apply()
}

private fun customCardFile(context: Context, cardId: String): File {
    val dir = File(context.filesDir, "cards")
    if (!dir.exists()) dir.mkdirs()
    return File(dir, "card_$cardId.jpg")
}

private fun saveCustomCardImage(context: Context, cardId: String, uri: Uri): Boolean {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide / sample > 1200) sample *= 2

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return false

        val outFile = customCardFile(context, cardId)
        FileOutputStream(outFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
        }
        bitmap.recycle()
        true
    }.getOrDefault(false)
}

private fun clearCustomCardImage(context: Context, cardId: String) {
    val file = customCardFile(context, cardId)
    if (file.exists()) file.delete()
}

private fun loadCustomCardBitmap(context: Context, cardId: String): ImageBitmap? {
    val file = customCardFile(context, cardId)
    if (!file.exists()) return null
    return runCatching {
        BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
    }.getOrNull()
}

private fun queryLaunchableApps(context: Context): List<InstalledAppItem> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolves = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, 0)
    }
    return resolves
        .map { info ->
            InstalledAppItem(
                label = info.loadLabel(pm).toString(),
                packageName = info.activityInfo.packageName,
                icon = runCatching { info.loadIcon(pm) }.getOrNull()
            )
        }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

private fun launchCardAction(
    context: Context,
    card: ConsoleCard,
    onOpenSettings: () -> Unit,
    onOpenAllApps: () -> Unit
) {
    if (card.opensAllApps) {
        onOpenAllApps()
        return
    }
    val pkg = loadBoundPackage(context, card)
    if (pkg.isNullOrBlank()) {
        onOpenSettings()
        return
    }
    val intent = context.packageManager.getLaunchIntentForPackage(pkg)
    if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return
    }
    Toast.makeText(context, "未找到已绑定应用，请点右上角图标重选", Toast.LENGTH_SHORT).show()
}

@Composable
fun GearIcon(
    modifier: Modifier = Modifier,
    tint: Color = Color.White
) {
    Canvas(modifier = modifier.size(20.dp)) {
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
fun LauncherRoot(
    onLaunchBottomCompanion: () -> Unit,
    onOpenDefaultLauncherPicker: () -> Unit
) {
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    var showAllApps by remember { mutableStateOf(false) }
    var pickingCard by remember { mutableStateOf<ConsoleCard?>(null) }
    var bindingsVersion by remember { mutableIntStateOf(0) }
    var artworkVersion by remember { mutableIntStateOf(0) }
    var pendingArtworkCard by remember { mutableStateOf<ConsoleCard?>(null) }

    val fallbackPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val target = pendingArtworkCard
        pendingArtworkCard = null
        if (uri != null && target != null) {
            if (saveCustomCardImage(context, target.id, uri)) {
                artworkVersion++
                Toast.makeText(context, "已替换 ${target.title} 封面", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "图片读取失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        val target = pendingArtworkCard
        pendingArtworkCard = null
        if (uri != null && target != null) {
            if (saveCustomCardImage(context, target.id, uri)) {
                artworkVersion++
                Toast.makeText(context, "已替换 ${target.title} 封面", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "图片读取失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    if (showAllApps) {
        AllAppsDrawerScreen(
            onBack = { showAllApps = false },
            onLaunchApp = { pkg ->
                val intent = context.packageManager.getLaunchIntentForPackage(pkg)
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                } else {
                    Toast.makeText(context, "无法启动该应用", Toast.LENGTH_SHORT).show()
                }
            }
        )
    } else if (pickingCard != null) {
        AppPickerScreen(
            card = pickingCard!!,
            onBack = { pickingCard = null },
            onSelectPackage = { pkg ->
                saveBoundPackage(context, pickingCard!!.id, pkg)
                bindingsVersion++
                pickingCard = null
                Toast.makeText(context, "已绑定 ${pkg ?: "无"}", Toast.LENGTH_SHORT).show()
            }
        )
    } else if (showSettings) {
        ShortcutSettingsScreen(
            bindingsVersion = bindingsVersion,
            artworkVersion = artworkVersion,
            onBack = { showSettings = false },
            onSetDefaultLauncher = onOpenDefaultLauncherPicker,
            onPickForCard = { card -> pickingCard = card },
            onChangeArtwork = { card ->
                pendingArtworkCard = card
                runCatching {
                    mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }.onFailure {
                    fallbackPicker.launch("image/*")
                }
            },
            onResetArtwork = { card ->
                clearCustomCardImage(context, card.id)
                artworkVersion++
                Toast.makeText(context, "已恢复 ${card.title} 默认封面", Toast.LENGTH_SHORT).show()
            }
        )
    } else {
        TopLauncherScreen(
            artworkVersion = artworkVersion,
            onOpenSettings = { showSettings = true },
            onOpenAllApps = { showAllApps = true },
            onLaunchBottomCompanion = onLaunchBottomCompanion
        )
    }
}

@Composable
fun TopLauncherScreen(
    artworkVersion: Int,
    onOpenSettings: () -> Unit,
    onOpenAllApps: () -> Unit,
    onLaunchBottomCompanion: () -> Unit
) {
    val context = LocalContext.current
    var selectedIndex by remember { mutableIntStateOf(2) }
    val current = CONSOLE_CARDS[selectedIndex]

    val bgTopColor by animateColorAsState(
        targetValue = current.bgTop,
        animationSpec = tween(durationMillis = 360),
        label = "bgTopColor"
    )
    val bgBottomColor by animateColorAsState(
        targetValue = current.bgBottom,
        animationSpec = tween(durationMillis = 360),
        label = "bgBottomColor"
    )
    val glowColor by animateColorAsState(
        targetValue = current.accent.copy(alpha = 0.22f),
        animationSpec = tween(durationMillis = 360),
        label = "glowColor"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(bgTopColor, bgBottomColor)))
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionLeft -> {
                            selectedIndex = (selectedIndex - 1 + CONSOLE_CARDS.size) % CONSOLE_CARDS.size
                            true
                        }
                        Key.DirectionRight -> {
                            selectedIndex = (selectedIndex + 1) % CONSOLE_CARDS.size
                            true
                        }
                        Key.DirectionDown -> {
                            onLaunchBottomCompanion()
                            true
                        }
                        Key.DirectionCenter, Key.Enter, Key.ButtonA -> {
                            launchCardAction(
                                context = context,
                                card = CONSOLE_CARDS[selectedIndex],
                                onOpenSettings = onOpenSettings,
                                onOpenAllApps = onOpenAllApps
                            )
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
    ) {
        Box(
            modifier = Modifier
                .size(420.dp)
                .align(Alignment.Center)
                .background(
                    Brush.radialGradient(
                        colors = listOf(glowColor, Color.Transparent)
                    )
                )
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 12.dp, end = 22.dp)
                .size(40.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f))
                .clickable { onOpenSettings() },
            contentAlignment = Alignment.Center
        ) {
            GearIcon(tint = Color.White.copy(alpha = 0.92f))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(300.dp)
                .align(Alignment.Center),
            contentAlignment = Alignment.Center
        ) {
            CONSOLE_CARDS.forEachIndexed { index, card ->
                val offsetIndex = index - selectedIndex
                val isSelected = index == selectedIndex
                val targetX = (offsetIndex * 115).dp
                val xOffset by animateDpAsState(
                    targetValue = targetX,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 320f),
                    label = "xOffset"
                )
                val scale by animateFloatAsState(
                    targetValue = if (isSelected) 1.08f else 0.86f - abs(offsetIndex) * 0.05f,
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 320f),
                    label = "scale"
                )
                val zOrder = if (isSelected) 10f else (5f - abs(offsetIndex))
                val customBitmap = remember(card.id, artworkVersion) {
                    loadCustomCardBitmap(context, card.id)
                }

                Box(
                    modifier = Modifier
                        .offset(x = xOffset)
                        .zIndex(zOrder)
                        .scale(scale.coerceAtLeast(0.72f))
                        .width(190.dp)
                        .height(245.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(card.bgTop, card.bgBottom)))
                        .border(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) card.accent else Color.White.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(22.dp)
                        )
                        .clickable {
                            if (isSelected) {
                                launchCardAction(
                                    context = context,
                                    card = card,
                                    onOpenSettings = onOpenSettings,
                                    onOpenAllApps = onOpenAllApps
                                )
                            } else {
                                selectedIndex = index
                            }
                        }
                ) {
                    when {
                        customBitmap != null -> {
                            Image(
                                bitmap = customBitmap,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        card.drawableRes != null -> {
                            Image(
                                painter = painterResource(card.drawableRes),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ShortcutSettingsScreen(
    bindingsVersion: Int,
    artworkVersion: Int,
    onBack: () -> Unit,
    onSetDefaultLauncher: () -> Unit,
    onPickForCard: (ConsoleCard) -> Unit,
    onChangeArtwork: (ConsoleCard) -> Unit,
    onResetArtwork: (ConsoleCard) -> Unit
) {
    val context = LocalContext.current
    val slots = remember { CONSOLE_CARDS }
    val isDefaultHome = remember { isCurrentDefaultLauncher(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0F14))
            .statusBarsPadding()
            .padding(24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "快捷方式与封面设置",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable { onBack() }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text("返回主页", color = Color.White, fontSize = 14.sp)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.09f))
                .border(1.dp, Color(0xFF6CE5E8).copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                .clickable { onSetDefaultLauncher() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("默认启动器", color = Color(0xFF6CE5E8), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = if (isDefaultHome) "当前已是系统默认桌面" else "点按打开系统默认桌面设置",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.sp
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xFF6CE5E8).copy(alpha = 0.24f))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text("设为默认", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(slots, key = { it.id }) { card ->
                val bound = remember(card.id, bindingsVersion) { loadBoundPackage(context, card) }
                val hasCustomArt = remember(card.id, artworkVersion) {
                    customCardFile(context, card.id).exists()
                }
                val label = if (card.opensAllApps) {
                    "固定功能：全部 App 抽屉"
                } else {
                    bound?.let { pkg ->
                        runCatching {
                            val pm = context.packageManager
                            val info = pm.getApplicationInfo(pkg, 0)
                            "${pm.getApplicationLabel(info)} ($pkg)"
                        }.getOrDefault(pkg)
                    } ?: "未绑定 App"
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.07f))
                        .border(1.dp, card.accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (!card.opensAllApps) Modifier.clickable { onPickForCard(card) }
                                else Modifier
                            )
                    ) {
                        Text(card.title, color = card.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(label, color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = if (hasCustomArt) "封面：自定义图片" else "封面：默认内置",
                            color = Color.White.copy(alpha = 0.5f),
                            fontSize = 11.sp
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!card.opensAllApps) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .clickable { onPickForCard(card) }
                                    .padding(horizontal = 11.dp, vertical = 7.dp)
                            ) {
                                Text("选 App", color = Color.White, fontSize = 12.sp)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(card.accent.copy(alpha = 0.25f))
                                .clickable { onChangeArtwork(card) }
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                        ) {
                            Text("换封面", color = Color.White, fontSize = 12.sp)
                        }
                        if (hasCustomArt) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(Color(0xFF5A1E24))
                                    .clickable { onResetArtwork(card) }
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Text("还原", color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CompanionStatusScreen(onBackToMain: () -> Unit) {
    val context = LocalContext.current

    val initialBattery = remember {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        pct to charging
    }
    var batteryPct by remember { mutableIntStateOf(initialBattery.first) }
    var isCharging by remember { mutableStateOf(initialBattery.second) }

    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                intent ?: return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (level >= 0 && scale > 0) batteryPct = (level * 100) / scale
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    val memInfo = remember {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val availGb = info.availMem / (1024f * 1024f * 1024f)
        val totalGb = info.totalMem / (1024f * 1024f * 1024f)
        String.format("%.1f / %.1f GB", availGb, totalGb)
    }

    val storageText = remember {
        val stat = StatFs(context.filesDir.absolutePath)
        val availGb = stat.availableBytes / (1024f * 1024f * 1024f)
        val totalGb = stat.totalBytes / (1024f * 1024f * 1024f)
        String.format("%.1f / %.0f GB", availGb, totalGb)
    }

    val displayCount = remember {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.displays.size
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF121620), Color(0xFF090B10))))
            .statusBarsPadding()
            .padding(22.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "DEVICE STATUS",
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.5.sp
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable { onBackToMain() }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text("主屏", color = Color.White, fontSize = 13.sp)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                StatusTile(
                    title = "电量",
                    value = if (batteryPct >= 0) "$batteryPct%" else "--",
                    sub = if (isCharging) "充电中" else "放电中",
                    accent = Color(0xFF8BE28B),
                    modifier = Modifier.weight(1f)
                )
                StatusTile(
                    title = "双屏输出",
                    value = "$displayCount 屏",
                    sub = if (displayCount > 1) "副屏已连接" else "单屏模式",
                    accent = Color(0xFF6CE5E8),
                    modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                StatusTile(
                    title = "内存",
                    value = memInfo,
                    sub = "可用 / 总量",
                    accent = Color(0xFFFFD166),
                    modifier = Modifier.weight(1f)
                )
                StatusTile(
                    title = "存储",
                    value = storageText,
                    sub = "剩余 / 总量",
                    accent = Color(0xFFB39DDB),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Text(
            text = "DUO COMPANION",
            color = Color.White.copy(alpha = 0.35f),
            fontSize = 11.sp,
            letterSpacing = 2.sp
        )
    }
}

@Composable
private fun StatusTile(
    title: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Text(title, color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(6.dp))
        Text(value, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(modifier = Modifier.height(2.dp))
        Text(sub, color = Color.White.copy(alpha = 0.55f), fontSize = 11.sp)
    }
}

@Composable
fun AllAppsDrawerScreen(
    onBack: () -> Unit,
    onLaunchApp: (String) -> Unit
) {
    val context = LocalContext.current
    val apps = remember { queryLaunchableApps(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0F14))
            .statusBarsPadding()
            .padding(24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("全部 App", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable { onBack() }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text("返回主页", color = Color.White, fontSize = 14.sp)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 96.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(apps, key = { it.packageName }) { item ->
                val bitmap = remember(item.packageName) {
                    item.icon?.toBitmap(width = 96, height = 96)?.asImageBitmap()
                }
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .clickable { onLaunchApp(item.packageName) }
                        .padding(horizontal = 8.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = item.label,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.12f))
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = item.label,
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
fun AppPickerScreen(
    card: ConsoleCard,
    onBack: () -> Unit,
    onSelectPackage: (String?) -> Unit
) {
    val context = LocalContext.current
    val apps = remember { queryLaunchableApps(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0F14))
            .statusBarsPadding()
            .padding(24.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("为 ${card.title} 选择 App", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Row {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF5A1E24))
                        .clickable { onSelectPackage(null) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text("清除绑定", color = Color.White, fontSize = 13.sp)
                }
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { onBack() }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text("取消", color = Color.White, fontSize = 13.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(apps, key = { it.packageName }) { item ->
                val bitmap = remember(item.packageName) {
                    item.icon?.toBitmap(width = 72, height = 72)?.asImageBitmap()
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .clickable { onSelectPackage(item.packageName) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (bitmap != null) {
                        Image(bitmap = bitmap, contentDescription = item.label, modifier = Modifier.size(34.dp))
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                    Column {
                        Text(item.label, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(item.packageName, color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
