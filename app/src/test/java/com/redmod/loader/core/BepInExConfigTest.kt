package com.redmod.loader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class BepInExConfigTest {

    private fun fix(s: String) = PluginsFolder.disableUnityLogListening(s)

    @Test fun replacesTrueInLoggingSection() {
        val cfg = "[Caching]\r\n\r\nEnableAssemblyCache = true\r\n\r\n[Logging]\r\n\r\n## Enables showing unity log messages\r\n" +
            "# Setting type: Boolean\r\n# Default value: true\r\nUnityLogListening = true\r\n\r\n[Logging.Disk]\r\n\r\nWriteUnityLog = false\r\n"
        val out = fix(cfg)
        assertEquals(cfg.replace("UnityLogListening = true", "UnityLogListening = false"), out)
    }

    @Test fun keepsAlreadyFalse() {
        val cfg = "[Logging]\nUnityLogListening=False\n"
        assertSame(cfg, fix(cfg))
    }

    @Test fun ignoresSameKeyInOtherSection() {
        val cfg = "[Other]\nUnityLogListening = true\n[Logging]\nLogLevels = All\n"
        assertEquals("[Other]\nUnityLogListening = true\n[Logging]\nUnityLogListening = false\nLogLevels = All\n", fix(cfg))
    }

    @Test fun fixesMetadataPathOnlyWhenDefault() {
        val cfg = "[IL2CPP]\n# Default value: {GameDataPath}/il2cpp/Metadata/global-metadata.dat\n" +
            "GlobalMetadataPath = {GameDataPath}/il2cpp/Metadata/global-metadata.dat\n[Logging]\nUnityLogListening = true\n"
        assertEquals(
            "[IL2CPP]\n# Default value: {GameDataPath}/il2cpp/Metadata/global-metadata.dat\n" +
                "GlobalMetadataPath = {GameDataPath}/Managed/Metadata/global-metadata.dat\n[Logging]\nUnityLogListening = false\n",
            PluginsFolder.fixBepInExConfig(cfg)
        )
        val custom = "[IL2CPP]\nGlobalMetadataPath = /sdcard/my.dat\n[Logging]\nUnityLogListening = false\n"
        assertSame(custom, PluginsFolder.fixBepInExConfig(custom))
    }

    @Test fun createsSectionWhenMissing() {
        assertEquals("[Logging]\n\nUnityLogListening = false\n", fix(""))
        assertEquals("[Caching]\nA = 1\n\n[Logging]\n\nUnityLogListening = false\n", fix("[Caching]\nA = 1\n"))
    }
}
