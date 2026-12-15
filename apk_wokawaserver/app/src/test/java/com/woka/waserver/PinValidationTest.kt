package com.woka.waserver

import com.woka.waserver.data.AppPreferences
import com.woka.waserver.data.CloudflareLogParser
import com.woka.waserver.data.TunnelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinValidationTest {
    @Test
    fun pinValidation_acceptsFourToSixDigits() {
        assertTrue(AppPreferences.isValidPin("1234"))
        assertTrue(AppPreferences.isValidPin("12345"))
        assertTrue(AppPreferences.isValidPin("123456"))
    }

    @Test
    fun pinValidation_rejectsInvalidFormats() {
        assertFalse(AppPreferences.isValidPin("123"))
        assertFalse(AppPreferences.isValidPin("1234567"))
        assertFalse(AppPreferences.isValidPin("12ab"))
        assertFalse(AppPreferences.isValidPin(""))
    }

    @Test
    fun quickTunnelRegex_extractsTryCloudflareUrlFromBoxLog() {
        val logLine = "2026-12-14T14:20:00Z INF |  https://warm-river-2048.trycloudflare.com  |"
        assertEquals(
            "https://warm-river-2048.trycloudflare.com",
            CloudflareLogParser.extractQuickTunnelUrl(logLine)
        )
    }

    @Test
    fun quickTunnelRegex_ignoresNonMatchingLines() {
        assertNull(CloudflareLogParser.extractQuickTunnelUrl("INF Starting tunnel on 127.0.0.1:3000"))
        assertNull(CloudflareLogParser.extractQuickTunnelUrl("https://api.trycloudflare.com.evil.com"))
    }

    @Test
    fun tunnelLogDetection_recognizesConnectedAndInvalidToken() {
        assertTrue(CloudflareLogParser.isTunnelConnectedLine("INF Registered tunnel connection connIndex=0"))
        assertTrue(CloudflareLogParser.isInvalidTokenLine("ERR Provided Tunnel token is not valid"))
        assertFalse(CloudflareLogParser.isInvalidTokenLine("INF Initial protocol quic"))
    }

    @Test
    fun permanentHostnameRegex_extractsIngressHostname() {
        val logLine = """2026-12-14T15:03:48Z INF Updated to new configuration config="{\"ingress\":[{\"hostname\":\"nokia-ardi.wokaproject.id\", \"service\":\"http://127.0.0.1:3000\"}]}" version=1"""
        assertEquals(
            "https://nokia-ardi.wokaproject.id",
            CloudflareLogParser.extractPermanentTunnelUrl(logLine)
        )
    }

    @Test
    fun tunnelMode_roundTripPrefValue() {
        assertEquals(TunnelMode.QUICK, TunnelMode.fromPrefValue("quick"))
        assertEquals(TunnelMode.PERMANENT, TunnelMode.fromPrefValue("permanent"))
        assertEquals(TunnelMode.QUICK, TunnelMode.fromPrefValue(null))
    }
}
