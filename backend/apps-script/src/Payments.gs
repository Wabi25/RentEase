var RentEase = RentEase || {};

RentEase.Payments = (function () {
  var MAX_FILE_BYTES = Math.floor(1.5 * 1024 * 1024);
  var MAX_FILES = 5;
  var ALLOWED_MIME_TYPES = ["image/jpeg", "image/png", "application/pdf"];

  function uploadProof(mapping, actor, payload, clientRequestId) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var tenant = requireTenantForEmail(spreadsheet, mapping, actor.email);
    var amountMinor = requirePositiveInteger(payload.amountMinor, "amountMinor");
    var paidAt = requireIsoDate(payload.paidAt, "paidAt");
    var method = requireText(payload.method, "method", 80);
    var reference = optionalText(payload.reference, 160);
    var note = optionalText(payload.note, 2000);
    var chargeIds = requireUniqueIds(payload.chargeIds, "chargeIds");
    validateTenantChargeTargets(spreadsheet, mapping, tenant.id, chargeIds);
    var tenancyId = uniqueTenancyIdForCharges(spreadsheet, chargeIds);
    var previous = payload.supersedesProofId
      ? findProof(spreadsheet, payload.supersedesProofId)
      : null;
    var revision = resolveRevision(previous, tenant.id);
    var files = validateFiles(payload.files);
    var proofId = "proof-" + clientRequestId;
    var proofSheet = getSheet(spreadsheet, "PaymentProofs");
    var alreadySaved = readRows(proofSheet).find(function (row) {
      return String(row.id) === proofId || String(row.clientRequestId) === String(clientRequestId);
    });
    if (alreadySaved) {
      return { proofId: String(alreadySaved.id), status: String(alreadySaved.status) };
    }

    var folder = DriveApp.getFolderById(mapping.driveFolderId);
    var savedFiles = [];
    try {
      files.forEach(function (file, index) {
        var name = safeFileName(file.name, index, file.mimeType);
        var blob = Utilities.newBlob(file.bytes, file.mimeType, name);
        var driveFile = folder.createFile(blob);
        savedFiles.push({
          driveFileId: driveFile.getId(),
          mimeType: file.mimeType,
          sizeBytes: file.bytes.length,
          sha256: file.sha256,
          originalName: name
        });
      });

      var now = new Date().toISOString();
      var nowEpoch = Date.now();
      var groupId = previous ? String(previous.submissionGroupId) : "proof-group-" + clientRequestId;
      var proof = {
        id: proofId,
        tenantId: String(tenant.id),
        tenancyId: tenancyId,
        submissionGroupId: groupId,
        revisionNumber: revision,
        supersedesProofId: previous ? String(previous.id) : "",
        clientRequestId: String(clientRequestId),
        chargeIdsJson: JSON.stringify(chargeIds),
        amountMinor: amountMinor,
        paidAt: paidAt,
        method: method,
        reference: reference,
        note: note,
        status: "SUBMITTED",
        reviewedBy: "",
        reviewedAtEpochMillis: "",
        rejectionReason: "",
        approvedAmountMinor: "",
        paymentId: "",
        attachmentsDeletedAtEpochMillis: "",
        createdAtEpochMillis: nowEpoch,
        updatedAtEpochMillis: nowEpoch,
        createdAt: now,
        updatedAt: now,
        updatedBy: actor.email,
        deleted: false
      };
      appendRow(proofSheet, "PaymentProofs", proof);
      savedFiles.forEach(function (file) {
        appendRow(getSheet(spreadsheet, "ProofFiles"), "ProofFiles", {
          id: Utilities.getUuid(),
          proofId: proofId,
          driveFileId: file.driveFileId,
          mimeType: file.mimeType,
          sizeBytes: file.sizeBytes,
          sha256: file.sha256,
          originalName: file.originalName,
          deletedAtEpochMillis: "",
          createdAtEpochMillis: nowEpoch,
          updatedAtEpochMillis: nowEpoch,
          createdAt: now,
          updatedAt: now,
          updatedBy: actor.email,
          deleted: false
        });
      });
      notifyManagers(mapping, "PROOF_SUBMITTED", proofId, "A tenant submitted payment proof for review.");
      return { proofId: proofId, status: "SUBMITTED", revisionNumber: revision };
    } catch (error) {
      savedFiles.forEach(function (file) {
        try {
          DriveApp.getFileById(file.driveFileId).setTrashed(true);
        } catch (cleanupError) {
          console.error("Could not remove incomplete proof upload: " + cleanupError);
        }
      });
      throw error;
    }
  }

  function listMyProofs(mapping, actor, payload) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var tenant = requireTenantForEmail(spreadsheet, mapping, actor.email);
    var since = parseCursor(payload && payload.sinceEpochMillis, "proof sync");
    var proofs = readRows(getSheet(spreadsheet, "PaymentProofs"))
      .filter(function (row) {
        return String(row.tenantId) === String(tenant.id) &&
          String(row.deleted).toLowerCase() !== "true" &&
          (since == null || Number(row.updatedAtEpochMillis || 0) >= since);
      })
      .map(function (row) {
        return proofRecord(row, readRows(getSheet(spreadsheet, "ProofFiles")));
      });
    return {
      proofs: proofs,
      dueOptions: listDueOptions(spreadsheet, mapping, String(tenant.id)),
      notifications: RentEase.Notifications.listForEmail(mapping, actor.email, since).notifications,
      nextCursorEpochMillis: Date.now()
    };
  }

  function listRecords(mapping, payload, actorEmail) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var since = parseCursor(payload && payload.sinceEpochMillis, "payment sync");
    var files = readRows(getSheet(spreadsheet, "ProofFiles"));
    var proofs = readRows(getSheet(spreadsheet, "PaymentProofs"))
      .filter(function (row) {
        return String(row.deleted).toLowerCase() !== "true" &&
          (since == null || Number(row.updatedAtEpochMillis || 0) >= since);
      })
      .map(function (row) {
        var record = proofRecord(row, files);
        record.duplicateProofIds = findDuplicates(row, readRows(getSheet(spreadsheet, "PaymentProofs")), files);
        return record;
      });
    var payments = readRows(getSheet(spreadsheet, "Payments"))
      .filter(function (row) {
        return String(row.deleted).toLowerCase() !== "true" &&
          (since == null || Number(row.updatedAtEpochMillis || 0) >= since);
      })
      .map(paymentRecord);
    var allocations = readRows(getSheet(spreadsheet, "PaymentAllocations"))
      .filter(function (row) {
        return String(row.deleted).toLowerCase() !== "true" &&
          (since == null || Number(row.updatedAtEpochMillis || 0) >= since);
      })
      .map(allocationRecord);
    return {
      proofs: proofs,
      payments: payments,
      allocations: allocations,
      notifications: RentEase.Notifications.listForEmail(mapping, actorEmail, since).notifications,
      nextCursorEpochMillis: Date.now()
    };
  }

  function approveProof(mapping, actor, payload) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var proof = findProof(spreadsheet, payload.proofId);
    requireReviewableProof(proof);
    var approvedAmountMinor = requirePositiveInteger(payload.approvedAmountMinor, "approvedAmountMinor");
    var allocations = validatePaymentAllocations(
      spreadsheet,
      mapping,
      String(proof.tenantId),
      approvedAmountMinor,
      payload.allocations
    );
    var paymentId = "payment-" + proof.id;
    var existingPayment = readRows(getSheet(spreadsheet, "Payments")).find(function (row) {
      return String(row.id) === paymentId;
    });
    var now = new Date().toISOString();
    var nowEpoch = Date.now();
    if (!existingPayment) {
      appendRow(getSheet(spreadsheet, "Payments"), "Payments", {
        id: paymentId,
        tenantId: String(proof.tenantId),
        tenancyId: String(proof.tenancyId || ""),
        amountMinor: approvedAmountMinor,
        paidAt: String(proof.paidAt),
        method: String(proof.method),
        reference: String(proof.reference || ""),
        note: String(proof.note || ""),
        source: "PROOF",
        sourceProofId: String(proof.id),
        status: "POSTED",
        createdAtEpochMillis: nowEpoch,
        updatedAtEpochMillis: nowEpoch,
        createdAt: now,
        updatedAt: now,
        updatedBy: actor.email,
        deleted: false
      });
      writeAllocations(spreadsheet, paymentId, proof.tenantId, allocations, actor.email, now, nowEpoch);
    }
    updateProof(spreadsheet, proof, {
      status: "APPROVED",
      reviewedBy: actor.email,
      reviewedAtEpochMillis: nowEpoch,
      approvedAmountMinor: approvedAmountMinor,
      paymentId: paymentId,
      rejectionReason: ""
    }, actor.email, now);
    appendAudit(spreadsheet, actor.email, "PROOF_APPROVED", proof.id, {
      paymentId: paymentId,
      approvedAmountMinor: approvedAmountMinor,
      allocations: allocations
    }, now);
    RentEase.Notifications.notifyEmail(
      mapping,
      tenantEmail(spreadsheet, proof.tenantId),
      "PROOF_APPROVED",
      "PaymentProof",
      proof.id,
      "Your payment proof was approved."
    );
    return { proofId: String(proof.id), status: "APPROVED", paymentId: paymentId };
  }

  function rejectProof(mapping, actor, payload, status) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var proof = findProof(spreadsheet, payload.proofId);
    requireReviewableProof(proof);
    var reason = requireText(payload.reason, "reason", 1000);
    var now = new Date().toISOString();
    var nowEpoch = Date.now();
    updateProof(spreadsheet, proof, {
      status: status,
      reviewedBy: actor.email,
      reviewedAtEpochMillis: nowEpoch,
      rejectionReason: reason
    }, actor.email, now);
    appendAudit(spreadsheet, actor.email, status === "REJECTED" ? "PROOF_REJECTED" : "PROOF_RESUBMISSION_REQUESTED", proof.id, {
      reason: reason
    }, now);
    RentEase.Notifications.notifyEmail(
      mapping,
      tenantEmail(spreadsheet, proof.tenantId),
      status,
      "PaymentProof",
      proof.id,
      status === "REJECTED"
        ? "Your payment proof was rejected: " + reason
        : "Please resubmit your payment proof: " + reason
    );
    return { proofId: String(proof.id), status: status, reason: reason };
  }

  function recordCashPayment(mapping, actor, payload, clientRequestId) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var tenant = findActiveById(spreadsheet, "Tenants", payload.tenantId, "Tenant");
    var amountMinor = requirePositiveInteger(payload.amountMinor, "amountMinor");
    var paidAt = requireIsoDate(payload.paidAt, "paidAt");
    var allocations = validatePaymentAllocations(
      spreadsheet,
      mapping,
      String(tenant.id),
      amountMinor,
      payload.allocations
    );
    var paymentId = "manual-" + clientRequestId;
    var paymentSheet = getSheet(spreadsheet, "Payments");
    var existing = readRows(paymentSheet).find(function (row) { return String(row.id) === paymentId; });
    if (existing) return paymentRecord(existing);
    var now = new Date().toISOString();
    var nowEpoch = Date.now();
    var payment = {
      id: paymentId,
      tenantId: String(tenant.id),
      tenancyId: String(payload.tenancyId || ""),
      amountMinor: amountMinor,
      paidAt: paidAt,
      method: "CASH",
      reference: optionalText(payload.reference, 160),
      note: optionalText(payload.note, 2000),
      source: "MANUAL",
      sourceProofId: "",
      status: "POSTED",
      createdAtEpochMillis: nowEpoch,
      updatedAtEpochMillis: nowEpoch,
      createdAt: now,
      updatedAt: now,
      updatedBy: actor.email,
      deleted: false
    };
    appendRow(paymentSheet, "Payments", payment);
    writeAllocations(spreadsheet, paymentId, tenant.id, allocations, actor.email, now, nowEpoch);
    appendAudit(spreadsheet, actor.email, "CASH_PAYMENT_RECORDED", paymentId, {
      tenantId: String(tenant.id),
      amountMinor: amountMinor
    }, now);
    RentEase.Notifications.notifyEmail(
      mapping,
      RentEase.Registry.normalizeEmail(tenant.email),
      "PAYMENT_RECORDED",
      "Payment",
      paymentId,
      "A payment was recorded for your account."
    );
    return paymentRecord(payment);
  }

  function getProofAsset(mapping, payload) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var fileRow = readRows(getSheet(spreadsheet, "ProofFiles")).find(function (row) {
      return String(row.id) === String(payload.proofFileId) &&
        String(row.deleted).toLowerCase() !== "true";
    });
    if (!fileRow) throw apiError("PROOF_FILE_NOT_FOUND", "Proof file was not found.", 404);
    var proof = findProof(spreadsheet, fileRow.proofId);
    if (String(proof.deleted).toLowerCase() === "true") {
      throw apiError("PROOF_FILE_NOT_FOUND", "Proof file was not found.", 404);
    }
    var file = DriveApp.getFileById(String(fileRow.driveFileId));
    if (!isInFolder(file, mapping.driveFolderId)) {
      throw apiError("PROOF_FILE_NOT_FOUND", "Proof file was not found.", 404);
    }
    var blob = file.getBlob();
    return {
      id: String(fileRow.id),
      mimeType: String(fileRow.mimeType),
      name: String(fileRow.originalName || ""),
      contentBase64: Utilities.base64Encode(blob.getBytes())
    };
  }

  function deleteProofFiles(mapping, actor, payload) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var proof = findProof(spreadsheet, payload.proofId);
    var filesSheet = getSheet(spreadsheet, "ProofFiles");
    var files = readRows(filesSheet).filter(function (row) {
      return String(row.proofId) === String(proof.id) &&
        String(row.deleted).toLowerCase() !== "true";
    });
    var nowEpoch = Date.now();
    var now = new Date().toISOString();
    files.forEach(function (row) {
      if (!isInFolder(DriveApp.getFileById(String(row.driveFileId)), mapping.driveFolderId)) {
        throw apiError("PROOF_FILE_NOT_FOUND", "A proof file was not found in the private property folder.", 404);
      }
      DriveApp.getFileById(String(row.driveFileId)).setTrashed(true);
      updateRow(filesSheet, row.id, {
        deleted: true,
        deletedAtEpochMillis: nowEpoch,
        updatedAtEpochMillis: nowEpoch,
        updatedAt: now,
        updatedBy: actor.email
      });
    });
    updateProof(spreadsheet, proof, { attachmentsDeletedAtEpochMillis: nowEpoch }, actor.email, now);
    appendAudit(spreadsheet, actor.email, "PROOF_FILES_DELETED", proof.id, {
      fileCount: files.length
    }, now);
    return { proofId: String(proof.id), deletedFileCount: files.length };
  }

  function addInvoicePaymentStatuses(mapping, result) {
    var records = result.records || {};
    var invoices = records.invoices || [];
    var lines = records.invoiceLines || [];
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var allocations = readRows(getSheet(spreadsheet, "PaymentAllocations"));
    var payments = readRows(getSheet(spreadsheet, "Payments")).filter(function (row) {
      return String(row.status).toUpperCase() === "POSTED" &&
        String(row.deleted).toLowerCase() !== "true";
    });
    var paymentById = {};
    payments.forEach(function (payment) { paymentById[String(payment.id)] = payment; });
    var today = propertyLocalDate(spreadsheet, mapping.propertyId);
    invoices.forEach(function (invoice) {
      var invoiceLines = lines.filter(function (line) {
        return String(line.invoiceId) === String(invoice.id);
      });
      var total = invoiceLines.reduce(function (sum, line) { return sum + Number(line.amountMinor || 0); }, 0);
      var paid = allocations.reduce(function (sum, allocation) {
        var payment = paymentById[String(allocation.paymentId)];
        var included = payment && invoiceLines.some(function (line) {
          return String(line.chargeId) === String(allocation.chargeId) &&
            String(line.tenantId) === String(allocation.tenantId);
        });
        return sum + (included ? Number(allocation.amountMinor || 0) : 0);
      }, 0);
      var outstanding = Math.max(0, total - paid);
      var overdue = String(invoice.status).toUpperCase() === "ISSUED" &&
        String(invoice.dueDate || "") < today && outstanding > 0;
      invoice.paidAmountMinor = paid;
      invoice.outstandingAmountMinor = outstanding;
      invoice.paymentStatus = String(invoice.status).toUpperCase() === "VOID"
        ? "VOID"
        : String(invoice.status).toUpperCase() === "DRAFT"
          ? "DRAFT"
          : outstanding === 0
            ? "PAID"
            : overdue
              ? "OVERDUE"
              : paid > 0
                ? "PARTIALLY_PAID"
                : "UNPAID";
    });
    return result;
  }

  function listDueOptions(spreadsheet, mapping, tenantId) {
    var charges = readRows(getSheet(spreadsheet, "Charges"));
    var chargeAllocations = readRows(getSheet(spreadsheet, "ChargeAllocations"));
    var paymentAllocations = readRows(getSheet(spreadsheet, "PaymentAllocations"));
    var postedPayments = {};
    readRows(getSheet(spreadsheet, "Payments")).forEach(function (payment) {
      if (String(payment.status).toUpperCase() === "POSTED" &&
          String(payment.deleted).toLowerCase() !== "true") {
        postedPayments[String(payment.id)] = true;
      }
    });
    return charges.filter(function (charge) {
      return String(charge.status).toUpperCase() === "POSTED" &&
        String(charge.propertyId) === String(mapping.propertyId) &&
        ["RENT", "ADDITIONAL", "ADJUSTMENT"].indexOf(String(charge.kind)) >= 0 &&
        Number(charge.amountMinor) > 0 &&
        String(charge.deleted).toLowerCase() !== "true";
    }).map(function (charge) {
      var allocation = chargeAllocations.find(function (row) {
        return String(row.chargeId) === String(charge.id) &&
          String(row.tenantId) === String(tenantId) &&
          String(row.deleted).toLowerCase() !== "true";
      });
      if (!allocation) return null;
      var paid = paymentAllocations.reduce(function (sum, row) {
        return sum + (String(row.chargeId) === String(charge.id) &&
          String(row.tenantId) === String(tenantId) &&
          postedPayments[String(row.paymentId)] &&
          String(row.deleted).toLowerCase() !== "true"
          ? Number(row.amountMinor)
          : 0);
      }, 0);
      if (Number(allocation.amountMinor) - paid <= 0) return null;
      var kindLabel = String(charge.kind) === "RENT" ? "Rent" : "Additional charge";
      var period = charge.periodStartDate && charge.periodEndDate
        ? String(charge.periodStartDate) + " to " + String(charge.periodEndDate)
        : String(charge.dueDate || "");
      return {
        chargeId: String(charge.id),
        label: kindLabel,
        periodLabel: period,
        dueDate: String(charge.dueDate || "")
      };
    }).filter(Boolean);
  }

  function validatePaymentAllocations(spreadsheet, mapping, tenantId, amountMinor, input) {
    if (!Array.isArray(input) || !input.length || input.length > 100) {
      throw apiError("PAYMENT_ALLOCATION_INVALID", "At least one payment allocation is required.", 400);
    }
    var charges = readRows(getSheet(spreadsheet, "Charges"));
    var chargeAllocations = readRows(getSheet(spreadsheet, "ChargeAllocations"));
    var existingAllocations = readRows(getSheet(spreadsheet, "PaymentAllocations"));
    var payments = readRows(getSheet(spreadsheet, "Payments")).filter(function (row) {
      return String(row.status).toUpperCase() === "POSTED" &&
        String(row.deleted).toLowerCase() !== "true";
    });
    var postedPayments = {};
    payments.forEach(function (payment) { postedPayments[String(payment.id)] = true; });
    var seen = {};
    var total = 0;
    var normalized = input.map(function (entry) {
      if (!entry || typeof entry !== "object" || Array.isArray(entry)) {
        throw apiError("PAYMENT_ALLOCATION_INVALID", "Payment allocation is invalid.", 400);
      }
      var chargeId = String(entry.chargeId || "");
      var amount = Number(entry.amountMinor);
      if (!chargeId || seen[chargeId] || !Number.isSafeInteger(amount) || amount <= 0) {
        throw apiError("PAYMENT_ALLOCATION_INVALID", "Payment allocations must use unique charges and positive minor-unit amounts.", 400);
      }
      seen[chargeId] = true;
      var charge = charges.find(function (row) {
        return String(row.id) === chargeId &&
          String(row.propertyId) === String(mapping.propertyId) &&
          String(row.status).toUpperCase() === "POSTED" &&
          String(row.deleted).toLowerCase() !== "true";
      });
      var chargeAllocation = chargeAllocations.find(function (row) {
        return String(row.chargeId) === chargeId &&
          String(row.tenantId) === String(tenantId) &&
          String(row.deleted).toLowerCase() !== "true";
      });
      if (!charge || !chargeAllocation || Number(chargeAllocation.amountMinor) <= 0) {
        throw apiError("PAYMENT_CHARGE_INVALID", "Payment allocation charge is not assigned to this tenant.", 403);
      }
      var alreadyPaid = existingAllocations.reduce(function (sum, row) {
        return sum + (String(row.chargeId) === chargeId &&
          String(row.tenantId) === String(tenantId) &&
          postedPayments[String(row.paymentId)] &&
          String(row.deleted).toLowerCase() !== "true"
          ? Number(row.amountMinor)
          : 0);
      }, 0);
      if (alreadyPaid + amount > Number(chargeAllocation.amountMinor)) {
        throw apiError("PAYMENT_ALLOCATION_EXCEEDS_DUE", "Payment allocation exceeds the tenant's unpaid charge amount.", 409);
      }
      total += amount;
      return { chargeId: chargeId, amountMinor: amount };
    });
    if (total !== amountMinor) {
      throw apiError("PAYMENT_ALLOCATION_TOTAL_MISMATCH", "Payment allocations must equal the recorded payment amount.", 400);
    }
    return normalized;
  }

  function writeAllocations(spreadsheet, paymentId, tenantId, allocations, actorEmail, now, nowEpoch) {
    var sheet = getSheet(spreadsheet, "PaymentAllocations");
    allocations.forEach(function (allocation) {
      var id = "allocation-" + paymentId + "-" + allocation.chargeId;
      if (readRows(sheet).some(function (row) { return String(row.id) === id; })) return;
      appendRow(sheet, "PaymentAllocations", {
        id: id,
        paymentId: paymentId,
        chargeId: allocation.chargeId,
        tenantId: String(tenantId),
        amountMinor: allocation.amountMinor,
        reversalOfAllocationId: "",
        createdAtEpochMillis: nowEpoch,
        updatedAtEpochMillis: nowEpoch,
        createdAt: now,
        updatedAt: now,
        updatedBy: actorEmail,
        deleted: false
      });
    });
  }

  function validateFiles(input) {
    if (!Array.isArray(input) || input.length < 1 || input.length > MAX_FILES) {
      throw apiError("PROOF_FILES_INVALID", "Attach between one and five proof files.", 400);
    }
    return input.map(function (file) {
      if (!file || typeof file !== "object" || Array.isArray(file)) {
        throw apiError("PROOF_FILE_INVALID", "Proof attachment metadata is invalid.", 400);
      }
      var mimeType = String(file.mimeType || "").toLowerCase();
      if (ALLOWED_MIME_TYPES.indexOf(mimeType) < 0) {
        throw apiError("PROOF_FILE_TYPE_INVALID", "Proof files must be JPEG, PNG, or PDF.", 400);
      }
      var bytes;
      try {
        bytes = Utilities.base64Decode(String(file.contentBase64 || ""));
      } catch (error) {
        throw apiError("PROOF_FILE_INVALID", "Proof file data is not valid base64.", 400);
      }
      if (!bytes.length || bytes.length > MAX_FILE_BYTES) {
        throw apiError("PROOF_FILE_SIZE_INVALID", "Each proof file must be no larger than 1.5 MB.", 413);
      }
      var actualMime = sniffMimeType(bytes);
      if (actualMime !== mimeType) {
        throw apiError("PROOF_FILE_TYPE_INVALID", "Proof file content does not match its declared type.", 400);
      }
      if (mimeType === "image/jpeg" && containsJpegExif(bytes)) {
        throw apiError("PROOF_METADATA_PRESENT", "JPEG proof images must have EXIF metadata removed.", 400);
      }
      if (mimeType === "image/png" && containsPngExif(bytes)) {
        throw apiError("PROOF_METADATA_PRESENT", "PNG proof images must have EXIF metadata removed.", 400);
      }
      return {
        name: String(file.name || ""),
        mimeType: mimeType,
        bytes: bytes,
        sha256: digestHex(bytes)
      };
    });
  }

  function sniffMimeType(bytes) {
    var values = bytes.map(unsignedByte);
    if (values.length >= 3 && values[0] === 255 && values[1] === 216 && values[2] === 255) {
      return "image/jpeg";
    }
    if (values.length >= 8 &&
        values.slice(0, 8).join(",") === "137,80,78,71,13,10,26,10") {
      return "image/png";
    }
    if (values.length >= 5 &&
        String.fromCharCode.apply(null, values.slice(0, 5)) === "%PDF-") {
      return "application/pdf";
    }
    return "application/octet-stream";
  }

  function containsJpegExif(bytes) {
    var index = 2;
    while (index + 4 <= bytes.length) {
      if (unsignedByte(bytes[index]) !== 255) return false;
      var marker = unsignedByte(bytes[index + 1]);
      index += 2;
      if (marker === 218 || marker === 217) return false;
      if (marker === 255) continue;
      var length = (unsignedByte(bytes[index]) << 8) | unsignedByte(bytes[index + 1]);
      if (length < 2 || index + length > bytes.length) return false;
      if (marker === 225 && length >= 8 &&
          String.fromCharCode.apply(null, bytes.slice(index + 2, index + 8).map(unsignedByte)) === "Exif\u0000\u0000") {
        return true;
      }
      index += length;
    }
    return false;
  }

  function containsPngExif(bytes) {
    var index = 8;
    while (index + 12 <= bytes.length) {
      var length = unsignedByte(bytes[index]) * 16777216 +
        unsignedByte(bytes[index + 1]) * 65536 +
        unsignedByte(bytes[index + 2]) * 256 +
        unsignedByte(bytes[index + 3]);
      if (length > bytes.length || index + 12 + length > bytes.length) return false;
      var type = String.fromCharCode.apply(null, bytes.slice(index + 4, index + 8).map(unsignedByte));
      if (type === "eXIf") return true;
      index += 12 + length;
    }
    return false;
  }

  function digestHex(bytes) {
    return Utilities.computeDigest(Utilities.DigestAlgorithm.SHA_256, bytes)
      .map(function (byte) {
        var unsigned = unsignedByte(byte);
        return ("0" + unsigned.toString(16)).slice(-2);
      }).join("");
  }

  function findDuplicates(proof, proofs, files) {
    var reference = String(proof.reference || "").trim().toLowerCase();
    var currentHashes = files.filter(function (file) {
      return String(file.proofId) === String(proof.id) &&
        String(file.deleted).toLowerCase() !== "true";
    }).map(function (file) { return String(file.sha256); });
    return proofs.filter(function (candidate) {
      if (String(candidate.id) === String(proof.id) ||
          String(candidate.deleted).toLowerCase() === "true") return false;
      var sameReference = reference && String(candidate.reference || "").trim().toLowerCase() === reference;
      var candidateHashes = files.filter(function (file) {
        return String(file.proofId) === String(candidate.id) &&
          String(file.deleted).toLowerCase() !== "true";
      }).map(function (file) { return String(file.sha256); });
      return sameReference || currentHashes.some(function (hash) {
        return candidateHashes.indexOf(hash) >= 0;
      });
    }).map(function (candidate) { return String(candidate.id); });
  }

  function validateTenantChargeTargets(spreadsheet, mapping, tenantId, chargeIds) {
    var options = listDueOptions(spreadsheet, mapping, tenantId);
    var allowed = {};
    options.forEach(function (option) { allowed[option.chargeId] = true; });
    chargeIds.forEach(function (chargeId) {
      if (!allowed[chargeId]) {
        throw apiError("PROOF_CHARGE_INVALID", "Selected due period is not available for this tenant.", 403);
      }
    });
  }

  function uniqueTenancyIdForCharges(spreadsheet, chargeIds) {
    var charges = readRows(getSheet(spreadsheet, "Charges"));
    var tenancyIds = [];
    chargeIds.forEach(function (chargeId) {
      var charge = charges.find(function (row) { return String(row.id) === String(chargeId); });
      if (charge && tenancyIds.indexOf(String(charge.tenancyId)) < 0) {
        tenancyIds.push(String(charge.tenancyId));
      }
    });
    return tenancyIds.length === 1 ? tenancyIds[0] : "";
  }

  function requireTenantForEmail(spreadsheet, mapping, email) {
    var normalized = RentEase.Registry.normalizeEmail(email);
    var tenant = readRows(getSheet(spreadsheet, "Tenants")).find(function (row) {
      return RentEase.Registry.normalizeEmail(row.email) === normalized &&
        String(row.propertyId) === String(mapping.propertyId) &&
        String(row.deleted).toLowerCase() !== "true";
    });
    if (!tenant) throw apiError("TENANT_NOT_FOUND", "Tenant record was not found.", 403);
    var linked = readRows(getSheet(spreadsheet, "TenancyTenantLinks")).some(function (link) {
      return String(link.tenantId) === String(tenant.id) &&
        String(link.deleted).toLowerCase() !== "true";
    });
    if (!linked) throw apiError("TENANT_NOT_LINKED", "Tenant is not linked to an active tenancy.", 403);
    return tenant;
  }

  function resolveRevision(previous, tenantId) {
    if (!previous) return 1;
    if (String(previous.tenantId) !== String(tenantId)) {
      throw apiError("PROOF_NOT_FOUND", "Prior proof was not found.", 404);
    }
    if (["REJECTED", "RESUBMISSION_REQUESTED"].indexOf(String(previous.status).toUpperCase()) < 0) {
      throw apiError("PROOF_NOT_RESUBMITTABLE", "Only rejected or requested proofs can be resubmitted.", 409);
    }
    return Number(previous.revisionNumber || 1) + 1;
  }

  function requireReviewableProof(proof) {
    if (["SUBMITTED", "RESUBMITTED"].indexOf(String(proof.status).toUpperCase()) < 0) {
      throw apiError("PROOF_ALREADY_REVIEWED", "This proof is no longer awaiting review.", 409);
    }
  }

  function proofRecord(row, fileRows) {
    return {
      id: String(row.id),
      tenantId: String(row.tenantId),
      tenancyId: String(row.tenancyId || ""),
      submissionGroupId: String(row.submissionGroupId || ""),
      revisionNumber: Number(row.revisionNumber || 1),
      supersedesProofId: String(row.supersedesProofId || ""),
      chargeIds: parseJsonArray(row.chargeIdsJson),
      amountMinor: Number(row.amountMinor || 0),
      paidAt: String(row.paidAt || ""),
      method: String(row.method || ""),
      reference: String(row.reference || ""),
      note: String(row.note || ""),
      status: String(row.status || ""),
      reviewedBy: String(row.reviewedBy || ""),
      reviewedAtEpochMillis: Number(row.reviewedAtEpochMillis || 0),
      rejectionReason: String(row.rejectionReason || ""),
      approvedAmountMinor: row.approvedAmountMinor === "" ? null : Number(row.approvedAmountMinor || 0),
      paymentId: String(row.paymentId || ""),
      attachments: fileRows.filter(function (file) {
        return String(file.proofId) === String(row.id) &&
          String(file.deleted).toLowerCase() !== "true";
      }).map(function (file) {
        return {
          id: String(file.id),
          name: String(file.originalName || ""),
          mimeType: String(file.mimeType || ""),
          sizeBytes: Number(file.sizeBytes || 0),
          sha256: String(file.sha256 || "")
        };
      }),
      createdAtEpochMillis: Number(row.createdAtEpochMillis || 0),
      updatedAtEpochMillis: Number(row.updatedAtEpochMillis || 0)
    };
  }

  function paymentRecord(row) {
    return {
      id: String(row.id),
      tenantId: String(row.tenantId),
      tenancyId: String(row.tenancyId || ""),
      amountMinor: Number(row.amountMinor || 0),
      paidAt: String(row.paidAt || ""),
      method: String(row.method || ""),
      reference: String(row.reference || ""),
      note: String(row.note || ""),
      source: String(row.source || ""),
      sourceProofId: String(row.sourceProofId || ""),
      status: String(row.status || ""),
      createdAtEpochMillis: Number(row.createdAtEpochMillis || 0),
      updatedAtEpochMillis: Number(row.updatedAtEpochMillis || 0)
    };
  }

  function allocationRecord(row) {
    return {
      id: String(row.id),
      paymentId: String(row.paymentId),
      chargeId: String(row.chargeId),
      tenantId: String(row.tenantId),
      amountMinor: Number(row.amountMinor || 0),
      createdAtEpochMillis: Number(row.createdAtEpochMillis || 0),
      updatedAtEpochMillis: Number(row.updatedAtEpochMillis || 0)
    };
  }

  function findProof(spreadsheet, proofId) {
    if (!proofId) throw apiError("PROOF_REQUIRED", "A proof ID is required.", 400);
    var row = readRows(getSheet(spreadsheet, "PaymentProofs")).find(function (proof) {
      return String(proof.id) === String(proofId) &&
        String(proof.deleted).toLowerCase() !== "true";
    });
    if (!row) throw apiError("PROOF_NOT_FOUND", "Proof was not found.", 404);
    return row;
  }

  function updateProof(spreadsheet, proof, changes, actorEmail, now) {
    updateRow(getSheet(spreadsheet, "PaymentProofs"), proof.id, Object.assign({}, changes, {
      updatedAt: now,
      updatedAtEpochMillis: Date.now(),
      updatedBy: actorEmail
    }));
  }

  function updateRow(sheet, id, changes) {
    var rows = readRows(sheet);
    var index = rows.findIndex(function (row) { return String(row.id) === String(id); });
    if (index < 0) throw apiError("RECORD_NOT_FOUND", "Record was not found.", 404);
    var rowNumber = index + 2;
    var headers = sheet.getRange(1, 1, 1, sheet.getLastColumn()).getValues()[0].map(String);
    var record = Object.assign({}, rows[index], changes);
    sheet.getRange(rowNumber, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return record[header]; })]);
  }

  function appendAudit(spreadsheet, actorEmail, action, recordId, details, now) {
    var sheet = getSheet(spreadsheet, "AuditLog");
    var id = "audit-" + String(recordId) + "-" + String(action).toLowerCase();
    if (readRows(sheet).some(function (row) { return String(row.id) === id; })) return;
    appendRow(sheet, "AuditLog", {
      id: id,
      createdAt: now,
      updatedAt: now,
      updatedBy: actorEmail,
      deleted: false,
      actorEmail: actorEmail,
      action: action,
      recordType: "PaymentProof",
      recordId: String(recordId),
      details: JSON.stringify(details)
    });
  }

  function notifyManagers(mapping, kind, recordId, message) {
    var members = readRows(getSheet(SpreadsheetApp.openById(mapping.spreadsheetId), "Members"))
      .filter(function (member) {
        return ["owner", "admin", "viewer"].indexOf(String(member.role).toLowerCase()) >= 0 &&
          String(member.deleted).toLowerCase() !== "true";
      })
      .map(function (member) { return RentEase.Registry.normalizeEmail(member.email); });
    members.forEach(function (email) {
      RentEase.Notifications.notifyEmail(mapping, email, kind, "PaymentProof", recordId, message);
    });
  }

  function tenantEmail(spreadsheet, tenantId) {
    var tenant = readRows(getSheet(spreadsheet, "Tenants")).find(function (row) {
      return String(row.id) === String(tenantId);
    });
    return tenant ? RentEase.Registry.normalizeEmail(tenant.email) : "";
  }

  function isInFolder(file, folderId) {
    var parents = file.getParents();
    while (parents.hasNext()) {
      if (String(parents.next().getId()) === String(folderId)) return true;
    }
    return false;
  }

  function safeFileName(name, index, mimeType) {
    var extension = mimeType === "image/jpeg" ? ".jpg"
      : mimeType === "image/png" ? ".png" : ".pdf";
    var safe = String(name || "proof-" + (index + 1))
      .replace(/[\\/:*?"<>|]/g, "_")
      .replace(/[\r\n]/g, "")
      .slice(0, 80);
    if (!safe) safe = "proof-" + (index + 1);
    if (!/\.[A-Za-z0-9]{1,8}$/.test(safe)) safe += extension;
    return safe;
  }

  function requireUniqueIds(value, field) {
    if (!Array.isArray(value) || !value.length || value.length > 100) {
      throw apiError("PROOF_CHARGE_INVALID", field + " must contain one or more charge IDs.", 400);
    }
    var ids = value.map(function (id) { return String(id || "").trim(); });
    if (ids.some(function (id) { return !id; }) ||
        ids.some(function (id, index) { return ids.indexOf(id) !== index; })) {
      throw apiError("PROOF_CHARGE_INVALID", field + " must contain unique charge IDs.", 400);
    }
    return ids;
  }

  function parseJsonArray(value) {
    try {
      var parsed = JSON.parse(String(value || "[]"));
      return Array.isArray(parsed) ? parsed.map(String) : [];
    } catch (error) {
      return [];
    }
  }

  function parseCursor(value, label) {
    if (value == null) return null;
    var cursor = Number(value);
    if (!Number.isSafeInteger(cursor) || cursor < 0) {
      throw apiError("CURSOR_INVALID", "The " + label + " cursor is invalid.", 400);
    }
    return cursor;
  }

  function requirePositiveInteger(value, name) {
    var number = Number(value);
    if (!Number.isSafeInteger(number) || number <= 0) {
      throw apiError("PAYMENT_AMOUNT_INVALID", name + " must be a positive minor-unit amount.", 400);
    }
    return number;
  }

  function requireText(value, name, maxLength) {
    var text = String(value || "").trim();
    if (!text || text.length > maxLength) {
      throw apiError("PAYMENT_FIELD_INVALID", name + " is required and must be within its length limit.", 400);
    }
    return text;
  }

  function optionalText(value, maxLength) {
    var text = String(value || "").trim();
    if (text.length > maxLength) {
      throw apiError("PAYMENT_FIELD_INVALID", "A payment text field exceeds its length limit.", 400);
    }
    return text;
  }

  function requireIsoDate(value, name) {
    var date = String(value || "");
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date) ||
        new Date(date + "T00:00:00.000Z").toISOString().slice(0, 10) !== date) {
      throw apiError("PAYMENT_DATE_INVALID", name + " must be a valid ISO date.", 400);
    }
    return date;
  }

  function findActiveById(spreadsheet, tabName, id, label) {
    var row = readRows(getSheet(spreadsheet, tabName)).find(function (entry) {
      return String(entry.id) === String(id) &&
        String(entry.deleted).toLowerCase() !== "true";
    });
    if (!row) throw apiError(label.toUpperCase() + "_NOT_FOUND", label + " was not found.", 404);
    return row;
  }

  function getSheet(spreadsheet, name) {
    var sheet = spreadsheet.getSheetByName(name);
    if (!sheet) throw apiError("PROPERTY_NOT_READY", name + " tab is missing.", 503);
    return sheet;
  }

  function readRows(sheet) {
    if (!sheet) throw apiError("PROPERTY_NOT_READY", "A property data tab is missing.", 503);
    var lastRow = sheet.getLastRow();
    var lastColumn = sheet.getLastColumn();
    if (lastRow < 2 || lastColumn < 1) return [];
    var values = sheet.getRange(1, 1, lastRow, lastColumn).getValues();
    var headers = values[0].map(String);
    return values.slice(1).map(function (valuesRow) {
      var row = {};
      headers.forEach(function (header, index) { row[header] = valuesRow[index]; });
      return row;
    });
  }

  function appendRow(sheet, tabName, record) {
    var headers = RentEase.Schema.headersFor(tabName);
    sheet.getRange(sheet.getLastRow() + 1, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return record[header]; })]);
  }

  function propertyLocalDate(spreadsheet, propertyId) {
    var properties = readRows(getSheet(spreadsheet, "Properties"));
    var property = properties.find(function (row) { return String(row.propertyId) === String(propertyId); });
    var timeZone = property && property.timeZoneId || "UTC";
    return Utilities.formatDate(new Date(), timeZone, "yyyy-MM-dd");
  }

  function assessLateFees(mapping) {
    var lock = LockService.getScriptLock();
    lock.waitLock(30000);
    try {
      var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
      var today = propertyLocalDate(spreadsheet, mapping.propertyId);
      var scheduleRows = readRows(getSheet(spreadsheet, "RentScheduleVersions"));
      var chargeRows = readRows(getSheet(spreadsheet, "Charges"));
      var chargeAllocations = readRows(getSheet(spreadsheet, "ChargeAllocations"));
      var paymentAllocations = readRows(getSheet(spreadsheet, "PaymentAllocations"));
      var postedPayments = {};
      readRows(getSheet(spreadsheet, "Payments")).forEach(function (payment) {
        if (String(payment.status).toUpperCase() === "POSTED" &&
            String(payment.deleted).toLowerCase() !== "true") {
          postedPayments[String(payment.id)] = true;
        }
      });
      var existingOccurrences = {};
      chargeRows.forEach(function (charge) {
        if (charge.occurrenceKey) existingOccurrences[String(charge.occurrenceKey)] = true;
      });
      var assessed = [];
      chargeRows.filter(function (charge) {
        return String(charge.status).toUpperCase() === "POSTED" &&
          String(charge.propertyId) === String(mapping.propertyId) &&
          ["RENT", "ADDITIONAL", "ADJUSTMENT"].indexOf(String(charge.kind)) >= 0 &&
          Number(charge.amountMinor) > 0 &&
          String(charge.deleted).toLowerCase() !== "true" &&
          !/^late fee\b/i.test(String(charge.description || ""));
      }).forEach(function (charge) {
        var occurrenceKey = "late-fee:" + String(charge.id);
        if (existingOccurrences[occurrenceKey]) return;
        var schedule = scheduleRows.find(function (row) {
          return String(row.id) === String(charge.scheduleVersionId) &&
            String(row.deleted).toLowerCase() !== "true";
        });
        if (!schedule) return;
        var graceDays = Number(schedule.graceDays || 0);
        var feeAmountMinor = Number(schedule.lateFeeAmountMinor || 0);
        if (!Number.isSafeInteger(graceDays) || graceDays < 0 ||
            !Number.isSafeInteger(feeAmountMinor) || feeAmountMinor <= 0 ||
            !isPastGracePeriod(charge.dueDate, graceDays, today)) return;
        var unpaidShares = chargeAllocations.filter(function (allocation) {
          return String(allocation.chargeId) === String(charge.id) &&
            Number(allocation.amountMinor) > 0 &&
            String(allocation.deleted).toLowerCase() !== "true";
        }).map(function (allocation) {
          var paid = paymentAllocations.reduce(function (sum, paymentAllocation) {
            return sum + (String(paymentAllocation.chargeId) === String(charge.id) &&
              String(paymentAllocation.tenantId) === String(allocation.tenantId) &&
              postedPayments[String(paymentAllocation.paymentId)] &&
              String(paymentAllocation.deleted).toLowerCase() !== "true"
              ? Number(paymentAllocation.amountMinor || 0)
              : 0);
          }, 0);
          return {
            tenantId: String(allocation.tenantId),
            unpaidMinor: Math.max(0, Number(allocation.amountMinor) - paid)
          };
        }).filter(function (share) { return share.unpaidMinor > 0; });
        if (!unpaidShares.length) return;
        var distributions = allocateProportionally(feeAmountMinor, unpaidShares);
        var now = new Date().toISOString();
        var nowEpoch = Date.now();
        var feeChargeId = "latefee-" + String(charge.id);
        appendRow(getSheet(spreadsheet, "Charges"), "Charges", {
          id: feeChargeId,
          tenancyId: String(charge.tenancyId),
          kind: "ADDITIONAL",
          status: "POSTED",
          description: "Late fee",
          amountMinor: feeAmountMinor,
          dueDate: today,
          propertyId: String(mapping.propertyId),
          scheduleVersionId: String(schedule.id),
          occurrenceKey: occurrenceKey,
          periodStartDate: String(charge.periodStartDate || ""),
          periodEndDate: String(charge.periodEndDate || ""),
          originalChargeId: "",
          correctionReason: "",
          createdAtEpochMillis: nowEpoch,
          postedAtEpochMillis: nowEpoch,
          createdAt: now,
          updatedAt: now,
          updatedBy: "billing-maintenance",
          deleted: false
        });
        distributions.forEach(function (share) {
          appendRow(getSheet(spreadsheet, "ChargeAllocations"), "ChargeAllocations", {
            id: feeChargeId + "-" + share.tenantId,
            chargeId: feeChargeId,
            tenantId: share.tenantId,
            amountMinor: share.amountMinor,
            createdAt: now,
            updatedAt: now,
            updatedBy: "billing-maintenance",
            deleted: false
          });
        });
        appendAudit(spreadsheet, "billing-maintenance", "LATE_FEE_ASSESSED", feeChargeId, {
          sourceChargeId: String(charge.id),
          amountMinor: feeAmountMinor,
          allocations: distributions
        }, now);
        distributions.forEach(function (share) {
          RentEase.Notifications.notifyEmail(
            mapping,
            tenantEmail(spreadsheet, share.tenantId),
            "LATE_FEE_ASSESSED",
            "Charge",
            feeChargeId,
            "A late fee was added for an overdue charge."
          );
        });
        existingOccurrences[occurrenceKey] = true;
        assessed.push(feeChargeId);
      });
      return { assessedChargeIds: assessed };
    } finally {
      lock.releaseLock();
    }
  }

  function allocateProportionally(totalMinor, shares) {
    var totalUnpaid = shares.reduce(function (sum, share) { return sum + share.unpaidMinor; }, 0);
    var result = shares.map(function (share) {
      var exact = totalMinor * share.unpaidMinor / totalUnpaid;
      return {
        tenantId: share.tenantId,
        amountMinor: Math.floor(exact),
        remainder: exact - Math.floor(exact)
      };
    });
    var remainderMinor = totalMinor - result.reduce(function (sum, share) {
      return sum + share.amountMinor;
    }, 0);
    result.sort(function (left, right) {
      return right.remainder - left.remainder ||
        left.tenantId.localeCompare(right.tenantId);
    });
    for (var index = 0; index < remainderMinor; index += 1) {
      result[index % result.length].amountMinor += 1;
    }
    return result.filter(function (share) { return share.amountMinor > 0; })
      .map(function (share) { return { tenantId: share.tenantId, amountMinor: share.amountMinor }; });
  }

  function isPastGracePeriod(dueDate, graceDays, today) {
    var due = requireIsoDate(dueDate, "dueDate");
    var cutoff = new Date(Date.parse(due + "T00:00:00.000Z") + graceDays * 86400000)
      .toISOString()
      .slice(0, 10);
    return String(today) > cutoff;
  }

  function unsignedByte(byte) {
    return (Number(byte) + 256) % 256;
  }

  return {
    uploadProof: uploadProof,
    listMyProofs: listMyProofs,
    listRecords: listRecords,
    approveProof: approveProof,
    rejectProof: rejectProof,
    recordCashPayment: recordCashPayment,
    getProofAsset: getProofAsset,
    deleteProofFiles: deleteProofFiles,
    addInvoicePaymentStatuses: addInvoicePaymentStatuses,
    assessLateFees: assessLateFees
  };
})();

function runBillingMaintenance() {
  var results = [];
  RentEase.Registry.listActivePropertyMappings().forEach(function (mapping) {
    results.push({
      propertyId: mapping.propertyId,
      result: RentEase.Payments.assessLateFees(mapping)
    });
  });
  return results;
}

function setupBillingMaintenanceTrigger() {
  var triggers = ScriptApp.getProjectTriggers();
  var exists = triggers.some(function (trigger) {
    return trigger.getHandlerFunction() === "runBillingMaintenance";
  });
  if (!exists) {
    ScriptApp.newTrigger("runBillingMaintenance")
      .timeBased()
      .everyDays(1)
      .atHour(3)
      .create();
  }
  return "Daily billing maintenance trigger is ready.";
}
