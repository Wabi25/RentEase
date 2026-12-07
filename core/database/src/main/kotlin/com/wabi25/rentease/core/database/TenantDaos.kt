package com.wabi25.rentease.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TenantDao {
    @Query("SELECT * FROM tenants WHERE propertyId = :propertyId ORDER BY displayName COLLATE NOCASE")
    fun observeForProperty(propertyId: String): Flow<List<TenantEntity>>

    @Query("SELECT * FROM tenants WHERE propertyId = :propertyId ORDER BY displayName COLLATE NOCASE")
    suspend fun getForProperty(propertyId: String): List<TenantEntity>

    @Query("SELECT * FROM tenants WHERE id = :tenantId")
    suspend fun getById(tenantId: String): TenantEntity?

    @Query("SELECT * FROM tenants WHERE id = :tenantId")
    fun observeById(tenantId: String): Flow<TenantEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tenant: TenantEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tenants: List<TenantEntity>)
}

@Dao
interface TenancyDao {
    @Query("SELECT * FROM tenancies WHERE propertyId = :propertyId ORDER BY moveInDate DESC")
    fun observeForProperty(propertyId: String): Flow<List<TenancyEntity>>

    @Query("SELECT * FROM tenancies WHERE propertyId = :propertyId ORDER BY moveInDate DESC")
    suspend fun getForProperty(propertyId: String): List<TenancyEntity>

    @Query("SELECT * FROM tenancies WHERE id = :tenancyId")
    suspend fun getById(tenancyId: String): TenancyEntity?

    @Query("SELECT * FROM tenancies WHERE id = :tenancyId")
    fun observeById(tenancyId: String): Flow<TenancyEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tenancy: TenancyEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tenancies: List<TenancyEntity>)
}

@Dao
interface TenancyTenantLinkDao {
    @Query("SELECT * FROM tenancy_tenant_links WHERE tenancyId = :tenancyId ORDER BY moveInDate, tenantId")
    fun observeForTenancy(tenancyId: String): Flow<List<TenancyTenantLinkEntity>>

    @Query("SELECT * FROM tenancy_tenant_links WHERE tenancyId = :tenancyId ORDER BY moveInDate, tenantId")
    suspend fun getForTenancy(tenancyId: String): List<TenancyTenantLinkEntity>

    @Query("SELECT * FROM tenancy_tenant_links WHERE id = :linkId")
    suspend fun getById(linkId: String): TenancyTenantLinkEntity?

    @Query("SELECT * FROM tenancy_tenant_links WHERE tenancyId = :tenancyId AND tenantId = :tenantId")
    suspend fun get(tenancyId: String, tenantId: String): TenancyTenantLinkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(link: TenancyTenantLinkEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(links: List<TenancyTenantLinkEntity>)
}

@Dao
interface TenantRentShareDao {
    @Query(
        """
        SELECT shares.* FROM tenant_rent_share_versions AS shares
        INNER JOIN tenancy_tenant_links AS links
          ON links.id = shares.tenancyTenantLinkId
        WHERE links.tenancyId = :tenancyId
        ORDER BY shares.effectiveFromDate, links.tenantId
        """,
    )
    fun observeForTenancy(tenancyId: String): Flow<List<TenantRentShareVersionEntity>>

    @Query(
        """
        SELECT shares.* FROM tenant_rent_share_versions AS shares
        INNER JOIN tenancy_tenant_links AS links
          ON links.id = shares.tenancyTenantLinkId
        WHERE links.tenancyId = :tenancyId
        ORDER BY shares.effectiveFromDate, links.tenantId
        """,
    )
    suspend fun getForTenancy(tenancyId: String): List<TenantRentShareVersionEntity>

    @Query("SELECT * FROM tenant_rent_share_versions WHERE id = :shareId")
    suspend fun getById(shareId: String): TenantRentShareVersionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(share: TenantRentShareVersionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(shares: List<TenantRentShareVersionEntity>)

    @Update
    suspend fun update(share: TenantRentShareVersionEntity)
}
