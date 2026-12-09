package com.filloax.fxlib.api.config

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * Thrown when a config migration cannot be applied, for example because a path
 * would have to go through a value that is not a JSON object.
 */
class ConfigMigrationException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * An ordered list of edits that turns a config JSON written in one format into another
 * (for example when a mod switches config library or restructures its options).
 *
 * Paths are dot-separated keys into nested JSON objects, e.g. `"respawn.radiusMin"`.
 * A literal dot inside a key can be written as `\.`.
 *
 * Every step is safe to run on a file that is already in the new format: a step whose
 * source path does not exist does nothing, and no step overwrites an existing value
 * unless asked to. This means running a migration twice, or on a hand-edited file
 * that is partly migrated, never loses data.
 *
 * This class has no Minecraft dependency on purpose, so it can be unit tested on its own.
 */
class ConfigMigration private constructor(private val steps: List<Step>) {
    /** A single edit. Returns true if it changed [root]. */
    fun interface Step {
        fun apply(root: JsonObject): Boolean
    }

    val isEmpty: Boolean get() = steps.isEmpty()

    /**
     * Applies all steps in order, modifying [root] in place.
     * @return true if any step changed [root]
     * @throws ConfigMigrationException if a step cannot be applied
     */
    fun apply(root: JsonObject): Boolean {
        var changed = false
        for (step in steps) {
            if (step.apply(root)) changed = true
        }
        return changed
    }

    class Builder {
        private val steps = mutableListOf<Step>()

        /**
         * Moves (or renames) the value at [from] to [to], creating parent objects as needed
         * and removing parent objects of [from] that are left empty.
         *
         * Does nothing if [from] does not exist. If [to] already exists the old value is
         * dropped, unless [overwrite] is true.
         *
         * @param transform optional conversion applied to the value while moving (units, types...)
         */
        @JvmOverloads
        fun move(
            from: String,
            to: String,
            overwrite: Boolean = false,
            transform: ((JsonElement) -> JsonElement)? = null,
        ): Builder {
            val fromPath = JsonPaths.parse(from)
            val toPath = JsonPaths.parse(to)
            if (fromPath == toPath) return this

            steps += Step { root ->
                val value = JsonPaths.remove(root, fromPath) ?: return@Step false
                JsonPaths.set(root, toPath, transform?.invoke(value) ?: value, overwrite)
                true
            }
            return this
        }

        /** Removes the value at [path], and any parent objects left empty by that. */
        fun remove(path: String): Builder {
            val segments = JsonPaths.parse(path)
            steps += Step { root -> JsonPaths.remove(root, segments) != null }
            return this
        }

        /** Replaces the value at [path] with `transform(value)`. Does nothing if [path] does not exist. */
        fun transform(path: String, transform: (JsonElement) -> JsonElement): Builder {
            val segments = JsonPaths.parse(path)
            steps += Step { root ->
                val old = JsonPaths.get(root, segments) ?: return@Step false
                val new = transform(old)
                if (new == old) return@Step false
                JsonPaths.set(root, segments, new, overwrite = true)
                true
            }
            return this
        }

        /** Sets [path] to [value] only if it is missing. */
        fun setDefault(path: String, value: JsonElement): Builder {
            val segments = JsonPaths.parse(path)
            steps += Step { root -> JsonPaths.set(root, segments, value.deepCopy(), overwrite = false) }
            return this
        }

        fun setDefault(path: String, value: Boolean): Builder = setDefault(path, JsonPrimitive(value))
        fun setDefault(path: String, value: Number): Builder = setDefault(path, JsonPrimitive(value))
        fun setDefault(path: String, value: String): Builder = setDefault(path, JsonPrimitive(value))

        /** Adds a custom step, for changes the other methods cannot express. */
        fun custom(step: Step): Builder {
            steps += step
            return this
        }

        fun build(): ConfigMigration = ConfigMigration(steps.toList())
    }

    companion object {
        @JvmStatic
        fun builder(): Builder = Builder()

        /** Kotlin shortcut: `ConfigMigration { move("a.b", "b") }`. */
        operator fun invoke(block: Builder.() -> Unit): ConfigMigration = Builder().apply(block).build()
    }
}

/**
 * Path handling for [ConfigMigration]. Internal so that the path syntax
 * stays defined in one place.
 */
internal object JsonPaths {
    fun parse(path: String): List<String> {
        require(path.isNotEmpty()) { "Config path must not be empty" }
        val segments = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < path.length) {
            val c = path[i]
            when {
                c == '\\' && i + 1 < path.length && path[i + 1] == '.' -> {
                    current.append('.')
                    i++
                }
                c == '.' -> {
                    segments += current.toString()
                    current.clear()
                }
                else -> current.append(c)
            }
            i++
        }
        segments += current.toString()
        require(segments.none { it.isEmpty() }) { "Config path '$path' has an empty segment" }
        return segments
    }

    fun get(root: JsonObject, path: List<String>): JsonElement? {
        var current: JsonObject = root
        for (i in 0 until path.size - 1) {
            current = current.get(path[i]) as? JsonObject ?: return null
        }
        return current.get(path.last())
    }

    /** Removes and returns the value at [path] (null if absent), pruning parents left empty. */
    fun remove(root: JsonObject, path: List<String>): JsonElement? {
        val chain = ArrayList<JsonObject>(path.size)
        var current: JsonObject = root
        chain += current
        for (i in 0 until path.size - 1) {
            current = current.get(path[i]) as? JsonObject ?: return null
            chain += current
        }
        if (!current.has(path.last())) return null
        val removed = current.remove(path.last())

        for (i in chain.size - 1 downTo 1) {
            if (chain[i].size() == 0) chain[i - 1].remove(path[i - 1]) else break
        }
        return removed
    }

    /**
     * Sets the value at [path], creating parent objects.
     * @return true if the value was written, false if it existed and [overwrite] is false
     */
    fun set(root: JsonObject, path: List<String>, value: JsonElement, overwrite: Boolean): Boolean {
        var current: JsonObject = root
        for (i in 0 until path.size - 1) {
            val next = current.get(path[i])
            current = when (next) {
                null -> JsonObject().also { current.add(path[i], it) }
                is JsonObject -> next
                else -> throw ConfigMigrationException(
                    "Cannot write config path '${path.joinToString(".")}': '${path[i]}' is not an object"
                )
            }
        }
        val key = path.last()
        if (current.has(key) && !overwrite) return false
        current.add(key, value)
        return true
    }
}
