package com.hijilabs.notihook.data

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationRepositoryTest {

    @Test
    fun `should include regular user-installed app`() {
        assertTrue(
            NotificationRepository.shouldIncludeApp(
                packageName = "com.example.app",
                appFlags = 0,
                currentPackageName = "com.hijilabs.notihook"
            )
        )
    }

    @Test
    fun `should exclude current app`() {
        assertFalse(
            NotificationRepository.shouldIncludeApp(
                packageName = "com.hijilabs.notihook",
                appFlags = 0,
                currentPackageName = "com.hijilabs.notihook"
            )
        )
    }

    @Test
    fun `should exclude pure system app`() {
        assertFalse(
            NotificationRepository.shouldIncludeApp(
                packageName = "com.android.system",
                appFlags = ApplicationInfo.FLAG_SYSTEM,
                currentPackageName = "com.hijilabs.notihook"
            )
        )
    }

    @Test
    fun `should include updated system app`() {
        assertTrue(
            NotificationRepository.shouldIncludeApp(
                packageName = "com.android.updated",
                appFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP,
                currentPackageName = "com.hijilabs.notihook"
            )
        )
    }
}
