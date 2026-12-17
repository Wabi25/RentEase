package com.wabi25.rentease.core.database

import com.wabi25.rentease.core.domain.backend.BackendProvider
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendCacheIdentityTest {
    @Test
    fun databaseIsolatedByBackendAndAccountWhilePropertyScopeIsRetained() {
        val demo = backendCacheIdentity(BackendProvider.DEMO, "account-a", "property-1")
        val sheets = backendCacheIdentity(BackendProvider.SHEETS, "account-a", "property-1")
        val otherAccount = backendCacheIdentity(BackendProvider.DEMO, "account-b", "property-1")

        assertNotEquals(demo.databaseName, sheets.databaseName)
        assertNotEquals(demo.databaseName, otherAccount.databaseName)
        assertEquals(demo.databaseName, backendCacheIdentity(BackendProvider.DEMO, "account-a", "property-2").databaseName)
        assertNotEquals(demo.scopedPropertyId, backendCacheIdentity(BackendProvider.DEMO, "account-a", "property-2").scopedPropertyId)
        assertTrue(demo.databaseName.startsWith("rentease-cache-demo-"))
        assertNotEquals(demo, sheets)
    }

    @Test
    fun blankAccountUsesStableSignedOutPartition() {
        val first = backendCacheIdentity(BackendProvider.SUPABASE, "", "property-1")
        val second = backendCacheIdentity(BackendProvider.SUPABASE, "signed-out", "property-1")

        assertEquals(first.databaseName, second.databaseName)
    }
}
