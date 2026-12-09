package com.filloax.fxlib.api.config

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ConfigMigrationTest {
    private fun obj(json: String) = JsonParser.parseString(json).asJsonObject

    @Test
    fun moveFlattensNestedKeyAndPrunesEmptyParent() {
        val root = obj("""{"respawn": {"radius": 5}, "keep": true}""")
        val changed = ConfigMigration { move("respawn.radius", "radius") }.apply(root)

        assertTrue(changed)
        assertEquals(obj("""{"keep": true, "radius": 5}"""), root)
    }

    @Test
    fun moveKeepsParentWithOtherChildren() {
        val root = obj("""{"respawn": {"radius": 5, "center": "A"}}""")
        ConfigMigration { move("respawn.radius", "radius") }.apply(root)

        assertEquals(obj("""{"respawn": {"center": "A"}, "radius": 5}"""), root)
    }

    @Test
    fun moveCreatesNestedTarget() {
        val root = obj("""{"a": 1}""")
        ConfigMigration { move("a", "x.y.z") }.apply(root)

        assertEquals(obj("""{"x": {"y": {"z": 1}}}"""), root)
    }

    @Test
    fun moveDoesNothingIfSourceMissing() {
        val root = obj("""{"radius": 7}""")
        val changed = ConfigMigration { move("respawn.radius", "radius") }.apply(root)

        assertFalse(changed)
        assertEquals(obj("""{"radius": 7}"""), root)
    }

    @Test
    fun moveDoesNotOverwriteExistingTargetUnlessAsked() {
        val keep = obj("""{"old": 1, "new": 2}""")
        ConfigMigration { move("old", "new") }.apply(keep)
        assertEquals(obj("""{"new": 2}"""), keep)

        val overwrite = obj("""{"old": 1, "new": 2}""")
        ConfigMigration { move("old", "new", overwrite = true) }.apply(overwrite)
        assertEquals(obj("""{"new": 1}"""), overwrite)
    }

    @Test
    fun moveCanTransformValue() {
        val root = obj("""{"minutes": 5}""")
        ConfigMigration {
            move("minutes", "seconds") { JsonPrimitive(it.asInt * 60) }
        }.apply(root)

        assertEquals(obj("""{"seconds": 300}"""), root)
    }

    @Test
    fun moveToSamePathIsNoOp() {
        val root = obj("""{"a": 1}""")
        assertFalse(ConfigMigration { move("a", "a") }.apply(root))
        assertEquals(obj("""{"a": 1}"""), root)
    }

    @Test
    fun transformOnlyTouchesExistingValues() {
        val migration = ConfigMigration { transform("n") { JsonPrimitive(it.asInt + 1) } }

        val present = obj("""{"n": 1}""")
        assertTrue(migration.apply(present))
        assertEquals(obj("""{"n": 2}"""), present)

        val absent = obj("""{}""")
        assertFalse(migration.apply(absent))
        assertEquals(obj("""{}"""), absent)
    }

    @Test
    fun setDefaultOnlyFillsMissing() {
        val migration = ConfigMigration {
            setDefault("a", 1)
            setDefault("b.c", "x")
            setDefault("flag", true)
        }
        val root = obj("""{"a": 5}""")
        migration.apply(root)

        assertEquals(obj("""{"a": 5, "b": {"c": "x"}, "flag": true}"""), root)
    }

    @Test
    fun removeDeletesAndPrunes() {
        val root = obj("""{"a": {"b": 1}, "c": 2}""")
        assertTrue(ConfigMigration { remove("a.b") }.apply(root))
        assertEquals(obj("""{"c": 2}"""), root)
    }

    @Test
    fun escapedDotIsPartOfKey() {
        val root = obj("""{"a.b": 1}""")
        ConfigMigration { move("a\\.b", "ab") }.apply(root)
        assertEquals(obj("""{"ab": 1}"""), root)
    }

    @Test
    fun stepsRunInOrder() {
        val root = obj("""{"a": 1}""")
        ConfigMigration {
            move("a", "b")
            move("b", "c")
        }.apply(root)
        assertEquals(obj("""{"c": 1}"""), root)
    }

    @Test
    fun migrationIsIdempotent() {
        val migration = ConfigMigration {
            move("respawn.radius", "radius")
            setDefault("extra", 3)
        }
        val root = obj("""{"respawn": {"radius": 5}}""")
        assertTrue(migration.apply(root))
        val afterFirst = root.deepCopy()

        assertFalse(migration.apply(root))
        assertEquals(afterFirst, root)
    }

    @Test
    fun writingThroughNonObjectFails() {
        val root = obj("""{"a": 1, "b": 2}""")
        assertThrows(ConfigMigrationException::class.java) {
            ConfigMigration { move("b", "a.c") }.apply(root)
        }
    }

    @Test
    fun invalidPathsAreRejectedWhenBuilding() {
        assertThrows(IllegalArgumentException::class.java) { ConfigMigration { remove("") } }
        assertThrows(IllegalArgumentException::class.java) { ConfigMigration { remove("a..b") } }
    }

    // --- versioned

    private fun versioned() = VersionedConfigMigration.builder(latestVersion = 2)
        .from(0) { move("respawn.radius", "radius") }
        .from(1) { move("radius", "respawnRadius") }
        .build()

    @Test
    fun unversionedFileGoesThroughEveryStep() {
        val root = obj("""{"respawn": {"radius": 5}}""")
        val result = versioned().migrate(root)

        assertEquals(VersionedConfigMigration.Result(0, 2, true), result)
        assertEquals(obj("""{"respawnRadius": 5, "configVersion": 2}"""), root)
    }

    @Test
    fun partiallyMigratedFileOnlyRunsRemainingSteps() {
        val root = obj("""{"radius": 5, "configVersion": 1}""")
        val result = versioned().migrate(root)

        assertEquals(VersionedConfigMigration.Result(1, 2, true), result)
        assertEquals(obj("""{"respawnRadius": 5, "configVersion": 2}"""), root)
    }

    @Test
    fun latestVersionIsUntouched() {
        val root = obj("""{"respawnRadius": 5, "configVersion": 2}""")
        val result = versioned().migrate(root)

        assertEquals(VersionedConfigMigration.Result(2, 2, false), result)
        assertEquals(obj("""{"respawnRadius": 5, "configVersion": 2}"""), root)
    }

    @Test
    fun newerVersionIsUntouchedAndReported() {
        val root = obj("""{"x": 1, "configVersion": 9}""")
        val result = versioned().migrate(root)

        assertEquals(9, result.fromVersion)
        assertFalse(result.changed)
        assertEquals(obj("""{"x": 1, "configVersion": 9}"""), root)
    }

    @Test
    fun versionWithoutMigrationIsJustABump() {
        val migration = VersionedConfigMigration.builder(3).from(2) { move("a", "b") }.build()
        val root = obj("""{"a": 1}""")
        migration.migrate(root)

        assertEquals(obj("""{"b": 1, "configVersion": 3}"""), root)
    }

    @Test
    fun customVersionKey() {
        val migration = VersionedConfigMigration.builder(1, versionKey = "schema").build()
        val root = JsonObject()
        migration.migrate(root)
        assertEquals(obj("""{"schema": 1}"""), root)
    }

    @Test
    fun nonNumericVersionIsAnError() {
        val migration = versioned()
        assertThrows(ConfigMigrationException::class.java) { migration.readVersion(obj("""{"configVersion": "two"}""")) }
        assertThrows(ConfigMigrationException::class.java) { migration.readVersion(obj("""{"configVersion": 1.5}""")) }
        assertThrows(ConfigMigrationException::class.java) { migration.readVersion(obj("""{"configVersion": -1}""")) }
    }

    @Test
    fun builderRejectsBadVersions() {
        assertThrows(IllegalArgumentException::class.java) { VersionedConfigMigration.builder(0) }
        assertThrows(IllegalArgumentException::class.java) {
            VersionedConfigMigration.builder(2).from(2) { remove("a") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            VersionedConfigMigration.builder(2).from(0) { remove("a") }.from(0) { remove("b") }
        }
    }
}
