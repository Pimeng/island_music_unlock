package io.github.pimeng.island.musicunlock.hook

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.media.session.MediaController
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Process
import android.provider.Settings
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import org.json.JSONArray
import java.io.File
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class HookEntry : XposedModule() {

    private data class ConfigSnapshot(
        val enabled: Boolean = true,
        val extraPkgs: Set<String> = emptySet(),
        val bypassRemoveBlacklist: Boolean = true,
        val syncSystemSettings: Boolean = true,
        val allowAllPlayers: Boolean = false,
        val enhanceMediaSession: Boolean = true
    )

    companion object {
        private const val STATE_RELOAD_COUNT = "reload_count"
        private const val STATE_LAST_RELOAD_TIME = "last_reload_time"
        private const val STATE_EVER_INJECTED = "ever_injected_pkgs"
        private const val STATE_HOST_APK_PATHS = "host_apk_paths"
        private const val STATE_HOST_CACHE_DIR = "host_cache_dir"
        private const val STATE_HOST_VERSION_CODE = "host_version_code"
        private const val STATE_HOST_VERSION_NAME = "host_version_name"

        private const val ID_WL_ISLAND = "WhitelistManager.getIslandList"
        private const val ID_WL_GENERAL = "WhitelistManager.getGeneralList"
        private const val ID_WL_COOPERATE = "WhitelistManager.getCooperateList"
        private const val ID_APP_IS_IN_WHITELIST = "AppUtils.isInWhiteList"
        private const val ID_APP_IS_IN_RESIDENT = "AppUtils.isInWhiteListResident"
        private const val ID_APP_IS_COOP = "AppUtils.isCooperationMusic"
        private const val ID_APP_IS_LOCK_WL = "AppUtils.isInLockWhiteList"
        private const val ID_APP_LOCK_COOP_LIST = "AppUtils.getLockCoopPkgList"
        private const val ID_APP_CHECK_VERSION = "AppUtils.checkAppVersion"
        private const val ID_APP_IS_ACTIVE = "AppUtils.isPackageActive"
        private const val ID_MLU_REMOVE_BLACKLIST = "MusicListUtils.getRemoveBlackList"
        private const val ID_MLU_UNIFIED_WHITELIST = "MusicListUtils.getUnifiedWhiteList"
        private const val ID_MAIN_INIT_WHITELIST = "MainApplication.initWhiteList"
        private const val ID_MAIN_ON_CREATE = "MainApplication.onCreate"

        private val NEVER_ALLOW_IN_GLOBAL = setOf(
            "android",
            "com.android.systemui",
            HookConstants.HOST_PKG,
            HookConstants.MODULE_PKG
        )
    }

    @Volatile
    private var resolvedSymbols: ResolvedHostSymbols? = null

    @Volatile
    private var host = HostSnapshot()

    @Volatile
    private var config: ConfigSnapshot = ConfigSnapshot()

    private val injectedLock = Any()
    private val everInjectedPkgs: MutableSet<String> = LinkedHashSet()

    @Volatile
    private var remotePrefs: SharedPreferences? = null

    @Volatile
    private var appRef: WeakReference<Application>? = null

    @Volatile
    private var mainAppClass: Class<*>? = null

    @Volatile
    private var whitelistMgrClass: Class<*>? = null

    @Volatile
    private var appUtilsClass: Class<*>? = null

    @Volatile
    private var appUtilsIsBlackListMethod: Method? = null

    @Volatile
    private var musicListUtilsClass: Class<*>? = null

    private val mediaBridge = MediaSessionFeatureBridge(
        logInfo = { msg -> logInfo(msg) },
        logWarn = { msg, tr -> logWarn(msg, tr) }
    )

    private val hooksInstalled = AtomicInteger(0)
    private val hooksTotal = AtomicInteger(0)
    private val failedHooks = CopyOnWriteArrayList<String>()
    private val reloadCount = AtomicInteger(0)
    private val lastReloadTime = AtomicLong(0L)

    @Volatile
    private var hotReloadReceiver: BroadcastReceiver? = null

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        readRemotePrefs(prefs)
        val app = resolveHostApp()
        if (app != null) {
            applyLiveSyncToHost(app)
            val count = reloadCount.incrementAndGet()
            lastReloadTime.set(System.currentTimeMillis())
            logInfo("RemotePreferences live update #$count applied: pkgs=${config.extraPkgs}")
            sendStatusAck(app)
        }
    }

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        if (param.isSystemServer) {
            if (apiVersion >= XposedInterface.API_102) {
                detach()
            }
            return
        }
        logInfo(
            "Module loaded in process=${param.processName} " +
                "(framework=$frameworkName $frameworkVersion, api=$apiVersion)"
        )
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (param.packageName != HookConstants.HOST_PKG) return

        val cl = param.classLoader
        captureHostAppInfo(param.applicationInfo, resolveHostApp())
        resolveHostClasses(cl)
        attachRemotePrefs()

        hooksInstalled.set(0)
        hooksTotal.set(0)
        failedHooks.clear()

        installHooks()

        val sym = resolvedSymbols
        logInfo(
            "Hooks installed: ${hooksInstalled.get()}/${hooksTotal.get()} failed=${failedHooks.size} " +
                "(symbols=${sym?.source ?: "none"} in ${sym?.resolveMs ?: -1}ms)"
        )
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        logInfo("Preparing for API 102 code hot reload...")
        try {
            remotePrefs?.unregisterOnSharedPreferenceChangeListener(prefsListener)
        } catch (_: Throwable) {
        }
        try {
            val app = appRef?.get()
            val receiver = hotReloadReceiver
            if (app != null && receiver != null) {
                app.unregisterReceiver(receiver)
            }
            hotReloadReceiver = null
        } catch (_: Throwable) {
        }

        mediaBridge.retire()
        val snapshot = host
        val state = Bundle().apply {
            putInt(STATE_RELOAD_COUNT, reloadCount.get())
            putLong(STATE_LAST_RELOAD_TIME, lastReloadTime.get())
            synchronized(injectedLock) {
                putStringArrayList(STATE_EVER_INJECTED, ArrayList(everInjectedPkgs))
            }
            putStringArrayList(STATE_HOST_APK_PATHS, ArrayList(snapshot.apkPaths))
            putString(STATE_HOST_CACHE_DIR, snapshot.cacheDir?.absolutePath)
            snapshot.version?.let {
                putLong(STATE_HOST_VERSION_CODE, it.code)
                putString(STATE_HOST_VERSION_NAME, it.name)
            }
        }
        param.setSavedInstanceState(state)
        return true
    }

    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        logInfo("Code hot reloaded in process=${param.processName}, replacing ${param.oldHookHandles.size} hooks")
        val saved = param.savedInstanceState as? Bundle
        if (saved != null) {
            reloadCount.set(saved.getInt(STATE_RELOAD_COUNT, 0))
            lastReloadTime.set(saved.getLong(STATE_LAST_RELOAD_TIME, 0L))
            val prevInjected = saved.getStringArrayList(STATE_EVER_INJECTED)
            if (prevInjected != null) {
                synchronized(injectedLock) {
                    everInjectedPkgs.addAll(prevInjected)
                }
            }
            // v1.4.0 has paths/cache directory only. A missing code must not become version 0.
            host = HostSnapshot(
                saved.getStringArrayList(STATE_HOST_APK_PATHS).orEmpty().toList(),
                saved.getString(STATE_HOST_CACHE_DIR)?.takeIf { it.isNotBlank() }?.let(::File),
                if (saved.containsKey(STATE_HOST_VERSION_CODE)) HostVersion(
                    saved.getLong(STATE_HOST_VERSION_CODE), saved.getString(STATE_HOST_VERSION_NAME).orEmpty()
                ) else null
            )
        }

        // onPackageReady is not replayed. Prefer the running host, never the first arbitrary
        // handle (MediaController belongs to the boot class loader).
        val liveApp = resolveHostApp()
        captureHostAppInfo(liveApp?.applicationInfo, liveApp)
        val hostCl = liveApp?.classLoader ?: param.oldHookHandles.asSequence()
            .map { it.executable.declaringClass }
            .firstNotNullOfOrNull { if (it == MediaController::class.java) null else it.classLoader }
        if (hostCl != null) {
            resolveHostClasses(hostCl)
        } else if (param.oldHookHandles.isEmpty()) {
            logWarn("No host application or hook handles on reload")
            return
        }

        attachRemotePrefs()

        hooksInstalled.set(0)
        hooksTotal.set(0)
        failedHooks.clear()

        val old = HotReloadHooks(param.oldHookHandles, ::logWarn)
        try {
            installHooks(old)
        } finally {
            old.removeObsolete()
        }

        val app = resolveHostApp()
        if (app != null) {
            appRef = WeakReference(app)
            registerHotReloadReceiver(app)
            applyLiveSyncToHost(app)
            reloadCount.incrementAndGet()
            lastReloadTime.set(System.currentTimeMillis())
            sendStatusAck(app)
        }
        logInfo(
            "Code hot reload finished: ${hooksInstalled.get()}/${hooksTotal.get()} " +
                "(symbols=${resolvedSymbols?.source ?: "none"} in ${resolvedSymbols?.resolveMs ?: -1}ms)"
        )
    }

    private fun queryHostPackage(context: Context): PackageInfo {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(HookConstants.HOST_PKG, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(HookConstants.HOST_PKG, 0)
        }
    }

    private fun captureHostAppInfo(loaded: ApplicationInfo?, app: Application?) {
        val pkg = runCatching {
            // PackageReady normally precedes Application creation. A framework may restrict
            // ActivityThread access. In that case scan without persisting an unknown version.
            val context = app ?: run {
                val type = Class.forName("android.app.ActivityThread")
                val thread = type.getDeclaredMethod("currentActivityThread").invoke(null)
                type.getDeclaredMethod("getSystemContext").invoke(thread) as Context
            }
            queryHostPackage(context)
        }.onFailure { logWarn("Host package metadata unavailable", it) }.getOrNull()

        val installed = pkg?.applicationInfo
        val info = loaded ?: installed
        val dataDir = info?.dataDir?.takeIf { it.isNotBlank() }
            ?: info?.deviceProtectedDataDir?.takeIf { it.isNotBlank() }
        val version = pkg?.let { HostVersion(it.longVersionCode, it.versionName.orEmpty()) }
        // Never associate the installed version with an older APK still loaded in this process.
        val mismatch = loaded != null && installed != null &&
            (loaded.sourceDir != installed.sourceDir || loaded.uid != installed.uid)
        val snapshot = host.refresh(
            info?.sourceDir, info?.splitSourceDirs, dataDir?.let { File(it, "cache") }, version
        )
        host = if (mismatch) snapshot.copy(version = null) else snapshot
    }

    private fun resolveHostClasses(cl: ClassLoader) {
        val sym = HostSymbolResolver.resolveForHost(
            host = host,
            classLoader = cl,
            logInfo = { msg -> logInfo(msg) },
            logWarn = { msg, tr -> logWarn(msg, tr) }
        )
        resolvedSymbols = sym
        whitelistMgrClass = runCatching { Class.forName(sym.whitelistMgrClass, false, cl) }.getOrNull()
        appUtilsClass = runCatching { Class.forName(sym.appUtilsClass, false, cl) }.getOrNull()
        mainAppClass = runCatching { Class.forName(sym.mainAppClass, false, cl) }.getOrNull()
        musicListUtilsClass = runCatching { Class.forName(sym.musicListUtilsClass, false, cl) }.getOrNull()
        appUtilsIsBlackListMethod = runCatching {
            appUtilsClass?.getDeclaredMethod(
                sym.appUtilsIsInBlackList,
                Context::class.java,
                String::class.java
            )?.apply {
                isAccessible = true
            }
        }.getOrNull()
        mediaBridge.resolveClasses(cl)
    }

    private fun installHooks(old: HotReloadHooks? = null) {
        fun install(id: String, findMethod: () -> Method?) {
            hooksTotal.incrementAndGet()
            try {
                val method = findMethod() ?: throw NoSuchMethodException("Method missing for $id")
                val hooker = createHookerForId(id) ?: error("No hooker for $id")
                fun register() {
                    val builder = hook(method).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    if (apiVersion >= XposedInterface.API_102) builder.setId(id)
                    builder.intercept(hooker)
                }
                if (old == null) register() else old.install(id, method, hooker, ::register)
                hooksInstalled.incrementAndGet()
            } catch (t: Throwable) {
                failedHooks.add(id)
                logWarn("Hook $id failed", t)
            }
        }

        fun installIfNeeded(
            id: String,
            clazz: Class<*>?,
            methodName: String,
            vararg paramTypes: Class<*>
        ) {
            install(id) { clazz?.getDeclaredMethod(methodName, *paramTypes) }
        }

        val sym = resolvedSymbols
        if (sym != null) {
            // 1. WhitelistManager: island, general, cooperate list getters
            installIfNeeded(ID_WL_ISLAND, whitelistMgrClass, sym.whitelistMgrIslandMethod)
            installIfNeeded(ID_WL_GENERAL, whitelistMgrClass, sym.whitelistMgrGeneralMethod)
            installIfNeeded(ID_WL_COOPERATE, whitelistMgrClass, sym.whitelistMgrCooperateMethod)

            // 2. AppUtils: whitelist / resident / cooperate / [lock] / checkVersion / isPackageActive
            installIfNeeded(ID_APP_IS_IN_WHITELIST, appUtilsClass, sym.appUtilsIsInWhiteList, Context::class.java, String::class.java)
            installIfNeeded(ID_APP_IS_IN_RESIDENT, appUtilsClass, sym.appUtilsIsInWhiteListResident, Context::class.java, String::class.java)
            installIfNeeded(ID_APP_IS_COOP, appUtilsClass, sym.appUtilsIsCooperationMusic, Context::class.java, String::class.java)
            sym.appUtilsIsInLockWhiteList?.let { lockMethod ->
                installIfNeeded(ID_APP_IS_LOCK_WL, appUtilsClass, lockMethod, Context::class.java, String::class.java)
            }
            installIfNeeded(ID_APP_CHECK_VERSION, appUtilsClass, sym.appUtilsCheckAppVersion, Context::class.java, String::class.java)
            installIfNeeded(ID_APP_IS_ACTIVE, appUtilsClass, sym.appUtilsIsPackageActive, Context::class.java, String::class.java)
            sym.appUtilsLockCoopPkgList?.let { lockListMethod ->
                installIfNeeded(ID_APP_LOCK_COOP_LIST, appUtilsClass, lockListMethod, Context::class.java)
            }

            // 3. MusicListUtils: cloud/local blacklist & [optional unified whitelist]
            installIfNeeded(ID_MLU_REMOVE_BLACKLIST, musicListUtilsClass, sym.musicListUtilsRemoveBlackList)
            sym.musicListUtilsUnifiedWhiteList?.let { unifiedWlMethod ->
                installIfNeeded(ID_MLU_UNIFIED_WHITELIST, musicListUtilsClass, unifiedWlMethod)
            }

            // 4. MainApplication: initWhiteList & onCreate
            installIfNeeded(ID_MAIN_INIT_WHITELIST, mainAppClass, sym.mainAppInitWhiteList)
            installIfNeeded(ID_MAIN_ON_CREATE, mainAppClass, "onCreate")
        }

        // 5. Obfuscation-proof MediaSession feature bridge (MusicWidgetMixService + AIDL Stub + Android SDK)
        val svcCls = mediaBridge.serviceClass
        installIfNeeded("MusicWidgetMixService.onCreate", svcCls, "onCreate")
        installIfNeeded("MusicWidgetMixService.onDestroy", svcCls, "onDestroy")
        install("MusicWidgetMixService.Stub.execute") { mediaBridge.stubExecuteMethod }
        install("MusicWidgetMixService.refreshWidgetState") { mediaBridge.refreshWidgetStateMethod }
        installIfNeeded(
            "MediaController.registerCallback",
            MediaController::class.java,
            "registerCallback",
            MediaController.Callback::class.java
        )
        installIfNeeded(
            "MediaController.registerCallbackWithHandler",
            MediaController::class.java,
            "registerCallback",
            MediaController.Callback::class.java,
            Handler::class.java
        )
    }

    private fun resolveHostApp(): Application? {
        appRef?.get()?.let { return it }
        val fromMainApp = runCatching {
            val getterName = resolvedSymbols?.mainAppGetInstance ?: return@runCatching null
            val m = mainAppClass?.getDeclaredMethod(getterName)?.apply { isAccessible = true }
            m?.invoke(null) as? Application
        }.getOrNull()
        if (fromMainApp != null) {
            appRef = WeakReference(fromMainApp)
            return fromMainApp
        }
        return runCatching {
            val at = Class.forName("android.app.ActivityThread")
            val app = at.getDeclaredMethod("currentApplication").invoke(null) as? Application
            app?.takeIf { it.packageName == HookConstants.HOST_PKG }
        }.getOrNull()?.also { appRef = WeakReference(it) }
    }

    private fun createHookerForId(id: String): XposedInterface.Hooker? = when (id) {
        ID_WL_ISLAND, ID_WL_GENERAL, ID_MLU_UNIFIED_WHITELIST -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            syncMutableList(result)
            val cfg = config
            if (cfg.enabled && cfg.allowAllPlayers && result is List<*>) {
                @Suppress("UNCHECKED_CAST")
                AllowAllStringList(result as List<String>)
            } else {
                result
            }
        }

        ID_WL_COOPERATE, ID_APP_LOCK_COOP_LIST -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            syncMutableList(result)
            result
        }

        ID_APP_IS_IN_WHITELIST,
        ID_APP_IS_IN_RESIDENT,
        ID_APP_IS_COOP,
        ID_APP_IS_LOCK_WL,
        ID_APP_CHECK_VERSION -> XposedInterface.Hooker { chain ->
            val ctx = chain.getArg(0) as? Context
            val pkg = chain.getArg(1) as? String
            if (isPackageAllowed(ctx, pkg)) {
                java.lang.Boolean.TRUE
            } else {
                chain.proceed()
            }
        }

        ID_MLU_REMOVE_BLACKLIST -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            val cfg = config
            if (cfg.enabled && cfg.bypassRemoveBlacklist && result is List<*>) {
                val filtered = ArrayList<Any?>()
                synchronized(result) {
                    if (!cfg.allowAllPlayers) {
                        for (item in result) {
                            if (item !is String || !cfg.extraPkgs.contains(item)) {
                                filtered.add(item)
                            }
                        }
                    }
                }
                filtered
            } else {
                result
            }
        }

        ID_MAIN_INIT_WHITELIST -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            syncMainAppStaticLists()
            val app = (chain.thisObject as? Application) ?: resolveHostApp()
            if (app != null && config.syncSystemSettings) {
                syncSystemSettings(app)
            }
            result
        }

        ID_MAIN_ON_CREATE -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            val app = chain.thisObject as? Application
            if (app != null) {
                appRef = WeakReference(app)
                remotePrefs?.let { readRemotePrefs(it) }
                registerHotReloadReceiver(app)
                applyLiveSyncToHost(app)
            }
            result
        }

        ID_APP_IS_ACTIVE -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            if (result == java.lang.Boolean.TRUE) {
                result
            } else {
                val ctx = chain.getArg(0) as? Context
                val pkg = chain.getArg(1) as? String
                if (ctx != null && !pkg.isNullOrBlank() && config.enabled && isPackageAliveByPkgList(ctx, pkg)) {
                    java.lang.Boolean.TRUE
                } else {
                    result
                }
            }
        }

        "MusicWidgetMixService.onCreate" -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            (chain.thisObject as? Service)?.let { mediaBridge.onServiceCreate(it) }
            result
        }

        "MusicWidgetMixService.onDestroy" -> XposedInterface.Hooker { chain ->
            (chain.thisObject as? Service)?.let { mediaBridge.onServiceDestroy(it) }
            chain.proceed()
        }

        "MusicWidgetMixService.Stub.execute" -> XposedInterface.Hooker { chain ->
            val stub = chain.thisObject
            val cmd = chain.getArg(0) as? String
            val args = chain.getArg(1) as? Bundle
            if (stub != null) {
                mediaBridge.handleStubExecute(
                    stub = stub,
                    cmd = cmd,
                    args = args,
                    shouldEnhance = { pkg -> shouldEnhancePackage(pkg) },
                    proceed = { chain.proceed() }
                )
            } else {
                chain.proceed()
            }
        }

        "MusicWidgetMixService.refreshWidgetState" -> XposedInterface.Hooker { chain ->
            val svc = chain.thisObject as? Service
            val event = chain.getArg(0) as? String
            val bundle = chain.getArg(1) as? Bundle
            if (svc != null) {
                mediaBridge.beforeRefreshWidgetState(svc, event, bundle) { pkg ->
                    shouldEnhancePackage(pkg)
                }
            }
            chain.proceed()
        }

        "MediaController.registerCallback", "MediaController.registerCallbackWithHandler" -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            val mc = chain.thisObject as? MediaController
            val cb = chain.getArg(0)
            if (mc != null && !mediaBridge.isOwnCallback(cb)) {
                mediaBridge.onHostRegisterMediaCallback(mc) { pkg ->
                    shouldEnhancePackage(pkg)
                }
            }
            result
        }

        else -> null
    }

    private fun attachRemotePrefs() {
        try {
            val prefs = getRemotePreferences(HookConstants.PREFS_NAME)
            remotePrefs = prefs
            readRemotePrefs(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        } catch (t: Throwable) {
            logWarn("getRemotePreferences failed, falling back to broadcast sync only", t)
        }
    }

    private fun readRemotePrefs(prefs: SharedPreferences) {
        try {
            val enabled = prefs.getBoolean(HookConstants.KEY_ENABLED, true)
            val savedPkgs = prefs.getStringSet(HookConstants.KEY_EXTRA_PKGS, null)
            val pkgs = if (savedPkgs != null) {
                Collections.unmodifiableSet(LinkedHashSet(savedPkgs.filter { it.isNotBlank() }))
            } else {
                emptySet()
            }
            val bypassBlacklist = prefs.getBoolean(HookConstants.KEY_BYPASS_REMOVE_BLACKLIST, true)
            val syncSettings = prefs.getBoolean(HookConstants.KEY_SYNC_SYSTEM_SETTINGS, true)
            val allowAll = prefs.getBoolean(HookConstants.KEY_ALLOW_ALL_PLAYERS, false)
            val enhanceMedia = prefs.getBoolean(HookConstants.KEY_ENHANCE_MEDIA_SESSION, true)

            updateConfigSnapshot(
                ConfigSnapshot(
                    enabled = enabled,
                    extraPkgs = pkgs,
                    bypassRemoveBlacklist = bypassBlacklist,
                    syncSystemSettings = syncSettings,
                    allowAllPlayers = allowAll,
                    enhanceMediaSession = enhanceMedia
                )
            )
            logInfo("Loaded RemotePreferences: enabled=$enabled pkgs=${pkgs.size} allowAll=$allowAll enhanceMedia=$enhanceMedia")
        } catch (t: Throwable) {
            logWarn("readRemotePrefs error", t)
        }
    }

    private fun updateConfigSnapshot(newCfg: ConfigSnapshot) {
        synchronized(injectedLock) {
            if (newCfg.enabled) {
                everInjectedPkgs.addAll(newCfg.extraPkgs)
            }
            config = newCfg
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerHotReloadReceiver(app: Application) {
        if (hotReloadReceiver != null) return
        synchronized(this) {
            if (hotReloadReceiver != null) return
            val filter = IntentFilter().apply {
                addAction(HookConstants.ACTION_HOT_RELOAD)
                addAction(HookConstants.ACTION_PING_STATUS)
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent?) {
                    when (intent?.action) {
                        HookConstants.ACTION_HOT_RELOAD -> handleHotReloadBroadcast(app, intent)
                        HookConstants.ACTION_PING_STATUS -> sendStatusAck(app)
                    }
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    app.registerReceiver(receiver, filter)
                }
                hotReloadReceiver = receiver
                logInfo("Hot-reload BroadcastReceiver registered in ${app.packageName}")
            } catch (t: Throwable) {
                logWarn("Failed to register hot-reload receiver", t)
            }
        }
    }

    private fun handleHotReloadBroadcast(app: Application, intent: Intent) {
        try {
            val enabled = intent.getBooleanExtra(HookConstants.KEY_ENABLED, config.enabled)
            val incomingList = intent.getStringArrayListExtra(HookConstants.KEY_EXTRA_PKGS)
            val newPkgs = if (incomingList != null) {
                Collections.unmodifiableSet(LinkedHashSet(incomingList.filter { it.isNotBlank() }))
            } else {
                config.extraPkgs
            }
            val bypassBlacklist = intent.getBooleanExtra(
                HookConstants.KEY_BYPASS_REMOVE_BLACKLIST,
                config.bypassRemoveBlacklist
            )
            val syncSettings = intent.getBooleanExtra(
                HookConstants.KEY_SYNC_SYSTEM_SETTINGS,
                config.syncSystemSettings
            )
            val allowAll = intent.getBooleanExtra(
                HookConstants.KEY_ALLOW_ALL_PLAYERS,
                config.allowAllPlayers
            )
            val enhanceMedia = intent.getBooleanExtra(
                HookConstants.KEY_ENHANCE_MEDIA_SESSION,
                config.enhanceMediaSession
            )

            updateConfigSnapshot(
                ConfigSnapshot(
                    enabled = enabled,
                    extraPkgs = newPkgs,
                    bypassRemoveBlacklist = bypassBlacklist,
                    syncSystemSettings = syncSettings,
                    allowAllPlayers = allowAll,
                    enhanceMediaSession = enhanceMedia
                )
            )

            applyLiveSyncToHost(app)

            val count = reloadCount.incrementAndGet()
            lastReloadTime.set(System.currentTimeMillis())
            logInfo("Hot-reload #$count applied via broadcast: enabled=$enabled pkgs=$newPkgs allowAll=$allowAll enhanceMedia=$enhanceMedia")

            if (intent.getBooleanExtra(HookConstants.EXTRA_REQUEST_ACK, true)) {
                sendStatusAck(app)
            }
        } catch (t: Throwable) {
            logWarn("handleHotReloadBroadcast error", t)
        }
    }

    private fun applyLiveSyncToHost(app: Application) {
        val sym = resolvedSymbols
        // 1. Sync WhitelistManager singleton lists
        if (sym != null) {
            try {
                val cls = whitelistMgrClass
                if (cls != null) {
                    val getInstance = cls.getDeclaredMethod(sym.whitelistMgrGetInstance).apply { isAccessible = true }
                    val instance = getInstance.invoke(null)
                    if (instance != null) {
                        val listMethods = arrayOf(
                            sym.whitelistMgrCooperateMethod,
                            sym.whitelistMgrIslandMethod,
                            sym.whitelistMgrGeneralMethod
                        )
                        for (m in listMethods) {
                            val list = runCatching {
                                cls.getDeclaredMethod(m).apply { isAccessible = true }.invoke(instance)
                            }.getOrNull()
                            syncMutableList(list)
                        }
                    }
                }
            } catch (t: Throwable) {
                logWarn("sync WhitelistManager failed", t)
            }
        }

        // 2. Sync MainApplication static lists
        syncMainAppStaticLists()

        // 3. Sync Settings.System & Settings.Secure if enabled
        if (config.syncSystemSettings) {
            syncSystemSettings(app)
        }
    }

    private fun syncMainAppStaticLists() {
        val cls = mainAppClass ?: return
        val sym = resolvedSymbols ?: return
        val fieldNames = arrayOf(
            sym.mainAppWhiteListField,
            sym.mainAppCooperateWhiteListField,
            sym.mainAppLockWhiteListField
        )
        for (fieldName in fieldNames) {
            try {
                val field = cls.getDeclaredField(fieldName).apply { isAccessible = true }
                syncMutableList(field.get(null))
            } catch (_: Throwable) {
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun syncMutableList(obj: Any?) {
        if (obj !is MutableList<*>) return
        val list = obj as MutableList<String>
        val cfg = config
        val activeSet: Set<String> = if (cfg.enabled) cfg.extraPkgs else emptySet()
        val toRemove: Set<String> = synchronized(injectedLock) {
            everInjectedPkgs.filterTo(LinkedHashSet()) { it !in activeSet }
        }
        synchronized(list) {
            if (toRemove.isNotEmpty()) {
                list.removeAll(toRemove)
            }
            for (pkg in activeSet) {
                if (!list.contains(pkg)) {
                    list.add(pkg)
                }
            }
        }
    }

    private fun syncSystemSettings(app: Application) {
        val cfg = config
        val activeSet: Set<String> = if (cfg.enabled) cfg.extraPkgs else emptySet()
        val toRemove: Set<String> = synchronized(injectedLock) {
            everInjectedPkgs.filterTo(LinkedHashSet()) { it !in activeSet }
        }

        val installedActive = activeSet.filter { isPackageInstalled(app, it) }

        syncJsonArraySetting(
            app = app,
            isSecure = false,
            key = "musicwidget_list_pkg_type_key",
            defaultItems = listOf("com.android.bbkmusic.local"),
            toAdd = installedActive,
            toRemove = toRemove
        )
        syncJsonArraySettingIfPresent(
            app = app,
            isSecure = true,
            key = "resident_music_app_white_list",
            toAdd = activeSet,
            toRemove = toRemove
        )
        syncJsonArraySettingIfPresent(
            app = app,
            isSecure = true,
            key = "lock_music_app_white_list",
            toAdd = activeSet,
            toRemove = toRemove
        )
    }

    private fun syncJsonArraySetting(
        app: Application,
        isSecure: Boolean,
        key: String,
        defaultItems: List<String>,
        toAdd: Collection<String>,
        toRemove: Set<String>
    ) {
        try {
            val cr = app.contentResolver
            val raw = if (isSecure) {
                Settings.Secure.getString(cr, key)
            } else {
                Settings.System.getString(cr, key)
            }
            val items = LinkedHashSet<String>()
            if (raw.isNullOrBlank() || raw == "null") {
                items.addAll(defaultItems)
            } else {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i)
                    if (s.isNotBlank()) items.add(s)
                }
            }
            val before = items.toList()
            items.removeAll(toRemove)
            items.addAll(toAdd)
            if (items.toList() != before || raw.isNullOrBlank()) {
                val out = JSONArray()
                for (s in items) out.put(s)
                val json = out.toString()
                if (isSecure) {
                    Settings.Secure.putString(cr, key, json)
                } else {
                    Settings.System.putString(cr, key, json)
                }
            }
        } catch (t: Throwable) {
            logWarn("syncJsonArraySetting($key) failed", t)
        }
    }

    private fun syncJsonArraySettingIfPresent(
        app: Application,
        isSecure: Boolean,
        key: String,
        toAdd: Collection<String>,
        toRemove: Set<String>
    ) {
        try {
            val cr = app.contentResolver
            val raw = if (isSecure) {
                Settings.Secure.getString(cr, key)
            } else {
                Settings.System.getString(cr, key)
            }
            if (raw.isNullOrBlank() || raw == "null") return
            syncJsonArraySetting(app, isSecure, key, emptyList(), toAdd, toRemove)
        } catch (_: Throwable) {
        }
    }

    private fun isPackageInstalled(context: Context, pkg: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(pkg, 0)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun normalizePkg(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val colonIdx = raw.indexOf(':')
        return if (colonIdx > 0) raw.substring(0, colonIdx) else raw
    }

    private fun isPackageAllowed(context: Context?, rawPkg: String?): Boolean {
        val cfg = config
        if (!cfg.enabled) return false
        val pkg = normalizePkg(rawPkg) ?: return false

        if (cfg.extraPkgs.contains(pkg)) return true
        if (!cfg.allowAllPlayers) return false
        if (NEVER_ALLOW_IN_GLOBAL.contains(pkg)) return false

        if (context != null && isInNativeBlackList(context, pkg)) {
            return false
        }
        return true
    }

    private fun shouldEnhancePackage(rawPkg: String?): Boolean {
        val cfg = config
        if (!cfg.enabled || !cfg.enhanceMediaSession) return false
        val pkg = normalizePkg(rawPkg) ?: return false
        return isPackageAllowed(resolveHostApp(), pkg) ||
            pkg == HookConstants.MEILOX_PKG ||
            pkg.startsWith("${HookConstants.MEILOX_PKG}.")
    }

    private fun isPackageAliveByPkgList(context: Context, pkg: String): Boolean {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            val procs = am.runningAppProcesses ?: return false
            procs.any { info ->
                info.processName == pkg || (info.pkgList?.contains(pkg) == true)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun isInNativeBlackList(context: Context, pkg: String): Boolean {
        return try {
            val m = appUtilsIsBlackListMethod ?: return false
            (m.invoke(null, context, pkg) as? Boolean) == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun sendStatusAck(app: Application) {
        try {
            val version = host.version ?: runCatching {
                val pkg = queryHostPackage(app)
                HostVersion(pkg.longVersionCode, pkg.versionName.orEmpty())
            }.getOrNull()

            val cfg = config
            val ack = Intent(HookConstants.ACTION_STATUS_ACK).apply {
                setPackage(HookConstants.MODULE_PKG)
                putExtra(HookConstants.EXTRA_HOST_VERSION_NAME, version?.name ?: "unknown")
                putExtra(HookConstants.EXTRA_HOST_VERSION_CODE, version?.code ?: 0L)
                putExtra(HookConstants.EXTRA_HOST_PID, Process.myPid())
                putExtra(HookConstants.EXTRA_HOOKS_INSTALLED, hooksInstalled.get())
                putExtra(HookConstants.EXTRA_HOOKS_TOTAL, hooksTotal.get())
                putStringArrayListExtra(HookConstants.EXTRA_HOOKS_FAILED, ArrayList(failedHooks))
                putStringArrayListExtra(HookConstants.EXTRA_ACTIVE_PKGS, ArrayList(cfg.extraPkgs))
                putExtra(HookConstants.EXTRA_RELOAD_COUNT, reloadCount.get())
                putExtra(HookConstants.EXTRA_LAST_RELOAD_TIME, lastReloadTime.get())
                putExtra(HookConstants.KEY_ENABLED, cfg.enabled)
                putExtra(HookConstants.KEY_ALLOW_ALL_PLAYERS, cfg.allowAllPlayers)
                putExtra(HookConstants.EXTRA_FRAMEWORK_API, apiVersion)
                putExtra(HookConstants.EXTRA_FRAMEWORK_NAME, "$frameworkName $frameworkVersion")
            }
            app.sendBroadcast(ack)
        } catch (t: Throwable) {
            logWarn("sendStatusAck failed", t)
        }
    }

    private fun logInfo(msg: String) {
        log(Log.INFO, HookConstants.TAG, msg)
    }

    private fun logWarn(msg: String, tr: Throwable? = null) {
        if (tr != null) {
            log(Log.WARN, HookConstants.TAG, msg, tr)
        } else {
            log(Log.WARN, HookConstants.TAG, msg)
        }
    }

    private inner class AllowAllStringList(delegate: List<String>) : ArrayList<String>(delegate) {
        override fun contains(element: String): Boolean {
            if (super.contains(element)) return true
            return isPackageAllowed(resolveHostApp(), element)
        }
    }
}
