package com.wabi25.rentease.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        RentEaseDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test
    fun migratesVersionOneDatabaseToTenantBillingSchema() {
        helper.createDatabase(TEST_DATABASE, 1).close()

        helper.runMigrationsAndValidate(
            TEST_DATABASE,
            3,
            true,
            RentEaseDatabase.MIGRATION_1_2,
            RentEaseDatabase.MIGRATION_2_3,
        ).close()
    }

    @Test
    fun migratesVersionTwoOutboxToGenericIdempotentQueue() {
        helper.createDatabase(TEST_DATABASE_V2, 2).close()

        helper.runMigrationsAndValidate(
            TEST_DATABASE_V2,
            3,
            true,
            RentEaseDatabase.MIGRATION_2_3,
        ).close()
    }

    @Test
    fun migratesVersionThreeInvoiceSchemaToAssetCacheSchema() {
        helper.createDatabase(TEST_DATABASE_V3, 3).close()

        helper.runMigrationsAndValidate(
            TEST_DATABASE_V3,
            4,
            true,
            RentEaseDatabase.MIGRATION_3_4,
        ).close()
    }

    @Test
    fun migratesVersionFourDatabaseToTenantPaymentsCacheSchema() {
        helper.createDatabase(TEST_DATABASE_V4, 4).close()

        helper.runMigrationsAndValidate(
            TEST_DATABASE_V4,
            5,
            true,
            RentEaseDatabase.MIGRATION_4_5,
        ).close()
    }

    private companion object {
        const val TEST_DATABASE = "rentease-migration-test"
        const val TEST_DATABASE_V2 = "rentease-migration-v2-test"
        const val TEST_DATABASE_V3 = "rentease-migration-v3-test"
        const val TEST_DATABASE_V4 = "rentease-migration-v4-test"
    }
}
