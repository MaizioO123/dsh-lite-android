package com.dshlite.preview

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UpdateInstallerInstrumentedTest {
    @Test
    fun inspectsTheInstalledApkWithMatchingPackageVersionAndSignature() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val apk = File(context.applicationInfo.sourceDir)
        val current = UpdateChecker.currentVersion(context)

        val inspection = UpdateInstaller.inspect(context, apk)

        assertTrue(inspection.valid)
        assertEquals(context.packageName, inspection.packageName)
        assertEquals(current.first, inspection.versionCode)
        assertFalse(inspection.signatureMatches == false)
    }

    @Test
    fun rejectsANonApkFile() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "not-an-apk-${UUID.randomUUID()}.bin")
        file.writeText("not an apk")
        try {
            val inspection = UpdateInstaller.inspect(context, file)
            assertFalse(inspection.valid)
        } finally {
            file.delete()
        }
    }
}
