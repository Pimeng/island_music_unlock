package io.github.pimeng.island.musicunlock.hook

import java.io.File

internal data class HostVersion(val code: Long, val name: String)

/** One snapshot per generation. The DEX resolver uses first-match order, including across splits. */
internal data class HostSnapshot(
    val apkPaths: List<String> = emptyList(),
    val cacheDir: File? = null,
    val version: HostVersion? = null
) {
    fun refresh(
        base: String?,
        splits: Array<out String?>?,
        directory: File?,
        currentVersion: HostVersion?
    ): HostSnapshot {
        val paths = if (base.isNullOrBlank()) apkPaths else buildList {
            add(File(base).absolutePath)
            splits?.forEach { if (!it.isNullOrBlank()) add(File(it).absolutePath) }
        }.distinct()
        val samePaths = paths == apkPaths
        return HostSnapshot(
            paths,
            directory ?: cacheDir.takeIf { samePaths },
            currentVersion ?: version.takeIf { samePaths }
        )
    }
}
