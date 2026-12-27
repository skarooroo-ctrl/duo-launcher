package com.patten.duolauncher

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        super.onCreate(savedInstanceState)
        LauncherStore.ensureInitialized(this)

        // Automatically open the companion settings/status screen on the second display if connected.
        launchCompanionOnSecondDisplay(this, silentIfMissing = true, allowSingleScreenFallback = false)

        setContent {
            LauncherRoot(
                onOpenBottomCompanion = {
                    launchCompanionOnSecondDisplay(
                        context = this,
                        silentIfMissing = false,
                        allowSingleScreenFallback = true
                    )
                }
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
        LauncherStore.ensureInitialized(this)

        setContent {
            BottomCompanionRoot(
                onOpenDefaultLauncherPicker = { openDefaultLauncherChooser(this) },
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

internal fun openDefaultLauncherChooser(context: Context) {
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

internal fun isCurrentDefaultLauncher(context: Context): Boolean {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val resolved = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
    return resolved?.activityInfo?.packageName == context.packageName
}

internal fun launchCompanionOnSecondDisplay(
    context: Context,
    silentIfMissing: Boolean = false,
    allowSingleScreenFallback: Boolean = false
) {
    val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    val targetDisplay = displayManager.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }
    if (targetDisplay != null) {
        val intent = Intent(context, BottomCompanionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(targetDisplay.displayId)
        runCatching { context.startActivity(intent, options.toBundle()) }
        return
    }
    if (allowSingleScreenFallback) {
        val intent = Intent(context, BottomCompanionActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { context.startActivity(intent) }
        if (!silentIfMissing) {
            Toast.makeText(context, "未检测到副屏，已在当前屏打开设置", Toast.LENGTH_SHORT).show()
        }
    } else if (!silentIfMissing) {
        Toast.makeText(context, "未检测到副屏", Toast.LENGTH_SHORT).show()
    }
}

private fun launchCardAction(
    context: Context,
    card: LauncherCard,
    onOpenAllApps: () -> Unit,
    onOpenBottomCompanion: () -> Unit
) {
    if (card.actionType == CardActionType.ALL_APPS) {
        onOpenAllApps()
        return
    }
    val pkg = card.packageName
    if (pkg.isNullOrBlank()) {
        Toast.makeText(context, "「${card.title}」未绑定应用，请在副屏设置", Toast.LENGTH_SHORT).show()
        onOpenBottomCompanion()
        return
    }
    val intent = context.packageManager.getLaunchIntentForPackage(pkg)
    if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return
    }
    Toast.makeText(context, "未找到已绑定应用，请在副屏重新选择", Toast.LENGTH_SHORT).show()
}

@Composable
fun LauncherRoot(
    onOpenBottomCompanion: () -> Unit
) {
    val context = LocalContext.current
    var showAllApps by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        LauncherStore.ensureInitialized(context)
    }

    BackHandler(enabled = showAllApps) {
        showAllApps = false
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
    } else {
        TopLauncherScreen(
            cards = LauncherStore.cards,
            artworkVersion = LauncherStore.artworkVersion,
            onOpenAllApps = { showAllApps = true },
            onOpenBottomCompanion = onOpenBottomCompanion
        )
    }
}

@Composable
fun TopLauncherScreen(
    cards: List<LauncherCard>,
    artworkVersion: Int,
    onOpenAllApps: () -> Unit,
    onOpenBottomCompanion: () -> Unit
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    var selectedIndex by remember { mutableIntStateOf(0) }

    // Keep selectedIndex safely within bounds when cards are added/removed on the bottom screen.
    val safeSelectedIndex = if (cards.isEmpty()) 0 else selectedIndex.coerceIn(0, cards.lastIndex)
    LaunchedEffect(cards.size) {
        if (cards.isNotEmpty() && selectedIndex >= cards.size) {
            selectedIndex = cards.lastIndex
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val focusedCard = cards.getOrNull(safeSelectedIndex)
    val targetGlow = focusedCard?.accent ?: Color(0xFF93C5FD)
    val animatedGlow by animateColorAsState(
        targetValue = targetGlow,
        animationSpec = tween(durationMillis = 400),
        label = "accentGlow"
    )

    var dragAccumulator by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .focusable()
            .pointerInput(cards.size) {
                detectHorizontalDragGestures(
                    onDragStart = { dragAccumulator = 0f },
                    onDragEnd = { dragAccumulator = 0f },
                    onDragCancel = { dragAccumulator = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        if (cards.size <= 1) return@detectHorizontalDragGestures
                        dragAccumulator += dragAmount
                        val threshold = 72f
                        if (dragAccumulator <= -threshold) {
                            selectedIndex = (selectedIndex.coerceIn(0, cards.lastIndex) + 1) % cards.size
                            dragAccumulator = 0f
                        } else if (dragAccumulator >= threshold) {
                            selectedIndex = (selectedIndex.coerceIn(0, cards.lastIndex) - 1 + cards.size) % cards.size
                            dragAccumulator = 0f
                        }
                    }
                )
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    when (event.key) {
                        Key.DirectionLeft, Key.ButtonL1 -> {
                            if (cards.isNotEmpty()) {
                                selectedIndex = (safeSelectedIndex - 1 + cards.size) % cards.size
                            }
                            true
                        }
                        Key.DirectionRight, Key.ButtonR1 -> {
                            if (cards.isNotEmpty()) {
                                selectedIndex = (safeSelectedIndex + 1) % cards.size
                            }
                            true
                        }
                        Key.DirectionDown, Key.Menu, Key.ButtonStart -> {
                            onOpenBottomCompanion()
                            true
                        }
                        Key.DirectionCenter, Key.Enter, Key.ButtonA -> {
                            focusedCard?.let { card ->
                                launchCardAction(
                                    context = context,
                                    card = card,
                                    onOpenAllApps = onOpenAllApps,
                                    onOpenBottomCompanion = onOpenBottomCompanion
                                )
                            }
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
    ) {
        // Animated twilight sky with white snowflakes settling onto white snow ground
        SnowfallNightBackground(accentGlow = animatedGlow)

        if (cards.isEmpty()) {
            // Pure empty state guiding user to add cards on the bottom companion screen
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(bottom = 32.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0x66101827))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 28.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "暂无标签卡",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "请在副屏添加自定义卡片",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 13.sp
                )
            }
        } else {
            // Centered horizontal card deck
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(290.dp)
                    .align(Alignment.Center)
                    .offset(y = (-14).dp),
                contentAlignment = Alignment.Center
            ) {
                cards.forEachIndexed { index, card ->
                    val offsetIndex = index - safeSelectedIndex
                    // Only compose/animate nearby cards so large decks remain fluid
                    if (abs(offsetIndex) <= 4) {
                        key(card.id) {
                            LauncherDeckCard(
                                card = card,
                                offsetIndex = offsetIndex,
                                artworkVersion = artworkVersion,
                                onClick = {
                                    if (index == safeSelectedIndex) {
                                        launchCardAction(
                                            context = context,
                                            card = card,
                                            onOpenAllApps = onOpenAllApps,
                                            onOpenBottomCompanion = onOpenBottomCompanion
                                        )
                                    } else {
                                        selectedIndex = index
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Minimal pagination indicator resting gracefully right above the snowline
            if (cards.size > 1) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (cards.size <= 14) {
                        cards.forEachIndexed { index, _ ->
                            val isCurrent = index == safeSelectedIndex
                            val dotWidth by animateDpAsState(
                                targetValue = if (isCurrent) 18.dp else 6.dp,
                                animationSpec = spring(dampingRatio = 0.8f, stiffness = 360f),
                                label = "dotWidth"
                            )
                            Box(
                                modifier = Modifier
                                    .height(6.dp)
                                    .width(dotWidth)
                                    .clip(CircleShape)
                                    .background(
                                        if (isCurrent) Color(0xFF1F2D42)
                                        else Color(0xFF1F2D42).copy(alpha = 0.28f)
                                    )
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF1F2D42).copy(alpha = 0.18f))
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "${safeSelectedIndex + 1} / ${cards.size}",
                                color = Color(0xFF1A2638),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LauncherDeckCard(
    card: LauncherCard,
    offsetIndex: Int,
    artworkVersion: Int,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val isSelected = offsetIndex == 0
    val distance = abs(offsetIndex)

    val xOffset by animateDpAsState(
        targetValue = (offsetIndex * 118).dp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 320f),
        label = "cardXOffset"
    )
    val scale by animateFloatAsState(
        targetValue = (if (isSelected) 1.08f else 0.86f - distance * 0.055f).coerceAtLeast(0.68f),
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 320f),
        label = "cardScale"
    )
    val cardAlpha by animateFloatAsState(
        targetValue = when {
            isSelected -> 1f
            distance == 1 -> 0.94f
            distance == 2 -> 0.80f
            distance == 3 -> 0.56f
            else -> 0.25f
        },
        animationSpec = tween(durationMillis = 220),
        label = "cardAlpha"
    )
    val zOrder = if (isSelected) 10f else (5f - distance)

    val customBitmap = remember(card.id, artworkVersion) {
        LauncherStore.getCachedCardBitmap(context, card.id)
    }
    val builtinRes = card.builtinDrawableRes()

    val cardShape = RoundedCornerShape(22.dp)

    Box(
        modifier = Modifier
            .offset(x = xOffset)
            .zIndex(zOrder)
            .scale(scale)
            .alpha(cardAlpha)
            .width(192.dp)
            .height(248.dp)
            .clip(cardShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        card.accent.copy(alpha = 0.24f),
                        Color(0xFF151E2E),
                        Color(0xFF0C121D)
                    )
                )
            )
            .border(
                width = if (isSelected) 2.2.dp else 1.dp,
                color = if (isSelected) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.18f),
                shape = cardShape
            )
            .clickable(onClick = onClick)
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
                // Clean minimalist placeholder artwork when no image is chosen yet
                CardPlaceholderGraphic(
                    card = card,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(bottom = 24.dp)
                )
            }
        }

        // Bottom soft gradient scrim + custom card label
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.42f)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.45f to Color(0x700A0F1A),
                            1.0f to Color(0xDE070B14)
                        )
                    )
                )
        )

        Text(
            text = card.title,
            color = Color.White.copy(alpha = if (isSelected) 0.98f else 0.85f),
            fontSize = if (isSelected) 16.sp else 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp)
        )
    }
}

@Composable
internal fun CardPlaceholderGraphic(
    card: LauncherCard,
    modifier: Modifier = Modifier
) {
    if (card.actionType == CardActionType.ALL_APPS) {
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(2) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(card.accent.copy(alpha = 0.78f))
                        )
                    }
                }
            }
        }
    } else {
        val glyph = card.title.trim().take(2).uppercase().ifEmpty { "?" }
        Box(
            modifier = modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(card.accent.copy(alpha = 0.22f))
                .border(1.5.dp, card.accent.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = glyph,
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
fun AllAppsDrawerScreen(
    onBack: () -> Unit,
    onLaunchApp: (String) -> Unit
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledAppItem>?>(null) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { queryLaunchableApps(context) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E131D))
            .statusBarsPadding()
            .navigationBarsPadding()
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

        val loadedApps = apps
        if (loadedApps == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在加载应用列表...", color = Color.White.copy(alpha = 0.65f), fontSize = 14.sp)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 96.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(loadedApps, key = { it.packageName }) { item ->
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
}
