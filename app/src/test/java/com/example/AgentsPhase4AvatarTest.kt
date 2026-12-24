package com.example

import com.example.data.TermaiApi
import com.example.ui.components.MAX_AVATAR_IMAGE_BYTES
import com.example.ui.components.MAX_AVATAR_SVG_BYTES
import com.example.ui.components.MAX_AVATAR_VIDEO_BYTES
import com.example.ui.components.avatarKindForExt
import com.example.ui.components.avatarMaxBytesForKind
import com.example.ui.components.isSupportedAvatarExt
import com.example.ui.components.sanitizeSvgForDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AgentsPhase4AvatarTest {

    @Test
    fun parseAgentAvatarJson_default() {
        val data = TermaiApi.parseAgentAvatarJson("""{"agent_id":"main","is_default":true,"hash":""}""")
        assertEquals("main", data.agentId)
        assertTrue(data.isDefault)
        assertEquals("", data.hash)
    }

    @Test
    fun parseAgentAvatarJson_custom() {
        val data = TermaiApi.parseAgentAvatarJson(
            """{"agent_id":"main","is_default":false,"ext":"svg","mime":"image/svg+xml","size_bytes":120,"hash":"abc123","data_base64":"PHN2Zz4="}"""
        )
        assertFalse(data.isDefault)
        assertEquals("svg", data.ext)
        assertEquals("image/svg+xml", data.mime)
        assertEquals(120, data.sizeBytes)
        assertEquals("abc123", data.hash)
        assertEquals("PHN2Zz4=", data.dataBase64)
    }

    @Test
    fun avatarFormatsAndLimits() {
        assertEquals("svg", avatarKindForExt(".SVG"))
        assertEquals("image", avatarKindForExt("png"))
        assertEquals("video", avatarKindForExt("mp4"))
        assertTrue(isSupportedAvatarExt("webp"))
        assertFalse(isSupportedAvatarExt("exe"))
        assertEquals(MAX_AVATAR_SVG_BYTES, avatarMaxBytesForKind("svg"))
        assertEquals(MAX_AVATAR_IMAGE_BYTES, avatarMaxBytesForKind("image"))
        assertEquals(MAX_AVATAR_VIDEO_BYTES, avatarMaxBytesForKind("video"))
    }

    @Test
    fun sanitizeSvgForDisplay_stripsDangerousMarkup() {
        val dirty = """<svg onload="alert(1)"><script>evil()</script><foreignObject><div>x</div></foreignObject><image href="https://evil.test/x.png"/><circle cx="10" cy="10" r="5"/></svg>"""
        val clean = sanitizeSvgForDisplay(dirty)
        assertFalse(clean.contains("script", ignoreCase = true))
        assertFalse(clean.contains("onload", ignoreCase = true))
        assertFalse(clean.contains("foreignObject", ignoreCase = true))
        assertFalse(clean.contains("evil.test", ignoreCase = true))
        assertTrue(clean.contains("<circle", ignoreCase = true))
    }
}
