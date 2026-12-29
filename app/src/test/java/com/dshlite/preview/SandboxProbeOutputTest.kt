package com.dshlite.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxProbeOutputTest {
    @Test
    fun acceptsFullyEnforcedProbe() {
        assertTrue(SandboxProbeOutput.available(0, "landlock: fully enforced\n"))
    }

    @Test
    fun acceptsPartiallyEnforcedProbeAsUsable() {
        assertTrue(SandboxProbeOutput.available(0, "landlock: partially enforced (older ABI)\n"))
    }

    @Test
    fun rejectsNotEnforcedEvenThoughTextContainsEnforced() {
        assertFalse(
            SandboxProbeOutput.available(
                125,
                "landlock is not enforced by this kernel (ABI unsupported or disabled)\n",
            )
        )
        assertFalse(
            SandboxProbeOutput.available(
                0,
                "landlock is not enforced by this kernel (ABI unsupported or disabled)\n",
            )
        )
    }

    @Test
    fun rejectsNonZeroExitEvenWithEnforcedText() {
        assertFalse(SandboxProbeOutput.available(125, "landlock: fully enforced\n"))
    }

    @Test
    fun rejectsEmptyOrUnrelatedOutput() {
        assertFalse(SandboxProbeOutput.available(0, ""))
        assertFalse(SandboxProbeOutput.available(0, "something else\n"))
    }

    @Test
    fun summaryUsesFirstNonEmptyLineOrExitCode() {
        assertEquals("landlock: fully enforced", SandboxProbeOutput.summary(0, "\n  landlock: fully enforced \nmore"))
        assertEquals("exit=125", SandboxProbeOutput.summary(125, "\n\n"))
    }
}
