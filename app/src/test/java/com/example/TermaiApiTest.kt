package com.example

import com.example.data.TermaiApi
import com.example.data.ToolIconType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TermaiApiTest {
    @Test
    fun `normalizeBaseUrl accepts http and https and strips trailing slash`() {
        assertEquals("http://192.168.0.10:8080", TermaiApi.normalizeBaseUrl(" http://192.168.0.10:8080/ "))
        assertEquals("https://ponte.exemplo.dev", TermaiApi.normalizeBaseUrl("https://ponte.exemplo.dev///"))
        assertNull(TermaiApi.normalizeBaseUrl(""))
        assertNull(TermaiApi.normalizeBaseUrl("ftp://invalid"))
    }

    @Test
    fun `pairing code accepts exactly six decimal digits`() {
        assertTrue(TermaiApi.isPairingCode("012345"))
        assertFalse(TermaiApi.isPairingCode("12345"))
        assertFalse(TermaiApi.isPairingCode("1234567"))
        assertFalse(TermaiApi.isPairingCode("12a456"))
    }

    @Test
    fun `formatShortTime extracts HH mm from ISO-8601 timestamp`() {
        assertEquals("14:32", TermaiApi.formatShortTime("2026-12-19T14:32:05Z"))
        assertEquals("Ontem", TermaiApi.formatShortTime("Ontem"))
        assertEquals("", TermaiApi.formatShortTime(""))
    }

    @Test
    fun `iconForTool maps expected tool families`() {
        assertEquals(ToolIconType.SEARCH, TermaiApi.iconForTool("Read"))
        assertEquals(ToolIconType.SEARCH, TermaiApi.iconForTool("Grep"))
        assertEquals(ToolIconType.TERMINAL, TermaiApi.iconForTool("Exec"))
        assertEquals(ToolIconType.BUILD, TermaiApi.iconForTool("build"))
        assertEquals(ToolIconType.DATABASE, TermaiApi.iconForTool("psql"))
    }
}
