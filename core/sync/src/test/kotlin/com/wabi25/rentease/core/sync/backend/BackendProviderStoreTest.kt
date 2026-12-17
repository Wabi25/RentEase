package com.wabi25.rentease.core.sync.backend

import com.wabi25.rentease.core.domain.backend.BackendProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BackendProviderStoreTest {
    @Test
    fun backendSelectionPersistsWhenSwitchingProviders() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("rentease_backend_selection", 0).edit().clear().commit()

        val store = BackendProviderStore(context)
        assertEquals(BackendProvider.DEMO, store.selectedProvider.value)
        store.select(BackendProvider.SHEETS)
        assertEquals(BackendProvider.SHEETS, store.selectedProvider.value)
        store.select(BackendProvider.SUPABASE)
        assertEquals(BackendProvider.SUPABASE, store.selectedProvider.value)

        assertEquals(BackendProvider.SUPABASE, BackendProviderStore(context).selectedProvider.value)
        store.select(BackendProvider.DEMO)
        assertEquals(BackendProvider.DEMO, BackendProviderStore(context).selectedProvider.value)
    }
}
