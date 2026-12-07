package com.wabi25.rentease.core.sync.proof

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.wabi25.rentease.core.database.BackendCacheDao
import com.wabi25.rentease.core.database.BackendCacheEntity
import com.wabi25.rentease.core.database.SyncOutboxDao
import com.wabi25.rentease.core.domain.auth.GoogleIdentityTokenProvider
import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

@HiltWorker
class TenantProofSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParameters: WorkerParameters,
    private val outboxDao: SyncOutboxDao,
    private val cacheDao: BackendCacheDao,
    private val backendRepository: BackendRepository,
    private val idTokenProvider: GoogleIdentityTokenProvider,
) : CoroutineWorker(appContext, workerParameters) {
    override suspend fun doWork(): Result {
        val userId = inputData.getString(USER_ID_KEY)?.takeIf(String::isNotBlank)
            ?: return Result.failure()
        return try {
            val idToken = idTokenProvider.requestAuthorizedToken(userId) ?: return Result.retry()
            val entries = outboxDao.getPendingTenantProofUploads(userId)
            val propertyIds = mutableSetOf<String>()
            for (entry in entries) {
                val propertyId = entry.resourcePath
                    .removePrefix("properties/")
                    .substringBefore("/tenantProofUploads/")
                    .takeIf(String::isNotBlank)
                    ?: return Result.failure()
                propertyIds += propertyId
                val response = backendRepository.execute(
                    BackendRequest(
                        endpoint = "uploadProof",
                        idToken = idToken,
                        actorId = userId,
                        propertyId = propertyId,
                        payloadJson = entry.payloadJson,
                        clientRequestId = entry.clientRequestId,
                        mutating = true,
                    ),
                )
                if (!response.ok) {
                    Log.w(TAG, "Proof upload was rejected (${response.errorCode ?: response.httpStatus}).")
                    return if (response.httpStatus >= 500 || response.errorCode in RETRYABLE_CODES) {
                        Result.retry()
                    } else {
                        Result.failure()
                    }
                }
                outboxDao.delete(entry.sequence)
            }
            propertyIds.forEach { propertyId ->
                val response = backendRepository.execute(
                    BackendRequest(
                        endpoint = "listMyProofs",
                        idToken = idToken,
                        actorId = userId,
                        propertyId = propertyId,
                        payloadJson = JSONObject().put("sinceEpochMillis", 0).toString(),
                    ),
                )
                if (!response.ok) {
                    Log.w(TAG, "Tenant submissions refresh was rejected (${response.errorCode ?: response.httpStatus}).")
                    return if (response.httpStatus >= 500 || response.errorCode in RETRYABLE_CODES) {
                        Result.retry()
                    } else {
                        Result.failure()
                    }
                }
                val data = JSONObject(response.responseJson).getJSONObject("data")
                cacheDao.upsertAll(
                    listOf(
                        BackendCacheEntity(
                            propertyId = propertyId,
                            recordType = "tenant-proof-snapshot",
                            recordId = "snapshot",
                            payloadJson = data.toString(),
                            updatedAtEpochMillis = System.currentTimeMillis(),
                        ),
                    ),
                )
            }
            Result.success()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: IOException) {
            Log.w(TAG, "Proof upload is temporarily unavailable.", exception)
            Result.retry()
        } catch (exception: Exception) {
            Log.e(TAG, "Proof upload sync failed.", exception)
            Result.failure()
        }
    }

    companion object {
        const val USER_ID_KEY = "tenant-proof-sync-user-id"
        private const val TAG = "TenantProofSync"
        private val RETRYABLE_CODES = setOf("RATE_LIMITED", "TEMPORARY_FAILURE", "LOCK_TIMEOUT")
    }
}
