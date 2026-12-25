package io.github.pimeng.island.musicunlock.hook

import com.android.tools.r8.D8
import com.android.tools.r8.D8Command
import com.android.tools.r8.OutputMode
import com.android.tools.r8.origin.Origin
import com.vivo.musicwidgetmix.Lists
import com.vivo.musicwidgetmix.MainApplication
import com.vivo.musicwidgetmix.utils.MusicListUtils
import com.vivo.musicwidgetmix.utils.RenamedUtils
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class HostSymbolResolverTest {
    @get:Rule val tmp = TemporaryFolder()

    companion object {
        // D8 only sees our own fixture class files. No device, real host APK or Android runtime.
        private fun dex(vararg types: Class<*>): ByteArray {
            val dir = Files.createTempDirectory("imu-d8").toFile()
            try {
                val builder = D8Command.builder().setMinApiLevel(29)
                    .setOutput(dir.toPath(), OutputMode.DexIndexed)
                for (type in types) {
                    val resource = "/" + type.name.replace('.', '/') + ".class"
                    val bytes = checkNotNull(type.getResourceAsStream(resource)).use { it.readBytes() }
                    builder.addClassProgramData(bytes, Origin.unknown())
                }
                D8.run(builder.build())
                return dir.resolve("classes.dex").readBytes()
            } finally {
                dir.deleteRecursively()
            }
        }

        private val baseDex by lazy { dex(MainApplication::class.java, Lists::class.java) }
        private val splitDex by lazy { dex(MusicListUtils::class.java, RenamedUtils::class.java) }
    }

    private fun apk(name: String, vararg entries: Pair<String, ByteArray>): File {
        val file = tmp.root.resolve(name)
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((entry, bytes) in entries) {
                zip.putNextEntry(ZipEntry(entry))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private val base by lazy { apk("base.apk", "classes.dex" to baseDex) }
    private val split by lazy { apk("feature.apk", "classes2.dex" to splitDex) }
    private val cache by lazy { tmp.newFolder("cache") }
    private val version = HostVersion(0x1_0000_002AL, "17.0|test=ok")
    private val host by lazy {
        HostSnapshot().refresh(base.path, arrayOf(split.path), cache, version)
    }

    private fun resolve(input: HostSnapshot = host, loader: ClassLoader = checkNotNull(javaClass.classLoader)) =
        HostSymbolResolver.resolveForHost(input, loader, {}, { _, _ -> })

    @Test fun splitDiscoveryAndSecondLaunchUseRealCache() {
        val first = resolve()
        assertEquals("dex", first.source)
        assertEquals("populate", first.mainAppInitWhiteList)
        assertEquals("partners", first.mainAppCooperateWhiteListField)
        assertEquals("getIsland", first.whitelistMgrIslandMethod)
        assertEquals("getGeneral", first.whitelistMgrGeneralMethod)
        assertEquals("getPartners", first.whitelistMgrCooperateMethod)
        assertEquals(RenamedUtils::class.java.name, first.appUtilsClass)
        assertEquals("allowed", first.appUtilsIsInWhiteList)
        assertEquals("active", first.appUtilsIsPackageActive)
        assertEquals("unified", first.musicListUtilsUnifiedWhiteList)
        assertNull(first.appUtilsIsInLockWhiteList)
        val second = resolve()
        assertEquals(first.copy(source = "cache", resolveMs = second.resolveMs), second)
    }

    @Test fun versionChangesInvalidateEvenWithIdenticalFiles() {
        assertEquals("dex", resolve().source)
        val code = host.copy(version = version.copy(code = 42))
        assertEquals("dex", resolve(code).source)
        assertEquals("cache", resolve(code).source)
        val name = code.copy(version = code.version!!.copy(name = "next"))
        assertEquals("dex", resolve(name).source)
        assertEquals("cache", resolve(name).source)
    }

    @Test fun baseAndEverySplitParticipateInOrder() {
        val res = apk("res|=.apk", "res/raw/sample" to byteArrayOf(1))
        val all = host.copy(apkPaths = host.apkPaths + res.path)
        val original = HostSymbolResolver.fingerprint(all)!!
        assertNotEquals(original, HostSymbolResolver.fingerprint(host))
        assertNotEquals(original, HostSymbolResolver.fingerprint(all.copy(
            apkPaths = listOf(base.path, res.path, split.path)
        )))
        for (file in listOf(base, split, res)) {
            val time = file.lastModified()
            assertTrue(file.setLastModified(time + 60000))
            assertNotEquals(original, HostSymbolResolver.fingerprint(all))
            assertTrue(file.setLastModified(time))
            val bytes = file.readBytes()
            file.appendBytes(byteArrayOf(0))
            assertTrue(file.setLastModified(time))
            assertNotEquals(original, HostSymbolResolver.fingerprint(all))
            file.writeBytes(bytes)
            assertTrue(file.setLastModified(time))
            assertEquals(original, HostSymbolResolver.fingerprint(all))
        }
        assertEquals("dex", resolve(all).source)
        assertEquals("cache", resolve(all).source)
        assertTrue(res.delete())
        assertNull(HostSymbolResolver.fingerprint(all))
        assertEquals("dex", resolve(all).source)
        assertEquals("dex", resolve(all).source)
    }

    @Test fun splitOnlyChangeCannotReuseOldSymbolsAndFallbackIsNeverWritten() {
        assertEquals("dex", resolve().source)
        val old = cache.listFiles()!!.single().readBytes()
        apk("feature.apk", "classes.dex" to baseDex)
        assertEquals("fallback", resolve().source)
        assertArrayEquals(old, cache.listFiles()!!.single().readBytes())
        val fallback = resolve(host.copy(apkPaths = listOf(base.path)))
        assertEquals("fallback", fallback.source)
        assertThrows(IllegalArgumentException::class.java) {
            HostSymbolResolver.writeCache(cache.listFiles()!!.single(), "invalid", fallback)
        }
        apk("feature.apk", "classes2.dex" to splitDex)
        assertTrue(split.setLastModified(split.lastModified() + 60000))
        assertEquals("dex", resolve().source)
        assertEquals("cache", resolve().source)
    }

    @Test fun unknownVersionOrPartialInputNeverPoisonsCache() {
        val bad = tmp.newFile("bad.apk").apply { writeText("broken zip") }
        val brokenDex = apk("broken.apk", "classes.dex" to byteArrayOf(0))
        val truncated = apk("truncated.apk", "classes.dex" to baseDex.copyOf(112))
        for (input in listOf(
            host.copy(version = null), host.copy(cacheDir = null),
            host.copy(apkPaths = listOf(base.path, bad.path, split.path)),
            host.copy(apkPaths = host.apkPaths + brokenDex.path),
            host.copy(apkPaths = listOf(truncated.path, base.path, split.path))
        )) {
            assertEquals("dex", resolve(input).source)
            assertTrue(cache.listFiles()!!.isEmpty())
        }
        assertEquals("dex", resolve().source)
        assertEquals("dex", resolve(host.copy(version = null)).source)
        assertEquals("cache", resolve().source)
    }

    @Test fun staleSchemaTruncationAndCorruptionTriggerRescan() {
        assertEquals("dex", resolve().source)
        val file = cache.listFiles()!!.single()
        val text = file.readText()
        for (broken in listOf(
            text.replace("fingerprint=2|", "fingerprint=1|"),
            text.substringBefore("musicListUtilsUnifiedWhiteList="),
            text.replace("appUtilsIsInLockWhiteList=\n", ""),
            text + "appUtilsClass=other\n",
            text.replace("appUtilsIsInWhiteList=allowed", "appUtilsIsInWhiteList=")
        )) {
            assertNotEquals(text, broken)
            file.writeText(broken)
            assertEquals("dex", resolve().source)
            assertEquals("cache", resolve().source)
        }
    }

    @Test fun changedInputDuringDiscoveryIsNotPublished() {
        val result = HostSymbolResolver.resolveForHost(
            host, checkNotNull(javaClass.classLoader),
            logInfo = { assertTrue(split.setLastModified(split.lastModified() + 60000)) },
            logWarn = { message, _ -> fail(message) }
        )
        assertEquals("dex", result.source)
        assertTrue(cache.listFiles()!!.isEmpty())
        assertEquals("dex", resolve().source)
        assertEquals("cache", resolve().source)
    }

    @Test fun cacheWriteFailureDoesNotDiscardValidDex() {
        val errors = mutableListOf<Throwable?>()
        val result = HostSymbolResolver.resolveForHost(
            host.copy(cacheDir = tmp.newFile("not-a-directory")), checkNotNull(javaClass.classLoader),
            logInfo = {}, logWarn = { _, error -> errors += error }
        )
        assertEquals("dex", result.source)
        assertNotNull(errors.single())
    }

    @Test fun atomicWritersKeepOptionalFieldsAndSignatureTogether() {
        val newer = resolve()
        val older = newer.copy(
            appUtilsIsInLockWhiteList = "S", appUtilsLockCoopPkgList = "A",
            musicListUtilsUnifiedWhiteList = null
        )
        val file = cache.listFiles()!!.single()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..24).map { index ->
                pool.submit {
                    val name = if (index % 2 == 0) "older" else "newer"
                    val expected = if (name == "older") older else newer
                    HostSymbolResolver.writeCache(file, name, expected)
                    // Another writer may have replaced our record, but a matching one must be whole.
                    HostSymbolResolver.readCache(file, name)?.let { found ->
                        assertEquals(expected.copy(source = "cache", resolveMs = found.resolveMs), found)
                    }
                }
            }
            tasks.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(file, cache.listFiles()!!.single())
        val winner = listOf("older", "newer").mapNotNull { HostSymbolResolver.readCache(file, it) }.single()
        assertEquals(winner.appUtilsIsInLockWhiteList == null, winner.musicListUtilsUnifiedWhiteList != null)
    }

    @Test fun noDexAndInvalidDexProbeBothStaticProfiles() {
        val v17Loader = object : ClassLoader(javaClass.classLoader) {
            override fun loadClass(name: String): Class<*> =
                if (name == "x7.v0") Lists::class.java else super.loadClass(name)
        }
        for (paths in listOf(emptyList(), listOf(apk("empty.apk").path),
            listOf(apk("invalid.apk", "classes.dex" to byteArrayOf(1)).path))) {
            val input = HostSnapshot(paths, cache, version)
            val old = resolve(input)
            assertEquals("fallback", old.source)
            assertEquals("t3.v", old.whitelistMgrClass)
            assertEquals("S", old.appUtilsIsInLockWhiteList)
            assertNull(old.musicListUtilsUnifiedWhiteList)
            val newer = resolve(input, v17Loader)
            assertEquals("fallback", newer.source)
            assertEquals("x7.v0", newer.whitelistMgrClass)
            assertNull(newer.appUtilsIsInLockWhiteList)
            assertEquals("s", newer.musicListUtilsUnifiedWhiteList)
        }
        assertTrue(cache.listFiles()!!.isEmpty())
    }

    @Test fun reloadPrefersFreshMetadataAndAcceptsLegacyState() {
        val legacy = host.copy(version = null)
        assertEquals(host, legacy.refresh(base.path, arrayOf(split.path), cache, version))
        assertEquals(host, host.refresh(null, null, null, null))
        assertEquals(host, host.refresh(base.path, arrayOf(null, "", split.path, base.path, split.path), null, null))
        val updated = host.refresh(base.path, null, cache, HostVersion(0L, ""))
        assertEquals(listOf(base.path), updated.apkPaths)
        assertEquals(0L, updated.version?.code)
        assertNull(host.refresh(base.path, null, cache, null).version)
        assertNull(HostSymbolResolver.fingerprint(legacy))
    }
}
