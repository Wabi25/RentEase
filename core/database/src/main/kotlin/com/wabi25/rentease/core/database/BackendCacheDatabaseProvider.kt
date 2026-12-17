package com.wabi25.rentease.core.database

import android.content.Context
import androidx.room.Room
import com.wabi25.rentease.core.domain.auth.AuthAccountScope
import com.wabi25.rentease.core.domain.backend.BackendProvider
import com.wabi25.rentease.core.domain.backend.BackendProviderSelection
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class BackendCacheDatabaseProvider @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val backendProviderSelection: BackendProviderSelection,
    private val accountScope: AuthAccountScope,
) : BackendCacheDao {
    private val databases = mutableMapOf<String, RentEaseDatabase>()

    override suspend fun getSnapshot(
        propertyId: String,
        recordType: String,
        recordId: String,
    ): BackendCacheEntity? = dao().getSnapshot(scopedPropertyId(propertyId), recordType, recordId)

    override fun observe(propertyId: String, recordType: String): Flow<List<BackendCacheEntity>> =
        dao().observe(scopedPropertyId(propertyId), recordType)

    override suspend fun upsertAll(records: List<BackendCacheEntity>) {
        dao().upsertAll(records.map { it.copy(propertyId = scopedPropertyId(it.propertyId)) })
    }

    override suspend fun clear(propertyId: String, recordType: String) {
        dao().clear(scopedPropertyId(propertyId), recordType)
    }

    private fun dao(): BackendCacheDao {
        val identity = backendCacheIdentity(
            backendProviderSelection.selectedProvider.value,
            accountScope.currentAccountId().orEmpty(),
            "",
        )
        val database = synchronized(databases) {
            databases.getOrPut(identity.databaseName) {
                Room.databaseBuilder(context, RentEaseDatabase::class.java, identity.databaseName)
                    .addMigrations(
                        RentEaseDatabase.MIGRATION_1_2,
                        RentEaseDatabase.MIGRATION_2_3,
                        RentEaseDatabase.MIGRATION_3_4,
                        RentEaseDatabase.MIGRATION_4_5,
                    )
                    .build()
            }
        }
        return database.backendCacheDao()
    }

    private fun scopedPropertyId(propertyId: String): String =
        backendCacheIdentity(
            backendProviderSelection.selectedProvider.value,
            accountScope.currentAccountId().orEmpty(),
            propertyId,
        ).scopedPropertyId
}

internal data class BackendCacheIdentity(
    val databaseName: String,
    val scopedPropertyId: String,
)

internal fun backendCacheIdentity(
    provider: BackendProvider,
    accountId: String,
    propertyId: String,
): BackendCacheIdentity {
    val account = accountId.ifBlank { "signed-out" }
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(account.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }
    return BackendCacheIdentity(
        databaseName = "rentease-cache-${provider.name.lowercase()}-$digest.db",
        scopedPropertyId = "${provider.name}:$account:$propertyId",
    )
}
