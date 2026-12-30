package com.orion.emu.library

/**
 * One setting: a stored value ([field], the name it has in a container's file and in a game's shortcut), or one entry
 * ([part]) inside a stored value that holds several.
 */
data class Option(val field: String, val part: String? = null, val fallback: String = "")

/** The stored values that hold several entries, as "name=value" pairs. */
object Parts {
    fun separator(field: String): Char = when (field) {
        "graphicsDriverConfig" -> ';'
        "dllOverrides" -> ';'
        "envVars" -> ' '
        else -> ','
    }

    fun read(field: String, text: String): LinkedHashMap<String, String> {
        val parts = LinkedHashMap<String, String>()
        text.split(separator(field)).forEach {
            val at = it.indexOf('=')
            if (at > 0) parts[it.substring(0, at)] = it.substring(at + 1)
        }
        return parts
    }

    fun write(field: String, parts: Map<String, String>): String =
        parts.entries.joinToString(separator(field).toString()) { "${it.key}=${it.value}" }

    /** Whether two stored values say the same; the order of their entries does not matter. */
    fun same(field: String, one: String, other: String): Boolean =
        if (field in PARTED) read(field, one) == read(field, other) else one == other

    /**
     * A game keeps its own copy of a value that holds several entries. When its container's value goes from [before] to
     * [after], the entries the game had not made its own go along. Null: nothing of the game's own is left.
     */
    fun follow(field: String, own: String, before: String, after: String): String? {
        val mine = read(field, own)
        val old = read(field, before)
        val new = read(field, after)
        for (part in old.keys + new.keys) {
            if (old[part] == new[part] || (mine[part] != null && mine[part] != old[part])) continue
            val value = new[part]
            if (value == null) mine.remove(part) else mine[part] = value
        }
        return if (mine == new) null else write(field, mine)
    }

    /** The stored values a game copies whole although it may want only one entry of them. */
    val PARTED = setOf("eglConfig", "dxwrapperConfig", "graphicsDriverConfig", "bcnConfig", "wincomponents", "logConfig", "dllOverrides")

    /** [text] with [part] set to [value], or without it for null. The other entries keep their order. */
    fun put(field: String, text: String, part: String, value: String?): String {
        val parts = read(field, text)
        if (value == null) parts.remove(part) else parts[part] = value.replace(separator(field).toString(), "")
        return write(field, parts)
    }
}

/**
 * The settings of a container, or of a game: a game has its container's values ([base]) except where it keeps its own.
 */
data class Setup(
    val containerId: Int,
    val gameId: String?,
    val title: String,
    val values: Map<String, String>,
    val base: Map<String, String>?,
    val arm64ec: Boolean,
    /** For a game: the variables its container sets for everything. */
    val containerVariables: String = "",
) {
    val isGame get() = gameId != null

    private fun read(from: Map<String, String>, option: Option): String {
        val text = from[option.field].orEmpty()
        if (option.part == null) return text.ifEmpty { option.fallback }
        return Parts.read(option.field, text)[option.part]?.ifEmpty { option.fallback } ?: option.fallback
    }

    operator fun get(option: Option): String = read(values, option)

    /** What the container has for a game's setting. */
    fun inherited(option: Option): String? = base?.let { read(it, option) }

    fun overridden(option: Option): Boolean = base != null && get(option) != inherited(option)

    /** A new state with [value] set, and what has to be stored for it: null for a field means "as the container". */
    fun with(option: Option, value: String): Pair<Setup, Map<String, String?>> {
        val next = LinkedHashMap(values)
        next[option.field] = if (option.part == null) value else {
            // going back to the usual value of an entry the container does not have removes the entry
            val absent = base != null && Parts.read(option.field, base[option.field].orEmpty())[option.part] == null
            Parts.put(option.field, next[option.field].orEmpty(), option.part, value.takeUnless { absent && it == option.fallback })
        }
        if (option.field == "dxwrapper" || option.field == "dxwrapperConfig") keepWrapperRules(next)
        val changed = next.filter { it.value != values[it.key] }.keys + option.field
        return copy(values = next) to changed.associateWith { field ->
            next.getValue(field).takeUnless { base != null && Parts.same(field, it, base[field].orEmpty()) }
        }
    }

    /** Gives a game's setting back to its container. */
    fun reset(option: Option): Pair<Setup, Map<String, String?>> {
        val inherited = inherited(option) ?: return this to emptyMap()
        return with(option, inherited)
    }

    // DXML runs on the phone's own driver, passed straight through, and never beside VKD3D; nothing else is passed through
    private fun keepWrapperRules(next: LinkedHashMap<String, String>) {
        val dxml = next["dxwrapper"] == DXML
        var driver = next["graphicsDriverConfig"].orEmpty()
        if (driver.isNotEmpty()) {
            if (dxml) driver = Parts.put("graphicsDriverConfig", driver, "version", SYSTEM_DRIVER)
            // Orion's wrapper is the one with no entry; DXML takes any other choice away
            if (dxml) driver = Parts.put("graphicsDriverConfig", driver, VulkanWrappers.KEY, null)
            next["graphicsDriverConfig"] = Parts.put("graphicsDriverConfig", driver, "passthrough", if (dxml) "1" else "0")
        }
        var wrapper = next["dxwrapperConfig"].orEmpty()
        if (dxml) wrapper = Parts.put("dxwrapperConfig", wrapper, "vkd3dVersion", "None")
        // VKD3D shares DXGI with DXVK 2 and later
        else if (next["dxwrapper"]?.contains("dxvk") == true) {
            val parts = Parts.read("dxwrapperConfig", wrapper)
            var vkd3d = parts["vkd3dVersion"].orEmpty()
            // leaving DXML restores the default VKD3D-Proton version (GameScreen switches wrapper without offering a VKD3D picker)
            if (values["dxwrapper"] == DXML && (vkd3d.isEmpty() || vkd3d == "None")) {
                vkd3d = com.orion.emu.core.DefaultVersion.VKD3D
                wrapper = Parts.put("dxwrapperConfig", wrapper, "vkd3dVersion", vkd3d)
            }
            if (vkd3d.isNotEmpty() && vkd3d != "None" && major(parts["version"].orEmpty()) == 1) {
                wrapper = Parts.put("dxwrapperConfig", wrapper, "version", DXVK_FOR_VKD3D)
            }
        }
        next["dxwrapperConfig"] = wrapper
    }

    companion object {
        const val DXML = "dxml"
        const val SYSTEM_DRIVER = "System"
        const val DXVK_FOR_VKD3D = "2.3.1"

        /** The major number of a version name such as "1.10.3-async". */
        fun major(version: String): Int? = Regex("(\\d+)\\.\\d+").find(version)?.groupValues?.get(1)?.toIntOrNull()
    }
}
