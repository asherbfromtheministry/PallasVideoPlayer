package com.vizvag.shieldvideo

import com.vizvag.shieldvideo.data.settings.AppSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanBuildTest {
    @Test
    fun publicApkHasNoPersonalDefaults() {
        assertTrue(BuildConfig.CLEAN_BUILD)
        assertFalse(BuildConfig.DEBUG)
        assertFalse(BuildConfig.FEATURE_YOUTUBE)
        val defaults = BuildConfig::class.java.fields.filter { it.name.startsWith("DEFAULT_") }
        assertTrue(defaults.isNotEmpty())
        defaults.forEach { field ->
            // Report only the field name. Never include a leaked value in test logs.
            assertTrue(field.name, field.get(null) == "")
        }
        val settings = AppSettings()
        assertTrue(settings.iptvPlaylists.all { it.m3uUrl.isEmpty() && it.epgUrl.isEmpty() })
        assertTrue(settings.traktUsername.isEmpty() && settings.traktClientId.isEmpty())
        assertTrue(settings.traktClientSecret.isEmpty() && settings.traktAccessToken.isEmpty())
        assertTrue(settings.traktRefreshToken.isEmpty() && settings.traktSlug.isEmpty())
        assertTrue(settings.host.isEmpty() && settings.username.isEmpty() && settings.password.isEmpty())
    }
}
