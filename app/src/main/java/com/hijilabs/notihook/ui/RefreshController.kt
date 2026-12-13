package com.hijilabs.notihook.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex

internal class RefreshController(
    private val refreshing: MutableStateFlow<Boolean>,
    private val mutex: Mutex = Mutex(),
) {
    fun begin(): Boolean {
        if (!mutex.tryLock()) return false
        refreshing.value = true
        return true
    }

    fun end() {
        refreshing.value = false
        mutex.unlock()
    }
}
