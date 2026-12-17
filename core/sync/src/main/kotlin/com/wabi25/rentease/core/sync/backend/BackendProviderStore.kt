package com.wabi25.rentease.core.sync.backend

import android.content.Context
import com.wabi25.rentease.core.domain.backend.BackendProvider
import com.wabi25.rentease.core.domain.backend.BackendProviderSelection
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Singleton
class BackendProviderStore @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : BackendProviderSelection {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val mutableSelectedProvider = MutableStateFlow(readProvider())

    override val selectedProvider: StateFlow<BackendProvider> =
        mutableSelectedProvider.asStateFlow()

    override suspend fun select(provider: BackendProvider) {
        check(preferences.edit().putString(KEY_PROVIDER, provider.name).commit()) {
            "The backend selection could not be saved."
        }
        mutableSelectedProvider.value = provider
    }

    private fun readProvider(): BackendProvider {
        val configuredDefault = context.resources.getIdentifier(
            "backend_provider_default",
            "string",
            context.packageName,
        ).takeIf { it != 0 }?.let(context::getString)
        return BackendProvider.from(preferences.getString(KEY_PROVIDER, configuredDefault))
    }

    companion object {
        private const val PREFERENCES_NAME = "rentease_backend_selection"
        private const val KEY_PROVIDER = "provider"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BackendProviderStoreBinding {
    @Binds
    @Singleton
    abstract fun bindBackendProviderSelection(
        store: BackendProviderStore,
    ): BackendProviderSelection
}
