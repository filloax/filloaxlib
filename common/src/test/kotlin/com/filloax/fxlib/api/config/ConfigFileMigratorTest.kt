package com.filloax.fxlib.api.config

import com.google.gson.JsonParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ConfigFileMigratorTest {
    @TempDir
    lateinit var dir: Path

    private val migration = VersionedConfigMigration.builder(1)
        .from(0) {
            move("respawn.radius", "radius")
            move("main.name", "name")
        }
        .build()

    private fun write(name: String, text: String): Path = dir.resolve(name).also { Files.writeString(it, text) }
    private fun json(path: Path) = JsonParser.parseString(Files.readString(path)).asJsonObject

    @Test
    fun missingFileIsNothingToMigrate() {
        val report = ConfigFileMigrator.migrate(dir.resolve("cfg.json"), migration)
        assertEquals(ConfigMigrationStatus.NOTHING_TO_MIGRATE, report.status)
        assertFalse(Files.exists(dir.resolve("cfg.json")))
    }

    @Test
    fun inPlaceMigrationRewritesAndKeepsBackup() {
        val original = """{"respawn": {"radius": 5}, "main": {"name": "x"}}"""
        val file = write("cfg.json", original)

        val report = ConfigFileMigrator.migrate(file, migration)

        assertEquals(ConfigMigrationStatus.MIGRATED, report.status)
        assertEquals(0, report.fromVersion)
        assertEquals(1, report.toVersion)
        assertEquals(json(write("expected.json", """{"radius": 5, "name": "x", "configVersion": 1}""")), json(file))
        assertNotNull(report.backup)
        assertEquals(original, Files.readString(report.backup!!))
    }

    @Test
    fun secondRunIsUpToDateAndDoesNotTouchFile() {
        val file = write("cfg.json", """{"respawn": {"radius": 5}}""")
        ConfigFileMigrator.migrate(file, migration)
        val afterFirst = Files.readString(file)

        val report = ConfigFileMigrator.migrate(file, migration)

        assertEquals(ConfigMigrationStatus.UP_TO_DATE, report.status)
        assertEquals(afterFirst, Files.readString(file))
        assertFalse(Files.exists(dir.resolve("cfg.json.old.1")))
    }

    @Test
    fun legacyFileIsConvertedToTargetAndRetired() {
        val legacy = write("old.jsonc", """{"respawn": {"radius": 5}}""")
        val target = dir.resolve("new.json")

        val report = ConfigFileMigrator.migrate(target, migration, listOf(dir.resolve("missing.json"), legacy))

        assertEquals(ConfigMigrationStatus.MIGRATED, report.status)
        assertEquals(legacy, report.source)
        assertEquals(json(write("expected.json", """{"radius": 5, "configVersion": 1}""")), json(target))
        assertFalse(Files.exists(legacy))
        assertTrue(Files.exists(dir.resolve("old.jsonc.old")))
    }

    @Test
    fun existingTargetWinsOverLegacyFile() {
        val legacy = write("old.json", """{"respawn": {"radius": 5}}""")
        val target = write("new.json", """{"radius": 9, "configVersion": 1}""")

        val report = ConfigFileMigrator.migrate(target, migration, listOf(legacy))

        assertEquals(ConfigMigrationStatus.UP_TO_DATE, report.status)
        assertEquals(9, json(target).get("radius").asInt)
        assertTrue(Files.exists(legacy))
    }

    @Test
    fun commentsAndRelaxedSyntaxAreAccepted() {
        val file = write(
            "cfg.json",
            """
            // written by a config library
            {
              /* block comment */
              "respawn": { "radius": 5 }, # hash comment
              "main": { 'name': 'single quoted' }
            }
            """.trimIndent()
        )

        val report = ConfigFileMigrator.migrate(file, migration)

        assertEquals(ConfigMigrationStatus.MIGRATED, report.status, report.message)
        val result = json(file)
        assertEquals(5, result.get("radius").asInt)
        assertEquals("single quoted", result.get("name").asString)
    }

    @Test
    fun byteOrderMarkIsAccepted() {
        val file = write("cfg.json", "﻿" + """{"respawn": {"radius": 5}}""")
        assertEquals(ConfigMigrationStatus.MIGRATED, ConfigFileMigrator.migrate(file, migration).status)
    }

    @Test
    fun invalidJsonFailsWithoutChangingAnything() {
        val garbage = """{"respawn": {"radius": """
        val file = write("cfg.json", garbage)

        val report = ConfigFileMigrator.migrate(file, migration)

        assertEquals(ConfigMigrationStatus.FAILED, report.status)
        assertNotNull(report.error)
        assertEquals(garbage, Files.readString(file))
        assertEquals(listOf("cfg.json"), Files.list(dir).use { s -> s.map { it.fileName.toString() }.toList() })
    }

    @Test
    fun nonObjectTopLevelFails() {
        val file = write("cfg.json", "[1, 2]")
        assertEquals(ConfigMigrationStatus.FAILED, ConfigFileMigrator.migrate(file, migration).status)
        assertEquals("[1, 2]", Files.readString(file))
    }

    @Test
    fun conversionErrorFailsWithoutChangingAnything() {
        // "a" is a number, so it cannot become the parent object of "a.c": the step throws
        val bad = VersionedConfigMigration.builder(1).from(0) { move("b", "a.c") }.build()
        val original = """{"a": 1, "b": 2}"""
        val file = write("cfg.json", original)

        val report = ConfigFileMigrator.migrate(file, bad)

        assertEquals(ConfigMigrationStatus.FAILED, report.status)
        assertEquals(original, Files.readString(file))
    }

    @Test
    fun newerVersionIsLeftAlone() {
        val original = """{"radius": 5, "configVersion": 7}"""
        val file = write("cfg.json", original)

        val report = ConfigFileMigrator.migrate(file, migration)

        assertEquals(ConfigMigrationStatus.NEWER_THAN_SUPPORTED, report.status)
        assertEquals(original, Files.readString(file))
    }

    @Test
    fun existingBackupsAreNeverOverwritten() {
        val file = write("cfg.json", """{"respawn": {"radius": 1}}""")
        write("cfg.json.old", "precious")

        val report = ConfigFileMigrator.migrate(file, migration)

        assertEquals("precious", Files.readString(dir.resolve("cfg.json.old")))
        assertEquals(dir.resolve("cfg.json.old.1"), report.backup)
        assertTrue(Files.exists(dir.resolve("cfg.json.old.1")))
    }

    @Test
    fun noTempFilesAreLeftBehind() {
        val file = write("cfg.json", """{"respawn": {"radius": 1}}""")
        ConfigFileMigrator.migrate(file, migration)

        val names = Files.list(dir).use { s -> s.map { it.fileName.toString() }.toList() }
        assertTrue(names.none { it.endsWith(".tmp") }, names.toString())
    }

    @Test
    fun valuesWithSpecialCharactersSurviveUnescaped() {
        val file = write("cfg.json", """{"respawn": {"radius": 1}, "url": "http://a.b/?x=1&y='2'"}""")
        ConfigFileMigrator.migrate(file, migration)

        assertEquals("http://a.b/?x=1&y='2'", json(file).get("url").asString)
        assertTrue(Files.readString(file).contains("x=1&y='2'"), "HTML escaping should be disabled")
    }
}
