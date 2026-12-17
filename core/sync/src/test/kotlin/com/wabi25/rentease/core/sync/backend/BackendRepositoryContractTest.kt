package com.wabi25.rentease.core.sync.backend

import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.sync.consent.prepareTenantAccessPayload
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendRepositoryContractTest {
    private fun repositories(): List<Pair<String, () -> BackendRepository>> = listOf(
        "DEMO" to { DemoBackendRepository() },
        "SHEETS fake adapter" to { FakeAppsScriptBackendRepository() },
        "SUPABASE fake adapter" to { FakeSupabaseBackendRepository() },
    )

    private fun forEachBackend(block: suspend (String, BackendRepository) -> Unit) = runBlocking {
        repositories().forEach { (name, factory) -> block(name, factory()) }
    }

    @Test
    fun tenantPaymentDetailsAreReadableAndMutationsAreIdempotent() = forEachBackend { name, backend ->
        val saved = backend.execute(
            BackendRequest(
                endpoint = "saveTenantPaymentInfo",
                idToken = "demo-token",
                actorId = "owner",
                propertyId = "demo-property-1",
                payloadJson = JSONObject()
                    .put("qrText", "gcash://static-code")
                    .put("instructions", "Use the property account.")
                    .toString(),
                clientRequestId = "payment-info-save-1",
                mutating = true,
            ),
        )
        assertTrue("$name: save should succeed", saved.ok)

        val replay = backend.execute(
            BackendRequest(
                endpoint = "saveTenantPaymentInfo",
                idToken = "demo-token",
                actorId = "owner",
                propertyId = "demo-property-1",
                payloadJson = JSONObject().put("qrText", "different").toString(),
                clientRequestId = "payment-info-save-1",
                mutating = true,
            ),
        )
        assertEquals("$name: retry should return the original result", saved.responseJson, replay.responseJson)

        val read = backend.execute(
            BackendRequest(
                endpoint = "getTenantPaymentInfo",
                idToken = "demo-token",
                actorId = "tenant",
                propertyId = "demo-property-1",
            ),
        )
        assertTrue("$name: tenant should read payment details", read.ok)
        val paymentInfo = JSONObject(read.responseJson).getJSONObject("data").getJSONObject("paymentInfo")
        assertEquals("gcash://static-code", paymentInfo.getString("qrText"))
        assertEquals("Use the property account.", paymentInfo.getString("instructions"))
    }

    @Test
    fun seededTenantInvoiceIncludesPdfLineDetails() = forEachBackend { name, backend ->
        val result = backend.execute(
            BackendRequest(
                endpoint = "listMyInvoices",
                idToken = "demo-token",
                actorId = "demo-tenant",
                propertyId = "demo-property-1",
            ),
        )
        val records = JSONObject(result.responseJson)
            .getJSONObject("data")
            .getJSONObject("records")
        assertTrue("$name: tenant invoice query should succeed", result.ok)
        assertEquals("$name: invoice identifier", "demo-invoice-1", records.getJSONArray("invoices").getJSONObject(0).getString("id"))
        assertEquals("$name: invoice number", "DEMO-INV-001", records.getJSONArray("invoices").getJSONObject(0).getString("invoiceNumber"))
        val line = records.getJSONArray("invoiceLines").getJSONObject(0)
        assertEquals("$name: invoice line belongs to the invoice", "demo-invoice-1", line.getString("invoiceId"))
        assertEquals("$name: invoice description", "December rent", line.getString("description"))
        assertEquals("$name: invoice line amount", 1250000, line.getLong("amountMinor"))
    }

    @Test
    fun tenantAccessRequestCanBeSubmittedAndApproved() = forEachBackend { name, backend ->
        val request = BackendRequest(
            endpoint = "requestAccess",
            idToken = "demo-token",
            actorId = "demo-tenant",
            propertyId = "demo-property-1",
            payloadJson = JSONObject()
                .put("propertyCode", "DEMO-ACCESS")
                .put("unitRequested", "Unit 1")
                .put("consentAccepted", true)
                .toString(),
            clientRequestId = "tenant-access-request",
            mutating = true,
        )
        assertTrue("$name: tenant request is accepted", backend.execute(request).ok)
        val pending = backend.execute(
            BackendRequest(
                endpoint = "listAccessRequests",
                idToken = "demo-token",
                actorId = "owner",
                propertyId = "demo-property-1",
            ),
        )
        assertEquals(
            "$name: manager sees the pending request",
            "PENDING",
            JSONObject(pending.responseJson).getJSONObject("data")
                .getJSONArray("records").getJSONObject(0).getString("status"),
        )
        assertTrue(
            "$name: manager approves the request",
            backend.execute(
                BackendRequest(
                    endpoint = "approveAccessRequest",
                    idToken = "demo-token",
                    actorId = "owner",
                    propertyId = "demo-property-1",
                    payloadJson = JSONObject().put("requestId", "demo-access-request-1").toString(),
                    clientRequestId = "approve-access-request",
                    mutating = true,
                ),
            ).ok,
        )
    }

    @Test
    fun proofUploadRetriesDoNotCreateAnotherSubmission() = forEachBackend { name, backend ->
        val upload = BackendRequest(
            endpoint = "uploadProof",
            idToken = "demo-token",
            actorId = "demo-tenant",
            propertyId = "demo-property-1",
            payloadJson = JSONObject()
                .put("chargeIds", org.json.JSONArray().put("demo-charge-1"))
                .put("amountMinor", 700000)
                .put("paidAt", "2026-12-01")
                .put("method", "GCash")
                .put("reference", "IDEMPOTENT-REF")
                .toString(),
            clientRequestId = "idempotent-proof-upload",
            mutating = true,
        )
        val first = backend.execute(upload)
        val retry = backend.execute(upload)
        assertTrue("$name: proof upload succeeds", first.ok)
        assertEquals("$name: retry returns the original response", first.responseJson, retry.responseJson)
        val proofs = JSONObject(
            backend.execute(
                BackendRequest(
                    endpoint = "listMyProofs",
                    idToken = "demo-token",
                    actorId = "demo-tenant",
                    propertyId = "demo-property-1",
                ),
            ).responseJson,
        ).getJSONObject("data").getJSONArray("proofs")
        assertEquals("$name: exactly one matching proof exists", 1, (0 until proofs.length()).count {
            proofs.getJSONObject(it).optString("id") == "idempotent-proof-upload"
        })
    }

    @Test
    fun approvalRetryCreatesOnePaymentAndAllocatesOldestChargesFirst() = forEachBackend { name, backend ->
        val approval = BackendRequest(
            endpoint = "approveProof",
            idToken = "demo-token",
            actorId = "owner",
            propertyId = "demo-property-1",
            payloadJson = JSONObject().put("proofId", "demo-proof-1").toString(),
            clientRequestId = "approval-1",
            mutating = true,
        )
        assertTrue("$name: first approval succeeds", backend.execute(approval).ok)
        assertTrue("$name: retry is idempotent", backend.execute(approval).ok)
        val paymentData = JSONObject(
            backend.execute(
                BackendRequest(
                    endpoint = "listPaymentRecords",
                    idToken = "demo-token",
                    actorId = "owner",
                    propertyId = "demo-property-1",
                ),
            ).responseJson,
        ).getJSONObject("data")
        val payments = paymentData.getJSONArray("payments")
        assertEquals("$name: one payment is created", 1, payments.length())
        val paymentId = payments.getJSONObject(0).getString("id")
        val paymentAllocations = paymentData.getJSONArray("allocations")
        assertEquals("$name: oldest charge gets the first allocation", "demo-charge-1", paymentAllocations.getJSONObject(0).getString("chargeId"))
        assertEquals("$name: oldest charge is paid first", 700000, paymentAllocations.getJSONObject(0).getLong("amountMinor"))
        assertEquals("$name: next oldest charge gets the remainder", "demo-charge-2", paymentAllocations.getJSONObject(1).getString("chargeId"))
        assertEquals("$name: remainder amount", 550000, paymentAllocations.getJSONObject(1).getLong("amountMinor"))
        assertEquals("$name: allocations belong to payment", paymentId, paymentAllocations.getJSONObject(0).getString("paymentId"))

        val conflictingReview = backend.execute(approval.copy(clientRequestId = "approval-2"))
        assertFalse("$name: a second distinct approval is rejected", conflictingReview.ok)
        assertEquals("$name: proof is no longer pending", "NOT_PENDING", conflictingReview.errorCode)
    }

    @Test
    fun declinedProofCanBeReplacedAndApproved() = forEachBackend { name, backend ->
        val declined = backend.execute(
            BackendRequest(
                endpoint = "rejectProof",
                idToken = "demo-token",
                actorId = "owner",
                propertyId = "demo-property-1",
                payloadJson = JSONObject().put("proofId", "demo-proof-1").put("reason", "Please upload a clearer receipt.").toString(),
                clientRequestId = "decline-proof",
                mutating = true,
            ),
        )
        assertTrue("$name: manager can decline with a reason", declined.ok)

        val replacement = backend.execute(
            BackendRequest(
                endpoint = "uploadProof",
                idToken = "demo-token",
                actorId = "demo-tenant",
                propertyId = "demo-property-1",
                payloadJson = JSONObject()
                    .put("chargeIds", org.json.JSONArray().put("demo-charge-1").put("demo-charge-2"))
                    .put("amountMinor", 1250000)
                    .put("paidAt", "2026-12-01")
                    .put("method", "GCash")
                    .put("reference", "DEMO-REF-NEW")
                    .put("supersedesProofId", "demo-proof-1")
                    .toString(),
                clientRequestId = "replacement-proof",
                mutating = true,
            ),
        )
        assertTrue("$name: tenant can submit a replacement", replacement.ok)
        val proof = JSONObject(replacement.responseJson).getJSONObject("data").getJSONObject("proof")
        assertEquals("$name: replacement remains pending review", "SUBMITTED", proof.getString("status"))

        val approval = backend.execute(
            BackendRequest(
                endpoint = "approveProof",
                idToken = "demo-token",
                actorId = "owner",
                propertyId = "demo-property-1",
                payloadJson = JSONObject().put("proofId", "replacement-proof").toString(),
                clientRequestId = "approve-replacement",
                mutating = true,
            ),
        )
        assertTrue("$name: manager can approve the replacement", approval.ok)
    }

    @Test
    fun manualPaymentCanBeVoidedWithReasonAndSingleAuditRecord() = forEachBackend { name, backend ->
        val paymentRequestId = "cash-payment-to-void"
        val recorded = backend.execute(
            BackendRequest(
                endpoint = "recordCashPayment",
                idToken = "demo-token",
                actorId = "owner",
                propertyId = "demo-property-1",
                payloadJson = JSONObject()
                    .put("tenantId", "demo-tenant-1")
                    .put("tenancyId", "demo-lease-1")
                    .put("amountMinor", 500)
                    .put("paidAt", "2026-12-01")
                    .toString(),
                clientRequestId = paymentRequestId,
                mutating = true,
            ),
        )
        assertTrue("$name: manual payment is recorded", recorded.ok)

        val voidRequest = BackendRequest(
            endpoint = "voidPayment",
            idToken = "demo-token",
            actorId = "owner",
            propertyId = "demo-property-1",
            payloadJson = JSONObject()
                .put("paymentId", paymentRequestId)
                .put("reason", "Duplicate entry")
                .toString(),
            clientRequestId = "void-cash-payment",
            mutating = true,
        )
        val voided = backend.execute(voidRequest)
        assertTrue("$name: payment can be voided", voided.ok)
        assertEquals("$name: void retry is idempotent", voided.responseJson, backend.execute(voidRequest).responseJson)

        val data = JSONObject(
            backend.execute(
                BackendRequest(
                    endpoint = "listPaymentRecords",
                    idToken = "demo-token",
                    actorId = "owner",
                    propertyId = "demo-property-1",
                ),
            ).responseJson,
        ).getJSONObject("data")
        val payment = data.getJSONArray("payments").getJSONObject(0)
        assertEquals("$name: payment is voided", "VOID", payment.getString("status"))
        assertEquals("$name: void reason is retained", "Duplicate entry", payment.getString("voidReason"))
        assertEquals("$name: audit record is written once", 1, data.getJSONArray("auditLogs").length())
        assertEquals("$name: void removes active allocations", 0, data.getJSONArray("allocations").length())
        val dueOptions = JSONObject(
            backend.execute(
                BackendRequest(
                    endpoint = "listMyProofs",
                    idToken = "demo-token",
                    actorId = "demo-tenant",
                    propertyId = "demo-property-1",
                ),
            ).responseJson,
        ).getJSONObject("data").getJSONArray("dueOptions")
        assertEquals("$name: void reopens the oldest due", 700000, dueOptions.getJSONObject(0).getLong("outstandingMinor"))
    }

    @Test
    fun mutatingRequestsRequireAnIdempotencyKey() = forEachBackend { name, backend ->
        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                backend.execute(
                    BackendRequest(
                        endpoint = "saveTenantPaymentInfo",
                        idToken = "demo-token",
                        actorId = "owner",
                        propertyId = "demo-property-1",
                        mutating = true,
                    ),
                )
            }
        }
        assertTrue("$name: missing idempotency key is rejected", failure.message.orEmpty().contains("clientRequestId"))
    }
}

private class FakeAppsScriptBackendRepository(
    private val fakeApi: BackendRepository = DemoBackendRepository(),
) : BackendRepository {
    override suspend fun execute(request: BackendRequest) = fakeApi.execute(
        request.copy(
            endpoint = toAppsScriptEnvelope(request).getString("endpoint"),
            propertyId = toAppsScriptEnvelope(request).optString("propertyId"),
            payloadJson = toAppsScriptEnvelope(request).getJSONObject("payload").toString(),
        ),
    )
}

private class FakeSupabaseBackendRepository(
    private val fakeRpc: BackendRepository = DemoBackendRepository(),
) : BackendRepository {
    override suspend fun execute(request: BackendRequest): com.wabi25.rentease.core.domain.backend.BackendResponse {
        val payload = prepareTenantAccessPayload(request.endpoint, request.payloadJson)
        val rpc = toSupabaseRpcEnvelope(request, payload)
        return fakeRpc.execute(
            request.copy(
                endpoint = rpc.getString("p_endpoint"),
                propertyId = rpc.optString("p_property_id"),
                payloadJson = rpc.getJSONObject("p_payload").toString(),
            ),
        )
    }
}
