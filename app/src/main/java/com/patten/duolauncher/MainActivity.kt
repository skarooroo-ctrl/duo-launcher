package com.patten.duolauncher

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.abs

data class ConsoleCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val accent: Color,
    val bgTop: Color,
    val bgBottom: Color,
    val drawableRes: Int? = null,
    val targetPackage: String? = null
)

private val CONSOLE_CARDS = listOf(
    ConsoleCard("gba", "GBA", "The Minish Cap", Color(0xFF8BE28B), Color(0xFF234D2C), Color(0xFF102415), R.drawable.card_gba, "com.retroarch"),
    ConsoleCard("3ds", "3DS", "Mario Sports", Color(0xFFFF6B6B), Color(0xFF5A1E24), Color(0xFF240B0E), R.drawable.card_3ds, "org.azahar.emu"),
    ConsoleCard("switch", "Switch", "Animal Crossing", Color(0xFF6CE5E8), Color(0xFF164A4E), Color(0xFF0B2224), R.drawable.card_switch, "dev.peanuts.native"),
    ConsoleCard("psp", "PSP", "LocoRoco", Color(0xFFFFD166), Color(0xFF594414), Color(0xFF261C08), R.drawable.card_psp, "org.ppsspp.ppsspp"),
    ConsoleCard("app", "Android", "Apps & Tools", Color(0xFFB39DDB), Color(0xFF332554), Color(0xFF161024), null, null)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TopLauncherScreen(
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

private fun launchCardAction(context: Context, card: ConsoleCard, onStatus: (String) -> Unit) {
    val pkg = card.targetPackage
    if (pkg != null) {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            onStatus("已启动 ${card.title}")
            return
        }
    }
    val msg = "A 键已响应：${card.title}（未安装对应包名）"
    onStatus(msg)
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

@Composable
fun TopLauncherScreen(onLaunchBottomCompanion: () -> Unit) {
    val context = LocalContext.current
    var selectedIndex by remember { mutableIntStateOf(2) }
    var statusText by remember { mutableStateOf("← / → 切换  ·  A 确认  ·  ↓ 副屏") }
    val current = CONSOLE_CARDS[selectedIndex]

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
                            launchCardAction(context, CONSOLE_CARDS[selectedIndex]) { statusText = it }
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
                .padding(horizontal = 28.dp, vertical = 20.dp),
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
            Text(
                text = statusText,
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp
            )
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
                                launchCardAction(context, card) { statusText = it }
                            } else {
                                selectedIndex = index
                                statusText = "已选中 ${card.title}"
                            }
                        }
                ) {
                    if (card.drawableRes != null) {
                        Image(
                            painter = painterResource(card.drawableRes),
                            contentDescription = card.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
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
                text = "${current.title} — ${current.subtitle}",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
