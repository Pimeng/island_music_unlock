package io.github.pimeng.island.musicunlock.hook

import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedInterface.Hooker
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Method

class HotReloadHooksTest {
    private val target = String::class.java.getDeclaredMethod("length")
    private val changed = String::class.java.getDeclaredMethod("isEmpty")
    private val callback = Hooker { it.proceed() }

    private class Handle(
        private val key: String?,
        private val method: Method,
        private val fail: Boolean = false
    ) : HookHandle {
        var replacements = 0
        var removals = 0
        override fun getExecutable() = method
        override fun getId() = key
        override fun unhook() { removals++ }
        override fun replaceHook(hooker: Hooker): HookHandle {
            replacements++
            check(!fail)
            return Handle(key, method)
        }
    }

    @Test fun matchingIdAndExecutableUseAtomicReplacement() {
        val old = Handle("a", target)
        val hooks = HotReloadHooks(listOf(old)) { _, t -> throw t }
        hooks.install("a", String::class.java.getDeclaredMethod("length"), callback) {
            fail("should replace")
        }
        hooks.removeObsolete()
        assertEquals(1, old.replacements)
        assertEquals(0, old.removals)
    }

    @Test fun changedTargetsAndRemovedOptionalIdsAreRetired() {
        val handles = listOf(Handle("a", target), Handle("optional", changed), Handle(null, target))
        val hooks = HotReloadHooks(handles) { _, t -> throw t }
        val registered = mutableListOf<String>()
        hooks.install("a", changed, callback) { registered += "a" }
        hooks.install("new", target, callback) { registered += "new" }
        hooks.removeObsolete()
        assertEquals(listOf("a", "new"), registered)
        assertTrue(handles.all { it.replacements == 0 && it.removals == 1 })
    }

    @Test fun failedReplaceRetriesOnceAndCleansUpOnlyIfRetryFails() {
        val a = Handle("a", target, fail = true)
        val b = Handle("b", changed, fail = true)
        var warnings = 0
        var attempts = 0
        val hooks = HotReloadHooks(listOf(a, b)) { _, _ -> warnings++ }
        hooks.install("a", target, callback) { attempts++ }
        assertThrows(IllegalStateException::class.java) {
            hooks.install("b", changed, callback) { attempts++; error("registration failed") }
        }
        hooks.removeObsolete()
        assertEquals(2, attempts)
        assertEquals(2, warnings)
        assertEquals(0, a.removals)
        assertEquals(1, b.removals)
    }
}
