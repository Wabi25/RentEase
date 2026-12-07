package com.wabi25.rentease.core.sync.property

import android.content.Context
import androidx.work.Constraints
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PropertySyncScheduler @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val workManager = WorkManager.getInstance(context)

    fun enqueue(userId: String) {
        val request = OneTimeWorkRequestBuilder<PropertySyncWorker>()
            .setInputData(workDataOf(PropertySyncWorker.USER_ID_KEY to userId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, java.util.concurrent.TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniqueWork(
            "property-sync-$userId",
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )
    }
}
