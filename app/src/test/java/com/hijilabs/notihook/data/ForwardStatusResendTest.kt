package com.hijilabs.notihook.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardStatusResendTest {

    @Test
    fun `failed records can be resent`() {
        assertTrue(ForwardStatus.canResend(ForwardStatus.FAILED))
    }

    @Test
    fun `pending records can be resent`() {
        assertTrue(ForwardStatus.canResend(ForwardStatus.NOT_SENT))
    }

    @Test
    fun `skipped records can be resent`() {
        assertTrue(ForwardStatus.canResend(ForwardStatus.SKIPPED))
    }

    @Test
    fun `successful records cannot be resent`() {
        assertFalse(ForwardStatus.canResend(ForwardStatus.SUCCESS))
    }

    @Test
    fun `retrying records cannot be resent`() {
        assertFalse(ForwardStatus.canResend(ForwardStatus.RETRYING))
    }
}
