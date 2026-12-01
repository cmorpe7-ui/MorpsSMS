package com.morps.sms.util

import androidx.collection.LruCache
import com.morps.sms.ml.BayesClassifier
import java.util.regex.Pattern

data class UrlInspection(
    val url: String,
    val isShortener: Boolean,
    val isSuspiciousTld: Boolean,
    val isHttpInsecure: Boolean,
    val riskLevel: String, // "High", "Medium", "Safe"
    val warningReason: String?
)

data class TransactionInfo(
    val amount: String,
    val currency: String,
    val serviceOrMerchant: String?,
    val timestamp: Long
)

enum class MessageCategory(val title: String) {
    ALL("All"),
    PERSONAL("Personal"),
    TRANSACTIONS("Transactions"),
    PROMOTIONS("Promos"),
    STARRED("Starred")
}

object SmartMessageAnalyzer {

    // Multi-tier regex patterns for diverse OTP/verification message formats
    private val OTP_PATTERNS = listOf(
        // Google G-XXXXXX or explicit labeled codes (e.g. "code: 123456", "OTP: 123456")
        Pattern.compile("""(?i)\b(?:g-|code:?\s*|otp:?\s*|pin:?\s*|token:?\s*|passcode:?\s*)(\d{4,8})\b"""),
        // Keyword followed by code within 40 characters (e.g. "Your verification code for Netflix is 492102")
        Pattern.compile("""(?i)(?:verification code|security code|auth(?:entication)? code|one-time (?:pin|code|password)|passcode|login code|otp|pin|token|code)[^\d]{1,40}?(\b\d{4,8}\b)"""),
        // Code followed by keyword within 40 characters (e.g. "123456 is your authentication code")
        Pattern.compile("""(?i)(\b\d{4,8}\b)[^\d]{1,40}?(?:is your|is the|to verify|verification|code|pin|otp|passcode|secret)"""),
        // Action phrases: "Use 123456 to verify/login/confirm"
        Pattern.compile("""(?i)(?:use|enter|input)[^\d]{1,20}?(\b\d{4,8}\b)[^\d]{1,30}?(?:verify|login|log in|confirm|auth)"""),
        // Filipino / regional language formats
        Pattern.compile("""(?i)(?:kod|kumpirmahin|iyong code)[^\d]{1,30}?(\b\d{4,8}\b)""")
    )

    private val DIGIT_CANDIDATE_REGEX = Regex("""\b\d{4,8}\b""")
    private val YEAR_STRINGS = setOf("2024", "2025", "2026", "2027")

    private val URL_REGEX = Pattern.compile(
        """((?:https?://|www\.)[^\s/$.?#][^\s]*|(?:bit\.ly|tinyurl(?:\.[a-z]{2,})?|t\.me|cutt\.ly|shorturl(?:\.[a-z]{2,})?|is\.gd|rb\.gy|wa\.me|v\.gd|shor\.by|tiny\.cc|rebrand\.ly|s\.id|ow\.ly|bit\.do|gg\.gg|app\.link|shorten\.is|t\.ly)/[^\s]*|(?:[a-zA-Z0-9-]+\.)+(?:top|xyz|club|click|buzz|vip|work|live|link|rest|icu|cam|cyou|shop|cc|site|fun|online|pro|asia|pw|bar|cloud|one|win|bet|games|phdula)(?:/[^\s]*)?)""",
        Pattern.CASE_INSENSITIVE
    )

    private val PH_LOCAL_MOBILE_REGEX = Regex("""^09\d{9}$""")
    private val PH_INTL_MOBILE_REGEX = Regex("""^639\d{9}$""")
    private val STRIP_PHONE_CHARS_REGEX = Regex("""[\s()-]""")

    private val TRANSACTION_KEYWORDS = listOf(
        "received", "sent", "paid", "payment", "transferred", "withdrawn",
        "deposited", "debited", "credited", "cash in", "balance", "receipt",
        "ref no", "reference no", "php", "₱"
    )

    private val PROMO_KEYWORDS = listOf(
        "promo", "discount", "sale", "voucher", "off", "free", "win", "exclusive",
        "unli", "load", "claim", "deal", "cashback", "reward"
    )

    // Ultra-fast in-memory LRU caches
    private val otpCache = LruCache<String, String>(200)
    private val urlCache = LruCache<String, List<UrlInspection>>(200)
    private val bankImpersonationCache = LruCache<String, Boolean>(200)
    private val categoryCache = LruCache<String, MessageCategory>(300)

    private val TRANSACTION_REGEX = Pattern.compile(
        """(?:(?:PHP|Php|php|₱)\s*([\d,]+\.?\d*)|([\d,]+\.?\d*)\s*(?:PHP|Php|php|₱))"""
    )

    /**
     * Normalizes Philippine mobile numbers (e.g. "0917-123-4567" -> "+639171234567")
     * while preserving alphanumeric commercial sender IDs (e.g. "GCash", "BDO").
     */
    fun normalizeAddress(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.any { it.isLetter() }) return trimmed

        val stripped = trimmed.replace(STRIP_PHONE_CHARS_REGEX, "")
        return when {
            PH_LOCAL_MOBILE_REGEX.matches(stripped) -> "+63${stripped.substring(1)}"
            PH_INTL_MOBILE_REGEX.matches(stripped) -> "+$stripped"
            else -> stripped
        }
    }

    /**
     * Extracts OTP / verification code with zero-latency fast-path.
     */
    fun extractOtp(body: String): String? {
        if (body.length < 4 || body.none { it.isDigit() }) return null

        val lower = body.lowercase()
        // Fast-path: Skip regex entirely if no verification keywords exist
        val hasOtpKeyword = lower.contains("code") || lower.contains("otp") ||
                lower.contains("pin") || lower.contains("verif") ||
                lower.contains("passcode") || lower.contains("auth") ||
                lower.contains("one-time") || lower.contains("onetime") ||
                lower.contains("security") || lower.contains("token") ||
                lower.contains("código") || lower.contains("kod") ||
                lower.contains("kumpirma") || lower.contains("g-")
        if (!hasOtpKeyword) {
            return null
        }

        otpCache.get(body)?.let { return it }

        // 1. Try structured high-confidence regex patterns
        for (pattern in OTP_PATTERNS) {
            val matcher = pattern.matcher(body)
            if (matcher.find()) {
                val code = matcher.group(1)
                if (code != null && code.length in 4..8) {
                    otpCache.put(body, code)
                    return code
                }
            }
        }

        // 2. Fallback heuristic: If message clearly has verification intent and exactly one 4-8 digit number
        val candidates = DIGIT_CANDIDATE_REGEX.findAll(body).map { it.value }.toList()
        val nonYears = candidates.filter { it !in YEAR_STRINGS }
        val bestCandidate = when {
            nonYears.size == 1 -> nonYears.first()
            candidates.size == 1 -> candidates.first()
            else -> null
        }

        if (bestCandidate != null) {
            otpCache.put(body, bestCandidate)
            return bestCandidate
        }

        return null
    }

    /**
     * Inspects URLs in message body with zero-latency fast-path.
     */
    fun inspectUrls(body: String): List<UrlInspection> {
        val hasScheme = body.contains("http://", ignoreCase = true) ||
            body.contains("https://", ignoreCase = true) ||
            body.contains("www.", ignoreCase = true)
        if (!hasScheme &&
            !BayesClassifier.URL_SHORTENER_REGEX.containsMatchIn(body) &&
            !BayesClassifier.SUSPICIOUS_TLD_REGEX.containsMatchIn(body)
        ) {
            return emptyList()
        }

        urlCache.get(body)?.let { return it }

        val results = mutableListOf<UrlInspection>()
        val matcher = URL_REGEX.matcher(body)
        while (matcher.find()) {
            val rawUrl = matcher.group(1) ?: continue
            val url = rawUrl.trimEnd('.', ',', ';', '!', '?', ')', ']', '"', '\'')
            val lower = url.lowercase()

            val isShortener = BayesClassifier.URL_SHORTENER_REGEX.containsMatchIn(url)
            val isRawIp = BayesClassifier.RAW_IP_URL_REGEX.containsMatchIn(url)
            val isSuspiciousTld = BayesClassifier.SUSPICIOUS_TLD_REGEX.containsMatchIn(url)
            val isHttp = lower.startsWith("http://")

            val riskLevel: String
            val reason: String?

            if (isRawIp || isShortener || isSuspiciousTld) {
                riskLevel = "High"
                reason = when {
                    isRawIp -> "Raw IP address link hides destination"
                    isShortener -> "Masked short link hides true destination"
                    else -> "Suspicious domain extension frequently used in scams"
                }
            } else if (isHttp) {
                riskLevel = "Medium"
                reason = "Insecure unencrypted HTTP connection"
            } else {
                riskLevel = "Safe"
                reason = null
            }

            results.add(
                UrlInspection(
                    url = url,
                    isShortener = isShortener,
                    isSuspiciousTld = isSuspiciousTld,
                    isHttpInsecure = isHttp,
                    riskLevel = riskLevel,
                    warningReason = reason
                )
            )
        }

        urlCache.put(body, results)
        return results
    }

    /**
     * Checks if a standard 11-digit mobile number is impersonating a bank or official brand.
     */
    fun isBankImpersonation(sender: String, body: String): Boolean {
        val normalizedSender = normalizeAddress(sender)
        val cacheKey = "$normalizedSender:$body"
        bankImpersonationCache.get(cacheKey)?.let { return it }

        val lowerDeobfuscated = BayesClassifier.deobfuscate(body.lowercase())
        val hasBankKeyword = BayesClassifier.BANK_KEYWORDS.any { lowerDeobfuscated.contains(it) }
        if (!hasBankKeyword) {
            bankImpersonationCache.put(cacheKey, false)
            return false
        }

        val isMobile = BayesClassifier.MOBILE_PATTERN.matcher(normalizedSender).matches()
        val isImpersonator = isMobile && hasBankKeyword
        bankImpersonationCache.put(cacheKey, isImpersonator)
        return isImpersonator
    }

    /**
     * Returns true only if the message contains an OTP code and has no phishing/scam signals
     * (URLs, mobile bank impersonation, gambling, loan, or fake-job keywords).
     */
    fun isSafeOtp(sender: String, body: String): Boolean {
        if (extractOtp(body) == null) return false
        if (inspectUrls(body).isNotEmpty()) return false
        if (isBankImpersonation(sender, body)) return false

        val lowerDeobfuscated = BayesClassifier.deobfuscate(body.lowercase())
        if (BayesClassifier.GAMBLING_KEYWORDS.any { lowerDeobfuscated.contains(it) }) return false
        if (BayesClassifier.LOAN_KEYWORDS.any { lowerDeobfuscated.contains(it) }) return false
        if (BayesClassifier.JOB_KEYWORDS.any { lowerDeobfuscated.contains(it) }) return false
        return true
    }

    /**
     * Extracts financial transaction details if present.
     */
    fun extractTransaction(body: String, timestamp: Long): TransactionInfo? {
        if (!body.contains("PHP", ignoreCase = true) && !body.contains("₱")) return null

        val matcher = TRANSACTION_REGEX.matcher(body)
        if (matcher.find()) {
            val amountStr = matcher.group(1) ?: matcher.group(2) ?: return null
            val lower = body.lowercase()

            val service = when {
                lower.contains("gcash") -> "GCash"
                lower.contains("maya") -> "Maya"
                lower.contains("bpi") -> "BPI"
                lower.contains("bdo") -> "BDO"
                lower.contains("metrobank") -> "Metrobank"
                lower.contains("unionbank") -> "UnionBank"
                lower.contains("shopee") -> "ShopeePay"
                lower.contains("lazada") -> "Lazada"
                else -> "Transaction"
            }

            return TransactionInfo(
                amount = amountStr,
                currency = "PHP",
                serviceOrMerchant = service,
                timestamp = timestamp
            )
        }
        return null
    }

    /**
     * Automatically categorizes an incoming message with instant LRU caching.
     */
    fun determineCategory(
        sender: String,
        senderName: String?,
        body: String,
        isSpam: Boolean,
        isStarred: Boolean = false
    ): MessageCategory {
        if (isStarred) return MessageCategory.STARRED
        if (isSpam) return MessageCategory.ALL

        val cacheKey = "$sender|${senderName.orEmpty()}|${body.hashCode()}"
        categoryCache.get(cacheKey)?.let { return it }

        val cleanSender = normalizeAddress(sender)
        val isMobileOrContact = !senderName.isNullOrBlank() || BayesClassifier.MOBILE_PATTERN.matcher(cleanSender).matches()
        val lowerBody = body.lowercase()

        // 1. Transactions & OTPs
        val hasOtp = extractOtp(body) != null
        val hasTransaction = extractTransaction(body, 0L) != null
        val hasBankKeyword = BayesClassifier.BANK_KEYWORDS.any { lowerBody.contains(it) }

        val result = if (hasOtp || hasTransaction || (!isMobileOrContact && (hasBankKeyword || TRANSACTION_KEYWORDS.any { lowerBody.contains(it) }))) {
            MessageCategory.TRANSACTIONS
        } else if (!isMobileOrContact && PROMO_KEYWORDS.any { lowerBody.contains(it) }) {
            MessageCategory.PROMOTIONS
        } else if (isMobileOrContact) {
            MessageCategory.PERSONAL
        } else if (PROMO_KEYWORDS.any { lowerBody.contains(it) }) {
            MessageCategory.PROMOTIONS
        } else if (TRANSACTION_KEYWORDS.any { lowerBody.contains(it) }) {
            MessageCategory.TRANSACTIONS
        } else {
            MessageCategory.ALL
        }

        categoryCache.put(cacheKey, result)
        return result
    }
}
