package com.orion.emu.mods

import android.content.Context

const val MOD_TOOL_API = 6
const val MIN_TOOL_API = 1

data class ToolModInfo(val archiveId: Int, val name: String, val enabled: Boolean, val version: Int)
data class ToolInstallResult(val archiveId: Int, val name: String)
class ToolVariationRequired(
    val names: List<String>,
    val descriptions: List<String> = emptyList(),
) : Exception("Choose a variation") {
    constructor(names: List<String>) : this(names, emptyList())
}

data class GameMatcher(val title: String, val executables: List<String>)

enum class ToolRowType {
    BUTTON, PICK_ARCHIVE, PICK_FOLDER, PICK_FILE, IMAGE, INFO,
    TOGGLE, TEXT_INPUT, NUMBER_INPUT, DROPDOWN,
}

data class ToolRow(
    val id: String,
    val type: ToolRowType,
    val label: String,
    val detail: String? = null,
    val value: String? = null,
    val options: List<String> = emptyList(),
    val key: String? = null,
    val confirm: String? = null,
) {
    constructor(id: String, type: ToolRowType, label: String, detail: String?, value: String?, options: List<String>, key: String?) : this(id, type, label, detail, value, options, key, null)
}

data class ToolListItem(
    val id: String,
    val title: String,
    val detail: String? = null,
    val checked: Boolean? = null,
    val actions: List<ToolRow> = emptyList(),
    val reorder: Boolean = false,
    val value: String? = null,
    val editable: Boolean = false,
) {
    constructor(id: String, title: String, detail: String?, checked: Boolean?, actions: List<ToolRow>, reorder: Boolean) : this(id, title, detail, checked, actions, reorder, null, false)
    constructor(id: String, title: String, detail: String?, checked: Boolean?, actions: List<ToolRow>) : this(id, title, detail, checked, actions, false, null, false)
}

data class ToolList(
    val id: String,
    val title: String,
    val emptyText: String = "Nothing here",
)

data class ToolSection(val title: String, val rows: List<ToolRow> = emptyList())

data class ToolPage(
    val id: String,
    val title: String,
    val sections: List<ToolSection> = emptyList(),
    val lists: List<ToolList> = emptyList(),
)

data class ToolDescriptor(
    val title: String,
    val game: GameMatcher,
    val sections: List<ToolSection>,
    val lists: List<ToolList> = emptyList(),
    val pages: List<ToolPage> = emptyList(),
) {
    constructor(title: String, game: GameMatcher, sections: List<ToolSection>) : this(title, game, sections, emptyList(), emptyList())
    constructor(title: String, game: GameMatcher, sections: List<ToolSection>, lists: List<ToolList>) : this(title, game, sections, lists, emptyList())
}

data class ToolActionParams(
    val path: String? = null,
    val variation: String? = null,
    val text: String? = null,
    val flag: Boolean? = null,
    val number: Int? = null,
    val key: String? = null,
    val itemId: String? = null,
) {
    constructor(path: String?, variation: String?, text: String?, flag: Boolean?, number: Int?, key: String?) : this(path, variation, text, flag, number, key, null)
}

data class ToolProgress(val percent: Float? = null, val label: String? = null)

data class ToolActionResult(
    val message: String? = null,
    val refresh: Boolean = true,
    val exportFileName: String? = null,
    val exportBytes: ByteArray? = null,
    val logs: List<String> = emptyList(),
) {
    constructor(message: String?, refresh: Boolean) : this(message, refresh, null, null, emptyList())
    constructor(message: String?, refresh: Boolean, exportFileName: String?, exportBytes: ByteArray?) : this(message, refresh, exportFileName, exportBytes, emptyList())
}

interface ModToolPlugin {
    fun describe(): ToolDescriptor

    fun executeAction(
        context: Context,
        gameFolder: String,
        actionId: String,
        params: ToolActionParams,
        progress: ((Float) -> Unit)?,
    ): ToolActionResult?

    fun listMods(context: Context, gameFolder: String): List<ToolModInfo>
    fun setEnabled(context: Context, gameFolder: String, archiveId: Int, enabled: Boolean, progress: ((Float) -> Unit)?)
    fun uninstall(context: Context, gameFolder: String, archiveId: Int, progress: ((Float) -> Unit)?)
}

interface ModToolListPlugin {
    fun listItems(context: Context, gameFolder: String, listId: String): List<ToolListItem>
}

interface ModToolMediaPlugin {
    fun image(context: Context, gameFolder: String, rowId: String): ByteArray?
}

interface ModToolOrderPlugin {
    fun moveItem(context: Context, gameFolder: String, listId: String, itemId: String, delta: Int): Boolean
}

interface ModToolListEditPlugin {
    fun editItem(context: Context, gameFolder: String, listId: String, itemId: String, text: String): Boolean
}

interface ModToolAdvancedPlugin {
    fun executeActionAdvanced(
        context: Context,
        gameFolder: String,
        actionId: String,
        params: ToolActionParams,
        progress: (ToolProgress) -> Unit,
        cancelled: () -> Boolean,
    ): ToolActionResult?
}
