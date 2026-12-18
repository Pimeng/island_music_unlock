package io.github.pimeng.island.musicunlock.hook

object HookConstants {
    const val TAG = "IslandMusicUnlock"

    const val MODULE_PKG = "io.github.pimeng.island.musicunlock"
    const val HOST_PKG = "com.vivo.musicwidgetmix"

    const val PREFS_NAME = "island_music_prefs"
    const val UI_PREFS_NAME = "island_music_ui_prefs"

    // SharedPreferences keys (managed by libxposed RemotePreferences & mirrored via Hot-Reload broadcast)
    const val KEY_INITIALIZED = "initialized_v110"
    const val KEY_ENABLED = "enabled"
    const val KEY_EXTRA_PKGS = "extra_pkgs"
    const val KEY_BYPASS_REMOVE_BLACKLIST = "bypass_remove_blacklist"
    const val KEY_SYNC_SYSTEM_SETTINGS = "sync_system_settings"
    const val KEY_ALLOW_ALL_PLAYERS = "allow_all_players"
    const val KEY_ENHANCE_MEDIA_SESSION = "enhance_media_session"

    const val MEILOX_PKG = "com.neoruaa.meilox"

    // UI-only preferences
    const val KEY_UI_STYLE = "ui_style" // "miuix" | "md3"
    const val KEY_COLOR_MODE = "color_mode" // "system" | "light" | "dark" | "amoled"
    const val KEY_USE_MONET = "use_monet"
    const val KEY_ACCENT_COLOR = "accent_color" // 0 = wallpaper, else ARGB int
    const val KEY_PALETTE_STYLE = "palette_style" // "TonalSpot" | "Vibrant" | "Expressive" | "Neutral"
    const val KEY_FLOATING_BOTTOM_BAR = "floating_bottom_bar"

    const val STYLE_MIUIX = "miuix"
    const val STYLE_MD3 = "md3"

    const val COLOR_SYSTEM = "system"
    const val COLOR_LIGHT = "light"
    const val COLOR_DARK = "dark"
    const val COLOR_AMOLED = "amoled"

    // Recommended candidate players (only pre-selected if actually installed on the device)
    val DEFAULT_CANDIDATE_PKGS: Set<String> = linkedSetOf(
        MEILOX_PKG,
        "com.salt.music",
        "com.google.android.apps.youtube.music",
        "com.music.ltds"
    )

    // Hot-reload & status IPC actions
    const val ACTION_HOT_RELOAD = "io.github.pimeng.island.musicunlock.ACTION_HOT_RELOAD"
    const val ACTION_PING_STATUS = "io.github.pimeng.island.musicunlock.ACTION_PING_STATUS"
    const val ACTION_STATUS_ACK = "io.github.pimeng.island.musicunlock.ACTION_STATUS_ACK"

    // Status ack extras
    const val EXTRA_HOST_VERSION_NAME = "host_version_name"
    const val EXTRA_HOST_VERSION_CODE = "host_version_code"
    const val EXTRA_HOST_PID = "host_pid"
    const val EXTRA_HOOKS_INSTALLED = "hooks_installed"
    const val EXTRA_HOOKS_TOTAL = "hooks_total"
    const val EXTRA_HOOKS_FAILED = "hooks_failed"
    const val EXTRA_ACTIVE_PKGS = "active_pkgs"
    const val EXTRA_RELOAD_COUNT = "reload_count"
    const val EXTRA_LAST_RELOAD_TIME = "last_reload_time"
    const val EXTRA_REQUEST_ACK = "request_ack"
    const val EXTRA_FRAMEWORK_API = "framework_api"
    const val EXTRA_FRAMEWORK_NAME = "framework_name"

    // Built-in vivo whitelist packages (for UI tagging so users know what's already native)
    val NATIVE_ISLAND_WHITELIST: Set<String> = setOf(
        "com.android.bbkmusic",
        "com.android.bbkmusic.local",
        "com.tencent.qqmusic",
        "com.kugou.android",
        "com.netease.cloudmusic",
        "cn.kuwo.player",
        "cmccwm.mobilemusic",
        "com.tencent.qqmusiclite",
        "com.kugou.android.elder",
        "com.kugou.android.lite",
        "com.tencent.blackkey",
        "com.luna.music",
        "cn.wenyu.bodian",
        "com.kugou.viper",
        "com.ting.mp3.android",
        "com.hiby.music",
        "com.spotify.music",
        "com.apple.android.music",
        "com.xs.fm.lite",
        "com.xs.fm",
        "com.ximalaya.ting.android",
        "com.dragon.read",
        "bubei.tingshu",
        "com.kmxs.reader",
        "fm.qingting.qtradio",
        "app.podcast.cosmos",
        "com.baidu.netdisk",
        "com.ximalaya.ting.lite",
        "cn.missevan",
        "com.yibasan.lizhifm",
        "com.shinyv.cnr",
        "com.audio.tingting",
        "com.tencent.qqmusicpad"
    )
}
