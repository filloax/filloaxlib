package com.filloax.fxlib.api.config

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * A chain of [ConfigMigration]s, one per config format version, so a config file can be
 * brought up to date from whatever version it was written with.
 *
 * The version is stored in the config JSON itself under [versionKey]. A file without
 * that key is treated as version [UNVERSIONED] (0), which is what configs written before
 * versioning existed (for example by a previous config library) look like.
 *
 * `from(n)` holds the edits that turn a version `n` file into version `n + 1`. A version with
 * no entry is just a version bump. When the format changes again, raise the latest version
 * and add one more `from(...)`; old files go through every step in order.
 *
 * The config class of the mod needs to have a matching field, defaulting to [latestVersion],
 * so the version is written back by the config library on later saves.
 */
class VersionedConfigMigration private constructor(
    val latestVersion: Int,
    val versionKey: String,
    private val migrations: Map<Int, ConfigMigration>,
) {
    data class Result(val fromVersion: Int, val toVersion: Int, val changed: Boolean)

    /**
     * Version stored in [root]; [UNVERSIONED] if the key is missing.
     * @throws ConfigMigrationException if the key exists but is not a whole number
     */
    fun readVersion(root: JsonObject): Int {
        val element = root.get(versionKey) ?: return UNVERSIONED
        val primitive = element as? JsonPrimitive
        if (primitive == null || !primitive.isNumber) {
            throw ConfigMigrationException("Config key '$versionKey' must be a whole number, found: $element")
        }
        val asDouble = primitive.asDouble
        if (asDouble != Math.floor(asDouble) || asDouble < 0) {
            throw ConfigMigrationException("Config key '$versionKey' must be a whole number, found: $element")
        }
        return primitive.asInt
    }

    /**
     * Brings [root] up to [latestVersion], modifying it in place and setting [versionKey].
     * Files already at the latest version, or newer (written by a newer version of the mod),
     * are left untouched: check `result.fromVersion > latestVersion` to detect the latter.
     */
    fun migrate(root: JsonObject): Result {
        val from = readVersion(root)
        if (from >= latestVersion) return Result(from, from, false)

        for (version in from until latestVersion) {
            migrations[version]?.apply(root)
        }
        root.add(versionKey, JsonPrimitive(latestVersion))
        return Result(from, latestVersion, true)
    }

    class Builder internal constructor(private val latestVersion: Int, private val versionKey: String) {
        private val migrations = mutableMapOf<Int, ConfigMigration>()

        /** Edits turning a [version] file into a `version + 1` one. */
        fun from(version: Int, migration: ConfigMigration): Builder {
            require(version in 0 until latestVersion) {
                "Migration source version $version must be between 0 and ${latestVersion - 1}"
            }
            require(version !in migrations) { "A migration from version $version was already defined" }
            migrations[version] = migration
            return this
        }

        fun from(version: Int, block: ConfigMigration.Builder.() -> Unit): Builder =
            from(version, ConfigMigration(block))

        fun build(): VersionedConfigMigration =
            VersionedConfigMigration(latestVersion, versionKey, migrations.toMap())
    }

    companion object {
        const val UNVERSIONED = 0
        const val DEFAULT_VERSION_KEY = "configVersion"

        @JvmStatic
        @JvmOverloads
        fun builder(latestVersion: Int, versionKey: String = DEFAULT_VERSION_KEY): Builder {
            require(latestVersion >= 1) { "latestVersion must be at least 1" }
            require(versionKey.isNotEmpty()) { "versionKey must not be empty" }
            return Builder(latestVersion, versionKey)
        }
    }
}
