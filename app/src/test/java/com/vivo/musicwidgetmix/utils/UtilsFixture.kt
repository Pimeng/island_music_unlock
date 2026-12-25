@file:Suppress("UNUSED_PARAMETER")

package com.vivo.musicwidgetmix.utils

import android.content.Context

internal object MusicListUtils {
    @JvmStatic fun removed() = listOf("remove_music_list")
    @JvmStatic fun unified() = listOf("online whiteList: ")
}

internal object RenamedUtils {
    @JvmStatic fun resident(c: Context, s: String) = s == "resident_music_app_white_list"
    @JvmStatic fun partner(c: Context, s: String) = s == "com.android.bbkmusic.local"
    @JvmStatic fun blocked(c: Context, s: String) = c.resources.getStringArray(1).isEmpty()
    @JvmStatic fun version(c: Context, s: String) = s == "com.tencent.qqmusic"
    @JvmStatic fun allowed(c: Context, s: String) = s.isNotEmpty()

    @JvmStatic fun active(c: Context, s: String): Boolean {
        println("isPackageAlive error = ")
        return c.javaClass.getMethod(s).invoke(c) != null
    }

    @JvmStatic fun check(c: Context, s: String) {
        println("AppUtils")
        println("supportMapList:")
        version(c, s)
    }

    @JvmStatic fun forUid(c: Context, s: String) {
        println("getPackagesForUid name = ")
        allowed(c, s)
    }
}
