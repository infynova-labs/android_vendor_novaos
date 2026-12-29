package com.infynova.novaagent.privacy

import android.content.Context
import android.content.SharedPreferences
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong
import java.util.regex.Pattern
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PrivacyStats(
    val totalPiiMasked: Long = 0L,
    val sensitiveBytesKeptLocal: Long = 0L,
    val trackersBlocked: Long = 0L
)

data class PrivacyAuditEvent(
    val maskedText: String,
    val redactionSummary: String,
    val isLocalProcessed: Boolean = true,
    val timestamp: Long = System.currentTimeMillis(),
    val redactionCounts: Map<String, Int> = emptyMap(),
    val eventId: Long = 0L,
    val maskedPiiBytes: Long = 0L
) {
    val piiMaskedCount: Int
        get() = redactionCounts.values.sum()
}

object LocalPrivacyFilter {
    private data class Match(
        val start: Int,
        val end: Int,
        val replacement: String,
        val category: String,
        val priority: Int
    )

    private val lock = Any()
    private val eventSequence = AtomicLong()
    private var preferences: SharedPreferences? = null
    private val _auditEvents = MutableStateFlow<PrivacyAuditEvent?>(null)
    private val _stats = MutableStateFlow(PrivacyStats())

    val auditEvents: StateFlow<PrivacyAuditEvent?> = _auditEvents.asStateFlow()
    val stats: StateFlow<PrivacyStats> = _stats.asStateFlow()

    private val UPI_PATTERN = Pattern.compile(
        "(?i)(?<![A-Z0-9._%+-])[A-Z0-9][A-Z0-9._-]{1,63}@" +
            "(?:upi|okicici|oksbi|okhdfcbank|okaxis|ybl|paytm|ibl|axl|sbi|icici|" +
            "hdfcbank|pnb|barodampay|kotak|indus|rbl|federal|idfcfirst|yesbank|" +
            "citi|dbs|hsbc|sc|freecharge|apl|waicici|waaxis|wahdfcbank)" +
            "(?![A-Z0-9.-])"
    )
    private val EMAIL_PATTERN = Pattern.compile(
        "(?i)(?<![A-Z0-9._%+-])[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}" +
            "(?![A-Z0-9.-])"
    )
    private val CARD_PATTERN = Pattern.compile(
        "(?<!\\d)(?:\\d[ -]?){12,18}\\d(?!\\d)"
    )
    private val AADHAAR_PATTERN = Pattern.compile(
        "(?<!\\d)(?:\\d[ -]?){11}\\d(?!\\d)"
    )
    private val PAN_PATTERN = Pattern.compile(
        "(?i)(?<![A-Z0-9])[A-Z]{5}\\d{4}[A-Z](?![A-Z0-9])"
    )
    private val PHONE_PATTERN = Pattern.compile(
        "(?<![\\p{L}\\p{N}])\\+?\\d[\\d .()\\-]{7,20}\\d(?![\\p{L}\\p{N}])"
    )
    private val OTP_PATTERN = Pattern.compile(
        "(?<![\\p{L}\\p{N}./-])\\d{4,8}(?![\\p{L}\\p{N}./-])"
    )
    private val PASSWORD_VALUE_PATTERN = Pattern.compile(
        "(?i)(?<![A-Z0-9])(?:password|passcode|pwd|secret(?:\\s+key)?)\\b" +
            "\\s*(?:[:=]|\\bis\\b)\\s*\\S+"
    )
    private val PIN_VALUE_PATTERN = Pattern.compile(
        "(?i)(?<![A-Z0-9])pin\\b\\s*(?:[:=]|\\bis\\b)\\s*\\S+"
    )
    private val LABELED_OTP_PATTERN = Pattern.compile(
        "(?i)(?<![A-Z0-9])otp\\b\\s*(?:[:=]|\\bis\\b)\\s*\\S+"
    )

    fun initialize(context: Context) {
        synchronized(lock) {
            preferences = context.applicationContext.getSharedPreferences(
                PREFERENCES_NAME,
                Context.MODE_PRIVATE
            )
            val store = preferences ?: return
            _stats.value = PrivacyStats(
                totalPiiMasked = store.getLong(KEY_TOTAL_PII_MASKED, 0L),
                sensitiveBytesKeptLocal = store.getLong(KEY_SENSITIVE_BYTES_KEPT_LOCAL, 0L),
                trackersBlocked = store.getLong(KEY_TRACKERS_BLOCKED, 0L)
            )
        }
    }

    fun sanitize(input: String, isPasswordNode: Boolean = false): PrivacyAuditEvent {
        val event = if (isPasswordNode) {
            PrivacyAuditEvent(
                maskedText = REDACTED_PASSWORD,
                redactionSummary = "Masked password field locally",
                redactionCounts = mapOf(CATEGORY_PASSWORD to 1),
                eventId = eventSequence.incrementAndGet(),
                maskedPiiBytes = input.toByteArray(StandardCharsets.UTF_8).size.toLong()
            )
        } else {
            sanitizeText(input)
        }
        _auditEvents.value = event
        persistMaskedStats(event.piiMaskedCount, event.maskedPiiBytes)
        return event
    }

    fun recordTrackersBlocked(count: Int = 1) {
        require(count >= 0) { "Tracker count cannot be negative." }
        synchronized(lock) {
            val updated = _stats.value.copy(
                trackersBlocked = saturatingAdd(_stats.value.trackersBlocked, count.toLong())
            )
            _stats.value = updated
            preferences?.edit()
                ?.putLong(KEY_TRACKERS_BLOCKED, updated.trackersBlocked)
                ?.apply()
        }
    }

    fun resetStats() {
        synchronized(lock) {
            _stats.value = PrivacyStats()
            preferences?.edit()?.clear()?.apply()
        }
    }

    private fun sanitizeText(input: String): PrivacyAuditEvent {
        if (input.isEmpty()) {
            return PrivacyAuditEvent(
                maskedText = input,
                redactionSummary = "No sensitive data detected",
                eventId = eventSequence.incrementAndGet()
            )
        }

        val matches = mutableListOf<Match>()
        addMatches(input, UPI_PATTERN, CATEGORY_UPI, REDACTED_UPI, 0, matches)
        addMatches(input, CARD_PATTERN, CATEGORY_CARD, REDACTED_CARD, 1, matches) { value ->
            isValidLuhn(value.filter(Char::isDigit))
        }
        addMatches(input, AADHAAR_PATTERN, CATEGORY_AADHAAR, REDACTED_AADHAAR, 2, matches)
        addMatches(input, PAN_PATTERN, CATEGORY_PAN, REDACTED_PAN, 3, matches)
        addMatches(input, EMAIL_PATTERN, CATEGORY_EMAIL, REDACTED_EMAIL, 4, matches)
        addMatches(input, PASSWORD_VALUE_PATTERN, CATEGORY_PASSWORD, REDACTED_PASSWORD, 5, matches)
        addMatches(input, PIN_VALUE_PATTERN, CATEGORY_PIN, REDACTED_PIN, 6, matches)
        addMatches(input, LABELED_OTP_PATTERN, CATEGORY_OTP, REDACTED_OTP, 7, matches)
        addMatches(input, PHONE_PATTERN, CATEGORY_PHONE, REDACTED_PHONE, 8, matches) { value ->
            val digits = value.filter(Char::isDigit)
            if (value.trimStart().startsWith("+")) digits.length in 8..15 else digits.length == 10
        }
        addMatches(input, OTP_PATTERN, CATEGORY_OTP, REDACTED_OTP, 9, matches)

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
        var maskedBytes = 0L
        val maskedText = buildString(input.length) {
            var position = 0
            for (match in selected) {
                append(input, position, match.start)
                append(match.replacement)
                maskedBytes = saturatingAdd(
                    maskedBytes,
                    input.substring(match.start, match.end)
                        .toByteArray(StandardCharsets.UTF_8).size.toLong()
                )
                counts[match.category] = (counts[match.category] ?: 0) + 1
                position = match.end
            }
            append(input, position, input.length)
        }

        return PrivacyAuditEvent(
            maskedText = maskedText,
            redactionSummary = if (counts.isEmpty()) {
                "No sensitive data detected"
            } else {
                "Masked locally: ${counts.entries.joinToString { "${it.value} ${it.key}" }}"
            },
            redactionCounts = counts.toMap(),
            eventId = eventSequence.incrementAndGet(),
            maskedPiiBytes = maskedBytes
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

    private fun persistMaskedStats(maskedCount: Int, maskedBytes: Long) {
        if (maskedCount == 0 && maskedBytes == 0L) return
        synchronized(lock) {
            val current = _stats.value
            val updated = current.copy(
                totalPiiMasked = saturatingAdd(current.totalPiiMasked, maskedCount.toLong()),
                sensitiveBytesKeptLocal = saturatingAdd(
                    current.sensitiveBytesKeptLocal,
                    maskedBytes
                )
            )
            _stats.value = updated
            preferences?.edit()
                ?.putLong(KEY_TOTAL_PII_MASKED, updated.totalPiiMasked)
                ?.putLong(KEY_SENSITIVE_BYTES_KEPT_LOCAL, updated.sensitiveBytesKeptLocal)
                ?.apply()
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

    private fun saturatingAdd(left: Long, right: Long): Long =
        if (right > 0L && left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right

    private const val PREFERENCES_NAME = "instinct_privacy_stats"
    private const val KEY_TOTAL_PII_MASKED = "total_pii_masked"
    // Keep the existing key so telemetry survives upgrades.
    private const val KEY_SENSITIVE_BYTES_KEPT_LOCAL = "cloud_bytes_saved"
    private const val KEY_TRACKERS_BLOCKED = "trackers_blocked"

    private const val CATEGORY_AADHAAR = "AADHAAR"
    private const val CATEGORY_CARD = "CARD"
    private const val CATEGORY_EMAIL = "EMAIL"
    private const val CATEGORY_OTP = "OTP"
    private const val CATEGORY_PAN = "PAN"
    private const val CATEGORY_PASSWORD = "PASSWORD"
    private const val CATEGORY_PIN = "PIN"
    private const val CATEGORY_PHONE = "PHONE"
    private const val CATEGORY_UPI = "UPI"

    private const val REDACTED_AADHAAR = "[REDACTED_AADHAAR]"
    private const val REDACTED_CARD = "[REDACTED_CARD]"
    private const val REDACTED_EMAIL = "[REDACTED_EMAIL]"
    private const val REDACTED_OTP = "[REDACTED_OTP]"
    private const val REDACTED_PAN = "[REDACTED_PAN]"
    private const val REDACTED_PASSWORD = "[REDACTED_PASSWORD]"
    private const val REDACTED_PIN = "[REDACTED_PIN]"
    private const val REDACTED_PHONE = "[REDACTED_PHONE]"
    private const val REDACTED_UPI = "[REDACTED_UPI]"
}
