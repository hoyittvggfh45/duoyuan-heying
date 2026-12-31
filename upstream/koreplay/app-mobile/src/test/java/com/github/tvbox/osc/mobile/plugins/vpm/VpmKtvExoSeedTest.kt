package com.github.tvbox.osc.mobile.plugins.vpm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpmKtvExoSeedTest {
    @Test fun seedsKtvOnceWhenExoAvailableAndPhoneExoOff() {
        assertTrue(vpmShouldSeedKtvExo("org.local.ktv", alreadySeeded = false, phoneExo = 0, exoAvailable = true))
    }

    @Test fun respectsModuleOrUserChoiceAfterSeeding() {
        assertFalse(vpmShouldSeedKtvExo("org.local.ktv", alreadySeeded = true, phoneExo = 0, exoAvailable = true))
        assertFalse(vpmShouldSeedKtvExo("org.local.ktv", alreadySeeded = false, phoneExo = 1, exoAvailable = true))
    }

    @Test fun neverSeedsOtherModulesOrWithoutHostExo() {
        assertFalse(vpmShouldSeedKtvExo("org.jmwpower.musick", alreadySeeded = false, phoneExo = 0, exoAvailable = true))
        assertFalse(vpmShouldSeedKtvExo("org.local.ktv", alreadySeeded = false, phoneExo = 0, exoAvailable = false))
    }
}
