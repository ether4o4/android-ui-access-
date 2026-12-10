package com.ether4o4.odcm.vault

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract.Document
import com.ether4o4.odcm.data.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VaultRepositoryTest {
    private class FolderProvider : ContentProvider() {
        var scans = 0
        var readable = true
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                           selectionArgs: Array<out String>?, sortOrder: String?): MatrixCursor {
            if (!readable) throw SecurityException("Read grant revoked")
            val cursor = MatrixCursor(requireNotNull(projection))
            val root = uri.pathSegments[1]
            if (uri.lastPathSegment == "children") {
                scans++
                cursor.addRow(arrayOf<Any>("recording", "$root.mp3", "audio/mpeg", 1L, 12L))
            } else cursor.addRow(arrayOf(root))
            return cursor
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    @Test fun separateVoiceTurnsReuseFreshIndexWhileCheckingProviderAccess() {
        val context = RuntimeEnvironment.getApplication()
        val provider = FolderProvider()
        ShadowContentResolver.registerProviderInternal("vault-test", provider)
        val settings = Settings(context)
        settings.vaultUri = "content://vault-test/tree/first"
        fun lookup(query: String) = VaultRepository(context).use {
            it.refreshForReference()
            it.referenceContext(query)
        }
        assertTrue(lookup("first").contains("first.mp3"))
        assertTrue(lookup("first").contains("first.mp3"))
        assertEquals(1, provider.scans)

        VaultRepository(context).use { it.refresh(force = true) }
        assertEquals(2, provider.scans)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        lookup("first")
        assertEquals(3, provider.scans)

        provider.readable = false
        assertThrows(SecurityException::class.java) { lookup("first") }
        provider.readable = true
        lookup("first")
        assertEquals(4, provider.scans)

        assertTrue(context.deleteDatabase("vault-reference.db"))
        assertTrue(lookup("first").contains("first.mp3"))
        assertEquals(5, provider.scans)

        settings.vaultUri = "content://vault-test/tree/second"
        assertTrue(lookup("second").contains("second.mp3"))
        assertFalse(lookup("first").contains("first.mp3"))
        assertEquals(6, provider.scans)
    }
}
