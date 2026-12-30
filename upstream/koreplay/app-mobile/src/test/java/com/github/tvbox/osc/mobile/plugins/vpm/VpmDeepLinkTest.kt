package com.github.tvbox.osc.mobile.plugins.vpm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VpmDeepLinkTest {
    private val encoded = "https%3A%2F%2Fexample.com%2Fmods%2Fdemo.vpm%3Ftoken%3Da%26b%3D1"

    @Test fun parsesInstallLinkWithEncodedUrl() {
        assertEquals(
            VpmInstallLink("https://example.com/mods/demo.vpm?token=a&b=1"),
            VpmDeepLink.parse("koreplay://vpm/install?url=$encoded"),
        )
    }

    @Test fun parsesLegacySchemeShortFormAndSha256() {
        val sha = "A".repeat(64)
        assertEquals(
            VpmInstallLink("https://example.com/mods/demo.vpm?token=a&b=1", sha.lowercase()),
            VpmDeepLink.parse("whalefall://vpm?url=$encoded&sha256=$sha"),
        )
        assertEquals(
            "https://example.com/mods/demo.vpm?token=a&b=1",
            VpmDeepLink.parse("koreplay://install/vpm?url=$encoded")?.url,
        )
    }

    @Test fun rejectsMissingOrUnsafeTargets() {
        assertNull(VpmDeepLink.parse("koreplay://vpm/install"))
        assertNull(VpmDeepLink.parse("koreplay://vpm/install?url=file%3A%2F%2F%2Fsdcard%2Fx.vpm"))
        assertNull(VpmDeepLink.parse("koreplay://vpm/install?url=https%3A%2F%2Fuser%40example.com%2Fx.vpm"))
        assertNull(VpmDeepLink.parse("koreplay://vpm/install?url=$encoded&sha256=xyz"))
        assertNull(VpmDeepLink.parse("koreplay://trakt/callback?code=x"))
        assertNull(VpmDeepLink.parse("https://example.com/x.vpm"))
        assertNull(VpmDeepLink.parse(null))
    }
}
