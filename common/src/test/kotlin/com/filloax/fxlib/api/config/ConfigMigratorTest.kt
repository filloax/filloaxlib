package com.filloax.fxlib.api.config

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class ConfigMigratorTest {
    @TempDir
    lateinit var dir: Path

    private val migrator = configMigrator {
        step { it.flattenObject("respawn") }
        step { it.add("radius2", it.remove("radius")) }
    }

    private fun write(name: String, text: String) = dir.resolve(name).also { it.writeText(text) }
    private fun json(path: Path) = JsonParser.parseString(path.readText()).asJsonObject
    private fun json(text: String) = JsonParser.parseString(text).asJsonObject

    @Test
    fun missingFile() {
        assertFalse(migrator.migrate(dir.resolve("cfg.json")))
        assertFalse(dir.resolve("cfg.json").exists())
    }

    @Test
    fun migratesInPlaceAndKeepsBackup() {
        val original = """{"respawn": {"radius": 5}, "keep": true}"""
        val file = write("cfg.json", original)

        assertTrue(migrator.migrate(file))
        assertEquals(json("""{"keep": true, "radius2": 5, "configVersion": 2}"""), json(file))
        assertEquals(original, dir.resolve("cfg.json.old").readText())
    }

    @Test
    fun onlyRunsMissingSteps() {
        val file = write("cfg.json", """{"radius": 5, "configVersion": 1}""")

        assertTrue(migrator.migrate(file))
        assertEquals(json("""{"radius2": 5, "configVersion": 2}"""), json(file))
    }

    @Test
    fun upToDateFileIsNotTouched() {
        val file = write("cfg.json", """{"respawn": {"radius": 5}}""")
        migrator.migrate(file)
        val migrated = file.readText()

        assertFalse(migrator.migrate(file))
        assertEquals(migrated, file.readText())
    }

    @Test
    fun legacyFileIsMovedToTarget() {
        val legacy = write("old.jsonc", """{"respawn": {"radius": 5}}""")
        val target = dir.resolve("new.json")

        assertTrue(migrator.migrate(target, listOf(dir.resolve("missing.json"), legacy)))
        assertEquals(5, json(target).get("radius2").asInt)
        assertFalse(legacy.exists())
        assertTrue(dir.resolve("old.jsonc.old").exists())
    }

    @Test
    fun acceptsCommentsAndRelaxedSyntax() {
        val file = write("cfg.json", "﻿" + """
            // comment
            {
              /* block */
              "respawn": { 'radius': 5 }
            }
        """.trimIndent())

        assertTrue(migrator.migrate(file))
        assertEquals(5, json(file).get("radius2").asInt)
    }

    @Test
    fun brokenOrNewerFilesAreNotTouched() {
        for (text in listOf("""{"respawn": {"radius": """, """{"radius": 1, "configVersion": 9}""")) {
            val file = write("cfg.json", text)
            assertFalse(migrator.migrate(file))
            assertEquals(text, file.readText())
            assertFalse(dir.resolve("cfg.json.old").exists())
        }
    }

    @Test
    fun flattenObjectKeepsExistingValues() {
        val obj = json("""{"a": {"b": 1, "c": 2}, "c": 3}""")
        obj.flattenObject("a")
        assertEquals(json("""{"b": 1, "c": 3}"""), obj)
    }
}
