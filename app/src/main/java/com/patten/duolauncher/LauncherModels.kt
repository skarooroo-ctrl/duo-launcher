package com.patten.duolauncher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

enum class CardActionType {
    APP,
    ALL_APPS
}

data class LauncherCard(
    val id: String,
    val title: String,
    val actionType: CardActionType = CardActionType.APP,
    val packageName: String? = null,
    val builtinDrawableName: String? = null,
    val accentHex: Long = 0xFF7DD3FC
) {
    val accent: Color
        get() = Color(accentHex)

    fun builtinDrawableRes(): Int? = when (builtinDrawableName) {
        "card_gba" -> R.drawable.card_gba
        "card_3ds" -> R.drawable.card_3ds
        "card_switch" -> R.drawable.card_switch
        "card_psp" -> R.drawable.card_psp
        else -> null
    }
}

data class InstalledAppItem(
    val label: String,
    val packageName: String,
    val icon: Drawable?
)

internal val CARD_ACCENT_PALETTE = listOf(
    0xFF7DD3FC, // Sky Blue
    0xFF8BE28B, // Mint Green
    0xFFFF7B7B, // Coral Red
    0xFFFFD166, // Warm Gold
    0xFFB39DDB, // Soft Lavender
    0xFF6CE5E8, // Cyan
    0xFFFFA97A, // Peach
    0xFF93C5FD  // Ice Blue
)

internal fun customCardFile(context: Context, cardId: String): File {
    val dir = File(context.filesDir, "cards")
    if (!dir.exists()) dir.mkdirs()
    return File(dir, "card_$cardId.jpg")
}

internal fun hasCustomCardImage(context: Context, cardId: String): Boolean {
    return customCardFile(context, cardId).exists()
}

internal fun saveCustomCardImage(context: Context, cardId: String, uri: Uri): Boolean {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide > 0 && maxSide / sample > 1200) sample *= 2

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return false

        val outFile = customCardFile(context, cardId)
        FileOutputStream(outFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bitmap.recycle()
        true
    }.getOrDefault(false)
}

internal fun decodePreviewBitmap(context: Context, uri: Uri, maxPx: Int = 720): ImageBitmap? {
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val maxSide = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (maxSide > 0 && maxSide / sample > maxPx) sample *= 2

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        }?.asImageBitmap()
    }.getOrNull()
}

internal fun clearCustomCardImage(context: Context, cardId: String) {
    val file = customCardFile(context, cardId)
    if (file.exists()) file.delete()
}

internal fun loadCustomCardBitmap(context: Context, cardId: String): ImageBitmap? {
    val file = customCardFile(context, cardId)
    if (!file.exists()) return null
    return runCatching {
        BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
    }.getOrNull()
}

internal fun queryLaunchableApps(context: Context): List<InstalledAppItem> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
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

internal fun resolveAppLabel(context: Context, packageName: String?): String? {
    if (packageName.isNullOrBlank()) return null
    return runCatching {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(packageName, 0)
        pm.getApplicationLabel(info).toString()
    }.getOrNull()
}
