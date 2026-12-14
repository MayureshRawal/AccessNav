package com.mayureshraval.accessnav.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterModelTest {

    private fun m(name: String?) = ClusterModels.fromBleName(name)

    @Test fun everyKnownCode() {
        val expected = mapOf(
            "SBS41ABCDEFG" to "Access 125 ABS",
            "SAS21ABCDEFG" to "Access 125",
            "SAS01ABCDEFG" to "Access 125",
            "SAS02ABCDEFG" to "Access 125",
        )
        for ((name, model) in expected) {
            assertEquals(name, model, m(name).displayName)
            assertTrue(name, ClusterModels.looksLikeCluster(name))
        }
    }

    @Test fun familyRules() {
        assertEquals(SuzukiFrames.Checksum.INVERTED, m("SAS01ABCDEFG").checksum)
        assertEquals(ClusterModel.StatusLayout.A, m("SAS01ABCDEFG").statusLayout)
        assertEquals(SuzukiFrames.Checksum.SUM, m("SBS41ABCDEFG").checksum)
        assertEquals(ClusterModel.StatusLayout.B, m("SBS41ABCDEFG").statusLayout)
        assertFalse(m("SBS41ABCDEFG").etaLeadingSpace)
    }

    @Test fun accessIconQuirks() {
        for (name in listOf("SBS41ABCDEFG", "SAS21ABCDEFG")) {
            assertEquals(name, ClusterIcon.TAKE_RAMP.id, m(name).adjustIcon(ClusterIcon.OFF_RAMP_LEFT.id))
            assertEquals(name, ClusterIcon.OFF_RAMP_LEFT.id, m(name).adjustIcon(ClusterIcon.RAB_CCW_45.id))
        }
        assertEquals(ClusterIcon.TURN_LEFT.id, m("SBS41ABCDEFG").adjustIcon(ClusterIcon.TURN_LEFT.id))
        assertEquals(5, m("SBS41ABCDEFG").maxFuelBars)
        assertEquals(5, m("SAS01ABCDEFG").maxFuelBars)
    }

    @Test fun unknownCodesFallBackByFamily() {
        assertEquals(SuzukiFrames.Checksum.INVERTED, m("SAX99ABCDEFG").checksum)
        assertEquals(ClusterModel.StatusLayout.A, m("SAX99ABCDEFG").statusLayout)
        assertEquals(SuzukiFrames.Checksum.SUM, m(null).checksum)
        assertEquals(5, m(null).maxFuelBars)
        assertFalse(ClusterModels.looksLikeCluster("Galaxy Buds"))
    }

    /** Icon IDs pass through unchanged on variants with accessIcons = false. */
    @Test fun rightHandTrafficIconsAreSentAsIs() {
        val model = m("SAS01ABCDEFG")
        assertEquals(ClusterIcon.RAB_CCW_90.id, model.adjustIcon(ClusterIcon.RAB_CCW_90.id))
        assertEquals(ClusterIcon.RAB_CCW_45.id, model.adjustIcon(ClusterIcon.RAB_CCW_45.id))
        assertEquals(ClusterIcon.FERRY.id, model.adjustIcon(ClusterIcon.FERRY.id))
    }
}
