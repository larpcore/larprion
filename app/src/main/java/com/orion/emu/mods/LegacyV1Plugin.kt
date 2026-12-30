package com.orion.emu.mods

import android.content.Context
import java.lang.reflect.InvocationTargetException

/** Adapter for legacy API v1 plugins that used the original fixed mod-manager interface. */
class LegacyV1Plugin(
    private val instance: Any,
    private val tool: ImportedTool,
) : ModToolPlugin {
    private fun call(method: String, vararg args: Any?): Any? {
        val methods = instance.javaClass.methods.filter { it.name == method && it.parameterCount == args.size && !it.isSynthetic }
        val target = methods.firstOrNull()
            ?: throw NoSuchMethodException("Legacy plugin has no $method(${args.size} args)")
        return try {
            target.invoke(instance, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    /** A V1 plugin may bundle its own copy of the info class; take it apart by its data-class components. */
    private fun toToolModInfo(value: Any): ToolModInfo? {
        (value as? ToolModInfo)?.let { return it }
        return runCatching {
            val components = (1..4).map { n ->
                value.javaClass.methods.firstOrNull { it.name == "component$n" && it.parameterCount == 0 }?.invoke(value)
                    ?: return null
            }
            ToolModInfo(components[0] as Int, components[1] as String, components[2] as Boolean, components[3] as Int)
        }.getOrNull()
    }

    override fun describe(): ToolDescriptor = ToolDescriptor(
        title = tool.title,
        game = GameMatcher(tool.gameTitle, tool.executables),
        sections = listOf(
            ToolSection("Mod installer", listOf(
                ToolRow("install", ToolRowType.PICK_ARCHIVE, "Install mod archive", "Choose a .zip or .7z mod package"),
                ToolRow("reinstall", ToolRowType.BUTTON, "Reinstall all mods", "Rebuild mod archives after a game update"),
            ))
        ),
    )

    override fun executeAction(
        context: Context, gameFolder: String, actionId: String, params: ToolActionParams, progress: ((Float) -> Unit)?,
    ): ToolActionResult? = when (actionId) {
        "install" -> {
            val path = params.path ?: error("No archive selected")
            call("installArchive", context, gameFolder, path, params.variation, progress)
            ToolActionResult("Mod installed")
        }
        "reinstall" -> {
            call("reinstallAll", context, gameFolder, progress)
            ToolActionResult("Mods reinstalled")
        }
        else -> null
    }

    override fun listMods(context: Context, gameFolder: String): List<ToolModInfo> {
        val raw = call("listMods", context, gameFolder) as? List<*> ?: return emptyList()
        return raw.mapNotNull { it?.let { v -> toToolModInfo(v) } }
    }

    override fun setEnabled(context: Context, gameFolder: String, archiveId: Int, enabled: Boolean, progress: ((Float) -> Unit)?) {
        call("setEnabled", context, gameFolder, archiveId, enabled, progress)
    }

    override fun uninstall(context: Context, gameFolder: String, archiveId: Int, progress: ((Float) -> Unit)?) {
        call("uninstall", context, gameFolder, archiveId, progress)
    }
}
