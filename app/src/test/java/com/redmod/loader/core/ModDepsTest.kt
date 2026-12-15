package com.redmod.loader.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModDepsTest {

    private fun mod(
        id: String, version: String = "1.0.0", enabled: Boolean = true, priority: Int = 0,
        requires: List<String> = emptyList(), conflicts: List<String> = emptyList(), game: String = ""
    ) = ModInfo(id, id, version, "", id, "", enabled, File("mods/$id"),
        priority = priority, requires = requires, conflicts = conflicts, game = game)

    @Test fun versions() {
        assertTrue(ModDeps.compare("1.10", "1.9") > 0)
        assertEquals(0, ModDeps.compare("1.2", "1.2.0"))
        assertTrue(ModDeps.matches("1.4.7", "1.4.x"))
        assertTrue(ModDeps.matches("1.4", "1.4"))
        assertFalse(ModDeps.matches("1.5.0", "1.4"))
        assertTrue(ModDeps.matches("1.5", ">=1.4, <2"))
        assertTrue(ModDeps.matches("1.5", ">= 1.4 < 2"))
        assertFalse(ModDeps.matches("2.0", ">=1.4, <2"))
        assertTrue(ModDeps.matches("3.1", ""))
    }

    @Test fun parseDep() {
        assertEquals(ModDeps.Dep("CoreLib", ">=1.2"), ModDeps.parseDep("CoreLib>=1.2"))
        assertEquals(ModDeps.Dep("RedUI", ""), ModDeps.parseDep("RedUI"))
        assertEquals(ModDeps.Dep("A", "1.x"), ModDeps.parseDep("A 1.x"))
        assertEquals(ModDeps.Dep("A", "2.0"), ModDeps.parseDep("A@2.0"))
    }

    @Test fun requiresMissingDisabledAndVersion() {
        val all = listOf(
            mod("A", requires = listOf("Lib>=2")),
            mod("B", requires = listOf("Nope")),
            mod("C", requires = listOf("Off")),
            mod("Lib", version = "1.5"),
            mod("Off", enabled = false)
        )
        val r = ModDeps.check(all, null)
        assertTrue(r["A"]!![0].text.contains("стоит 1.5"))
        assertTrue(r["B"]!![0].text.contains("не установлен"))
        assertTrue(r["C"]!![0].text.contains("выключен"))
        assertEquals(null, r["Lib"])
    }

    @Test fun conflictsBothSides() {
        val r = ModDeps.check(listOf(mod("A", conflicts = listOf("B")), mod("B")), null)
        assertEquals(ModDeps.Level.ERROR, r["A"]!![0].level)
        assertEquals(ModDeps.Level.ERROR, r["B"]!![0].level)
        // версия вне диапазона конфликта — не конфликт
        assertTrue(ModDeps.check(listOf(mod("A", conflicts = listOf("B<1")), mod("B")), null).isEmpty())
    }

    @Test fun gameVersionWarns() {
        val r = ModDeps.check(listOf(mod("A", game = ">=2")), "1.3")
        assertEquals(ModDeps.Level.WARN, r["A"]!![0].level)
        assertTrue(ModDeps.check(listOf(mod("A", game = ">=2")), null).isEmpty())
    }

    @Test fun cycle() {
        val r = ModDeps.check(listOf(mod("A", requires = listOf("B")), mod("B", requires = listOf("A"))), null)
        assertTrue(r["A"]!!.any { it.text.contains("цикл") })
    }

    @Test fun loadOrderDepsThenPriority() {
        val order = ModDeps.loadOrder(listOf(
            mod("Hi", priority = 10),
            mod("Low", priority = -5, requires = listOf("Hi")),
            mod("Mid")
        )).map { it.id }
        // Low требует Hi, поэтому идёт после него, несмотря на приоритет
        assertEquals(listOf("Mid", "Hi", "Low"), order)
    }

    @Test fun blockingTreatsModAsEnabled() {
        val all = listOf(mod("A", enabled = false, requires = listOf("X")))
        assertEquals(1, ModDeps.blocking(all[0], all, null).size)
    }
}
