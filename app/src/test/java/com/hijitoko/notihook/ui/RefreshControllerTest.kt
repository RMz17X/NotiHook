package com.hijitoko.notihook.ui

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshControllerTest {

    @Test
    fun `begin marks refreshing immediately`() {
        val refreshing = MutableStateFlow(false)

        val controller = RefreshController(refreshing)

        val started = controller.begin()

        assertTrue(started)
        assertTrue(refreshing.value)
    }

    @Test
    fun `begin ignores refresh when one is already active`() {
        val refreshing = MutableStateFlow(false)
        val controller = RefreshController(refreshing)

        val first = controller.begin()
        val second = controller.begin()

        assertTrue(first)
        assertFalse(second)
        assertTrue(refreshing.value)
    }
}
