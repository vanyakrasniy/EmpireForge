package com.redmod.loader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameLogTest {

    private val sample = """
        [Warning:Il2CppInterop] Failed to resolve il2cpp export 'x'
        [Message:   BepInEx] Chainloader initialized
        [Info   :   BepInEx] 2 plugins to load
        [Info   :   BepInEx] Loading [RedMod Texture Packs 1.0.7]
        [Info   :RedMod Texture Packs] [Textures] пак a: 1
        [Info   :RedMod Texture Packs] [Textures] пак b: 2
        [Error  :Il2CppInterop] System.InvalidOperationException: boom
           at Foo.Bar()
        [Info   :RedMod Texture Packs] [Textures] TexA: было 64x64; SetPixelData: err
        --- BEGIN IL2CPP STACK TRACE ---
         -> не записано
        [Info   :RedMod Texture Packs] [Textures] TexA (b): swap
        [Info   :RedMod Texture Packs] [Textures] спрайтов перенаправлено на замену: 819
        [Info   :RedMod Texture Packs] [Textures] TexB (b): swap	патч UI не встал — только материалы/RawImage
        [Info   :RedMod Texture Packs] [Textures] TexC (a): fail	нет памяти
        [Info   :   BepInEx] Loading [Broken Mod 0.1]
        [Error  :   BepInEx] Error loading [Broken Mod 0.1]: System.TypeLoadException
           at X
        [Message:   BepInEx] Chainloader startup complete
    """.trimIndent()

    @Test
    fun parsesSummary() {
        val r = GameLog.parse(sample)
        assertTrue(r.chainloaderStarted)
        assertTrue(r.chainloaderDone)
        assertEquals(2, r.errors)
        assertEquals(1, r.warnings)

        val tex = r.plugins.single { it.name == "RedMod Texture Packs" }
        assertEquals("1.0.7", tex.version)
        assertEquals(GameLog.PluginState.LOADED, tex.state)
        assertEquals(GameLog.PluginState.FAILED, r.plugins.single { it.name == "Broken Mod" }.state)

        val t = r.textures!!
        assertEquals(2, t.packs)
        assertEquals(2, t.swapped)
        assertEquals(819, t.sprites)
        assertEquals(listOf("TexC: нет памяти"), t.failed)
    }

    @Test
    fun keepsStackTraceInOneEntry() {
        val e = GameLog.parseEntries(sample).single { it.source == "Il2CppInterop" && it.level == GameLog.Level.ERROR }
        assertTrue(e.text.contains("at Foo.Bar()"))
    }

    @Test
    fun noChainloader() {
        val r = GameLog.parse("[Warning:Il2CppInterop] something")
        assertFalse(r.chainloaderStarted)
        assertTrue(r.plugins.isEmpty())
        assertEquals(null, r.textures)
    }
}
