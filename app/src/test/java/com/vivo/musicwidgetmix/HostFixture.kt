package com.vivo.musicwidgetmix

/** Synthetic bytecode anchors. These classes are compiled to DEX, never executed. */
internal class MainApplication {
    companion object {
        @JvmField var white: List<String>? = null
        @JvmField var locked: List<String>? = null
        @JvmField var partners: List<String>? = null
        @JvmStatic fun instance(): MainApplication? = null
    }

    fun populate() {
        println("resident_music_app_white_list")
        println(white)
        println("lock_music_app_white_list")
        println(locked)
        println("cooperateWhiteList:")
        println(partners)
    }
}

internal class Lists {
    companion object {
        @JvmField var singleton: android.util.Singleton? = null
        @JvmStatic fun instance(): Lists? = null
    }

    val general = mutableListOf<String>()
    val island = mutableListOf<String>()
    val partners = mutableListOf<String>()
    val unused = mutableListOf<String>()

    fun populate() {
        general.add("com.tencent.qqmusic")
        general.add("com.netease.cloudmusic")
        general.add("com.vivo.newsreader")
        island.add("com.tencent.qqmusic")
        island.add("com.netease.cloudmusic")
        island.add("com.android.bbkmusic.local")
        partners.add("com.tencent.qqmusic")
        partners.add("com.netease.cloudmusic")
        partners.add("com.android.bbkmusic")
        partners.add("com.spotify.music")
    }
}
