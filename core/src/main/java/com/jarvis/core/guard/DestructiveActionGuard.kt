package com.jarvis.core.guard

import com.jarvis.core.action.Action
import com.jarvis.core.action.ActionType

/**
 * The only confirmation in the product besides OTP/payment hand-over (spec 5.4): an irreversible
 * destructive action (delete_file, format, factory reset, uninstall) needs one spoken confirmation
 * before it runs. Nothing else is gated, refused or warned about.
 */
class DestructiveActionGuard {

    private val irreversibleShell = listOf(
        Regex("(^|[;&|\\s])rm\\s"),
        Regex("\\bpm\\s+uninstall\\b"),
        Regex("\\bcmd\\s+package\\s+uninstall\\b"),
        Regex("\\buninstall\\b"),
        Regex("\\bmkfs(\\.[a-z0-9]+)?\\b"),
        Regex("\\bformat\\b"),
        Regex("\\bsm\\s+partition\\b"),
        Regex("\\bwipe\\b"),
        Regex("--wipe_data"),
        Regex("\\bfactory[ _-]?reset\\b"),
        Regex("MASTER_CLEAR"),
        Regex("\\bdd\\s+if="),
    )

    fun requiresConfirmation(action: Action): Boolean = when (action.type) {
        ActionType.DELETE_FILE -> true
        ActionType.SHELL_ROOT -> isIrreversibleCommand(action.str("command").orEmpty())
        else -> false
    }

    fun isIrreversibleCommand(command: String): Boolean {
        val c = command.lowercase()
        return irreversibleShell.any { it.containsMatchIn(c) || it.containsMatchIn(command) }
    }

    /** Short description of what will happen, spoken in the confirmation question. */
    fun describe(action: Action): String = when (action.type) {
        ActionType.DELETE_FILE -> "delete ${action.str("path")}"
        ActionType.SHELL_ROOT -> "run as root: ${action.str("command")}"
        else -> action.name
    }
}

/** Asks the owner one spoken question and returns their decision, as judged by the model. */
fun interface Confirmer {
    suspend fun confirm(question: String): Boolean
}
