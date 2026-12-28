package com.infynova.novaagent.privacy

import java.util.regex.Pattern

data class PrivacyAuditEvent(
    val maskedText: String,
    val redactionSummary: String,
    val isLocalProcessed: Boolean = true,
    val timestamp: Long = System.currentTimeMillis()
)

object LocalPrivacyFilter {
    private val PHONE_PATTERN = Pattern.compile("(\\+\\d{1,3}[- ]?)?\\d{10}|\\b\\d{3}[-. ]?\\d{3}[-. ]?\\d{4}\\b")
    private val OTP_PATTERN = Pattern.compile("\\b\\d{4,8}\\b")
    private val UPI_PATTERN = Pattern.compile("[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z]{2,64}")
    private val EMAIL_PATTERN = Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}")
    private val AADHAAR_PATTERN = Pattern.compile("\\b\\d{4}\\s?\\d{4}\\s?\\d{4}\\b")
    private val PAN_PATTERN = Pattern.compile("[A-Z]{5}[0-9]{4}[A-Z]{1}")
    private val CREDIT_CARD_PATTERN = Pattern.compile("\\b(?:\\d[ -]*?){13,19}\\b")

    fun sanitize(input: String, isPasswordNode: Boolean = false): PrivacyAuditEvent {
        if (isPasswordNode) {
            return PrivacyAuditEvent(
                maskedText = "••••••••",
                redactionSummary = "MASKED: Password field | 100% Local"
            )
        }

        var work = input
        var phoneCount = 0
        var otpCount = 0
        var upiCount = 0
        var emailCount = 0
        var aadhaarCount = 0
        var panCount = 0
        var ccCount = 0

        // Mask Aadhar
        val aadharMatcher = AADHAAR_PATTERN.matcher(work)
        val aadharSb = StringBuffer()
        while (aadharMatcher.find()) {
            aadhaarCount++
            aadharMatcher.appendReplacement(aadharSb, "[AADHAAR_MASKED]")
        }
        aadharMatcher.appendTail(aadharSb)
        work = aadharSb.toString()

        // Mask PAN
        val panMatcher = PAN_PATTERN.matcher(work)
        val panSb = StringBuffer()
        while (panMatcher.find()) {
            panCount++
            panMatcher.appendReplacement(panSb, "[PAN_MASKED]")
        }
        panMatcher.appendTail(panSb)
        work = panSb.toString()

        // Mask Credit Cards with Luhn validation
        val ccMatcher = CREDIT_CARD_PATTERN.matcher(work)
        val ccSb = StringBuffer()
        while (ccMatcher.find()) {
            val candidate = ccMatcher.group()
            val digitsOnly = candidate.replace(Regex("[^0-9]"), "")
            if (digitsOnly.length in 13..19 && isValidLuhn(digitsOnly)) {
                ccCount++
                ccMatcher.appendReplacement(ccSb, "[CARD_MASKED]")
            } else {
                ccMatcher.appendReplacement(ccSb, candidate)
            }
        }
        ccMatcher.appendTail(ccSb)
        work = ccSb.toString()

        // Mask UPI IDs
        val upiMatcher = UPI_PATTERN.matcher(work)
        val upiSb = StringBuffer()
        while (upiMatcher.find()) {
            upiCount++
            upiMatcher.appendReplacement(upiSb, "[UPI_MASKED]")
        }
        upiMatcher.appendTail(upiSb)
        work = upiSb.toString()

        // Mask Emails
        val emailMatcher = EMAIL_PATTERN.matcher(work)
        val emailSb = StringBuffer()
        while (emailMatcher.find()) {
            emailCount++
            emailMatcher.appendReplacement(emailSb, "[EMAIL_MASKED]")
        }
        emailMatcher.appendTail(emailSb)
        work = emailSb.toString()

        // Mask Phone Numbers
        val phoneMatcher = PHONE_PATTERN.matcher(work)
        val phoneSb = StringBuffer()
        while (phoneMatcher.find()) {
            phoneCount++
            phoneMatcher.appendReplacement(phoneSb, "[PHONE_MASKED]")
        }
        phoneMatcher.appendTail(phoneSb)
        work = phoneSb.toString()

        val summaries = mutableListOf<String>()
        if (phoneCount > 0) summaries.add("$phoneCount Phone")
        if (otpCount > 0) summaries.add("$otpCount OTP")
        if (upiCount > 0) summaries.add("$upiCount UPI")
        if (emailCount > 0) summaries.add("$emailCount Email")
        if (aadhaarCount > 0) summaries.add("$aadhaarCount Aadhaar")
        if (panCount > 0) summaries.add("$panCount PAN")
        if (ccCount > 0) summaries.add("$ccCount Card")

        val summaryStr = if (summaries.isEmpty()) {
            "0 PII Detected | 100% Local"
        } else {
            "MASKED: ${summaries.joinToString(", ")} | 100% Local"
        }

        return PrivacyAuditEvent(
            maskedText = work,
            redactionSummary = summaryStr
        )
    }

    private fun isValidLuhn(cardNumber: String): Boolean {
        var sum = 0
        var alternate = false
        for (i in cardNumber.length - 1 downTo 0) {
            var n = cardNumber[i].toString().toIntOrNull() ?: return false
            if (alternate) {
                n *= 2
                if (n > 9) {
                    n = (n % 10) + 1
                }
            }
            sum += n
            alternate = !alternate
        }
        return (sum % 10 == 0)
    }
}
