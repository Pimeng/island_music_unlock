package io.github.pimeng.island.musicunlock.hook

import java.io.File
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

internal data class ResolvedHostSymbols(
    val source: String, // "cache" | "dex" | "fallback"
    val resolveMs: Long,
    // MainApplication
    val mainAppClass: String,
    val mainAppGetInstance: String,
    val mainAppInitWhiteList: String,
    val mainAppWhiteListField: String,
    val mainAppCooperateWhiteListField: String,
    val mainAppLockWhiteListField: String,
    // WhitelistManager
    val whitelistMgrClass: String,
    val whitelistMgrGetInstance: String,
    val whitelistMgrIslandMethod: String,
    val whitelistMgrGeneralMethod: String,
    val whitelistMgrCooperateMethod: String,
    // AppUtils
    val appUtilsClass: String,
    val appUtilsIsInWhiteList: String,
    val appUtilsIsInWhiteListResident: String,
    val appUtilsIsCooperationMusic: String,
    val appUtilsIsInLockWhiteList: String?, // Present on V5; V17+ natively allows all non-empty pkgs
    val appUtilsLockCoopPkgList: String?, // Present on V5 (getLockCooperationPkgList); absent on V17+
    val appUtilsCheckAppVersion: String,
    val appUtilsIsPackageActive: String,
    val appUtilsIsInBlackList: String,
    // MusicListUtils
    val musicListUtilsClass: String,
    val musicListUtilsRemoveBlackList: String,
    val musicListUtilsUnifiedWhiteList: String? // Present on V17+; absent on V5
)

/**
 * Version-agnostic host symbol resolver for VivoMusicWidgetMix (OriginOS 5 / 6+).
 *
 * Resolves all obfuscated whitelist/blacklist classes, methods, and fields directly from
 * host APK DEX bytecode using stable semantic anchors (log strings, Settings keys, package
 * constants, and intra-class call graphs), with a metadata-only cache check on
 * subsequent startups. Zero native (.so) dependencies.
 */
internal object HostSymbolResolver {

    private const val CACHE_SCHEMA_VERSION = 2
    private const val CACHE_FILE_NAME = "island_music_unlock_symbols_v${CACHE_SCHEMA_VERSION}.cache"

    private const val DESC_MAIN_APP = "Lcom/vivo/musicwidgetmix/MainApplication;"
    private const val DESC_MUSIC_LIST_UTILS = "Lcom/vivo/musicwidgetmix/utils/MusicListUtils;"
    private const val DESC_SINGLETON = "Landroid/util/Singleton;"
    private const val DESC_LIST = "Ljava/util/List;"
    private const val DESC_CONTEXT_STRING_BOOL = "(Landroid/content/Context;Ljava/lang/String;)Z"
    private const val DESC_NOARG_LIST = "()Ljava/util/List;"
    private const val DESC_NOARG_VOID = "()V"

    private const val PKG_QQ = "com.tencent.qqmusic"
    private const val PKG_BBK = "com.android.bbkmusic"
    private const val PKG_BBK_LOCAL = "com.android.bbkmusic.local"
    private const val PKG_NETEASE = "com.netease.cloudmusic"
    private const val PKG_SPOTIFY = "com.spotify.music"
    private const val PKG_NEWSREADER = "com.vivo.newsreader"

    // Use a length prefix for arbitrary version/path delimiters and keep the signature on one line.
    // Do not sort: two APKs can contain competing candidates for the same semantic anchor.
    internal fun fingerprint(host: HostSnapshot): String? {
        val version = host.version ?: return null
        if (host.apkPaths.isEmpty()) return null
        return runCatching {
            buildString {
                fun part(value: String) {
                    require('\n' !in value && '\r' !in value)
                    append('|').append(value.length).append(':').append(value)
                }
                append(CACHE_SCHEMA_VERSION).append('|').append(version.code)
                part(version.name)
                for (path in host.apkPaths) {
                    val file = File(path)
                    val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
                    if (!attrs.isRegularFile || attrs.size() <= 0) return null
                    part(file.absolutePath)
                    append('|').append(attrs.size()).append('|').append(attrs.lastModifiedTime().toMillis())
                }
            }
        }.getOrNull()
    }

    /** Cache -> DEX -> static profile. A partial scan may serve this process only. */
    fun resolveForHost(
        host: HostSnapshot,
        classLoader: ClassLoader,
        logInfo: (String) -> Unit,
        logWarn: (String, Throwable?) -> Unit
    ): ResolvedHostSymbols {
        val startNs = System.nanoTime()
        val apkPaths = host.apkPaths
        val cacheFile = host.cacheDir?.let { File(it, CACHE_FILE_NAME) }
        val signature = if (cacheFile != null) fingerprint(host) else null
        if (signature != null && cacheFile != null) {
            val cached = readCache(cacheFile, signature, startNs)
            if (cached != null) {
                logInfo("HostSymbolResolver: cache hit in ${cached.resolveMs}ms (v=${host.version?.name}/${host.version?.code})")
                return cached
            }
        }

        var complete = true
        val dexResolved = runCatching {
            val readers = MiniDexReader.loadFromApks(apkPaths) { entry, error ->
                complete = false
                logWarn("HostSymbolResolver: skipping $entry", error)
            }
            if (readers.isEmpty()) {
                logWarn("HostSymbolResolver: no classes*.dex found in $apkPaths", null)
                null
            } else {
                resolveFromDexReaders(readers, startNs)
            }
        }.onFailure {
            logWarn("HostSymbolResolver: DEX scan failed, falling back", it)
        }.getOrNull()

        if (dexResolved != null) {
            logInfo(
                "HostSymbolResolver: DEX resolved in ${dexResolved.resolveMs}ms: " +
                    "wl=${dexResolved.whitelistMgrClass}(${dexResolved.whitelistMgrGetInstance}/${dexResolved.whitelistMgrIslandMethod},${dexResolved.whitelistMgrGeneralMethod},${dexResolved.whitelistMgrCooperateMethod}), " +
                    "appUtils=${dexResolved.appUtilsClass}(wl=${dexResolved.appUtilsIsInWhiteList},res=${dexResolved.appUtilsIsInWhiteListResident},coop=${dexResolved.appUtilsIsCooperationMusic},lock=${dexResolved.appUtilsIsInLockWhiteList},ver=${dexResolved.appUtilsCheckAppVersion},act=${dexResolved.appUtilsIsPackageActive},blk=${dexResolved.appUtilsIsInBlackList}), " +
                    "mlu=(blk=${dexResolved.musicListUtilsRemoveBlackList},wl=${dexResolved.musicListUtilsUnifiedWhiteList}), " +
                    "app=(inst=${dexResolved.mainAppGetInstance},init=${dexResolved.mainAppInitWhiteList},fields=${dexResolved.mainAppWhiteListField}/${dexResolved.mainAppCooperateWhiteListField}/${dexResolved.mainAppLockWhiteListField})"
            )
            // Only on a miss: do not publish symbols if an APK changed while scanning.
            if (complete && signature != null && cacheFile != null && signature == fingerprint(host)) {
                runCatching { writeCache(cacheFile, signature, dexResolved) }
                    .onFailure { logWarn("HostSymbolResolver: failed to write cache", it) }
            }
            return dexResolved
        }

        val fallback = fallbackByClassProbe(classLoader, startNs)
        logWarn("HostSymbolResolver: using static fallback (${fallback.whitelistMgrClass})", null)
        return fallback
    }

    /**
     * Pure DEX-only resolution entry point (also directly exercised by offline JVM unit tests).
     */
    fun resolveFromDexReaders(
        readers: List<MiniDexReader>,
        startNs: Long = System.nanoTime()
    ): ResolvedHostSymbols? {
        val mainApp = resolveMainApplication(readers) ?: return null
        val whitelistMgr = resolveWhitelistManager(readers) ?: return null
        val musicListUtils = resolveMusicListUtils(readers, whitelistMgr) ?: return null
        val appUtils = resolveAppUtils(readers, mainApp, whitelistMgr, musicListUtils) ?: return null

        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
        return ResolvedHostSymbols(
            source = "dex",
            resolveMs = elapsedMs,
            mainAppClass = mainApp.className,
            mainAppGetInstance = mainApp.getInstance,
            mainAppInitWhiteList = mainApp.initWhiteList,
            mainAppWhiteListField = mainApp.whiteListField,
            mainAppCooperateWhiteListField = mainApp.cooperateWhiteListField,
            mainAppLockWhiteListField = mainApp.lockWhiteListField,
            whitelistMgrClass = whitelistMgr.className,
            whitelistMgrGetInstance = whitelistMgr.getInstance,
            whitelistMgrIslandMethod = whitelistMgr.islandMethod,
            whitelistMgrGeneralMethod = whitelistMgr.generalMethod,
            whitelistMgrCooperateMethod = whitelistMgr.cooperateMethod,
            appUtilsClass = appUtils.className,
            appUtilsIsInWhiteList = appUtils.isInWhiteList,
            appUtilsIsInWhiteListResident = appUtils.isInWhiteListResident,
            appUtilsIsCooperationMusic = appUtils.isCooperationMusic,
            appUtilsIsInLockWhiteList = appUtils.isInLockWhiteList,
            appUtilsLockCoopPkgList = appUtils.lockCoopPkgList,
            appUtilsCheckAppVersion = appUtils.checkAppVersion,
            appUtilsIsPackageActive = appUtils.isPackageActive,
            appUtilsIsInBlackList = appUtils.isInBlackList,
            musicListUtilsClass = musicListUtils.className,
            musicListUtilsRemoveBlackList = musicListUtils.removeBlackList,
            musicListUtilsUnifiedWhiteList = musicListUtils.unifiedWhiteList
        )
    }

    // -------------------------------------------------------------------------
    // 1. MainApplication
    // -------------------------------------------------------------------------

    private data class MainAppResolution(
        val descriptor: String,
        val className: String,
        val getInstance: String,
        val initWhiteList: String,
        val whiteListField: String,
        val cooperateWhiteListField: String,
        val lockWhiteListField: String
    )

    private fun resolveMainApplication(readers: List<MiniDexReader>): MainAppResolution? {
        for (reader in readers) {
            val classDef = reader.findClass(DESC_MAIN_APP) ?: continue
            val classData = reader.parseClassData(classDef) ?: continue

            var getInstanceName: String? = null
            var initWhiteListName: String? = null
            var initWhiteListScan: MiniDexReader.MethodScan? = null

            val staticListFieldNames = classData.staticFields
                .map { reader.getFieldRef(it.fieldIdx) }
                .filter { it.type == DESC_LIST }
                .map { it.name }
                .toSet()

            for (m in classData.allMethods()) {
                val ref = reader.getMethodRef(m.methodIdx)
                val isStatic = (m.accessFlags and Modifier.STATIC) != 0
                val isPublic = (m.accessFlags and Modifier.PUBLIC) != 0
                val isSynthetic = (m.accessFlags and 0x1000) != 0
                if (isStatic && ref.descriptor == "()$DESC_MAIN_APP") {
                    if (isPublic && !isSynthetic) {
                        getInstanceName = ref.name
                    } else if (getInstanceName == null) {
                        getInstanceName = ref.name
                    }
                }
                if (!isStatic && ref.descriptor == DESC_NOARG_VOID && m.codeOff != 0) {
                    val scan = reader.scanMethodCode(m.codeOff)
                    if (scan.hasString("resident_music_app_white_list") &&
                        (scan.hasString("lock_music_app_white_list") || scan.hasString("initWhiteList failed."))
                    ) {
                        initWhiteListName = ref.name
                        initWhiteListScan = scan
                    }
                }
            }

            val getInst = getInstanceName ?: continue
            val initWl = initWhiteListName ?: continue
            val scan = initWhiteListScan ?: continue

            // Extract static List fields from initWhiteList() ordered bytecode events using dual anchors.
            val whiteField = findNextStaticListFieldAfterString(scan, DESC_MAIN_APP, staticListFieldNames, "resident_music_app_white_list")
                ?: findNextStaticListFieldAfterString(scan, DESC_MAIN_APP, staticListFieldNames, "whiteList:")
            val lockField = findNextStaticListFieldAfterString(scan, DESC_MAIN_APP, staticListFieldNames, "lock_music_app_white_list")
                ?: findNextStaticListFieldAfterString(scan, DESC_MAIN_APP, staticListFieldNames, "lockWhiteList:")
                ?: findNextStaticListFieldAfterCall(scan, DESC_MAIN_APP, staticListFieldNames, "getShowLockScreen")
            val coopField = findNextStaticListFieldAfterCall(scan, DESC_MAIN_APP, staticListFieldNames, "getIsCooperate")
                ?: findNextStaticListFieldAfterString(scan, DESC_MAIN_APP, staticListFieldNames, "cooperateWhiteList:")

            if (whiteField != null && coopField != null && lockField != null) {
                return MainAppResolution(
                    descriptor = DESC_MAIN_APP,
                    className = MiniDexReader.descriptorToClassName(DESC_MAIN_APP),
                    getInstance = getInst,
                    initWhiteList = initWl,
                    whiteListField = whiteField,
                    cooperateWhiteListField = coopField,
                    lockWhiteListField = lockField
                )
            }
        }
        return null
    }

    private fun findNextStaticListFieldAfterString(
        scan: MiniDexReader.MethodScan,
        ownerDesc: String,
        validFields: Set<String>,
        anchorString: String
    ): String? {
        val events = scan.events
        for (i in events.indices) {
            val ev = events[i]
            if (ev is MiniDexReader.CodeEvent.ConstString && ev.value == anchorString) {
                val limit = minOf(events.size, i + 12)
                for (j in (i + 1) until limit) {
                    val next = events[j]
                    if (next is MiniDexReader.CodeEvent.FieldOp &&
                        next.opcode == MiniDexReader.OP_SGET_OBJECT &&
                        next.ref.owner == ownerDesc &&
                        next.ref.name in validFields
                    ) {
                        return next.ref.name
                    }
                }
            }
        }
        return null
    }

    private fun findNextStaticListFieldAfterCall(
        scan: MiniDexReader.MethodScan,
        ownerDesc: String,
        validFields: Set<String>,
        calleeName: String
    ): String? {
        val events = scan.events
        for (i in events.indices) {
            val ev = events[i]
            if (ev is MiniDexReader.CodeEvent.MethodCall && ev.ref.name == calleeName) {
                val limit = minOf(events.size, i + 8)
                for (j in (i + 1) until limit) {
                    val next = events[j]
                    if (next is MiniDexReader.CodeEvent.FieldOp &&
                        next.opcode == MiniDexReader.OP_SGET_OBJECT &&
                        next.ref.owner == ownerDesc &&
                        next.ref.name in validFields
                    ) {
                        return next.ref.name
                    }
                }
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // 2. WhitelistManager (V5: t3.v -> V17: x7.v0 -> any future obfuscated name)
    // -------------------------------------------------------------------------

    private data class WhitelistMgrResolution(
        val descriptor: String,
        val className: String,
        val getInstance: String,
        val islandMethod: String,
        val generalMethod: String,
        val cooperateMethod: String
    )

    private fun resolveWhitelistManager(readers: List<MiniDexReader>): WhitelistMgrResolution? {
        for (reader in readers) {
            reader.forEachClass { classDef ->
                if (classDef.classDataOff == 0) return@forEachClass
                // Fast structural pre-filter: avoid scanning Android/library packages.
                val desc = classDef.descriptor
                if (desc.startsWith("Landroid/") ||
                    desc.startsWith("Landroidx/") ||
                    desc.startsWith("Lkotlin/") ||
                    desc.startsWith("Lkotlinx/") ||
                    desc.startsWith("Ljava/") ||
                    desc.startsWith("Lcom/google/")
                ) return@forEachClass

                val classData = reader.parseClassData(classDef) ?: return@forEachClass
                val hasSingletonStatic = classData.staticFields.any {
                    reader.getFieldRef(it.fieldIdx).type == DESC_SINGLETON
                }
                if (!hasSingletonStatic) return@forEachClass

                val listInstanceFields = classData.instanceFields
                    .map { reader.getFieldRef(it.fieldIdx) }
                    .filter { it.type == DESC_LIST }
                    .map { it.name }
                    .toSet()
                if (listInstanceFields.size < 4) return@forEachClass

                var getInstanceName: String? = null
                val getterFieldByMethod = LinkedHashMap<String, String>()
                val packagesByField = HashMap<String, MutableSet<String>>()

                for (m in classData.allMethods()) {
                    val ref = reader.getMethodRef(m.methodIdx)
                    val isStatic = (m.accessFlags and Modifier.STATIC) != 0
                    val isPublic = (m.accessFlags and Modifier.PUBLIC) != 0
                    val isSynthetic = (m.accessFlags and 0x1000) != 0
                    if (isStatic && ref.descriptor == "()$desc") {
                        if (isPublic && !isSynthetic) {
                            getInstanceName = ref.name
                        } else if (getInstanceName == null) {
                            getInstanceName = ref.name
                        }
                        continue
                    }
                    if (!isStatic && isPublic && ref.descriptor == DESC_NOARG_LIST && m.codeOff != 0) {
                        val scan = reader.scanMethodCode(m.codeOff)
                        val fieldOp = scan.events.firstOrNull { ev ->
                            ev is MiniDexReader.CodeEvent.FieldOp &&
                                ev.opcode == MiniDexReader.OP_IGET_OBJECT &&
                                ev.ref.owner == desc &&
                                ev.ref.name in listInstanceFields
                        } as? MiniDexReader.CodeEvent.FieldOp
                        if (fieldOp != null) {
                            getterFieldByMethod[ref.name] = fieldOp.ref.name
                        }
                        continue
                    }
                    if (!isStatic && ref.descriptor == DESC_NOARG_VOID && m.codeOff != 0 && ref.name != "<init>") {
                        val scan = reader.scanMethodCode(m.codeOff)
                        reader.forEachListAdd(m.codeOff, scan) { field, pkg ->
                            if (field.owner == desc && field.name in listInstanceFields && '.' in pkg) {
                                packagesByField.getOrPut(field.name) { HashSet() }.add(pkg)
                            }
                        }
                        // Retain the original proximity heuristic for less direct bytecode.
                        var currentField: String? = null
                        for (ev in scan.events) {
                            when (ev) {
                                is MiniDexReader.CodeEvent.FieldOp -> {
                                    if (ev.opcode == MiniDexReader.OP_IGET_OBJECT &&
                                        ev.ref.owner == desc &&
                                        ev.ref.name in listInstanceFields
                                    ) {
                                        currentField = ev.ref.name
                                    }
                                }
                                is MiniDexReader.CodeEvent.ConstString -> {
                                    val field = currentField
                                    if (field != null && ev.value.contains('.')) {
                                        packagesByField.getOrPut(field) { HashSet() }.add(ev.value)
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                }

                val getInst = getInstanceName ?: return@forEachClass
                if (getterFieldByMethod.size < 3 || packagesByField.isEmpty()) return@forEachClass

                // Classify each List field by its invariant package membership.
                val methodByField = HashMap<String, String>()
                for ((methodName, fieldName) in getterFieldByMethod) {
                    methodByField[fieldName] = methodName
                }

                var generalField: String? = null
                var islandField: String? = null
                var cooperateField: String? = null

                // Only consider fields that have a public List getter and are NOT system blacklists.
                val getterFields = packagesByField.entries.filter { (field, pkgs) ->
                    field in methodByField &&
                        "com.android.phone" !in pkgs &&
                        "com.android.settings" !in pkgs &&
                        PKG_QQ in pkgs &&
                        PKG_NETEASE in pkgs
                }
                if (getterFields.size < 3) return@forEachClass

                // 1. General music whitelist: largest music whitelist (contains newsreader or largest count).
                generalField = getterFields
                    .firstOrNull { (_, pkgs) -> PKG_NEWSREADER in pkgs }?.key
                    ?: getterFields.maxByOrNull { (_, pkgs) -> pkgs.size }?.key

                // 2. Island whitelist: contains com.android.bbkmusic.local and is NOT generalField.
                islandField = getterFields
                    .firstOrNull { (field, pkgs) ->
                        field != generalField && PKG_BBK_LOCAL in pkgs
                    }?.key

                // 3. Cooperation whitelist: contains BBK/Spotify, does NOT contain com.android.bbkmusic.local.
                cooperateField = getterFields
                    .firstOrNull { (field, pkgs) ->
                        field != generalField &&
                            field != islandField &&
                            PKG_BBK in pkgs &&
                            PKG_SPOTIFY in pkgs &&
                            PKG_BBK_LOCAL !in pkgs
                    }?.key
                    ?: getterFields.firstOrNull { (field, _) ->
                        field != generalField && field != islandField
                    }?.key

                val islandM = islandField?.let { methodByField[it] }
                val generalM = generalField?.let { methodByField[it] }
                val coopM = cooperateField?.let { methodByField[it] }

                if (islandM != null && generalM != null && coopM != null) {
                    return WhitelistMgrResolution(
                        descriptor = desc,
                        className = MiniDexReader.descriptorToClassName(desc),
                        getInstance = getInst,
                        islandMethod = islandM,
                        generalMethod = generalM,
                        cooperateMethod = coopM
                    )
                }
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // 3. MusicListUtils
    // -------------------------------------------------------------------------

    private data class MusicListUtilsResolution(
        val descriptor: String,
        val className: String,
        val removeBlackList: String,
        val unifiedWhiteList: String?
    )

    private fun resolveMusicListUtils(
        readers: List<MiniDexReader>,
        whitelistMgr: WhitelistMgrResolution
    ): MusicListUtilsResolution? {
        // Prefer exact unobfuscated class name, fallback to scanning utils package by strings.
        val target = findClassWithReader(readers, DESC_MUSIC_LIST_UTILS)
            ?: findClassByStrings(
                readers,
                packagePrefix = "Lcom/vivo/musicwidgetmix/utils/",
                requiredStrings = listOf("MusicListUtils", "musicwidget_list_pkg_type_key")
            )
            ?: return null

        val (reader, classDef) = target
        val classData = reader.parseClassData(classDef) ?: return null

        var removeBlackListMethod: String? = null
        var unifiedWhiteListMethod: String? = null

        for (m in classData.allMethods()) {
            val isStatic = (m.accessFlags and Modifier.STATIC) != 0
            if (!isStatic || m.codeOff == 0) continue
            val ref = reader.getMethodRef(m.methodIdx)
            if (ref.descriptor != DESC_NOARG_LIST) continue

            val scan = reader.scanMethodCode(m.codeOff)
            // Skip getBusinessCoportionWithSort() which just wraps an array with Arrays.asList.
            if (scan.callsMethod(owner = "Ljava/util/Arrays;", name = "asList")) continue

            if (scan.hasString("remove_music_list") ||
                scan.hasString("removeStringList:") ||
                scan.hasString("blackList:")
            ) {
                removeBlackListMethod = ref.name
            } else if (scan.hasString("online whiteList: ") ||
                scan.hasString("whiteList: ") ||
                scan.callsMethod(
                    owner = whitelistMgr.descriptor,
                    name = whitelistMgr.generalMethod,
                    descriptor = DESC_NOARG_LIST
                )
            ) {
                unifiedWhiteListMethod = ref.name
            }
        }

        val blk = removeBlackListMethod ?: return null
        return MusicListUtilsResolution(
            descriptor = classDef.descriptor,
            className = MiniDexReader.descriptorToClassName(classDef.descriptor),
            removeBlackList = blk,
            unifiedWhiteList = unifiedWhiteListMethod
        )
    }

    // -------------------------------------------------------------------------
    // 4. AppUtils (V5/V17: com.vivo.musicwidgetmix.utils.d -> any obfuscated name)
    // -------------------------------------------------------------------------

    private data class AppUtilsResolution(
        val descriptor: String,
        val className: String,
        val isInWhiteList: String,
        val isInWhiteListResident: String,
        val isCooperationMusic: String,
        val isInLockWhiteList: String?,
        val lockCoopPkgList: String?,
        val checkAppVersion: String,
        val isPackageActive: String,
        val isInBlackList: String
    )

    private data class AppUtilsMethodInfo(
        val name: String,
        val descriptor: String,
        val scan: MiniDexReader.MethodScan
    )

    private fun resolveAppUtils(
        readers: List<MiniDexReader>,
        mainApp: MainAppResolution,
        whitelistMgr: WhitelistMgrResolution,
        musicListUtils: MusicListUtilsResolution
    ): AppUtilsResolution? {
        val target = findClassByStrings(
            readers,
            packagePrefix = "Lcom/vivo/musicwidgetmix/utils/",
            requiredStrings = listOf("AppUtils", "supportMapList:", "getPackagesForUid name = ")
        ) ?: findClassByStrings(
            readers,
            packagePrefix = "Lcom/vivo/musicwidgetmix/",
            requiredStrings = listOf("AppUtils", "supportMapList:", "getPackagesForUid name = ")
        ) ?: return null

        val (reader, classDef) = target
        val classData = reader.parseClassData(classDef) ?: return null
        val ownerDesc = classDef.descriptor

        // Pre-scan all static methods of AppUtils once (~60 small methods, takes < 5ms).
        val staticMethods = ArrayList<AppUtilsMethodInfo>()
        val boolCtxStrMethods = LinkedHashMap<String, AppUtilsMethodInfo>()
        val listCtxMethods = LinkedHashMap<String, AppUtilsMethodInfo>()

        for (m in classData.allMethods()) {
            val isStatic = (m.accessFlags and Modifier.STATIC) != 0
            if (!isStatic || m.codeOff == 0) continue
            val ref = reader.getMethodRef(m.methodIdx)
            val scan = reader.scanMethodCode(m.codeOff)
            val info = AppUtilsMethodInfo(ref.name, ref.descriptor, scan)
            staticMethods.add(info)
            if (ref.descriptor == DESC_CONTEXT_STRING_BOOL) {
                boolCtxStrMethods[ref.name] = info
            } else if (ref.descriptor == "(Landroid/content/Context;)Ljava/util/List;") {
                listCtxMethods[ref.name] = info
            }
        }

        // Helper: find unique self-class (Context, String) -> Boolean method called by an anchor method.
        fun findCalleeBoolCtxStr(anchor: AppUtilsMethodInfo?): String? {
            if (anchor == null) return null
            return anchor.scan.events
                .asSequence()
                .filterIsInstance<MiniDexReader.CodeEvent.MethodCall>()
                .firstOrNull {
                    it.ref.owner == ownerDesc &&
                        it.ref.descriptor == DESC_CONTEXT_STRING_BOOL &&
                        it.ref.name in boolCtxStrMethods
                }?.ref?.name
        }

        // 1. isInWhiteListResident: contains "resident_music_app_white_list"
        val isInWhiteListResident = boolCtxStrMethods.values
            .firstOrNull { it.scan.hasString("resident_music_app_white_list") }?.name

        // 2. isPackageActive: contains "isPackageAlive error = " and invokes Method.invoke
        val isPackageActive = boolCtxStrMethods.values
            .firstOrNull {
                it.scan.hasString("isPackageAlive error = ") &&
                    it.scan.callsMethod(owner = "Ljava/lang/reflect/Method;", name = "invoke")
            }?.name

        // 3. checkAppVersion: called by checkPackageVersionSupport ("supportMapList:")
        val checkPkgSupportAnchor = staticMethods.firstOrNull { it.scan.hasString("supportMapList:") }
        val checkAppVersion = findCalleeBoolCtxStr(checkPkgSupportAnchor)?.takeIf { name ->
            val scan = boolCtxStrMethods[name]?.scan ?: return@takeIf false
            scan.hasString(PKG_QQ) || scan.hasString(PKG_BBK) || scan.callsMethod(name = "getPackageInfo")
        } ?: boolCtxStrMethods.values.firstOrNull {
            it.scan.hasString(PKG_QQ) && it.scan.hasString(PKG_BBK) && it.scan.callsMethod(name = "getPackageInfo")
        }?.name

        // 4. isInBlackList: calls Resources.getStringArray and is called by getFramworkPlayState ("activePkg:")
        val activePkgAnchor = staticMethods.firstOrNull { it.scan.hasString("activePkg:") }
        val blackListFromCaller = findCalleeBoolCtxStr(activePkgAnchor)?.takeIf { name ->
            boolCtxStrMethods[name]?.scan?.callsMethod(
                owner = "Landroid/content/res/Resources;",
                name = "getStringArray"
            ) == true
        }
        val isInBlackList = blackListFromCaller ?: boolCtxStrMethods.values.firstOrNull {
            it.scan.callsMethod(owner = "Landroid/content/res/Resources;", name = "getStringArray") &&
                !it.scan.hasString(PKG_BBK_LOCAL)
        }?.name

        // 5. isInWhiteList: called by getPackagesForUid ("getPackagesForUid name = ")
        val pkgForUidAnchor = staticMethods.firstOrNull { it.scan.hasString("getPackagesForUid name = ") }
        val isInWhiteList = findCalleeBoolCtxStr(pkgForUidAnchor)?.takeIf { name ->
            name != isInWhiteListResident && name != isInBlackList
        } ?: boolCtxStrMethods.values.firstOrNull { m ->
            m.name != isInWhiteListResident &&
                m.name != isInBlackList &&
                m.scan.callsMethod(owner = "Ljava/lang/String;", name = "startsWith") &&
                (m.scan.events.any {
                    it is MiniDexReader.CodeEvent.FieldOp &&
                        it.ref.owner == mainApp.descriptor &&
                        it.ref.name == mainApp.whiteListField
                } || (musicListUtils.unifiedWhiteList != null &&
                    m.scan.callsMethod(
                        owner = musicListUtils.descriptor,
                        name = musicListUtils.unifiedWhiteList,
                        descriptor = DESC_NOARG_LIST
                    )))
        }?.name

        // 6. isCooperationMusic: called by setPlayControlPkg (void method containing "music_widget_mix_play_control_pkg_key")
        val setPlayControlAnchor = staticMethods.firstOrNull {
            it.descriptor == "(Landroid/content/Context;Ljava/lang/String;)V" &&
                it.scan.hasString("music_widget_mix_play_control_pkg_key")
        }
        val isCooperationMusic = findCalleeBoolCtxStr(setPlayControlAnchor)?.takeIf { name ->
            boolCtxStrMethods[name]?.scan?.hasString(PKG_BBK_LOCAL) == true
        } ?: boolCtxStrMethods.values.firstOrNull { m ->
            m.scan.hasString(PKG_BBK_LOCAL) &&
                !referencesLockWhiteList(m.scan, ownerDesc, listCtxMethods)
        }?.name

        // 7. isInLockWhiteList & lockCoopPkgList (optional: present on V5, removed on V17+)
        val lockCoopPkgList = listCtxMethods.values.firstOrNull { m ->
            m.scan.hasString("lock_music_app_white_list")
        }?.name

        val isInLockWhiteList = boolCtxStrMethods.values.firstOrNull { m ->
            m.name != isCooperationMusic &&
                m.scan.hasString(PKG_BBK_LOCAL) &&
                referencesLockWhiteList(m.scan, ownerDesc, listCtxMethods)
        }?.name

        if (isInWhiteList == null ||
            isInWhiteListResident == null ||
            isCooperationMusic == null ||
            checkAppVersion == null ||
            isPackageActive == null ||
            isInBlackList == null
        ) {
            return null
        }

        // Cross-check whitelistMgr wasn't accidentally confused with AppUtils or blacklist.
        if (isInWhiteList == isInBlackList || isInWhiteListResident == isInBlackList) {
            return null
        }
        // Touch whitelistMgr to keep parameter intentionally validated
        if (whitelistMgr.islandMethod.isEmpty()) return null

        return AppUtilsResolution(
            descriptor = ownerDesc,
            className = MiniDexReader.descriptorToClassName(ownerDesc),
            isInWhiteList = isInWhiteList,
            isInWhiteListResident = isInWhiteListResident,
            isCooperationMusic = isCooperationMusic,
            isInLockWhiteList = isInLockWhiteList,
            lockCoopPkgList = lockCoopPkgList,
            checkAppVersion = checkAppVersion,
            isPackageActive = isPackageActive,
            isInBlackList = isInBlackList
        )
    }

    /**
     * Checks up to 2 call hops within AppUtils to see if a method pulls "lock_music_app_white_list".
     */
    private fun referencesLockWhiteList(
        scan: MiniDexReader.MethodScan,
        ownerDesc: String,
        listCtxMethods: Map<String, AppUtilsMethodInfo>
    ): Boolean {
        if (scan.hasString("lock_music_app_white_list")) return true
        val visited = HashSet<String>()
        val queue = ArrayDeque<MiniDexReader.MethodScan>()
        queue.add(scan)
        var depth = 0
        while (queue.isNotEmpty() && depth < 3) {
            val size = queue.size
            repeat(size) {
                val cur = queue.removeFirst()
                for (ev in cur.events) {
                    if (ev is MiniDexReader.CodeEvent.MethodCall &&
                        ev.ref.owner == ownerDesc &&
                        ev.ref.descriptor == "(Landroid/content/Context;)Ljava/util/List;" &&
                        visited.add(ev.ref.name)
                    ) {
                        val nextScan = listCtxMethods[ev.ref.name]?.scan ?: continue
                        if (nextScan.hasString("lock_music_app_white_list")) return true
                        queue.add(nextScan)
                    }
                }
            }
            depth++
        }
        return false
    }

    // -------------------------------------------------------------------------
    // DEX lookup helpers
    // -------------------------------------------------------------------------

    private fun findClassWithReader(
        readers: List<MiniDexReader>,
        descriptor: String
    ): Pair<MiniDexReader, MiniDexReader.ClassDef>? {
        for (reader in readers) {
            val def = reader.findClass(descriptor)
            if (def != null) return reader to def
        }
        return null
    }

    private fun findClassByStrings(
        readers: List<MiniDexReader>,
        packagePrefix: String,
        requiredStrings: List<String>
    ): Pair<MiniDexReader, MiniDexReader.ClassDef>? {
        for (reader in readers) {
            reader.forEachClass { classDef ->
                if (classDef.classDataOff == 0) return@forEachClass
                if (!classDef.descriptor.startsWith(packagePrefix)) return@forEachClass
                val classData = reader.parseClassData(classDef) ?: return@forEachClass
                val found = HashSet<String>(requiredStrings.size)
                for (m in classData.allMethods()) {
                    if (m.codeOff == 0) continue
                    val scan = reader.scanMethodCode(m.codeOff)
                    for (req in requiredStrings) {
                        if (req in scan.strings) found.add(req)
                    }
                    if (found.size == requiredStrings.size) {
                        return reader to classDef
                    }
                }
            }
        }
        return null
    }

    // -------------------------------------------------------------------------
    // Persistent per-version cache (zero external deps, pure key=value text)
    // -------------------------------------------------------------------------

    internal fun readCache(
        cacheFile: File,
        fingerprint: String,
        startNs: Long = System.nanoTime()
    ): ResolvedHostSymbols? {
        return runCatching {
            if (cacheFile.length() !in 1L..65536L) return null
            val map = HashMap<String, String>()
            cacheFile.forEachLine(Charsets.UTF_8) { line ->
                val idx = line.indexOf('=')
                require(idx > 0)
                require(map.put(line.substring(0, idx), line.substring(idx + 1)) == null)
            }
            if (map["fingerprint"] != fingerprint) return null

            fun req(key: String): String = map[key]?.takeIf { it.isNotEmpty() }
                ?: error("missing cache key $key")

            // An absent key means a truncated record. Only an explicit empty value means optional.
            fun opt(key: String): String? = map.getValue(key).takeIf { it.isNotEmpty() }

            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            ResolvedHostSymbols(
                source = "cache",
                resolveMs = elapsedMs,
                mainAppClass = req("mainAppClass"),
                mainAppGetInstance = req("mainAppGetInstance"),
                mainAppInitWhiteList = req("mainAppInitWhiteList"),
                mainAppWhiteListField = req("mainAppWhiteListField"),
                mainAppCooperateWhiteListField = req("mainAppCooperateWhiteListField"),
                mainAppLockWhiteListField = req("mainAppLockWhiteListField"),
                whitelistMgrClass = req("whitelistMgrClass"),
                whitelistMgrGetInstance = req("whitelistMgrGetInstance"),
                whitelistMgrIslandMethod = req("whitelistMgrIslandMethod"),
                whitelistMgrGeneralMethod = req("whitelistMgrGeneralMethod"),
                whitelistMgrCooperateMethod = req("whitelistMgrCooperateMethod"),
                appUtilsClass = req("appUtilsClass"),
                appUtilsIsInWhiteList = req("appUtilsIsInWhiteList"),
                appUtilsIsInWhiteListResident = req("appUtilsIsInWhiteListResident"),
                appUtilsIsCooperationMusic = req("appUtilsIsCooperationMusic"),
                appUtilsIsInLockWhiteList = opt("appUtilsIsInLockWhiteList"),
                appUtilsLockCoopPkgList = opt("appUtilsLockCoopPkgList"),
                appUtilsCheckAppVersion = req("appUtilsCheckAppVersion"),
                appUtilsIsPackageActive = req("appUtilsIsPackageActive"),
                appUtilsIsInBlackList = req("appUtilsIsInBlackList"),
                musicListUtilsClass = req("musicListUtilsClass"),
                musicListUtilsRemoveBlackList = req("musicListUtilsRemoveBlackList"),
                musicListUtilsUnifiedWhiteList = opt("musicListUtilsUnifiedWhiteList")
            )
        }.getOrNull()
    }

    internal fun writeCache(
        cacheFile: File,
        fingerprint: String,
        symbols: ResolvedHostSymbols
    ) {
        require(symbols.source == "dex")
        cacheFile.parentFile?.mkdirs()
        val content = buildString {
            appendLine("mainAppClass=${symbols.mainAppClass}")
            appendLine("mainAppGetInstance=${symbols.mainAppGetInstance}")
            appendLine("mainAppInitWhiteList=${symbols.mainAppInitWhiteList}")
            appendLine("mainAppWhiteListField=${symbols.mainAppWhiteListField}")
            appendLine("mainAppCooperateWhiteListField=${symbols.mainAppCooperateWhiteListField}")
            appendLine("mainAppLockWhiteListField=${symbols.mainAppLockWhiteListField}")
            appendLine("whitelistMgrClass=${symbols.whitelistMgrClass}")
            appendLine("whitelistMgrGetInstance=${symbols.whitelistMgrGetInstance}")
            appendLine("whitelistMgrIslandMethod=${symbols.whitelistMgrIslandMethod}")
            appendLine("whitelistMgrGeneralMethod=${symbols.whitelistMgrGeneralMethod}")
            appendLine("whitelistMgrCooperateMethod=${symbols.whitelistMgrCooperateMethod}")
            appendLine("appUtilsClass=${symbols.appUtilsClass}")
            appendLine("appUtilsIsInWhiteList=${symbols.appUtilsIsInWhiteList}")
            appendLine("appUtilsIsInWhiteListResident=${symbols.appUtilsIsInWhiteListResident}")
            appendLine("appUtilsIsCooperationMusic=${symbols.appUtilsIsCooperationMusic}")
            appendLine("appUtilsIsInLockWhiteList=${symbols.appUtilsIsInLockWhiteList.orEmpty()}")
            appendLine("appUtilsLockCoopPkgList=${symbols.appUtilsLockCoopPkgList.orEmpty()}")
            appendLine("appUtilsCheckAppVersion=${symbols.appUtilsCheckAppVersion}")
            appendLine("appUtilsIsPackageActive=${symbols.appUtilsIsPackageActive}")
            appendLine("appUtilsIsInBlackList=${symbols.appUtilsIsInBlackList}")
            appendLine("musicListUtilsClass=${symbols.musicListUtilsClass}")
            appendLine("musicListUtilsRemoveBlackList=${symbols.musicListUtilsRemoveBlackList}")
            appendLine("musicListUtilsUnifiedWhiteList=${symbols.musicListUtilsUnifiedWhiteList.orEmpty()}")
            appendLine("fingerprint=$fingerprint")
        }
        // The host can run multiple processes. Never truncate a shared file in place.
        val tmp = File.createTempFile(cacheFile.name, ".tmp", cacheFile.parentFile)
        try {
            tmp.writeText(content, Charsets.UTF_8)
            Files.move(tmp.toPath(), cacheFile.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    // -------------------------------------------------------------------------
    // Last-resort static fallback (unreadable DEX or missing semantic anchors)
    // -------------------------------------------------------------------------

    private fun fallbackByClassProbe(
        classLoader: ClassLoader,
        startNs: Long
    ): ResolvedHostSymbols {
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
        val isV17 = runCatching { classLoader.loadClass("x7.v0") }.isSuccess
        return if (isV17) {
            ResolvedHostSymbols(
                source = "fallback",
                resolveMs = elapsedMs,
                mainAppClass = "com.vivo.musicwidgetmix.MainApplication",
                mainAppGetInstance = "g0",
                mainAppInitWhiteList = "z0",
                mainAppWhiteListField = "F0",
                mainAppCooperateWhiteListField = "G0",
                mainAppLockWhiteListField = "I0",
                whitelistMgrClass = "x7.v0",
                whitelistMgrGetInstance = "c",
                whitelistMgrIslandMethod = "d",
                whitelistMgrGeneralMethod = "e",
                whitelistMgrCooperateMethod = "b",
                appUtilsClass = "com.vivo.musicwidgetmix.utils.d",
                appUtilsIsInWhiteList = "d0",
                appUtilsIsInWhiteListResident = "e0",
                appUtilsIsCooperationMusic = "Z",
                appUtilsIsInLockWhiteList = null,
                appUtilsLockCoopPkgList = null,
                appUtilsCheckAppVersion = "e",
                appUtilsIsPackageActive = "j0",
                appUtilsIsInBlackList = "b0",
                musicListUtilsClass = "com.vivo.musicwidgetmix.utils.MusicListUtils",
                musicListUtilsRemoveBlackList = "i",
                musicListUtilsUnifiedWhiteList = "s"
            )
        } else {
            ResolvedHostSymbols(
                source = "fallback",
                resolveMs = elapsedMs,
                mainAppClass = "com.vivo.musicwidgetmix.MainApplication",
                mainAppGetInstance = "W",
                mainAppInitWhiteList = "q0",
                mainAppWhiteListField = "g0",
                mainAppCooperateWhiteListField = "h0",
                mainAppLockWhiteListField = "j0",
                whitelistMgrClass = "t3.v",
                whitelistMgrGetInstance = "a",
                whitelistMgrIslandMethod = "c",
                whitelistMgrGeneralMethod = "d",
                whitelistMgrCooperateMethod = "b",
                appUtilsClass = "com.vivo.musicwidgetmix.utils.d",
                appUtilsIsInWhiteList = "P",
                appUtilsIsInWhiteListResident = "Q",
                appUtilsIsCooperationMusic = "M",
                appUtilsIsInLockWhiteList = "S",
                appUtilsLockCoopPkgList = "A",
                appUtilsCheckAppVersion = "d",
                appUtilsIsPackageActive = "T",
                appUtilsIsInBlackList = "O",
                musicListUtilsClass = "com.vivo.musicwidgetmix.utils.MusicListUtils",
                musicListUtilsRemoveBlackList = "g",
                musicListUtilsUnifiedWhiteList = null
            )
        }
    }
}
