package com.wabi25.rentease.core.sync.backend

import com.wabi25.rentease.core.domain.backend.BackendRepository
import com.wabi25.rentease.core.domain.backend.BackendRequest
import com.wabi25.rentease.core.domain.backend.BackendResponse
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONArray
import org.json.JSONObject

@Singleton
class DemoBackendRepository @Inject constructor() : BackendRepository {
    private val lock = Any()
    private val idempotentResponses = mutableMapOf<String, BackendResponse>()
    private val proofs = mutableListOf(
        JSONObject()
            .put("id", "demo-proof-1")
            .put("tenantId", "demo-tenant-1")
            .put("tenancyId", "demo-lease-1")
            .put("amountMinor", 1250000)
            .put("paidAt", "2026-12-01")
            .put("method", "GCash")
            .put("reference", "DEMO-REF-001")
            .put("note", "December rent")
            .put("status", "SUBMITTED")
            .put("chargeIds", JSONArray().put("demo-charge-1"))
            .put("duplicateProofIds", JSONArray())
            .put("attachments", JSONArray()),
    )
    private val payments = mutableListOf<JSONObject>()
    private val auditLogs = mutableListOf<JSONObject>()
    private val invoices = mutableListOf(
        JSONObject()
            .put("id", "demo-invoice-1")
            .put("propertyId", "demo-property-1")
            .put("tenancyId", "demo-lease-1")
            .put("tenantId", "demo-tenant-1")
            .put("invoiceNumber", "DEMO-INV-001")
            .put("status", "ISSUED")
            .put("issueDate", "2026-12-01")
            .put("dueDate", "2026-12-05")
            .put("coveredStartDate", "2026-12-01")
            .put("coveredEndDate", "2026-12-31")
            .put("totalAmountMinor", 1250000)
            .put("settingsJson", "{}"),
    )
    private val notifications = mutableListOf(
        JSONObject()
            .put("id", "demo-notification-1")
            .put("title", "Welcome to RentEase DEMO")
            .put("message", "Explore the seeded tenant, rent, and payment review data.")
            .put("readAtEpochMillis", ""),
    )
    private val paymentInfo = JSONObject()
        .put("qrText", "rentease-demo://gcash/demo-property-1")
        .put("instructions", "DEMO only. No real payment is made.")
        .put("currencyCode", "PHP")
    private var accessRequestStatus = "PENDING"

    override suspend fun execute(request: BackendRequest): BackendResponse {
        require(request.endpoint.isNotBlank()) { "Backend endpoint is required." }
        return synchronized(lock) {
            val idempotencyKey = if (request.mutating) {
                val requestId = request.clientRequestId?.takeIf(String::isNotBlank)
                    ?: throw IllegalArgumentException("Mutating API requests require a clientRequestId.")
                "${request.actorId.orEmpty()}:$requestId"
            } else {
                null
            }
            idempotencyKey?.let(idempotentResponses::get)?.let { return@synchronized it }
            val data = executeDemoRequest(request)
            val status = data.optString("status")
            val response = if (status in setOf("NOT_FOUND", "NOT_PENDING", "NOT_POSTED")) {
                BackendResponse(
                    httpStatus = 409,
                    ok = false,
                    responseJson = JSONObject()
                        .put("ok", false)
                        .put("error", JSONObject().put("code", status))
                        .put("data", data)
                        .toString(),
                    errorCode = status,
                )
            } else {
                BackendResponse(
                    httpStatus = 200,
                    ok = true,
                    responseJson = JSONObject().put("ok", true).put("data", data).toString(),
                )
            }
            if (idempotencyKey != null && response.ok) {
                idempotentResponses[idempotencyKey] = response
            }
            response
        }
    }

    private fun executeDemoRequest(request: BackendRequest): JSONObject = when (request.endpoint) {
        "whoami" -> JSONObject().put(
            "property",
            JSONObject().put("role", "owner").put("propertyId", "demo-property-1"),
        )
        "acceptConsent" -> consent()
        "requestAccess" -> JSONObject()
            .put("status", "Submitted")
            .put("requestId", "demo-access-request-1")
            .put("consent", JSONObject().put("version", "1").put("acceptedAt", now()))
        "listAccessRequests" -> JSONObject().put(
            "records",
            JSONArray().put(
                JSONObject()
                    .put("id", "demo-access-request-1")
                    .put("email", "tenant@example.test")
                    .put("name", "Taylor Tenant")
                    .put("phone", "09170000000")
                    .put("unitRequested", "Unit 1")
                    .put("status", accessRequestStatus),
            ),
        )
        "approveAccessRequest" -> if (accessRequestStatus != "PENDING") {
            JSONObject().put("status", "NOT_PENDING")
        } else {
            accessRequestStatus = "APPROVED"
            JSONObject().put("status", accessRequestStatus)
        }
        "rejectAccessRequest" -> if (accessRequestStatus != "PENDING") {
            JSONObject().put("status", "NOT_PENDING")
        } else {
            accessRequestStatus = "REJECTED"
            JSONObject().put("status", accessRequestStatus)
        }
        "listMyProofs" -> JSONObject()
            .put("proofs", JSONArray().apply { proofs.forEach { put(JSONObject(it.toString())) } })
            .put(
                "dueOptions",
                JSONArray().put(
                    JSONObject()
                        .put("chargeId", "demo-charge-1")
                        .put("label", "Rent")
                        .put("periodLabel", "December 2026")
                        .put("dueDate", "2026-12-01"),
                ),
            )
            .put("notifications", JSONArray().apply { notifications.forEach { put(JSONObject(it.toString())) } })
        "listPaymentRecords" -> JSONObject()
            .put("proofs", JSONArray().apply { proofs.forEach { put(JSONObject(it.toString())) } })
            .put("payments", JSONArray().apply { payments.forEach { put(JSONObject(it.toString())) } })
            .put("allocations", JSONArray())
            .put("auditLogs", JSONArray().apply { auditLogs.forEach { put(JSONObject(it.toString())) } })
        "listNotifications" -> JSONObject()
            .put("notifications", JSONArray().apply { notifications.forEach { put(JSONObject(it.toString())) } })
        "getTenantPaymentInfo" -> JSONObject().put("paymentInfo", JSONObject(paymentInfo.toString()))
        "listMyInvoices" -> JSONObject()
            .put("records", JSONObject()
                .put("invoices", JSONArray().apply { invoices.forEach { put(JSONObject(it.toString())) } })
                .put("invoiceLines", JSONArray()))
            .put("settings", JSONObject().put("currencyCode", "PHP"))
        "saveTenantPaymentInfo" -> {
            val payload = JSONObject(request.payloadJson)
            paymentInfo.put("qrText", payload.optString("qrText").take(1024))
            paymentInfo.put("instructions", payload.optString("instructions").take(1200))
            JSONObject().put("paymentInfo", JSONObject(paymentInfo.toString()))
        }
        "uploadProof" -> uploadProof(request)
        "approveProof" -> updateProof(request, "APPROVED")
        "rejectProof", "requestProofResubmission" -> updateProof(request, "REJECTED")
        "recordCashPayment" -> recordCashPayment(request)
        "voidPayment" -> voidPayment(request)
        "markNotificationRead" -> JSONObject().put("updated", true)
        "getProofAsset" -> JSONObject()
            .put("name", "demo-proof.jpg")
            .put("mimeType", "image/jpeg")
            .put("contentBase64", "")
        else -> JSONObject()
            .put("records", JSONArray())
            .put("properties", JSONArray())
            .put("units", JSONArray())
            .put("members", JSONArray())
            .put("invoices", JSONArray())
            .put("proofs", JSONArray())
            .put("payments", JSONArray())
            .put("allocations", JSONArray())
            .put("notifications", JSONArray())
            .put("dueOptions", JSONArray())
    }

    private fun consent(): JSONObject = JSONObject().put(
        "consent",
        JSONObject().put("version", "1").put("acceptedAt", now()),
    )

    private fun uploadProof(request: BackendRequest): JSONObject {
        val payload = JSONObject(request.payloadJson)
        val id = request.clientRequestId ?: "demo-proof-${proofs.size + 1}"
        val proof = JSONObject()
            .put("id", id)
            .put("tenantId", "demo-tenant-1")
            .put("tenancyId", "demo-lease-1")
            .put("amountMinor", payload.optLong("amountMinor"))
            .put("paidAt", payload.optString("paidAt"))
            .put("method", payload.optString("method"))
            .put("reference", payload.optString("reference"))
            .put("note", payload.optString("note"))
            .put("status", "SUBMITTED")
            .put("chargeIds", payload.optJSONArray("chargeIds") ?: JSONArray())
            .put("duplicateProofIds", JSONArray())
            .put("attachments", JSONArray().apply {
                payload.optJSONArray("files")?.let { files ->
                    for (index in 0 until files.length()) {
                        val file = files.optJSONObject(index) ?: continue
                        put(
                            JSONObject()
                                .put("id", "$id-file-$index")
                                .put("name", file.optString("name"))
                                .put("mimeType", file.optString("mimeType")),
                        )
                    }
                }
            })
        proofs.removeAll { it.optString("id") == id }
        proofs += proof
        return JSONObject().put("proof", JSONObject(proof.toString()))
    }

    private fun updateProof(request: BackendRequest, status: String): JSONObject {
        val payload = JSONObject(request.payloadJson)
        val proofId = payload.optString("proofId")
        val proof = proofs.firstOrNull { it.optString("id") == proofId }
            ?: return JSONObject().put("status", "NOT_FOUND")
        if (proof.optString("status") != "SUBMITTED") {
            return JSONObject().put("status", "NOT_PENDING")
        }
        if (status != "APPROVED" && payload.optString("reason").isBlank()) {
            throw IllegalArgumentException("A decline reason is required.")
        }
        proof.put("status", status)
        proof.put("rejectionReason", payload.optString("reason"))
        if (status == "APPROVED") {
            val payment = JSONObject()
                .put("id", "demo-payment-${payments.size + 1}")
                .put("tenantId", proof.optString("tenantId"))
                .put("amountMinor", payload.optLong("approvedAmountMinor", proof.optLong("amountMinor")))
                .put("paidAt", proof.optString("paidAt"))
                .put("method", proof.optString("method"))
                .put("source", "proof")
                .put("status", "POSTED")
            payments += payment
        }
        return JSONObject().put("proof", JSONObject(proof.toString()))
    }

    private fun recordCashPayment(request: BackendRequest): JSONObject {
        val payload = JSONObject(request.payloadJson)
        val payment = JSONObject()
            .put("id", request.clientRequestId ?: "demo-payment-${payments.size + 1}")
            .put("tenantId", payload.optString("tenantId"))
            .put("amountMinor", payload.optLong("amountMinor"))
            .put("paidAt", payload.optString("paidAt"))
            .put("method", "cash")
            .put("source", "manual")
            .put("status", "POSTED")
        payments.removeAll { it.optString("id") == payment.optString("id") }
        payments += payment
        return JSONObject().put("payment", JSONObject(payment.toString()))
    }

    private fun voidPayment(request: BackendRequest): JSONObject {
        val payload = JSONObject(request.payloadJson)
        val payment = payments.firstOrNull { it.optString("id") == payload.optString("paymentId") }
            ?: return JSONObject().put("status", "NOT_FOUND")
        if (payment.optString("status", "POSTED") != "POSTED") {
            return JSONObject().put("status", "NOT_POSTED")
        }
        val reason = payload.optString("reason").trim()
        if (reason.isBlank()) throw IllegalArgumentException("A void reason is required.")
        payment.put("status", "VOID").put("voidReason", reason)
        val audit = JSONObject()
            .put("id", "demo-audit-${auditLogs.size + 1}")
            .put("eventType", "PAYMENT_VOIDED")
            .put("targetId", payment.optString("id"))
            .put("reason", reason)
            .put("createdAt", now())
        auditLogs += audit
        return JSONObject()
            .put("paymentId", payment.optString("id"))
            .put("status", "VOID")
            .put("reason", reason)
            .put("auditLog", JSONObject(audit.toString()))
    }

    private fun now(): String = java.time.Instant.now().toString()
}
