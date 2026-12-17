package com.wabi25.rentease.core.sync.backend

import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendRepositoryContractTest {
    private fun repository(): BackendRepository = DemoBackendRepository()

    @Test
    fun tenantPaymentDetailsAreReadableAndMutationsAreIdempotent() = runBlocking {
        val backend = repository()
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
        assertTrue(saved.ok)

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
        assertEquals(saved.responseJson, replay.responseJson)

        val read = backend.execute(
            BackendRequest(
                endpoint = "getTenantPaymentInfo",
                idToken = "demo-token",
                actorId = "tenant",
                propertyId = "demo-property-1",
            ),
        )
        assertTrue(read.ok)
        val paymentInfo = JSONObject(read.responseJson).getJSONObject("data").getJSONObject("paymentInfo")
        assertEquals("gcash://static-code", paymentInfo.getString("qrText"))
        assertEquals("Use the property account.", paymentInfo.getString("instructions"))
    }

    @Test
    fun seededTenantInvoiceIsAvailableInTheContractShape() = runBlocking {
        val result = repository().execute(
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
        assertTrue(result.ok)
        assertEquals("demo-invoice-1", records.getJSONArray("invoices").getJSONObject(0).getString("id"))
        assertEquals("DEMO-INV-001", records.getJSONArray("invoices").getJSONObject(0).getString("invoiceNumber"))
    }

    @Test
    fun approvalRetryCreatesOnlyOnePayment() = runBlocking {
        val backend = repository()
        val approval = BackendRequest(
            endpoint = "approveProof",
            idToken = "demo-token",
            actorId = "owner",
            propertyId = "demo-property-1",
            payloadJson = JSONObject().put("proofId", "demo-proof-1").toString(),
            clientRequestId = "approval-1",
            mutating = true,
        )
        assertTrue(backend.execute(approval).ok)
        assertTrue(backend.execute(approval).ok)
        val payments = JSONObject(
            backend.execute(
                BackendRequest(
                    endpoint = "listPaymentRecords",
                    idToken = "demo-token",
                    actorId = "owner",
                    propertyId = "demo-property-1",
                ),
            ).responseJson,
        ).getJSONObject("data").getJSONArray("payments")
        assertEquals(1, payments.length())

        val conflictingReview = backend.execute(approval.copy(clientRequestId = "approval-2"))
        assertFalse(conflictingReview.ok)
        assertEquals("NOT_PENDING", conflictingReview.errorCode)
    }

    @Test
    fun manualPaymentCanBeVoidedWithReasonAndSingleAuditRecord() = runBlocking {
        val backend = repository()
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
        assertTrue(recorded.ok)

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
        assertTrue(voided.ok)
        assertEquals(voided.responseJson, backend.execute(voidRequest).responseJson)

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
        assertEquals("VOID", payment.getString("status"))
        assertEquals("Duplicate entry", payment.getString("voidReason"))
        assertEquals(1, data.getJSONArray("auditLogs").length())
    }

    @Test
    fun mutatingRequestsRequireAnIdempotencyKey() {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository().execute(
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
        assertTrue(failure.message.orEmpty().contains("clientRequestId"))
    }
}
