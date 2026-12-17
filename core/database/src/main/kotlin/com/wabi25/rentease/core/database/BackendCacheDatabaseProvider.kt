package com.wabi25.rentease.core.database

import android.content.Context
import androidx.room.Room
import com.wabi25.rentease.core.domain.auth.AuthAccountScope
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
        val provider = backendProviderSelection.selectedProvider.value.name.lowercase()
        val account = accountScope.currentAccountId().orEmpty().ifBlank { "signed-out" }
        val accountDigest = MessageDigest.getInstance("SHA-256")
            .digest(account.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
        val name = "rentease-cache-$provider-$accountDigest.db"
        val database = synchronized(databases) {
            databases.getOrPut(name) {
                Room.databaseBuilder(context, RentEaseDatabase::class.java, name)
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
        "${backendProviderSelection.selectedProvider.value.name}:${accountScope.currentAccountId().orEmpty()}:$propertyId"
}
