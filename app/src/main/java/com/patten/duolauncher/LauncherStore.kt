package com.patten.duolauncher

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val LEGACY_PREFS_NAME = "duo_launcher_bindings"
private const val STORE_PREFS_NAME = "duo_launcher_store"
private const val KEY_CARDS_JSON = "cards_json_v1"
private const val KEY_LEGACY_COMPANION_CARD_JSON = "companion_card_json_v1"
private const val KEY_COMPANION_SLOTS_JSON = "companion_slots_json_v1"
private const val KEY_SFX_ENABLED = "sfx_enabled_v1"
private const val KEY_SNOW_BGM_ENABLED = "snow_bgm_enabled_v1"

internal const val COMPANION_SLOT_COUNT = 4

internal fun companionSlotArtworkId(slotIndex: Int): String = when (slotIndex) {
    0 -> "companion_quick" // Backward-compatible artwork ID for the main right-side card
    else -> "companion_slot_$slotIndex"
}

enum class LaunchDisplayTarget {
    BOTTOM,
    MAIN
}

data class CompanionQuickCard(
    val title: String = "",
    val packageName: String? = null,
    val launchTarget: LaunchDisplayTarget = LaunchDisplayTarget.BOTTOM
)

/**
 * In-process bridge so physical gamepad / D-pad keys always drive the main (top) screen,
 * even when Android's window focus temporarily sits on the bottom touchscreen activity.
 */
object LauncherControlBridge {
    @Volatile
    var isBottomTextInputFocused: Boolean = false

    private var moveSelectionHandler: ((Int) -> Unit)? = null
    private var activateSelectedHandler: (() -> Unit)? = null
    private var closeAllAppsHandler: (() -> Boolean)? = null
    private var openBottomCompanionHandler: (() -> Unit)? = null
    private var isAllAppsOpenProvider: (() -> Boolean)? = null
    private var resetBottomToDashboardHandler: (() -> Unit)? = null

    fun registerMainScreen(
        onMoveSelection: (Int) -> Unit,
        onActivateSelected: () -> Unit,
        onCloseAllApps: () -> Boolean,
        onOpenBottomCompanion: () -> Unit,
        isAllAppsOpen: () -> Boolean
    ) {
        moveSelectionHandler = onMoveSelection
        activateSelectedHandler = onActivateSelected
        closeAllAppsHandler = onCloseAllApps
        openBottomCompanionHandler = onOpenBottomCompanion
        isAllAppsOpenProvider = isAllAppsOpen
    }

    fun unregisterMainScreen() {
        moveSelectionHandler = null
        activateSelectedHandler = null
        closeAllAppsHandler = null
        openBottomCompanionHandler = null
        isAllAppsOpenProvider = null
    }

    fun isAllAppsOpen(): Boolean = isAllAppsOpenProvider?.invoke() ?: false

    fun moveSelection(delta: Int): Boolean {
        val handler = moveSelectionHandler ?: return false
        handler(delta)
        return true
    }

    fun activateSelected(): Boolean {
        val handler = activateSelectedHandler ?: return false
        handler()
        return true
    }

    fun closeAllAppsIfOpen(): Boolean {
        return closeAllAppsHandler?.invoke() ?: false
    }

    fun openBottomCompanion(): Boolean {
        val handler = openBottomCompanionHandler ?: return false
        handler()
        return true
    }

    fun registerBottomDashboardReset(onReset: () -> Unit) {
        resetBottomToDashboardHandler = onReset
    }

    fun unregisterBottomDashboardReset() {
        resetBottomToDashboardHandler = null
    }

    fun resetBottomToDashboard() {
        resetBottomToDashboardHandler?.invoke()
    }
}

/**
 * Shared in-process state store so edits made on the bottom companion screen
 * immediately reflect on the top launcher screen without restarting.
 */
object LauncherStore {
    private var initialized = false

    var cards by mutableStateOf<List<LauncherCard>>(emptyList())
        private set

    /**
     * 4 customizable companion quick cards:
     * - slot 0: large card on the right column
     * - slots 1..3: three horizontal quick cards right below the compact clock card
     */
    var companionSlots by mutableStateOf(List(COMPANION_SLOT_COUNT) { CompanionQuickCard() })
        private set

    var sfxEnabled by mutableStateOf(true)
        private set

    var snowBgmEnabled by mutableStateOf(true)
        private set

    var artworkVersion by mutableIntStateOf(0)
        private set

    private val bitmapCache = LinkedHashMap<String, ImageBitmap?>(20, 0.75f, true)

    fun getCachedCardBitmap(context: Context, cardId: String): ImageBitmap? {
        synchronized(bitmapCache) {
            if (bitmapCache.containsKey(cardId)) {
                return bitmapCache[cardId]
            }
        }
        val decoded = loadCustomCardBitmap(context, cardId)
        synchronized(bitmapCache) {
            if (bitmapCache.size >= 28) {
                val oldestKey = bitmapCache.entries.firstOrNull()?.key
                if (oldestKey != null) bitmapCache.remove(oldestKey)
            }
            bitmapCache[cardId] = decoded
        }
        return decoded
    }

    private fun invalidateBitmapCache(cardId: String) {
        synchronized(bitmapCache) {
            bitmapCache.remove(cardId)
        }
    }

    fun ensureInitialized(context: Context) {
        if (initialized) return
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(STORE_PREFS_NAME, Context.MODE_PRIVATE)

        val rawCards = prefs.getString(KEY_CARDS_JSON, null)
        cards = if (rawCards != null) {
            parseCardsJson(rawCards)
        } else {
            val defaults = buildInitialDefaultCards(appCtx)
            persistCards(appCtx, defaults)
            defaults
        }

        val rawSlots = prefs.getString(KEY_COMPANION_SLOTS_JSON, null)
        companionSlots = if (rawSlots != null) {
            parseCompanionSlotsJson(rawSlots)
        } else {
            // Migrate legacy single companion card into slot 0
            val legacySlot0 = prefs.getString(KEY_LEGACY_COMPANION_CARD_JSON, null)
                ?.let(::parseSingleCompanionCardJson)
                ?: CompanionQuickCard()
            val migrated = List(COMPANION_SLOT_COUNT) { idx ->
                if (idx == 0) legacySlot0 else CompanionQuickCard()
            }
            persistCompanionSlots(appCtx, migrated)
            migrated
        }

        sfxEnabled = prefs.getBoolean(KEY_SFX_ENABLED, true)
        snowBgmEnabled = prefs.getBoolean(KEY_SNOW_BGM_ENABLED, true)

        initialized = true
    }

    fun addCard(
        context: Context,
        title: String,
        actionType: CardActionType,
        packageName: String?,
        imageUri: Uri?
    ): LauncherCard {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val newId = "card_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val accent = CARD_ACCENT_PALETTE[cards.size % CARD_ACCENT_PALETTE.size]
        val cleanTitle = title.trim().ifEmpty { "未命名卡片" }
        val normalizedPkg = if (actionType == CardActionType.APP) packageName?.takeIf { it.isNotBlank() } else null

        if (imageUri != null) {
            if (saveCustomCardImage(appCtx, newId, imageUri)) {
                invalidateBitmapCache(newId)
                artworkVersion++
            }
        }

        val card = LauncherCard(
            id = newId,
            title = cleanTitle,
            actionType = actionType,
            packageName = normalizedPkg,
            builtinDrawableName = null,
            accentHex = accent
        )
        val updated = cards + card
        cards = updated
        persistCards(appCtx, updated)
        return card
    }

    fun updateCard(
        context: Context,
        cardId: String,
        title: String,
        actionType: CardActionType,
        packageName: String?,
        newImageUri: Uri? = null,
        clearCustomImage: Boolean = false
    ) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val cleanTitle = title.trim().ifEmpty { "未命名卡片" }
        val normalizedPkg = if (actionType == CardActionType.APP) packageName?.takeIf { it.isNotBlank() } else null

        if (clearCustomImage) {
            clearCustomCardImage(appCtx, cardId)
            invalidateBitmapCache(cardId)
            artworkVersion++
        }
        if (newImageUri != null) {
            if (saveCustomCardImage(appCtx, cardId, newImageUri)) {
                invalidateBitmapCache(cardId)
                artworkVersion++
            }
        }

        val updated = cards.map { card ->
            if (card.id == cardId) {
                card.copy(
                    title = cleanTitle,
                    actionType = actionType,
                    packageName = normalizedPkg
                )
            } else {
                card
            }
        }
        cards = updated
        persistCards(appCtx, updated)
    }

    fun deleteCard(context: Context, cardId: String) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        clearCustomCardImage(appCtx, cardId)
        invalidateBitmapCache(cardId)
        val updated = cards.filterNot { it.id == cardId }
        cards = updated
        artworkVersion++
        persistCards(appCtx, updated)
    }

    fun moveCard(context: Context, cardId: String, delta: Int) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val index = cards.indexOfFirst { it.id == cardId }
        if (index < 0) return
        val targetIndex = (index + delta).coerceIn(0, cards.lastIndex)
        if (targetIndex == index) return
        val mutable = cards.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(targetIndex, item)
        cards = mutable
        persistCards(appCtx, mutable)
    }

    fun updateCompanionSlot(
        context: Context,
        slotIndex: Int,
        title: String,
        packageName: String?,
        launchTarget: LaunchDisplayTarget = LaunchDisplayTarget.BOTTOM,
        newImageUri: Uri? = null,
        clearCustomImage: Boolean = false
    ) {
        if (slotIndex !in 0 until COMPANION_SLOT_COUNT) return
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val artId = companionSlotArtworkId(slotIndex)
        if (clearCustomImage) {
            clearCustomCardImage(appCtx, artId)
            invalidateBitmapCache(artId)
            artworkVersion++
        }
        if (newImageUri != null) {
            if (saveCustomCardImage(appCtx, artId, newImageUri)) {
                invalidateBitmapCache(artId)
                artworkVersion++
            }
        }
        val updatedItem = CompanionQuickCard(
            title = title.trim(),
            packageName = packageName?.takeIf { it.isNotBlank() },
            launchTarget = launchTarget
        )
        val updatedList = companionSlots.mapIndexed { idx, old ->
            if (idx == slotIndex) updatedItem else old
        }
        companionSlots = updatedList
        persistCompanionSlots(appCtx, updatedList)
    }

    fun setSfxEnabled(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        sfxEnabled = enabled
        appCtx.getSharedPreferences(STORE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SFX_ENABLED, enabled)
            .apply()
        if (enabled) {
            LauncherAudioEngine.playConfirm()
        }
    }

    fun setSnowBgmEnabled(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        snowBgmEnabled = enabled
        appCtx.getSharedPreferences(STORE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SNOW_BGM_ENABLED, enabled)
            .apply()
        LauncherAudioEngine.syncBgmState()
    }

    private fun buildInitialDefaultCards(context: Context): List<LauncherCard> {
        val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
        fun migratedPkg(id: String, fallback: String?): String? {
            return if (legacyPrefs.contains(id)) legacyPrefs.getString(id, null) else fallback
        }
        return listOf(
            LauncherCard(
                id = "gba",
                title = "GBA",
                actionType = CardActionType.APP,
                packageName = migratedPkg("gba", "com.retroarch.aarch64"),
                builtinDrawableName = "card_gba",
                accentHex = 0xFF8BE28B
            ),
            LauncherCard(
                id = "3ds",
                title = "3DS",
                actionType = CardActionType.APP,
                packageName = migratedPkg("3ds", "io.github.rfandango.azahar"),
                builtinDrawableName = "card_3ds",
                accentHex = 0xFFFF6B6B
            ),
            LauncherCard(
                id = "switch",
                title = "Switch",
                actionType = CardActionType.APP,
                packageName = migratedPkg("switch", null),
                builtinDrawableName = "card_switch",
                accentHex = 0xFF6CE5E8
            ),
            LauncherCard(
                id = "psp",
                title = "PSP",
                actionType = CardActionType.APP,
                packageName = migratedPkg("psp", "org.ppsspp.ppsspp"),
                builtinDrawableName = "card_psp",
                accentHex = 0xFFFFD166
            ),
            LauncherCard(
                id = "app",
                title = "全部 App",
                actionType = CardActionType.ALL_APPS,
                packageName = null,
                builtinDrawableName = null,
                accentHex = 0xFFB39DDB
            )
        )
    }

    private fun persistCards(context: Context, list: List<LauncherCard>) {
        val array = JSONArray()
        list.forEach { card ->
            val obj = JSONObject().apply {
                put("id", card.id)
                put("title", card.title)
                put("actionType", card.actionType.name)
                if (card.packageName != null) put("packageName", card.packageName)
                if (card.builtinDrawableName != null) put("builtinDrawableName", card.builtinDrawableName)
                put("accentHex", card.accentHex)
            }
            array.put(obj)
        }
        context.getSharedPreferences(STORE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CARDS_JSON, array.toString())
            .apply()
    }

    private fun persistCompanionSlots(context: Context, slots: List<CompanionQuickCard>) {
        val array = JSONArray()
        slots.forEach { slot ->
            val obj = JSONObject().apply {
                put("title", slot.title)
                if (slot.packageName != null) put("packageName", slot.packageName)
                put("launchTarget", slot.launchTarget.name)
            }
            array.put(obj)
        }
        context.getSharedPreferences(STORE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_COMPANION_SLOTS_JSON, array.toString())
            .apply()
    }

    private fun parseCardsJson(raw: String): List<LauncherCard> {
        return runCatching {
            val array = JSONArray(raw)
            val result = ArrayList<LauncherCard>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
                val title = obj.optString("title", "未命名卡片")
                val actionStr = obj.optString("actionType", CardActionType.APP.name)
                val actionType = runCatching { CardActionType.valueOf(actionStr) }
                    .getOrDefault(CardActionType.APP)
                val packageName = if (obj.has("packageName") && !obj.isNull("packageName")) {
                    obj.optString("packageName").takeIf { it.isNotBlank() }
                } else {
                    null
                }
                val builtinDrawableName = if (obj.has("builtinDrawableName") && !obj.isNull("builtinDrawableName")) {
                    obj.optString("builtinDrawableName").takeIf { it.isNotBlank() }
                } else {
                    null
                }
                val accentHex = obj.optLong(
                    "accentHex",
                    CARD_ACCENT_PALETTE[i % CARD_ACCENT_PALETTE.size]
                )
                result.add(
                    LauncherCard(
                        id = id,
                        title = title,
                        actionType = actionType,
                        packageName = packageName,
                        builtinDrawableName = builtinDrawableName,
                        accentHex = accentHex
                    )
                )
            }
            result
        }.getOrDefault(emptyList())
    }

    private fun parseCompanionSlotsJson(raw: String): List<CompanionQuickCard> {
        return runCatching {
            val array = JSONArray(raw)
            List(COMPANION_SLOT_COUNT) { idx ->
                if (idx < array.length()) {
                    val obj = array.getJSONObject(idx)
                    val title = obj.optString("title", "")
                    val pkg = if (obj.has("packageName") && !obj.isNull("packageName")) {
                        obj.optString("packageName").takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    val target = runCatching {
                        LaunchDisplayTarget.valueOf(obj.optString("launchTarget", LaunchDisplayTarget.BOTTOM.name))
                    }.getOrDefault(LaunchDisplayTarget.BOTTOM)
                    CompanionQuickCard(title = title, packageName = pkg, launchTarget = target)
                } else {
                    CompanionQuickCard()
                }
            }
        }.getOrDefault(List(COMPANION_SLOT_COUNT) { CompanionQuickCard() })
    }

    private fun parseSingleCompanionCardJson(raw: String): CompanionQuickCard {
        return runCatching {
            val obj = JSONObject(raw)
            val title = obj.optString("title", "")
            val pkg = if (obj.has("packageName") && !obj.isNull("packageName")) {
                obj.optString("packageName").takeIf { it.isNotBlank() }
            } else {
                null
            }
            CompanionQuickCard(title = title, packageName = pkg)
        }.getOrDefault(CompanionQuickCard())
    }
}
