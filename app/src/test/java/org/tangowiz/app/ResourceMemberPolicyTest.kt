package org.tangowiz.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ResourceMemberPolicyTest {
    @Test fun futureManifestMembersAreIgnored() {
        val known = setOf("catalog.bin", "nmfp.tflite", "lyrics-links.json")
        assertEquals(known, resourceNamesForInstall(known + "future-metadata.json"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun catalogAndModelAreRequired() {
        resourceNamesForInstall(setOf("catalog.bin", "future-metadata.json"))
    }
}
