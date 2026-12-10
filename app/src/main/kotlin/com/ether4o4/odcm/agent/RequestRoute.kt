package com.ether4o4.odcm.agent

import com.ether4o4.odcm.core.AppCatalog

/** Conversation is the default. Only clear device requests get phone tools. */
internal object RequestRoute {
    private val chatPrefix = Regex("^/chat\\s", RegexOption.IGNORE_CASE)
    fun text(raw: String) = raw.replaceFirst(Regex("^/(chat|task|deep)\\s+", RegexOption.IGNORE_CASE), "").trim()
    fun deep(raw: String) = raw.startsWith("/deep ", true)
    fun phone(raw: String): Boolean {
        val request = raw.trim()
        if (chatPrefix.containsMatchIn(request)) return false
        if (request.startsWith("/task ", true)) return true
        val t = commandText(request)
        if (conversationalAction.containsMatchIn(t)) return false
        if (navigation(t, request) != null) return true
        return deviceAction.containsMatchIn(t) || screenQuestion.containsMatchIn(t)
    }

    private fun commandText(raw: String): String {
        var t = text(raw).lowercase().replace('\u2019', '\'').replace(Regex("\\s+"), " ")
        // Strip request wrappers, not arbitrary words from the middle of a conversation.
        repeat(3) { t = requestPrefix.replaceFirst(t, "") }
        return t.trimEnd('.', '!', '?').trimEnd()
    }

    private val requestPrefix = Regex("^(?:hey odcm[, ]+|odcm[, ]+|please[, ]+|(?:can|could|would|will) you (?:please )?|i (?:want|need) you to |i'd like you to |let's )")
    private val conversationalAction = Regex("^(?:open up (?:to|about|a little|a bit)\\b|call me\\b|go back to (?:what (?:you|i)|our conversation|that (?:point|idea))\\b)")
    // Questions about apps, feelings, plans, hypothetical/negated commands and unknown phrases
    // stay in chat. /task is the explicit override when a less common request needs tools.
    private val deviceAction = Regex(
        "^(?:(?:open|launch|tap|click|press|swipe|scroll|install|uninstall)\\s+" +
            "|go (?:back|home|to (?:the )?home screen)\\b|navigate to\\s+" +
            "|(?:show|read|check|describe|look at|summarize) (?:me )?(?:(?:my|the|this|current|latest|last) )?(?:screen|notifications?|clipboard|recent apps|quick settings)\\b" +
            "|(?:read|check) (?:my|the|latest|last) (?:messages?|texts?|emails?)\\b" +
            "|(?:take|capture) (?:a |the )?screenshot\\b" +
            "|(?:turn (?:on|off)|enable|disable) (?:the )?(?:wi-?fi|bluetooth|airplane mode|mobile data|flashlight|torch|do not disturb)\\b" +
            "|turn (?:the )?(?:wi-?fi|bluetooth|airplane mode|mobile data|flashlight|torch|do not disturb) (?:on|off)\\b" +
            "|(?:set|change|adjust) (?:the |my |an? )?(?:volume|brightness|alarm|timer)\\b" +
            "|(?:lock|mute|unmute) (?:the |my )?phone\\b" +
            "|(?:copy|paste|type|enter|select|delete|remove) (?:this|that|the|my|all|selected)\\s+" +
            "|send (?:a |an |the |this |that |my )?(?:message|text|email|photo|file)\\b" +
            "|(?:text|call|dial)\\s+|reply to (?:the |my )?(?:message|text|email)\\b" +
            "|(?:search|find) .+ (?:in|on|using) (?:the )?(?:browser|chrome|firefox|youtube|google|maps|phone)\\b)"
    )
    private val screenQuestion = Regex(
        "^(?:tell me )?(?:(?:what is|what's|what do you see|what can you see) (?:currently )?on (?:my|the|this) screen\\b" +
            "|(?:which|what) app (?:is this|am i (?:in|using))\\b)"
    )
    private val launchCommand = Regex("^(?:open(?: up)?|launch) (.+)$")

    private val openPanel = Regex("""(?:open |show(?: me)? (?:(?:my|the) )?)(recent apps|notifications|quick settings)""")
    private val directBack = Regex("""(?:go\s+)?back(?:,?\s+please)?[.!?]*""", RegexOption.IGNORE_CASE)

    private fun navigation(command: String, request: String): String? {
        // Require the full request to describe one navigation action.
        val action = command.removeSuffix(" please").trimEnd(',').trimEnd()
        return when (action) {
            "go home", "home", "go to home screen", "go to the home screen" -> "home"
            // "Can you go back?" may refer to the conversation. Short forms must be direct.
            "go back", "back" -> if (directBack.matches(text(request))) "back" else null
            "go back one screen", "go back to the previous screen" -> "back"
            "recents" -> "recents"
            else -> when (openPanel.matchEntire(action)?.groupValues?.get(1)) {
                "recent apps" -> "recents"
                "notifications" -> "notifications"
                "quick settings" -> "quick_settings"
                else -> null
            }
        }
    }

    fun local(raw: String, catalog: AppCatalog): Pair<String, Map<String, Any?>>? {
        val request = raw.trim()
        if (chatPrefix.containsMatchIn(request)) return null
        val command = commandText(request)
        if (conversationalAction.containsMatchIn(command)) return null
        navigation(command, request)?.let { return it to emptyMap() }
        val target = launchCommand.matchEntire(command)?.groupValues?.get(1) ?: return null
        val exact = catalog.apps.filter { it.packageName.equals(target, true) || it.label.equals(target, true) }
        val app = if (exact.isNotEmpty()) exact.singleOrNull() else {
            val spokenName = target.removeSuffix(" please").trimEnd(',').removeSuffix(" for me")
                .removeSuffix(" on my phone").removePrefix("the ").removePrefix("my ").removeSuffix(" app")
            // Speech recognizers may insert spaces in a brand name (e.g. "G mail").
            // Compare the entire label and require a unique match.
            val label = spokenName.replace(" ", "")
            catalog.apps.singleOrNull { it.label.replace(" ", "").equals(label, true) }
        } ?: return null
        return "open_app" to mapOf("name" to app.packageName)
    }
}

/** Still goes through TaskRunner's policy, fresh-screen checks, pause and approval handling. */
internal class LocalTaskModel(private val action: Pair<String, Map<String, Any?>>) : TaskModel {
    private var used = false
    private var result = "No action was confirmed."
    private var changed = false
    override fun addUserText(text: String) { if (text.startsWith("User follow-up:")) changed = true }
    override fun addToolResult(toolUseId: String, result: String, isError: Boolean) { this.result = result }
    override suspend fun next(): ModelDecision {
        if (changed) return ModelDecision(null, null, emptyMap(), "The local action was interrupted. Please send your updated task again.", "stop")
        if (used) return ModelDecision(null, null, emptyMap(), result, "stop")
        used = true
        return ModelDecision("local-action", action.first, action.second, "", "tool_calls")
    }
}
