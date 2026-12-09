package com.filloax.fxlib.api.config

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import org.apache.logging.log4j.LogManager
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.copyTo
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * Updates a config file before the config library loads it, for example when switching config library.
 *
 * Step `i` converts a version `i` file to version `i + 1`, version read from [versionKey].
 * (defaults to 0 if missing). The mod's config class should have a matching field
 * defaulting to the latest version, so it keeps being saved.
 *
 * Example:
 * ```kt
 * val migrator = configMigrator {
 *     step { json -> json.flattenObject("category") } // 0 -> 1
 *     step { json -> json.remove("oldOption") }       // 1 -> 2
 * }
 * migrator.migrate(configDir.resolve("mymod.json5"))
 * ```
 */
class ConfigMigrator internal constructor(
    private val steps: List<(JsonObject) -> Unit>,
    private val versionKey: String,
) {
    val latestVersion get() = steps.size

    companion object {
        private val LOGGER = LogManager.getLogger()
        private val GSON = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
    }

    /**
     * Migrates [file] in place, or attempt finding one of [legacyFiles] if it doesn't exist
     * and moving it there.
     * The original is kept with the `.old` suffix.
     * @return true if [file] was written
     */
    fun migrate(file: Path, legacyFiles: List<Path> = listOf()): Boolean {
        val source = if (file.exists()) file else legacyFiles.firstOrNull { it.exists() } ?: return false

        val json = try {
            readLenient(source)
        } catch (e: Exception) {
            LOGGER.error("Couldn't read config $source to migrate it", e)
            return false
        }

        val version = json.get(versionKey)?.asInt ?: 0
        if (version > latestVersion) {
            LOGGER.warn("Config $source has version $version, newer than supported $latestVersion, not migrating")
            return false
        }
        if (version == latestVersion && source == file) return false

        try {
            steps.drop(version).forEach { it(json) }
        } catch (e: Exception) {
            LOGGER.error("Couldn't migrate config $source", e)
            return false
        }
        json.addProperty(versionKey, latestVersion)

        val bak = source.resolveSibling("${source.fileName}.old")
        source.copyTo(bak, StandardCopyOption.REPLACE_EXISTING)
        file.writeText(GSON.toJson(json))
        if (source != file) source.toFile().delete()

        LOGGER.info("Migrated config $source to $file (ver $version -> $latestVersion), old file kept as $bak")
        return true
    }

    private fun readLenient(file: Path): JsonObject {
        val reader = JsonReader(file.readText().reader())
        reader.strictness = Strictness.LENIENT
        return JsonParser.parseReader(reader).asJsonObject
    }
}

class ConfigMigratorBuilder {
    private val steps = mutableListOf<(JsonObject) -> Unit>()
    var versionKey = "configVersion"

    fun step(step: (JsonObject) -> Unit) {
        steps += step
    }

    fun build() = ConfigMigrator(steps.toList(), versionKey)
}

/**
 * Updates a config file before the config library loads it, for example when switching config library.
 *
 * Step `i` converts a version `i` file to version `i + 1`, version read from [versionKey].
 * (defaults to 0 if missing). The mod's config class should have a matching field
 * defaulting to the latest version, so it keeps being saved.
 *
 * Example:
 * ```kt
 * val migrator = configMigrator {
 *     step { json -> json.flattenObject("category") } // 0 -> 1
 *     step { json -> json.remove("oldOption") }       // 1 -> 2
 * }
 * migrator.migrate(configDir.resolve("mymod.json5"))
 * ```
 */
fun configMigrator(block: ConfigMigratorBuilder.() -> Unit) = ConfigMigratorBuilder().apply(block).build()

/**
 * Utility method for RConfig -> YACL
 */
fun JsonObject.flattenObject(key: String) {
    val inner = remove(key) as? JsonObject ?: return
    inner.entrySet().forEach { (k, v) -> if (!has(k)) add(k, v) }
}
