package com.filloax.fxlib.api.config

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** What [ConfigFileMigrator.migrate] did. */
enum class ConfigMigrationStatus {
    /** No config file (nor legacy one) exists, so this is a fresh install: nothing to do. */
    NOTHING_TO_MIGRATE,

    /** The config file is already in the latest format, it was not touched. */
    UP_TO_DATE,

    /** The config was converted and written; the original is kept as a backup. */
    MIGRATED,

    /**
     * The config file was written by a newer version of the mod than this one.
     * It was not touched.
     */
    NEWER_THAN_SUPPORTED,

    /** The config could not be read or converted. No file was modified. */
    FAILED,
}

/**
 * @property source file the config was read from (null if none was found)
 * @property backup where the original was kept, if [status] is [ConfigMigrationStatus.MIGRATED]
 * @property message human readable summary, suitable for a log line
 * @property error set if [status] is [ConfigMigrationStatus.FAILED]
 */
data class ConfigMigrationReport(
    val status: ConfigMigrationStatus,
    val source: Path? = null,
    val backup: Path? = null,
    val fromVersion: Int? = null,
    val toVersion: Int? = null,
    val message: String,
    val error: Throwable? = null,
) {
    val migrated: Boolean get() = status == ConfigMigrationStatus.MIGRATED
    val failed: Boolean get() = status == ConfigMigrationStatus.FAILED
}

/**
 * Brings a config file on disk up to date using a [VersionedConfigMigration].
 *
 * Meant to run once at startup, before the config library loads the file. It never
 * deletes user data: the original file is always kept as a backup, and nothing is written
 * if the file cannot be parsed or converted.
 *
 * It does no logging, so it has no Minecraft dependency: log the returned [ConfigMigrationReport].
 */
object ConfigFileMigrator {
    private val gson = GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .serializeNulls()
        .create()

    /**
     * @param target the config file the mod loads in its current format. If it exists it is
     * migrated in place (the original is copied to a backup first).
     * @param legacyFiles only used if [target] does not exist: other files the config may have
     * been stored in by a previous config library (for example a different name or extension).
     * The first one that exists is converted into [target] and then moved to a backup.
     * @param backupSuffix appended to the original file name for the backup; an index is added
     * if that file already exists, so older backups are never overwritten
     */
    @JvmStatic
    @JvmOverloads
    fun migrate(
        target: Path,
        migration: VersionedConfigMigration,
        legacyFiles: List<Path> = emptyList(),
        backupSuffix: String = ".old",
    ): ConfigMigrationReport {
        val source = when {
            Files.isRegularFile(target) -> target
            else -> legacyFiles.firstOrNull { it != target && Files.isRegularFile(it) }
        } ?: return ConfigMigrationReport(
            ConfigMigrationStatus.NOTHING_TO_MIGRATE,
            message = "No config file at $target, nothing to migrate"
        )

        val root: JsonObject
        val result: VersionedConfigMigration.Result
        try {
            root = readLenient(source)
            result = migration.migrate(root)
        } catch (e: Exception) {
            return failed(source, "Could not read/convert config $source, leaving it unchanged: ${e.message}", e)
        }

        if (result.fromVersion > migration.latestVersion) {
            return ConfigMigrationReport(
                ConfigMigrationStatus.NEWER_THAN_SUPPORTED, source,
                fromVersion = result.fromVersion, toVersion = migration.latestVersion,
                message = "Config $source has format version ${result.fromVersion}, newer than the supported " +
                    "${migration.latestVersion}: it was written by a newer version of the mod, leaving it unchanged"
            )
        }
        if (!result.changed && source == target) {
            return ConfigMigrationReport(
                ConfigMigrationStatus.UP_TO_DATE, source,
                fromVersion = result.fromVersion, toVersion = result.toVersion,
                message = "Config $source is up to date (format version ${result.toVersion})"
            )
        }

        val backup = backupPath(source, backupSuffix)
        try {
            if (source == target) {
                // in place: keep a copy of the original before overwriting it
                Files.copy(source, backup)
                writeAtomically(target, gson.toJson(root))
            } else {
                // new location: write the new file first, only then retire the old one
                writeAtomically(target, gson.toJson(root))
                try {
                    Files.move(source, backup)
                } catch (e: Exception) {
                    // the new config is already written and valid, so this is not a failure
                    return ConfigMigrationReport(
                        ConfigMigrationStatus.MIGRATED, source, null, result.fromVersion, result.toVersion,
                        "Migrated config $source (format version ${result.fromVersion}) to $target " +
                            "(version ${result.toVersion}), but could not move the old file to a backup: ${e.message}"
                    )
                }
            }
        } catch (e: Exception) {
            return failed(source, "Could not write migrated config for $source, leaving it unchanged: ${e.message}", e)
        }

        return ConfigMigrationReport(
            ConfigMigrationStatus.MIGRATED, source, backup, result.fromVersion, result.toVersion,
            "Migrated config $source (format version ${result.fromVersion}) to $target " +
                "(version ${result.toVersion}), original kept as $backup"
        )
    }

    /** Reads JSON allowing comments and other relaxed syntax (JSONC/JSON5-ish), since config libraries write those. */
    private fun readLenient(file: Path): JsonObject {
        val text = Files.readString(file, StandardCharsets.UTF_8).removePrefix("﻿")
        val reader = JsonReader(StringReader(text)).apply { strictness = Strictness.LENIENT }
        val element = JsonParser.parseReader(reader)
        return element as? JsonObject
            ?: throw ConfigMigrationException("Top level of the config is not a JSON object")
    }

    private fun backupPath(source: Path, suffix: String): Path {
        var candidate = source.resolveSibling(source.fileName.toString() + suffix)
        var index = 1
        while (Files.exists(candidate)) {
            candidate = source.resolveSibling("${source.fileName}$suffix.$index")
            index++
        }
        return candidate
    }

    private fun writeAtomically(target: Path, content: String) {
        val dir = target.toAbsolutePath().parent
        Files.createDirectories(dir)
        val tmp = Files.createTempFile(dir, target.fileName.toString(), ".tmp")
        try {
            Files.writeString(tmp, content + "\n", StandardCharsets.UTF_8)
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    private fun failed(source: Path, message: String, error: Throwable) =
        ConfigMigrationReport(ConfigMigrationStatus.FAILED, source, message = message, error = error)
}
