package com.wabi25.rentease.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        PropertyEntity::class,
        PropertyMemberEntity::class,
        RentalUnitEntity::class,
        SyncOutboxEntity::class,
        TenantEntity::class,
        TenancyEntity::class,
        TenancyTenantLinkEntity::class,
        TenantRentShareVersionEntity::class,
        RentScheduleVersionEntity::class,
        AdditionalChargeRuleEntity::class,
        ChargeEntryEntity::class,
        ChargeTenantAllocationEntity::class,
        InvoiceEntity::class,
        InvoiceLineEntity::class,
        InvoiceSettingsEntity::class,
        InvoiceSyncCursorEntity::class,
        InvoiceAssetEntity::class,
        BackendCacheEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class RentEaseDatabase : RoomDatabase() {
    abstract fun propertyDao(): PropertyDao

    abstract fun propertyMemberDao(): PropertyMemberDao

    abstract fun rentalUnitDao(): RentalUnitDao

    abstract fun syncOutboxDao(): SyncOutboxDao

    abstract fun tenantDao(): TenantDao

    abstract fun tenancyDao(): TenancyDao

    abstract fun tenancyTenantLinkDao(): TenancyTenantLinkDao

    abstract fun tenantRentShareDao(): TenantRentShareDao

    abstract fun rentScheduleDao(): RentScheduleDao

    abstract fun additionalChargeRuleDao(): AdditionalChargeRuleDao

    abstract fun chargeEntryDao(): ChargeEntryDao

    abstract fun chargeTenantAllocationDao(): ChargeTenantAllocationDao

    abstract fun invoiceDao(): InvoiceDao

    abstract fun invoiceLineDao(): InvoiceLineDao

    abstract fun invoiceSettingsDao(): InvoiceSettingsDao

    abstract fun invoiceSyncCursorDao(): InvoiceSyncCursorDao

    abstract fun invoiceAssetDao(): InvoiceAssetDao

    abstract fun backendCacheDao(): BackendCacheDao

    companion object {
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `backend_cache` (
                        `sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `propertyId` TEXT NOT NULL,
                        `recordType` TEXT NOT NULL,
                        `recordId` TEXT NOT NULL,
                        `payloadJson` TEXT NOT NULL,
                        `updatedAtEpochMillis` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_backend_cache_propertyId_recordType_recordId` ON `backend_cache` (`propertyId`, `recordType`, `recordId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_backend_cache_propertyId_recordType_updatedAtEpochMillis` ON `backend_cache` (`propertyId`, `recordType`, `updatedAtEpochMillis`)",
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `invoices` (
                        `id` TEXT NOT NULL,
                        `propertyId` TEXT NOT NULL,
                        `tenancyId` TEXT NOT NULL,
                        `tenantId` TEXT NOT NULL,
                        `invoiceNumber` TEXT,
                        `status` TEXT NOT NULL,
                        `issueDate` TEXT NOT NULL,
                        `dueDate` TEXT NOT NULL,
                        `coveredStartDate` TEXT NOT NULL,
                        `coveredEndDate` TEXT NOT NULL,
                        `totalAmountMinor` INTEGER NOT NULL,
                        `settingsJson` TEXT NOT NULL,
                        `voidReason` TEXT,
                        `replacementInvoiceId` TEXT,
                        `generationKey` TEXT,
                        `createdAtEpochMillis` INTEGER NOT NULL,
                        `updatedAtEpochMillis` INTEGER NOT NULL,
                        `deleted` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`propertyId`) REFERENCES `properties`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`tenancyId`) REFERENCES `tenancies`(`id`)
                            ON UPDATE NO ACTION ON DELETE RESTRICT,
                        FOREIGN KEY(`tenantId`) REFERENCES `tenants`(`id`)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoices_propertyId` ON `invoices` (`propertyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoices_tenancyId` ON `invoices` (`tenancyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoices_tenantId` ON `invoices` (`tenantId`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_invoices_propertyId_invoiceNumber` ON `invoices` (`propertyId`, `invoiceNumber`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoices_propertyId_generationKey` ON `invoices` (`propertyId`, `generationKey`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `invoice_lines` (
                        `id` TEXT NOT NULL,
                        `invoiceId` TEXT NOT NULL,
                        `chargeId` TEXT NOT NULL,
                        `tenantId` TEXT NOT NULL,
                        `amountMinor` INTEGER NOT NULL,
                        `description` TEXT NOT NULL,
                        `updatedAtEpochMillis` INTEGER NOT NULL,
                        `deleted` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`invoiceId`) REFERENCES `invoices`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`chargeId`) REFERENCES `charge_entries`(`id`)
                            ON UPDATE NO ACTION ON DELETE RESTRICT,
                        FOREIGN KEY(`tenantId`) REFERENCES `tenants`(`id`)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_lines_invoiceId` ON `invoice_lines` (`invoiceId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_lines_chargeId` ON `invoice_lines` (`chargeId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_lines_tenantId` ON `invoice_lines` (`tenantId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `invoice_settings` (
                        `propertyId` TEXT NOT NULL,
                        `settingsJson` TEXT NOT NULL,
                        `updatedAtEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`propertyId`),
                        FOREIGN KEY(`propertyId`) REFERENCES `properties`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `invoice_sync_cursors` (
                        `propertyId` TEXT NOT NULL,
                        `updatedAtEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`propertyId`),
                        FOREIGN KEY(`propertyId`) REFERENCES `properties`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `invoice_assets` (
                        `propertyId` TEXT NOT NULL,
                        `assetId` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `bytes` BLOB NOT NULL,
                        PRIMARY KEY(`propertyId`, `assetId`),
                        FOREIGN KEY(`propertyId`) REFERENCES `properties`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_invoice_assets_propertyId` ON `invoice_assets` (`propertyId`)")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_outbox_new` (
                        `sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `ownerUserId` TEXT NOT NULL,
                        `resourcePath` TEXT NOT NULL,
                        `payloadJson` TEXT NOT NULL,
                        `clientRequestId` TEXT NOT NULL,
                        `createdAtEpochMillis` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO `sync_outbox_new`
                        (`sequence`, `ownerUserId`, `resourcePath`, `payloadJson`, `clientRequestId`, `createdAtEpochMillis`)
                    SELECT `sequence`, `ownerUserId`, `documentPath`, `payloadJson`,
                        'legacy-' || `sequence`, `createdAtEpochMillis`
                    FROM `sync_outbox`
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `sync_outbox`")
                db.execSQL("ALTER TABLE `sync_outbox_new` RENAME TO `sync_outbox`")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_outbox_clientRequestId` ON `sync_outbox` (`clientRequestId`)",
                )
                db.execSQL("UPDATE `property_members` SET `role` = 'ADMIN' WHERE `role` = 'MANAGER'")
                db.execSQL("UPDATE `property_members` SET `role` = 'VIEWER' WHERE `role` = 'VIEW_ONLY'")
            }
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tenants` (
                        `id` TEXT NOT NULL,
                        `propertyId` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `email` TEXT,
                        `phone` TEXT,
                        `createdAtEpochMillis` INTEGER NOT NULL,
                        `updatedAtEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`propertyId`) REFERENCES `properties`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tenants_propertyId` ON `tenants` (`propertyId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tenancies` (
                        `id` TEXT NOT NULL,
                        `propertyId` TEXT NOT NULL,
                        `unitId` TEXT NOT NULL,
                        `moveInDate` TEXT NOT NULL,
                        `moveOutDate` TEXT,
                        `createdAtEpochMillis` INTEGER NOT NULL,
                        `updatedAtEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`propertyId`) REFERENCES `properties`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`unitId`) REFERENCES `rental_units`(`id`)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tenancies_propertyId` ON `tenancies` (`propertyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tenancies_unitId` ON `tenancies` (`unitId`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tenancy_tenant_links` (
                        `id` TEXT NOT NULL,
                        `tenancyId` TEXT NOT NULL,
                        `tenantId` TEXT NOT NULL,
                        `moveInDate` TEXT NOT NULL,
                        `moveOutDate` TEXT,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`tenancyId`) REFERENCES `tenancies`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`tenantId`) REFERENCES `tenants`(`id`)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tenancy_tenant_links_tenancyId` ON `tenancy_tenant_links` (`tenancyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tenancy_tenant_links_tenantId` ON `tenancy_tenant_links` (`tenantId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_tenancy_tenant_links_tenancyId_tenantId` ON `tenancy_tenant_links` (`tenancyId`, `tenantId`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tenant_rent_share_versions` (
                        `id` TEXT NOT NULL,
                        `tenancyTenantLinkId` TEXT NOT NULL,
                        `effectiveFromDate` TEXT NOT NULL,
                        `effectiveToDate` TEXT,
                        `amountPerCycleMinor` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`tenancyTenantLinkId`) REFERENCES `tenancy_tenant_links`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tenant_rent_share_versions_tenancyTenantLinkId` ON `tenant_rent_share_versions` (`tenancyTenantLinkId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_tenant_rent_share_versions_tenancyTenantLinkId_effectiveFromDate` ON `tenant_rent_share_versions` (`tenancyTenantLinkId`, `effectiveFromDate`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `rent_schedule_versions` (
                        `id` TEXT NOT NULL,
                        `seriesId` TEXT NOT NULL,
                        `tenancyId` TEXT NOT NULL,
                        `amountPerCycleMinor` INTEGER NOT NULL,
                        `cadence` TEXT NOT NULL,
                        `firstDueDate` TEXT NOT NULL,
                        `firstPeriodStartDate` TEXT NOT NULL,
                        `firstPeriodEndDate` TEXT NOT NULL,
                        `effectiveFromDate` TEXT NOT NULL,
                        `effectiveToDate` TEXT,
                        `createdAtEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`tenancyId`) REFERENCES `tenancies`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_rent_schedule_versions_tenancyId` ON `rent_schedule_versions` (`tenancyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_rent_schedule_versions_seriesId` ON `rent_schedule_versions` (`seriesId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_rent_schedule_versions_seriesId_effectiveFromDate` ON `rent_schedule_versions` (`seriesId`, `effectiveFromDate`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `additional_charge_rule_versions` (
                        `id` TEXT NOT NULL,
                        `seriesId` TEXT NOT NULL,
                        `tenancyId` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `amountPerOccurrenceMinor` INTEGER NOT NULL,
                        `cadence` TEXT NOT NULL,
                        `firstDueDate` TEXT NOT NULL,
                        `effectiveFromDate` TEXT NOT NULL,
                        `effectiveToDate` TEXT,
                        `createdAtEpochMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`tenancyId`) REFERENCES `tenancies`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_additional_charge_rule_versions_tenancyId` ON `additional_charge_rule_versions` (`tenancyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_additional_charge_rule_versions_seriesId` ON `additional_charge_rule_versions` (`seriesId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_additional_charge_rule_versions_seriesId_effectiveFromDate` ON `additional_charge_rule_versions` (`seriesId`, `effectiveFromDate`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `charge_entries` (
                        `id` TEXT NOT NULL,
                        `propertyId` TEXT NOT NULL,
                        `tenancyId` TEXT NOT NULL,
                        `scheduleVersionId` TEXT,
                        `occurrenceKey` TEXT,
                        `kind` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `description` TEXT NOT NULL,
                        `amountMinor` INTEGER NOT NULL,
                        `dueDate` TEXT NOT NULL,
                        `periodStartDate` TEXT,
                        `periodEndDate` TEXT,
                        `originalChargeId` TEXT,
                        `correctionReason` TEXT,
                        `createdAtEpochMillis` INTEGER NOT NULL,
                        `postedAtEpochMillis` INTEGER,
                        PRIMARY KEY(`id`),
                        FOREIGN KEY(`tenancyId`) REFERENCES `tenancies`(`id`)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_charge_entries_propertyId` ON `charge_entries` (`propertyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_charge_entries_tenancyId` ON `charge_entries` (`tenancyId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_charge_entries_scheduleVersionId` ON `charge_entries` (`scheduleVersionId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_charge_entries_originalChargeId` ON `charge_entries` (`originalChargeId`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_charge_entries_occurrenceKey` ON `charge_entries` (`occurrenceKey`)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `charge_tenant_allocations` (
                        `chargeId` TEXT NOT NULL,
                        `tenantId` TEXT NOT NULL,
                        `amountMinor` INTEGER NOT NULL,
                        PRIMARY KEY(`chargeId`, `tenantId`),
                        FOREIGN KEY(`chargeId`) REFERENCES `charge_entries`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`tenantId`) REFERENCES `tenants`(`id`)
                            ON UPDATE NO ACTION ON DELETE RESTRICT
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_charge_tenant_allocations_tenantId` ON `charge_tenant_allocations` (`tenantId`)")
            }
        }
    }
}
