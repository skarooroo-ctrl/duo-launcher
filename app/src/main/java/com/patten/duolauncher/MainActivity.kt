package com.patten.duolauncher

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max

private const val PREFS_NAME = "duo_launcher_bindings"

data class ConsoleCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val accent: Color,
    val bgTop: Color,
    val bgBottom: Color,
    val drawableRes: Int? = null,
    val defaultPackage: String? = null
)

data class InstalledAppItem(
    val label: String,
    val packageName: String,
    val icon: Drawable?
)

private val CONSOLE_CARDS = listOf(
    ConsoleCard("gba", "GBA", "The Minish Cap", Color(0xFF8BE28B), Color(0xFF234D2C), Color(0xFF102415), R.drawable.card_gba, "com.retroarch.aarch64"),
    ConsoleCard("3ds", "3DS", "Mario Sports", Color(0xFFFF6B6B), Color(0xFF5A1E24), Color(0xFF240B0E), R.drawable.card_3ds, "io.github.rfandango.azahar"),
    ConsoleCard("switch", "Switch", "Animal Crossing", Color(0xFF6CE5E8), Color(0xFF164A4E), Color(0xFF0B2224), R.drawable.card_switch, null),
    ConsoleCard("psp", "PSP", "LocoRoco", Color(0xFFFFD166), Color(0xFF594414), Color(0xFF261C08), R.drawable.card_psp, "org.ppsspp.ppsspp"),
    ConsoleCard("app", "Android", "Apps & Tools", Color(0xFFB39DDB), Color(0xFF332554), Color(0xFF161024), null, null)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LauncherRoot(
                onLaunchBottomCompanion = { launchCompanionOnSecondDisplay(this) }
            )
        }
    }
}

private fun launchCompanionOnSecondDisplay(context: Context) {
    val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    val displays = displayManager.displays
    if (displays.size > 1) {
        val targetDisplay = displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY } ?: return
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        }
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(targetDisplay.displayId)
        context.startActivity(intent, options.toBundle())
    }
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
    onStatus: (String) -> Unit
) {
    val pkg = loadBoundPackage(context, card)
    if (pkg.isNullOrBlank()) {
        onOpenSettings()
        return
    }
    val intent = context.packageManager.getLaunchIntentForPackage(pkg)
    if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        onStatus("已启动 ${card.title}")
        return
    }
    val msg = "未找到已绑定应用，请到右上角设置重选"
    onStatus(msg)
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

@Composable
fun LauncherRoot(onLaunchBottomCompanion: () -> Unit) {
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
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

    if (pickingCard != null) {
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
            bindingsVersion = bindingsVersion,
            artworkVersion = artworkVersion,
            onOpenSettings = { showSettings = true },
            onLaunchBottomCompanion = onLaunchBottomCompanion
        )
    }
}

@Composable
fun TopLauncherScreen(
    bindingsVersion: Int,
    artworkVersion: Int,
    onOpenSettings: () -> Unit,
    onLaunchBottomCompanion: () -> Unit
) {
    val context = LocalContext.current
    var selectedIndex by remember { mutableIntStateOf(2) }
    var statusText by remember { mutableStateOf("←/→ 切换 · A 启动 · ↓ 副屏") }
    val current = CONSOLE_CARDS[selectedIndex]
    val currentPkg = remember(selectedIndex, bindingsVersion) { loadBoundPackage(context, current) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0F14))
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionLeft -> {
                            selectedIndex = (selectedIndex - 1 + CONSOLE_CARDS.size) % CONSOLE_CARDS.size
                            statusText = "已选中 ${CONSOLE_CARDS[selectedIndex].title}"
                            true
                        }
                        Key.DirectionRight -> {
                            selectedIndex = (selectedIndex + 1) % CONSOLE_CARDS.size
                            statusText = "已选中 ${CONSOLE_CARDS[selectedIndex].title}"
                            true
                        }
                        Key.DirectionDown -> {
                            onLaunchBottomCompanion()
                            statusText = "已尝试唤起副屏"
                            true
                        }
                        Key.DirectionCenter, Key.Enter, Key.ButtonA -> {
                            launchCardAction(
                                context = context,
                                card = CONSOLE_CARDS[selectedIndex],
                                onOpenSettings = onOpenSettings,
                                onStatus = { statusText = it }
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "DUO LAUNCHER",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.sp
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = statusText,
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.width(14.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { onOpenSettings() }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "设置",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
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
                                launchCardAction(context, card, onOpenSettings) { statusText = it }
                            } else {
                                selectedIndex = index
                                statusText = "已选中 ${card.title}"
                            }
                        }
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
                        card.drawableRes != null -> {
                            Image(
                                painter = painterResource(card.drawableRes),
                                contentDescription = card.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    if (customBitmap != null || card.drawableRes != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.Black.copy(alpha = 0.25f),
                                            Color.Black.copy(alpha = 0.10f),
                                            Color.Black.copy(alpha = 0.82f)
                                        )
                                    )
                                )
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(18.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = card.title,
                            color = card.accent,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Column {
                            Text(
                                text = card.subtitle,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (isSelected) "● 按 A 启动" else "点击切换",
                                color = Color.White.copy(alpha = if (isSelected) 0.85f else 0.4f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.08f))
                .padding(horizontal = 22.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(current.accent)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "${current.title} · ${currentPkg ?: "未绑定（点右上角设置）"}",
                color = Color.White,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun ShortcutSettingsScreen(
    bindingsVersion: Int,
    artworkVersion: Int,
    onBack: () -> Unit,
    onPickForCard: (ConsoleCard) -> Unit,
    onChangeArtwork: (ConsoleCard) -> Unit,
    onResetArtwork: (ConsoleCard) -> Unit
) {
    val context = LocalContext.current
    val slots = remember { CONSOLE_CARDS.take(4) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0F14))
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

        Spacer(modifier = Modifier.height(14.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(slots, key = { it.id }) { card ->
                val bound = remember(card.id, bindingsVersion) { loadBoundPackage(context, card) }
                val hasCustomArt = remember(card.id, artworkVersion) {
                    customCardFile(context, card.id).exists()
                }
                val label = bound?.let { pkg ->
                    runCatching {
                        val pm = context.packageManager
                        val info = pm.getApplicationInfo(pkg, 0)
                        "${pm.getApplicationLabel(info)} ($pkg)"
                    }.getOrDefault(pkg)
                } ?: "未绑定 App"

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
                            .clickable { onPickForCard(card) }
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
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable { onPickForCard(card) }
                                .padding(horizontal = 11.dp, vertical = 7.dp)
                        ) {
                            Text("选 App", color = Color.White, fontSize = 12.sp)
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
