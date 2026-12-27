package com.patten.duolauncher

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.KeyEvent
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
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
        LauncherAudioEngine.init(this)

        // Automatically open the companion dashboard on the second display if connected.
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

    override fun onStart() {
        super.onStart()
        LauncherAudioEngine.setMainVisible(true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            LauncherControlBridge.closeAllAppsIfOpen()
            LauncherControlBridge.resetBottomToDashboard()
            launchCompanionOnSecondDisplay(
                context = this,
                silentIfMissing = true,
                allowSingleScreenFallback = false
            )
        }
    }

    override fun onStop() {
        super.onStop()
        LauncherAudioEngine.setMainVisible(false)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isDown = event.action == KeyEvent.ACTION_DOWN
        val isUp = event.action == KeyEvent.ACTION_UP

        if (LauncherControlBridge.isAllAppsOpen()) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_B) {
                if (isDown && event.repeatCount == 0) {
                    LauncherControlBridge.closeAllAppsIfOpen()
                }
                if (isDown || isUp) return true
            }
            return super.dispatchKeyEvent(event)
        }

        val handled = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> {
                if (isDown) LauncherControlBridge.moveSelection(-1)
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> {
                if (isDown) LauncherControlBridge.moveSelection(+1)
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (isDown && event.repeatCount == 0) LauncherControlBridge.activateSelected()
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BUTTON_START -> {
                if (isDown && event.repeatCount == 0) LauncherControlBridge.openBottomCompanion()
                true
            }
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B -> {
                // Keep home launcher alive on Back / B
                true
            }
            else -> false
        }
        return if (handled && (isDown || isUp)) true else super.dispatchKeyEvent(event)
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
        LauncherAudioEngine.init(this)

        setContent {
            BottomCompanionRoot(
                onOpenDefaultLauncherPicker = { openDefaultLauncherChooser(this) },
                onLaunchCompanionApp = { pkg, target ->
                    when (target) {
                        LaunchDisplayTarget.MAIN -> launchPackageOnMainDisplay(this, pkg)
                        LaunchDisplayTarget.BOTTOM -> launchPackageOnBottomDisplay(this, pkg)
                    }
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        LauncherControlBridge.isBottomTextInputFocused = false
        LauncherControlBridge.resetBottomToDashboard()
    }

    override fun onDestroy() {
        LauncherControlBridge.isBottomTextInputFocused = false
        super.onDestroy()
    }

    /**
     * Route all physical gamepad / D-pad keys straight to the main (top) screen
     * so the bottom screen stays strictly touch-operated and never steals physical control.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isDown = event.action == KeyEvent.ACTION_DOWN
        val isUp = event.action == KeyEvent.ACTION_UP

        // Allow system Back to dismiss the on-screen keyboard while typing
        if (code == KeyEvent.KEYCODE_BACK) {
            if (LauncherControlBridge.isBottomTextInputFocused) {
                return super.dispatchKeyEvent(event)
            }
            if (LauncherControlBridge.isAllAppsOpen()) {
                if (isDown && event.repeatCount == 0) {
                    LauncherControlBridge.closeAllAppsIfOpen()
                }
                if (isDown || isUp) return true
            }
            // Prevent physical Back from accidentally closing the bottom companion dashboard
            if (isDown || isUp) return true
        }

        // Let Enter pass through to IME when editing a text field on the bottom screen
        if (code == KeyEvent.KEYCODE_ENTER && LauncherControlBridge.isBottomTextInputFocused) {
            return super.dispatchKeyEvent(event)
        }

        val isMainControlKey = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_Y,
            KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_L2,
            KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_BUTTON_START,
            KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BUTTON_THUMBL,
            KeyEvent.KEYCODE_BUTTON_THUMBR -> true
            else -> false
        }

        if (!isMainControlKey) {
            return super.dispatchKeyEvent(event)
        }

        if (isDown) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> {
                    LauncherControlBridge.moveSelection(-1)
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> {
                    LauncherControlBridge.moveSelection(+1)
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                    if (event.repeatCount == 0) {
                        LauncherControlBridge.activateSelected()
                    }
                }
                KeyEvent.KEYCODE_BUTTON_B -> {
                    if (event.repeatCount == 0) {
                        LauncherControlBridge.closeAllAppsIfOpen()
                    }
                }
            }
        }
        return true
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
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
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
            Toast.makeText(context, "未检测到副屏，已在当前屏打开副屏面板", Toast.LENGTH_SHORT).show()
        }
    } else if (!silentIfMissing) {
        Toast.makeText(context, "未检测到副屏", Toast.LENGTH_SHORT).show()
    }
}

internal fun launchPackageOnMainDisplay(context: Context, packageName: String) {
    val intent = context.packageManager.getLaunchIntentForPackage(packageName)
    if (intent == null) {
        Toast.makeText(context, "未找到已绑定应用，请在副屏重新选择", Toast.LENGTH_SHORT).show()
        return
    }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
    runCatching {
        context.startActivity(intent, options.toBundle())
    }.onFailure {
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, "无法启动该应用", Toast.LENGTH_SHORT).show() }
    }
}

internal fun launchPackageOnBottomDisplay(activity: ComponentActivity, packageName: String) {
    val intent = activity.packageManager.getLaunchIntentForPackage(packageName)
    if (intent == null) {
        Toast.makeText(activity, "未找到已绑定应用，请在设置中重新选择", Toast.LENGTH_SHORT).show()
        return
    }
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    val secondaryDisplayId = dm.displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY }?.displayId
    val currentDisplayId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        activity.display?.displayId
    } else {
        null
    }
    val targetDisplayId = secondaryDisplayId ?: currentDisplayId

    val launched = if (targetDisplayId != null) {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(targetDisplayId)
        runCatching {
            activity.startActivity(intent, options.toBundle())
            true
        }.getOrDefault(false)
    } else {
        false
    }

    if (!launched) {
        runCatching { activity.startActivity(intent) }
            .onFailure { Toast.makeText(activity, "无法在副屏启动该应用", Toast.LENGTH_SHORT).show() }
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
    launchPackageOnMainDisplay(context, pkg)
}

@Composable
fun LauncherRoot(
    onOpenBottomCompanion: () -> Unit
) {
    val context = LocalContext.current
    var showAllApps by remember { mutableStateOf(false) }
    var selectedIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        LauncherStore.ensureInitialized(context)
    }

    val cards = LauncherStore.cards
    val safeSelectedIndex = if (cards.isEmpty()) 0 else selectedIndex.coerceIn(0, cards.lastIndex)
    LaunchedEffect(cards.size) {
        if (cards.isNotEmpty() && selectedIndex >= cards.size) {
            selectedIndex = cards.lastIndex
        }
    }

    // Register live handlers so physical buttons (from either screen) always operate the main screen.
    DisposableEffect(context, onOpenBottomCompanion) {
        LauncherControlBridge.registerMainScreen(
            onMoveSelection = { delta ->
                val list = LauncherStore.cards
                if (list.isNotEmpty() && !showAllApps) {
                    val current = selectedIndex.coerceIn(0, list.lastIndex)
                    val next = (current + delta + list.size) % list.size
                    if (next != current) {
                        selectedIndex = next
                        LauncherAudioEngine.playMove()
                    }
                }
            },
            onActivateSelected = {
                if (!showAllApps) {
                    val list = LauncherStore.cards
                    val card = list.getOrNull(selectedIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0)))
                    if (card != null) {
                        LauncherAudioEngine.playConfirm()
                        launchCardAction(
                            context = context,
                            card = card,
                            onOpenAllApps = { showAllApps = true },
                            onOpenBottomCompanion = onOpenBottomCompanion
                        )
                    }
                }
            },
            onCloseAllApps = {
                if (showAllApps) {
                    LauncherAudioEngine.playBack()
                    showAllApps = false
                    true
                } else {
                    false
                }
            },
            onOpenBottomCompanion = onOpenBottomCompanion,
            isAllAppsOpen = { showAllApps }
        )
        onDispose { LauncherControlBridge.unregisterMainScreen() }
    }

    BackHandler(enabled = showAllApps) {
        LauncherAudioEngine.playBack()
        showAllApps = false
    }

    if (showAllApps) {
        AllAppsDrawerScreen(
            onBack = {
                LauncherAudioEngine.playBack()
                showAllApps = false
            },
            onLaunchApp = { pkg ->
                LauncherAudioEngine.playConfirm()
                launchPackageOnMainDisplay(context, pkg)
            }
        )
    } else {
        TopLauncherScreen(
            cards = cards,
            selectedIndex = safeSelectedIndex,
            artworkVersion = LauncherStore.artworkVersion,
            onSelectIndex = { nextIdx ->
                if (nextIdx != safeSelectedIndex) {
                    selectedIndex = nextIdx
                    LauncherAudioEngine.playMove()
                }
            },
            onActivateCard = { card ->
                LauncherAudioEngine.playConfirm()
                launchCardAction(
                    context = context,
                    card = card,
                    onOpenAllApps = { showAllApps = true },
                    onOpenBottomCompanion = onOpenBottomCompanion
                )
            }
        )
    }
}

@Composable
fun TopLauncherScreen(
    cards: List<LauncherCard>,
    selectedIndex: Int,
    artworkVersion: Int,
    onSelectIndex: (Int) -> Unit,
    onActivateCard: (LauncherCard) -> Unit
) {
    val latestSelected by rememberUpdatedState(selectedIndex)
    val focusedCard = cards.getOrNull(selectedIndex)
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
                            onSelectIndex((latestSelected + 1) % cards.size)
                            dragAccumulator = 0f
                        } else if (dragAccumulator >= threshold) {
                            onSelectIndex((latestSelected - 1 + cards.size) % cards.size)
                            dragAccumulator = 0f
                        }
                    }
                )
            }
    ) {
        // Animated twilight sky with white snowflakes settling onto dual-color flowing snow waves
        SnowfallNightBackground(accentGlow = animatedGlow)

        if (cards.isEmpty()) {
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
                    text = "请在副屏点击「设置」添加卡片",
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
                    val offsetIndex = index - selectedIndex
                    if (abs(offsetIndex) <= 4) {
                        key(card.id) {
                            LauncherDeckCard(
                                card = card,
                                offsetIndex = offsetIndex,
                                artworkVersion = artworkVersion,
                                onClick = {
                                    if (index == selectedIndex) {
                                        onActivateCard(card)
                                    } else {
                                        onSelectIndex(index)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Minimal pagination indicator above the snow waves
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
                            val isCurrent = index == selectedIndex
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
                                text = "${selectedIndex + 1} / ${cards.size}",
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
