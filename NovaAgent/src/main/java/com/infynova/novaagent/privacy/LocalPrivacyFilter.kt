package com.infynova.novaagent.privacy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong
import java.util.regex.Pattern

data class PrivacyAuditEvent(
    val maskedText: String,
    val redactionSummary: String,
    val isLocalProcessed: Boolean = true,
    val timestamp: Long = System.currentTimeMillis(),
    val redactionCounts: Map<String, Int> = emptyMap(),
    val eventId: Long = 0L
)

object LocalPrivacyFilter {
    private data class Match(
        val start: Int,
        val end: Int,
        val replacement: String,
        val category: String,
        val priority: Int
    )

    private val eventSequence = AtomicLong()
    private val _auditEvents = MutableStateFlow<PrivacyAuditEvent?>(null)
    val auditEvents: StateFlow<PrivacyAuditEvent?> = _auditEvents.asStateFlow()

    private val EMAIL_PATTERN = Pattern.compile(
        "(?i)(?<![A-Z0-9._%+-])[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}(?![A-Z0-9.-])"
    )
    private val UPI_PATTERN = Pattern.compile(
        "(?i)(?<![A-Z0-9._%+-])[A-Z0-9][A-Z0-9._-]{1,63}@[A-Z][A-Z0-9.-]{1,63}(?![A-Z0-9.-])"
    )
    private val AADHAAR_PATTERN = Pattern.compile(
        "(?<!\\d)(?<!\\d[ -])(?:\\d{4}[ -]?){2}\\d{4}(?!\\d)(?![ -]\\d)"
    )
    private val PAN_PATTERN = Pattern.compile(
        "(?i)(?<![A-Z0-9])[A-Z]{5}\\d{4}[A-Z](?![A-Z0-9])"
    )
    private val CARD_PATTERN = Pattern.compile(
        "(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)"
    )
    private val PHONE_PATTERN = Pattern.compile(
        "(?<![\\p{L}\\p{N}])(?:\\+\\s?(?:\\d[ .()-]{0,2}){7,14}\\d|(?:\\d[ .()-]{0,2}){9,14}\\d)(?![\\p{L}\\p{N}])"
    )
    private val OTP_PATTERN = Pattern.compile(
        "(?<![\\p{L}\\p{N}./-])\\d{4,8}(?![\\p{L}\\p{N}./-])"
    )
    fun sanitize(input: String, isPasswordNode: Boolean = false): PrivacyAuditEvent {
        val event = if (isPasswordNode) {
            PrivacyAuditEvent(
                maskedText = "••••••••",
                redactionSummary = "MASKED: Password field | On-device",
                redactionCounts = mapOf("Password" to 1),
                eventId = eventSequence.incrementAndGet()
            )
        } else {
            sanitizeText(input)
        }
        _auditEvents.value = event
        return event
    }

    private fun sanitizeText(input: String): PrivacyAuditEvent {
        val matches = mutableListOf<Match>()
        addMatches(input, CARD_PATTERN, "Card", "[CARD_MASKED]", 0, matches) { value ->
            isValidLuhn(value.filter(Char::isDigit))
        }
        addMatches(input, AADHAAR_PATTERN, "AADHAAR", "[AADHAAR_MASKED]", 1, matches)
        addMatches(input, PAN_PATTERN, "PAN", "[PAN_MASKED]", 2, matches)
        addMatches(input, EMAIL_PATTERN, "Email", "[EMAIL_MASKED]", 3, matches)
        addMatches(input, UPI_PATTERN, "UPI", "[UPI_MASKED]", 4, matches)
        addMatches(input, PHONE_PATTERN, "Phone", "[PHONE_MASKED]", 5, matches) { value ->
            val digits = value.filter(Char::isDigit)
            val isInternational = value.trimStart().startsWith("+")
            digits.length in if (isInternational) 8..15 else 10..15
        }
        addMatches(input, OTP_PATTERN, "OTP", "[OTP_MASKED]", 6, matches)

        val selected = mutableListOf<Match>()
        var endOfLastMatch = 0
        for (match in matches.sortedWith(
            compareBy<Match> { it.start }
                .thenBy { it.priority }
                .thenByDescending { it.end - it.start }
        )) {
            if (match.start >= endOfLastMatch) {
                selected += match
                endOfLastMatch = match.end
            }
        }

        val counts = linkedMapOf<String, Int>()
        val maskedText = buildString(input.length) {
            var position = 0
            for (match in selected) {
                append(input, position, match.start)
                append(match.replacement)
                position = match.end
                counts[match.category] = (counts[match.category] ?: 0) + 1
            }
            append(input, position, input.length)
        }

        val summary = if (counts.isEmpty()) {
            "0 PII Detected | On-device"
        } else {
            "MASKED: ${counts.entries.joinToString(", ") { "${it.value} ${it.key}" }} | On-device"
        }

        return PrivacyAuditEvent(
            maskedText = maskedText,
            redactionSummary = summary,
            redactionCounts = counts.toMap(),
            eventId = eventSequence.incrementAndGet()
        )
    }

    private fun addMatches(
        input: String,
        pattern: Pattern,
        category: String,
        replacement: String,
        priority: Int,
        matches: MutableList<Match>,
        isValid: (String) -> Boolean = { true }
    ) {
        val matcher = pattern.matcher(input)
        while (matcher.find()) {
            val value = matcher.group()
            if (isValid(value)) {
                matches += Match(
                    start = matcher.start(),
                    end = matcher.end(),
                    replacement = replacement,
                    category = category,
                    priority = priority
                )
            }
        }
    }

    private fun isValidLuhn(number: String): Boolean {
        if (number.length !in 13..19) return false

        var sum = 0
        var doubleDigit = false
        for (index in number.lastIndex downTo 0) {
            var digit = number[index].digitToInt()
            if (doubleDigit) {
                digit *= 2
                if (digit > 9) digit -= 9
            }
            sum += digit
            doubleDigit = !doubleDigit
        }
        return sum % 10 == 0
    }
}
