package com.infynova.novaagent.nlp

import java.util.Locale

enum class IntentCategory {
    SYSTEM_CONTROL,
    ALARM_TIMER,
    COMMUNICATION,
    NAVIGATION,
    MEMORY,
    NOTIFICATION_SUMMARY,
    SENSITIVE,
    GENERAL
}

enum class IntentAction {
    FLASHLIGHT_ON,
    FLASHLIGHT_OFF,
    WIFI_ON,
    WIFI_OFF,
    BLUETOOTH_ON,
    BLUETOOTH_OFF,
    DND_ON,
    DND_OFF,
    ADJUST_VOLUME,
    ADJUST_BRIGHTNESS,
    TOGGLE_BHARAT_MODE,
    SET_ALARM,
    SET_TIMER,
    PREPARE_MESSAGE,
    LOOKUP_CONTACT,
    LAUNCH_APP_SHORTCUT,
    CREATE_CALENDAR_EVENT,
    NAVIGATE,
    REMEMBER,
    SEARCH_MEMORY,
    SUMMARIZE_NOTIFICATIONS,
    UPI_HANDOFF,
    BLOCKED_SENSITIVE,
    UNMATCHED
}

enum class SensitiveIntentKind {
    NONE,
    PAYMENT,
    OTP,
    PASSWORD,
    DELETION
}

data class ParsedIntent(
    val category: IntentCategory,
    val action: IntentAction,
    val target: String? = null,
    val payload: String? = null,
    val requiresConfirmation: Boolean = false,
    val sensitiveKind: SensitiveIntentKind = SensitiveIntentKind.NONE
)

class MultilingualIntentParser {
    fun parse(command: String): ParsedIntent {
        val input = command.trim().replace(WHITESPACE, " ")
        if (input.isEmpty()) return unmatched()

        classifySensitiveIntent(input)?.let { return it }

        val normalized = input.lowercase(Locale.ROOT)
        parseSystemControl(input, normalized)?.let { return it }
        parseAlarmOrTimer(input, normalized)?.let { return it }
        parseNotifications(normalized)?.let { return it }
        parseMemory(input, normalized)?.let { return it }
        parseCalendar(input, normalized)?.let { return it }
        parseCommunication(input, normalized)?.let { return it }
        parseContactLookup(input, normalized)?.let { return it }
        parseNavigation(input, normalized)?.let { return it }
        parseAppShortcut(input, normalized)?.let { return it }
        return unmatched(target = input)
    }

    private fun classifySensitiveIntent(input: String): ParsedIntent? {
        val normalized = input.lowercase(Locale.ROOT)
        if (DELETE_WORD.containsMatchIn(normalized)) {
            return ParsedIntent(
                category = IntentCategory.SENSITIVE,
                action = IntentAction.BLOCKED_SENSITIVE,
                target = input,
                requiresConfirmation = true,
                sensitiveKind = SensitiveIntentKind.DELETION
            )
        }
        if (PASSWORD_WORD.containsMatchIn(normalized)) {
            return ParsedIntent(
                category = IntentCategory.SENSITIVE,
                action = IntentAction.BLOCKED_SENSITIVE,
                target = input,
                requiresConfirmation = true,
                sensitiveKind = SensitiveIntentKind.PASSWORD
            )
        }
        if (OTP_WORD.containsMatchIn(normalized)) {
            return ParsedIntent(
                category = IntentCategory.SENSITIVE,
                action = IntentAction.BLOCKED_SENSITIVE,
                target = input,
                requiresConfirmation = true,
                sensitiveKind = SensitiveIntentKind.OTP
            )
        }
        if (PAYMENT_WORD.containsMatchIn(normalized)) {
            return ParsedIntent(
                category = IntentCategory.SENSITIVE,
                action = IntentAction.UPI_HANDOFF,
                target = input,
                requiresConfirmation = true,
                sensitiveKind = SensitiveIntentKind.PAYMENT
            )
        }
        return null
    }

    private fun parseSystemControl(original: String, normalized: String): ParsedIntent? {
        if (containsAny(normalized, "flashlight", "torch", "टॉर्च", "बत्ती")) {
            return systemControl(
                if (containsAny(normalized, "off", "disable", "stop", "band", "बंद")) {
                    IntentAction.FLASHLIGHT_OFF
                } else {
                    IntentAction.FLASHLIGHT_ON
                }
            )
        }
        if (containsAny(normalized, "wi-fi", "wifi", "वाई-फाई")) {
            return systemControl(
                if (containsAny(normalized, "off", "disable", "band", "बंद")) {
                    IntentAction.WIFI_OFF
                } else {
                    IntentAction.WIFI_ON
                }
            )
        }
        if (containsAny(normalized, "bluetooth", "ब्लूटूथ")) {
            return systemControl(
                if (containsAny(normalized, "off", "disable", "band", "बंद")) {
                    IntentAction.BLUETOOTH_OFF
                } else {
                    IntentAction.BLUETOOTH_ON
                }
            )
        }
        if (containsAny(normalized, "dnd", "do not disturb", "silent mode", "साइलेंट", "मौन")) {
            return systemControl(
                if (containsAny(normalized, "off", "disable", "normal", "बंद")) {
                    IntentAction.DND_OFF
                } else {
                    IntentAction.DND_ON
                }
            )
        }
        if (containsAny(normalized, "brightness", "screen light", "roshni", "चमक", "रोशनी")) {
            val percentage = PERCENTAGE.find(normalized)?.groupValues?.getOrNull(1)
            return ParsedIntent(
                category = IntentCategory.SYSTEM_CONTROL,
                action = IntentAction.ADJUST_BRIGHTNESS,
                target = "screen",
                payload = percentage,
                requiresConfirmation = false
            )
        }
        if (containsAny(normalized, "volume", "sound", "awaz", "आवाज़", "आवाज")) {
            return ParsedIntent(
                category = IntentCategory.SYSTEM_CONTROL,
                action = IntentAction.ADJUST_VOLUME,
                target = "media",
                payload = when {
                    containsAny(normalized, "unmute", "बोल", "चालू") -> "unmute"
                    containsAny(normalized, "down", "lower", "decrease", "quieter", "कम") -> "down"
                    containsAny(normalized, "up", "raise", "increase", "louder", "ज़्यादा") -> "up"
                    containsAny(normalized, "mute", "silence", "बंद") -> "mute"
                    else -> null
                }
            )
        }
        if (containsAny(normalized, "bharat mode", "bharat-mode", "भारत मोड")) {
            return systemControl(IntentAction.TOGGLE_BHARAT_MODE)
        }
        return null
    }

    private fun parseAlarmOrTimer(original: String, normalized: String): ParsedIntent? {
        if (containsAny(normalized, "timer", "countdown", "टाइमर", "घड़ी")) {
            val duration = TIMER_DURATION.find(normalized)
            return ParsedIntent(
                category = IntentCategory.ALARM_TIMER,
                action = IntentAction.SET_TIMER,
                target = "timer",
                payload = duration?.groupValues?.getOrNull(1)?.let {
                    "${it} ${duration.groupValues[2]}"
                },
                requiresConfirmation = duration == null
            )
        }
        if (containsAny(normalized, "alarm", "wake me", "alarm lagao", "अलार्म", "जगाना")) {
            val time = ALARM_TIME.find(normalized)?.value
            return ParsedIntent(
                category = IntentCategory.ALARM_TIMER,
                action = IntentAction.SET_ALARM,
                target = "alarm",
                payload = time,
                requiresConfirmation = time == null
            )
        }
        return null
    }

    private fun parseNotifications(normalized: String): ParsedIntent? {
        if (
            containsAny(normalized, "notification", "notifications", "सूचना", "नोटिफिकेशन") &&
            containsAny(normalized, "summarize", "summary", "digest", "सारांश", "बताओ")
        ) {
            return ParsedIntent(
                category = IntentCategory.NOTIFICATION_SUMMARY,
                action = IntentAction.SUMMARIZE_NOTIFICATIONS,
                target = "notifications"
            )
        }
        return null
    }

    private fun parseAppShortcut(original: String, normalized: String): ParsedIntent? {
        val match = APP_SHORTCUT_COMMAND.find(normalized) ?: return null
        val target = original.substring(match.range.last + 1).trim()
            .replaceFirst(OPTIONAL_APP_PREFIX, "")
            .trim()
        if (target.isBlank()) return null
        return ParsedIntent(
            category = IntentCategory.GENERAL,
            action = IntentAction.LAUNCH_APP_SHORTCUT,
            target = target
        )
    }

    private fun parseMemory(original: String, normalized: String): ParsedIntent? {
        if (containsAny(normalized, "remember", "yaad rakh", "याद रख")) {
            val content = original.substringAfterMatch(REMEMBER_PREFIX)?.trim().orEmpty()
            return ParsedIntent(
                category = IntentCategory.MEMORY,
                action = IntentAction.REMEMBER,
                target = "note",
                payload = content.ifEmpty { null },
                requiresConfirmation = content.isEmpty()
            )
        }
        if (
            containsAny(normalized, "show", "find", "search", "dikhao", "दिखाओ") &&
            containsAny(normalized, "screenshot", "note", "memory", "याद", "स्क्रीनशॉट", "नोट")
        ) {
            val query = original
                .replaceFirst(SEARCH_COMMAND_PREFIX, "")
                .replace(SEARCH_FILLER, " ")
                .replace(WHITESPACE, " ")
                .trim()
            return ParsedIntent(
                category = IntentCategory.MEMORY,
                action = IntentAction.SEARCH_MEMORY,
                target = "memory",
                payload = query
            )
        }
        return null
    }

    private fun parseCommunication(original: String, normalized: String): ParsedIntent? {
        if (!containsAny(normalized, "message", "text", "whatsapp", "व्हाट्सएप")) return null
        val messageMatch = WHATSAPP_MESSAGE.find(original)
        if (messageMatch != null) {
            return ParsedIntent(
                category = IntentCategory.COMMUNICATION,
                action = IntentAction.PREPARE_MESSAGE,
                target = messageMatch.groupValues[1].trim(),
                payload = messageMatch.groupValues[2].trim(),
                requiresConfirmation = true
            )
        }
        return ParsedIntent(
            category = IntentCategory.COMMUNICATION,
            action = IntentAction.PREPARE_MESSAGE,
            target = null,
            payload = original,
            requiresConfirmation = true
        )
    }

    private fun parseCalendar(original: String, normalized: String): ParsedIntent? {
        if (
            containsAny(normalized, "calendar", "meeting", "appointment", "event") &&
            containsAny(normalized, "add", "create", "schedule", "book")
        ) {
            return ParsedIntent(
                category = IntentCategory.COMMUNICATION,
                action = IntentAction.CREATE_CALENDAR_EVENT,
                target = "calendar",
                payload = original,
                requiresConfirmation = true
            )
        }
        return null
    }

    private fun parseContactLookup(original: String, normalized: String): ParsedIntent? {
        if (
            containsAny(normalized, "contact", "phone number", "call") &&
            !containsAny(normalized, "message", "whatsapp", "text")
        ) {
            val name = original.substringAfterLast(' ').trim()
            return ParsedIntent(
                category = IntentCategory.COMMUNICATION,
                action = IntentAction.LOOKUP_CONTACT,
                target = name.takeIf(String::isNotBlank),
                requiresConfirmation = false
            )
        }
        return null
    }

    private fun parseNavigation(original: String, normalized: String): ParsedIntent? {
        if (!containsAny(normalized, "navigate", "directions", "map", "route", "rasta", "रास्ता")) {
            return null
        }
        val destination = DESTINATION.find(original)?.groupValues?.getOrNull(1)?.trim()
        return ParsedIntent(
            category = IntentCategory.NAVIGATION,
            action = IntentAction.NAVIGATE,
            target = destination,
            requiresConfirmation = destination == null
        )
    }

    private fun systemControl(action: IntentAction) = ParsedIntent(
        category = IntentCategory.SYSTEM_CONTROL,
        action = action
    )

    private fun unmatched(target: String? = null) = ParsedIntent(
        category = IntentCategory.GENERAL,
        action = IntentAction.UNMATCHED,
        target = target
    )

    private fun containsAny(value: String, vararg phrases: String): Boolean =
        phrases.any(value::contains)

    private fun String.substringAfterMatch(pattern: Regex): String? {
        val match = pattern.find(this) ?: return null
        return substring(match.range.last + 1)
    }

    companion object {
        private val WHITESPACE = Regex("\\s+")
        private val APP_SHORTCUT_COMMAND = Regex("^(?:open|launch|start|run)\\s+")
        private val OPTIONAL_APP_PREFIX = Regex("(?i)^app\\s+")
        private val PERCENTAGE = Regex("(?:to\\s*)?(\\d{1,3})\\s*(?:%|percent|प्रतिशत)")
        private val TIMER_DURATION = Regex(
            "(\\d{1,4})\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?|सेकंड|मिनट|घंटे?)"
        )
        private val ALARM_TIME = Regex(
            "(?<!\\d)(\\d{1,2})(?::(\\d{2}))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?" +
                "(?:\\s*(?:baje|बजे))?(?!\\d)",
            RegexOption.IGNORE_CASE
        )
        private val WHATSAPP_MESSAGE = Regex(
            "(?i)(?:message|text)\\s+(.+?)\\s+(?:on\\s+)?(?:whatsapp|व्हाट्सएप)\\s+(.+)"
        )
        private val DESTINATION = Regex(
            "(?i)(?:navigate|directions|route|map|rasta|रास्ता)\\s+(?:to\\s+|तक\\s+)?" +
                "(.+?)(?:\\s+(?:on\\s+)?(?:map|google maps))?$"
        )
        private val REMEMBER_PREFIX = Regex(
            "(?i)(?:remember(?:\\s+this)?|yaad\\s+rakh|याद\\s+रख(?:ो)?)\\s*[:,-]?"
        )
        private val SEARCH_COMMAND_PREFIX =
            Regex("(?i)^(?:show|find|search|dikhao|दिखाओ)\\s+")
        private val SEARCH_FILLER = Regex(
            "(?i)\\b(?:yesterday(?:'s)?|today(?:'s)?|from|on|my|the|a|please|dikhao)\\b|" +
                "कल|का|के|की|मेरा|मेरी|दिखाओ"
        )
        private val DELETE_WORD = Regex(
            "(?i)\\b(delete|erase|remove|wipe|clear|format|destroy)\\b|मिटा|हटाओ|डिलीट"
        )
        private val PASSWORD_WORD = Regex(
            "(?i)\\b(password|passcode|pin|pass phrase|secret phrase)\\b|पासवर्ड"
        )
        private val OTP_WORD = Regex(
            "(?i)\\b(otp|one[ -]?time password|verification code|security code)\\b|ओटीपी"
        )
        private val PAYMENT_WORD = Regex(
            "(?i)\\b(payment|transfer|upi|bank|banking|transaction|send money)\\b|" +
                "\\bpay(?:\\s+(?:\\d|[$₹]|rs\\.?|to|for|via))|" +
                "भुगतान|पैसे भेज"
        )
    }
}
