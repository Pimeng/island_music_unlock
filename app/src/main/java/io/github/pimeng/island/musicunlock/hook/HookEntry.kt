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

    private enum class HostProfile {
        V5,  // VivoMusicWidgetMix 5.2.0.3 ~ 5.2.0.6 (OriginOS 5)
        V17  // VivoMusicWidgetMix 17.0.10.2+ (OriginOS 6 / Android 16)
    }

    companion object {
        private const val CLASS_MAIN_APP = "com.vivo.musicwidgetmix.MainApplication"
        private const val CLASS_APP_UTILS = "com.vivo.musicwidgetmix.utils.d"
        private const val CLASS_MUSIC_LIST_UTILS = "com.vivo.musicwidgetmix.utils.MusicListUtils"
        private const val CLASS_WHITELIST_MGR_V5 = "t3.v"
        private const val CLASS_WHITELIST_MGR_V17 = "x7.v0"

        private const val STATE_RELOAD_COUNT = "reload_count"
        private const val STATE_LAST_RELOAD_TIME = "last_reload_time"
        private const val STATE_EVER_INJECTED = "ever_injected_pkgs"

        private val NEVER_ALLOW_IN_GLOBAL = setOf(
            "android",
            "com.android.systemui",
            HookConstants.HOST_PKG,
            HookConstants.MODULE_PKG
        )
    }

    @Volatile
    private var hostProfile: HostProfile = HostProfile.V5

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
        resolveHostClasses(cl)
        attachRemotePrefs()

        hooksInstalled.set(0)
        hooksTotal.set(0)
        failedHooks.clear()

        installMissingHooks(emptySet())

        logInfo("Hooks installed: ${hooksInstalled.get()}/${hooksTotal.get()} failed=${failedHooks.size}")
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

        val state = Bundle().apply {
            putInt(STATE_RELOAD_COUNT, reloadCount.get())
            putLong(STATE_LAST_RELOAD_TIME, lastReloadTime.get())
            synchronized(injectedLock) {
                putStringArrayList(STATE_EVER_INJECTED, ArrayList(everInjectedPkgs))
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
        }

        val hostCl = param.oldHookHandles
            .firstOrNull()
            ?.executable
            ?.declaringClass
            ?.classLoader
        if (hostCl != null) {
            resolveHostClasses(hostCl)
        }

        attachRemotePrefs()

        hooksInstalled.set(0)
        hooksTotal.set(0)
        failedHooks.clear()

        val replacedIds = HashSet<String>()
        for (handle in param.oldHookHandles) {
            val id = handle.id
            val hooker = id?.let { createHookerForId(it) }
            if (hooker != null) {
                hooksTotal.incrementAndGet()
                try {
                    handle.replaceHook(hooker)
                    hooksInstalled.incrementAndGet()
                    replacedIds.add(id)
                } catch (t: Throwable) {
                    failedHooks.add(id)
                    logWarn("replaceHook($id) failed", t)
                }
            } else {
                handle.unhook()
            }
        }

        // Install any newly introduced hooks that were not present in the previous module version
        installMissingHooks(replacedIds)

        val app = resolveHostApp()
        if (app != null) {
            appRef = WeakReference(app)
            registerHotReloadReceiver(app)
            applyLiveSyncToHost(app)
            reloadCount.incrementAndGet()
            lastReloadTime.set(System.currentTimeMillis())
            sendStatusAck(app)
        }
        logInfo("Code hot reload finished: ${hooksInstalled.get()}/${hooksTotal.get()}")
    }

    private fun resolveHostClasses(cl: ClassLoader) {
        val v17Mgr = runCatching { Class.forName(CLASS_WHITELIST_MGR_V17, false, cl) }.getOrNull()
        val v5Mgr = runCatching { Class.forName(CLASS_WHITELIST_MGR_V5, false, cl) }.getOrNull()
        hostProfile = if (v17Mgr != null) HostProfile.V17 else HostProfile.V5
        whitelistMgrClass = v17Mgr ?: v5Mgr
        appUtilsClass = runCatching { Class.forName(CLASS_APP_UTILS, false, cl) }.getOrNull()
        mainAppClass = runCatching { Class.forName(CLASS_MAIN_APP, false, cl) }.getOrNull()
        musicListUtilsClass = runCatching { Class.forName(CLASS_MUSIC_LIST_UTILS, false, cl) }.getOrNull()
        val blackListMethodName = if (hostProfile == HostProfile.V17) "b0" else "O"
        appUtilsIsBlackListMethod = runCatching {
            appUtilsClass?.getDeclaredMethod(blackListMethodName, Context::class.java, String::class.java)?.apply {
                isAccessible = true
            }
        }.getOrNull()
        logInfo("Resolved host profile=$hostProfile whitelistMgr=${whitelistMgrClass?.name}")
        mediaBridge.resolveClasses(cl)
    }

    private fun installMissingHooks(alreadyInstalledIds: Set<String>) {
        fun installIfNeeded(
            id: String,
            clazz: Class<*>?,
            methodName: String,
            vararg paramTypes: Class<*>
        ) {
            if (alreadyInstalledIds.contains(id)) return
            installMethodHook(id, clazz, methodName, *paramTypes) { createHookerForId(id) }
        }

        if (hostProfile == HostProfile.V17) {
            // OriginOS 6 / VivoMusicWidgetMix 17.0.10.2+
            // 1. x7.v0 (WhitelistManager): d (island), e (general), b (cooperate)
            for (methodName in arrayOf("d", "e", "b")) {
                installIfNeeded("x7.v0.$methodName", whitelistMgrClass, methodName)
            }

            // 2. AppUtils (com.vivo.musicwidgetmix.utils.d): d0 (isInWhiteList), e0 (resident), Z (cooperate), e (checkAppVersion), j0 (isPackageActive)
            for (methodName in arrayOf("d0", "e0", "Z", "e", "j0")) {
                installIfNeeded(
                    "AppUtils.$methodName",
                    appUtilsClass,
                    methodName,
                    Context::class.java,
                    String::class.java
                )
            }

            // 3. MusicListUtils: i() (cloud+local blacklist), s() (cloud+local whitelist)
            installIfNeeded("MusicListUtils.i", musicListUtilsClass, "i")
            installIfNeeded("MusicListUtils.s", musicListUtilsClass, "s")

            // 4. MainApplication: z0() (initWhiteList) & onCreate()
            installIfNeeded("MainApplication.z0", mainAppClass, "z0")
            installIfNeeded("MainApplication.onCreate", mainAppClass, "onCreate")
        } else {
            // OriginOS 5 / VivoMusicWidgetMix 5.2.0.3 ~ 5.2.0.6
            // 1. t3.v (WhitelistManager): c (island), d (general), b (cooperate)
            for (methodName in arrayOf("c", "d", "b")) {
                installIfNeeded("t3.v.$methodName", whitelistMgrClass, methodName)
            }

            // 2. AppUtils (com.vivo.musicwidgetmix.utils.d): P, Q, M, S, d, T
            for (methodName in arrayOf("P", "Q", "M", "S", "d", "T")) {
                installIfNeeded(
                    "AppUtils.$methodName",
                    appUtilsClass,
                    methodName,
                    Context::class.java,
                    String::class.java
                )
            }

            // 3. AppUtils.A(Context) (lock-screen whitelist getter)
            installIfNeeded("AppUtils.A", appUtilsClass, "A", Context::class.java)

            // 4. MusicListUtils.g() (NanoMusicPlayer_remove_app_lists_2.0.xml blacklist)
            installIfNeeded("MusicListUtils.g", musicListUtilsClass, "g")

            // 5. MainApplication.q0() (initWhiteList) & onCreate()
            installIfNeeded("MainApplication.q0", mainAppClass, "q0")
            installIfNeeded("MainApplication.onCreate", mainAppClass, "onCreate")
        }

        // 6. Obfuscation-proof MediaSession feature bridge (MusicWidgetMixService + AIDL Stub + Android SDK)
        val svcCls = mediaBridge.serviceClass
        installIfNeeded("MusicWidgetMixService.onCreate", svcCls, "onCreate")
        installIfNeeded("MusicWidgetMixService.onDestroy", svcCls, "onDestroy")
        if (!alreadyInstalledIds.contains("MusicWidgetMixService.Stub.execute")) {
            installResolvedMethodHook("MusicWidgetMixService.Stub.execute", mediaBridge.stubExecuteMethod) {
                createHookerForId("MusicWidgetMixService.Stub.execute")
            }
        }
        if (!alreadyInstalledIds.contains("MusicWidgetMixService.refreshWidgetState")) {
            installResolvedMethodHook("MusicWidgetMixService.refreshWidgetState", mediaBridge.refreshWidgetStateMethod) {
                createHookerForId("MusicWidgetMixService.refreshWidgetState")
            }
        }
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
            val getterName = if (hostProfile == HostProfile.V17) "g0" else "W"
            val m = mainAppClass?.getDeclaredMethod(getterName)?.apply { isAccessible = true }
            m?.invoke(null) as? Application
        }.getOrNull()
        if (fromMainApp != null) {
            appRef = WeakReference(fromMainApp)
            return fromMainApp
        }
        return runCatching {
            val at = Class.forName("android.app.ActivityThread")
            at.getDeclaredMethod("currentApplication").invoke(null) as? Application
        }.getOrNull()?.also { appRef = WeakReference(it) }
    }

    private fun installResolvedMethodHook(
        id: String,
        method: Method?,
        hookerFactory: () -> XposedInterface.Hooker?
    ) {
        hooksTotal.incrementAndGet()
        try {
            val targetMethod = method ?: throw NoSuchMethodException("Method missing for $id")
            val hooker = hookerFactory() ?: throw IllegalStateException("No hooker for $id")
            val builder = hook(targetMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            if (apiVersion >= XposedInterface.API_102) {
                builder.setId(id)
            }
            builder.intercept(hooker)
            hooksInstalled.incrementAndGet()
        } catch (t: Throwable) {
            failedHooks.add(id)
            logWarn("Hook $id failed", t)
        }
    }

    private fun installMethodHook(
        id: String,
        clazz: Class<*>?,
        methodName: String,
        vararg paramTypes: Class<*>,
        hookerFactory: () -> XposedInterface.Hooker?
    ) {
        hooksTotal.incrementAndGet()
        try {
            val targetClass = clazz ?: throw ClassNotFoundException("Class missing for $id")
            val method = targetClass.getDeclaredMethod(methodName, *paramTypes)
            val hooker = hookerFactory() ?: throw IllegalStateException("No hooker for $id")
            val builder = hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            if (apiVersion >= XposedInterface.API_102) {
                builder.setId(id)
            }
            builder.intercept(hooker)
            hooksInstalled.incrementAndGet()
        } catch (t: Throwable) {
            failedHooks.add(id)
            logWarn("Hook $id failed", t)
        }
    }

    private fun createHookerForId(id: String): XposedInterface.Hooker? = when (id) {
        "t3.v.c", "t3.v.d", "x7.v0.d", "x7.v0.e", "MusicListUtils.s" -> XposedInterface.Hooker { chain ->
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

        "t3.v.b", "x7.v0.b", "AppUtils.A" -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            syncMutableList(result)
            result
        }

        "AppUtils.P", "AppUtils.Q", "AppUtils.M", "AppUtils.S", "AppUtils.d",
        "AppUtils.d0", "AppUtils.e0", "AppUtils.Z", "AppUtils.e" -> XposedInterface.Hooker { chain ->
            val ctx = chain.getArg(0) as? Context
            val pkg = chain.getArg(1) as? String
            if (isPackageAllowed(ctx, pkg)) {
                java.lang.Boolean.TRUE
            } else {
                chain.proceed()
            }
        }

        "MusicListUtils.g", "MusicListUtils.i" -> XposedInterface.Hooker { chain ->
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

        "MainApplication.q0", "MainApplication.z0" -> XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            syncMainAppStaticLists()
            val app = (chain.thisObject as? Application) ?: resolveHostApp()
            if (app != null && config.syncSystemSettings) {
                syncSystemSettings(app)
            }
            result
        }

        "MainApplication.onCreate" -> XposedInterface.Hooker { chain ->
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

        "AppUtils.T", "AppUtils.j0" -> XposedInterface.Hooker { chain ->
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
        // 1. Sync WhitelistManager singleton lists (V5: t3.v.{b,c,d}; V17: x7.v0.{b,d,e})
        try {
            val cls = whitelistMgrClass
            if (cls != null) {
                val getterName = if (hostProfile == HostProfile.V17) "c" else "a"
                val listMethods = if (hostProfile == HostProfile.V17) arrayOf("b", "d", "e") else arrayOf("b", "c", "d")
                val getInstance = cls.getDeclaredMethod(getterName).apply { isAccessible = true }
                val instance = getInstance.invoke(null)
                if (instance != null) {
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

        // 2. Sync MainApplication static lists (V5: g0/h0/j0; V17: F0/G0/I0)
        syncMainAppStaticLists()

        // 3. Sync Settings.System & Settings.Secure if enabled
        if (config.syncSystemSettings) {
            syncSystemSettings(app)
        }
    }

    private fun syncMainAppStaticLists() {
        val cls = mainAppClass ?: return
        val fieldNames = if (hostProfile == HostProfile.V17) arrayOf("F0", "G0", "I0") else arrayOf("g0", "h0", "j0")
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
            val pkgInfo = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    app.packageManager.getPackageInfo(app.packageName, 0)
                }
            }.getOrNull()

            val cfg = config
            val ack = Intent(HookConstants.ACTION_STATUS_ACK).apply {
                setPackage(HookConstants.MODULE_PKG)
                putExtra(HookConstants.EXTRA_HOST_VERSION_NAME, pkgInfo?.versionName ?: "unknown")
                putExtra(HookConstants.EXTRA_HOST_VERSION_CODE, pkgInfo?.longVersionCode ?: 0L)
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
