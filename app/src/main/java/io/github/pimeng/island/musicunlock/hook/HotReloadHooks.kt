package io.github.pimeng.island.musicunlock.hook

import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method

/** API 102 replacement preserves the executable. An ID alone is not a method identity. */
internal class HotReloadHooks(
    handles: List<HookHandle>,
    private val warn: (String, Throwable) -> Unit
) {
    private val pending = handles.toMutableList()

    fun install(id: String, target: Method, hooker: Hooker, register: () -> Unit) {
        val previous = pending.firstOrNull { it.id == id && it.executable == target }
        if (previous == null) {
            register()
            return
        }
        try {
            previous.replaceHook(hooker)
        } catch (t: Throwable) {
            // setId + intercept on the same executable also replaces atomically on API 102.
            warn("replaceHook($id) failed, retrying registration", t)
            register()
        }
        pending.remove(previous)
    }

    fun removeObsolete() {
        // Includes changed targets, retired optional hooks and failed replacements.
        for (handle in pending) {
            try {
                handle.unhook()
            } catch (t: Throwable) {
                warn("Unhook failed for ${handle.id}", t)
            }
        }
        pending.clear()
    }
}
