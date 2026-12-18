package io.github.pimeng.island.musicunlock.data

import androidx.compose.ui.graphics.ImageBitmap

enum class UiStyle(val key: String, val label: String) {
    MIUIX("miuix", "Miuix"),
    MD3("md3", "Material 3");

    companion object {
        fun fromKey(key: String?): UiStyle = entries.firstOrNull { it.key == key } ?: MIUIX
    }
}

enum class ColorModeOption(val key: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色"),
    AMOLED("amoled", "纯黑");

    val isSystem: Boolean get() = this == SYSTEM
    val isDark: Boolean get() = this == DARK || this == AMOLED
    val isAmoled: Boolean get() = this == AMOLED

    companion object {
        fun fromKey(key: String?): ColorModeOption = when (key) {
            "monet_system" -> SYSTEM // migrate legacy value cleanly
            else -> entries.firstOrNull { it.key == key } ?: SYSTEM
        }
    }
}

enum class PaletteStyleOption(val key: String, val label: String) {
    TONAL_SPOT("TonalSpot", "默认"),
    VIBRANT("Vibrant", "鲜艳"),
    EXPRESSIVE("Expressive", "表现力"),
    NEUTRAL("Neutral", "柔和");

    companion object {
        fun fromKey(key: String?): PaletteStyleOption =
            entries.firstOrNull { it.key == key } ?: TONAL_SPOT
    }
}

enum class AccentColorOption(val argb: Int, val label: String) {
    WALLPAPER(0, "壁纸"),
    MIUI_BLUE(0xFF3482FF.toInt(), "海蓝"),
    EMERALD(0xFF2EAD65.toInt(), "翡翠"),
    VIOLET(0xFF7B61FF.toInt(), "紫藤"),
    CORAL(0xFFE86A33.toInt(), "珊瑚"),
    SAKURA(0xFFD84B84.toInt(), "樱粉");

    companion object {
        fun fromArgb(argb: Int): AccentColorOption =
            entries.firstOrNull { it.argb == argb } ?: WALLPAPER
    }
}

enum class AppFilter(val label: String) {
    MEDIA("音频/媒体"),
    SELECTED("已启用"),
    USER("用户应用"),
    ALL("全部")
}

data class ThemeSettings(
    val uiStyle: UiStyle = UiStyle.MIUIX,
    val colorMode: ColorModeOption = ColorModeOption.SYSTEM,
    val useMonet: Boolean = true,
    val accentColor: AccentColorOption = AccentColorOption.WALLPAPER,
    val paletteStyle: PaletteStyleOption = PaletteStyleOption.TONAL_SPOT,
    val floatingBottomBar: Boolean = false
)

data class AppEntry(
    val packageName: String,
    val label: String,
    val isMediaLikely: Boolean,
    val isSystemApp: Boolean,
    val isNativeWhitelisted: Boolean,
    val isInstalled: Boolean = true,
    val icon: ImageBitmap? = null
)

enum class ModuleRunState {
    NOT_ACTIVATED,
    SCOPE_NOT_GRANTED,
    WAITING_HOST,
    STALE_CODE,
    RUNNING
}

data class HostStatus(
    val connected: Boolean = false,
    val frameworkConnected: Boolean = false,
    val frameworkName: String = "",
    val frameworkApiVersion: Int = 0,
    val inScope: Boolean = false,
    val runningTargetsVerified: Boolean = false,
    val runningTargetPresent: Boolean = false,
    val hasStaleTarget: Boolean = false,
    val targetStateLabel: String = "",
    val hostInstalled: Boolean = false,
    val hostVersionName: String = "",
    val hostVersionCode: Long = 0L,
    val hostPid: Int = 0,
    val hooksInstalled: Int = 0,
    val hooksTotal: Int = 0,
    val failedHooks: List<String> = emptyList(),
    val activePkgs: List<String> = emptyList(),
    val reloadCount: Int = 0,
    val lastReloadTime: Long = 0L
) {
    val effectiveState: ModuleRunState
        get() = when {
            !frameworkConnected -> ModuleRunState.NOT_ACTIVATED
            !inScope -> ModuleRunState.SCOPE_NOT_GRANTED
            connected && hooksInstalled > 0 && (!runningTargetsVerified || runningTargetPresent) -> {
                if (hasStaleTarget) ModuleRunState.STALE_CODE else ModuleRunState.RUNNING
            }
            else -> ModuleRunState.WAITING_HOST
        }
}

data class MainUiState(
    val theme: ThemeSettings = ThemeSettings(),
    val enabled: Boolean = true,
    val selectedPkgs: Set<String> = emptySet(),
    val bypassRemoveBlacklist: Boolean = true,
    val syncSystemSettings: Boolean = true,
    val allowAllPlayers: Boolean = false,
    val enhanceMediaSession: Boolean = true,
    val hostStatus: HostStatus = HostStatus(),
    val installedApps: List<AppEntry> = emptyList(),
    val isLoadingApps: Boolean = true,
    val searchQuery: String = "",
    val appFilter: AppFilter = AppFilter.MEDIA,
    val statusBanner: String? = null
)
