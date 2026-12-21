package com.example.data.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClinicLinkManifestTest {
    @Test fun deep_link_is_registered_without_camera_permission() {
        val manifest = sequenceOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).first { it.exists() }.readText()
        assertTrue(manifest.contains("android:scheme=\"next2u\""))
        assertTrue(manifest.contains("android:host=\"link\""))
        assertTrue(manifest.contains("android:launchMode=\"singleTop\""))
        assertFalse(manifest.contains("android.permission.CAMERA"))
        assertFalse(manifest.contains("CameraX"))
    }
}
