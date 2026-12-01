package com.morps.sms

import com.morps.sms.ml.BayesClassifier
import com.morps.sms.util.AppUpdateManager
import com.morps.sms.util.SmartMessageAnalyzer
import org.junit.Assert.*
import org.junit.Test

class CoreLogicTest {

    @Test
    fun normalizeAddress_handlesPhilippineFormatsAndBrands() {
        assertEquals("+639171234567", SmartMessageAnalyzer.normalizeAddress("09171234567"))
        assertEquals("+639171234567", SmartMessageAnalyzer.normalizeAddress("0917-123-4567"))
        assertEquals("+639171234567", SmartMessageAnalyzer.normalizeAddress("639171234567"))
        assertEquals("+639171234567", SmartMessageAnalyzer.normalizeAddress("+63 (917) 123-4567"))
        assertEquals("GCash", SmartMessageAnalyzer.normalizeAddress(" GCash "))
        assertEquals("8080", SmartMessageAnalyzer.normalizeAddress("8080"))
    }

    @Test
    fun extractOtp_and_isSafeOtp_rejectsPhishingWithDigits() {
        val legitOtp = "Your GCash verification code is 492102. Never share this with anyone."
        assertEquals("492102", SmartMessageAnalyzer.extractOtp(legitOtp))
        assertTrue(SmartMessageAnalyzer.isSafeOtp("GCash", legitOtp))

        val phishingWithLink = "GCash security alert! Verify your code ref 482910 at bit.ly/gcash-claim"
        assertEquals("482910", SmartMessageAnalyzer.extractOtp(phishingWithLink))
        assertFalse(SmartMessageAnalyzer.isSafeOtp("GCash", phishingWithLink))

        val mobileBankImpersonation = "Your BDO verification code is 123456"
        assertFalse(SmartMessageAnalyzer.isSafeOtp("09171234567", mobileBankImpersonation))

        val casinoWithCode = "VIP JILI CASINO! Use bonus code 888999 to claim your free 100!"
        assertFalse(SmartMessageAnalyzer.isSafeOtp("09451122334", casinoWithCode))
    }

    @Test
    fun inspectUrls_detectsSchemelessShortenersAndSuspiciousTlds() {
        val bitly = SmartMessageAnalyzer.inspectUrls("Click bit.ly/gcash-claim now!")
        assertEquals(1, bitly.size)
        assertEquals("High", bitly[0].riskLevel)
        assertTrue(bitly[0].isShortener)

        val tinyurl = SmartMessageAnalyzer.inspectUrls("Register at tinyurl.com/jiliclub.")
        assertEquals(1, tinyurl.size)
        assertEquals("tinyurl.com/jiliclub", tinyurl[0].url)
        assertEquals("High", tinyurl[0].riskLevel)

        val tld = SmartMessageAnalyzer.inspectUrls("Verify at http://bdo-security.top")
        assertEquals(1, tld.size)
        assertTrue(tld[0].isSuspiciousTld)
        assertEquals("High", tld[0].riskLevel)

        val safeHttps = SmartMessageAnalyzer.inspectUrls("Track order at https://shopee.ph/orders")
        assertEquals(1, safeHttps.size)
        assertEquals("Safe", safeHttps[0].riskLevel)
    }

    @Test
    fun isBankImpersonation_catchesObfuscatedBankNamesFromMobileOnly() {
        assertTrue(SmartMessageAnalyzer.isBankImpersonation("0917-123-4567", "G C A S H account suspended"))
        assertTrue(SmartMessageAnalyzer.isBankImpersonation("+639171234567", "M4ya security alert"))
        assertFalse(SmartMessageAnalyzer.isBankImpersonation("GCash", "Your GCash balance is PHP 500.00"))
    }

    @Test
    fun bayesClassifier_deobfuscateAndTokenize() {
        assertEquals("gcash", BayesClassifier.deobfuscate("G C A S H").lowercase())
        assertEquals("casino", BayesClassifier.deobfuscate("c@s1no").lowercase())
        val tokens = BayesClassifier.tokenize("G.C.A.S.H account suspended")
        assertTrue(tokens.contains("gcash"))
        assertTrue(tokens.contains("gcash_account"))
    }

    @Test
    fun appUpdateManager_versionComparison() {
        assertTrue(AppUpdateManager.isNewerVersion("v2.3.0", "2.2.2"))
        assertTrue(AppUpdateManager.isNewerVersion("2.2.3", "2.2.2"))
        assertFalse(AppUpdateManager.isNewerVersion("v2.2.2", "2.2.2"))
        assertFalse(AppUpdateManager.isNewerVersion("2.1.0", "2.2.2"))
    }
}
