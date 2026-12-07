var RentEase = RentEase || {};

RentEase.AccessRequests = (function () {
  var ACCESS_REQUEST_STATUSES = ["PENDING", "APPROVED", "REJECTED"];
  var RENT_CADENCES = ["WEEKLY", "BIWEEKLY", "MONTHLY", "QUARTERLY", "YEARLY"];

  function listRecords(mapping, payload) {
    var since = payload && payload.sinceEpochMillis != null
      ? Number(payload.sinceEpochMillis)
      : null;
    if (since != null && (!Number.isSafeInteger(since) || since < 0)) {
      throw apiError("CURSOR_INVALID", "Access request sync cursor is invalid.", 400);
    }
    var records = readRows(getSheet(mapping, "AccessRequests"))
      .filter(function (row) {
        return String(row.deleted).toLowerCase() !== "true" &&
          (since == null || Date.parse(String(row.updatedAt || "")) >= since);
      })
      .map(function (row) {
        return {
          id: String(row.id),
          email: RentEase.Registry.normalizeEmail(row.email),
          name: String(row.name || ""),
          phone: String(row.phone || ""),
          unitRequested: String(row.unitRequested || ""),
          status: String(row.status || "").toUpperCase(),
          unitId: String(row.unitId || ""),
          tenantId: String(row.tenantId || ""),
          tenancyId: String(row.tenancyId || ""),
          reviewedBy: String(row.reviewedBy || ""),
          reviewedAtEpochMillis: Number(row.reviewedAtEpochMillis || 0),
          rejectionReason: String(row.rejectionReason || ""),
          createdAt: String(row.createdAt || ""),
          updatedAtEpochMillis: Date.parse(String(row.updatedAt || "")) || 0
        };
      });
    return { records: records, nextCursorEpochMillis: Date.now() };
  }

  function getRequestStatus(mapping, email, requestId) {
    var request = findRequest(mapping, requestId);
    if (RentEase.Registry.normalizeEmail(request.email) !== RentEase.Registry.normalizeEmail(email)) {
      throw apiError("ACCESS_REQUEST_NOT_FOUND", "Access request was not found.", 404);
    }
    return {
      requestId: String(request.id),
      propertyId: String(mapping.propertyId),
      status: String(request.status || "").toUpperCase(),
      tenantId: String(request.tenantId || ""),
      tenancyId: String(request.tenancyId || ""),
      rejectionReason: String(request.rejectionReason || "")
    };
  }

  function approve(mapping, actor, payload, clientRequestId) {
    var request = findRequest(mapping, payload.requestId);
    if (String(request.status).toUpperCase() === "APPROVED" &&
        String(request.reviewClientRequestId) === String(clientRequestId)) {
      return {
        requestId: String(request.id),
        status: "APPROVED",
        tenantId: String(request.tenantId),
        tenancyId: String(request.tenancyId)
      };
    }
    requirePending(request);
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var unit = findActiveById(spreadsheet, "Units", payload.unitId, "Unit");
    var tenant = resolveTenant(spreadsheet, mapping, request, payload);
    var moveInDate = requireIsoDate(payload.moveInDate, "moveInDate");
    var moveOutDate = optionalIsoDate(payload.moveOutDate, "moveOutDate");
    if (moveOutDate && moveOutDate < moveInDate) {
      throw apiError("ACCESS_REQUEST_INVALID", "Move-out date cannot precede move-in date.", 400);
    }
    var rentAmountMinor = requirePositiveInteger(payload.rentAmountMinor, "rentAmountMinor");
    var cadence = String(payload.cadence || "").toUpperCase();
    if (RENT_CADENCES.indexOf(cadence) < 0) {
      throw apiError("ACCESS_REQUEST_INVALID", "Rent billing cadence is invalid.", 400);
    }
    var firstDueDate = requireIsoDate(payload.firstDueDate, "firstDueDate");
    var firstPeriodStartDate = requireIsoDate(payload.firstPeriodStartDate, "firstPeriodStartDate");
    var firstPeriodEndDate = requireIsoDate(payload.firstPeriodEndDate, "firstPeriodEndDate");
    var effectiveFromDate = requireIsoDate(payload.effectiveFromDate, "effectiveFromDate");
    if (firstPeriodEndDate < firstPeriodStartDate) {
      throw apiError("ACCESS_REQUEST_INVALID", "The first rent period is invalid.", 400);
    }
    var graceDays = Number(payload.graceDays);
    var lateFeeAmountMinor = Number(payload.lateFeeAmountMinor);
    if (!Number.isSafeInteger(graceDays) || graceDays < 0 || graceDays > 365) {
      throw apiError("ACCESS_REQUEST_INVALID", "Grace days must be between 0 and 365.", 400);
    }
    if (!Number.isSafeInteger(lateFeeAmountMinor) || lateFeeAmountMinor < 0) {
      throw apiError("ACCESS_REQUEST_INVALID", "Late fee must be a non-negative minor-unit amount.", 400);
    }
    RentEase.Registry.getReservedAccessInvite(mapping, request.inviteId, request.id);

    var now = new Date().toISOString();
    var nowEpoch = Date.now();
    var tenancyId = "access-" + request.id + "-tenancy";
    var linkId = "access-" + request.id + "-link";
    var scheduleId = "access-" + request.id + "-schedule";
    var existingMember = RentEase.Registry.getMember(mapping, request.email);
    if (existingMember &&
        (String(existingMember.id) !== "access-" + request.id + "-member" ||
          String(existingMember.role).toLowerCase() !== "tenant")) {
      throw apiError("MEMBER_EXISTS", "This email already has property membership.", 409);
    }
    if (!String(payload.tenantId || "")) {
      appendRecord(spreadsheet, "Tenants", tenant, actor.email, now);
    }
    appendRecord(spreadsheet, "Tenancies", {
      id: tenancyId,
      propertyId: mapping.propertyId,
      unitId: String(unit.id),
      moveInDate: moveInDate,
      moveOutDate: moveOutDate,
      createdAtEpochMillis: nowEpoch,
      updatedAtEpochMillis: nowEpoch
    }, actor.email, now);
    appendRecord(spreadsheet, "TenancyTenantLinks", {
      id: linkId,
      tenancyId: tenancyId,
      tenantId: String(tenant.id),
      moveInDate: moveInDate,
      moveOutDate: moveOutDate
    }, actor.email, now);
    appendRecord(spreadsheet, "TenantRentShareVersions", {
      id: "access-" + request.id + "-rent-share",
      tenancyId: tenancyId,
      tenancyTenantLinkId: linkId,
      effectiveFromDate: effectiveFromDate,
      effectiveToDate: "",
      amountPerCycleMinor: rentAmountMinor
    }, actor.email, now);
    appendRecord(spreadsheet, "RentScheduleVersions", {
      id: scheduleId,
      seriesId: "access-" + request.id + "-schedule-series",
      tenancyId: tenancyId,
      amountPerCycleMinor: rentAmountMinor,
      cadence: cadence,
      firstDueDate: firstDueDate,
      firstPeriodStartDate: firstPeriodStartDate,
      firstPeriodEndDate: firstPeriodEndDate,
      effectiveFromDate: effectiveFromDate,
      effectiveToDate: "",
      createdAtEpochMillis: nowEpoch,
      graceDays: graceDays,
      lateFeeAmountMinor: lateFeeAmountMinor
    }, actor.email, now);
    addTenantMember(spreadsheet, tenant, request.email, request.name, actor.email, now, request.id);
    RentEase.Registry.completeAccessInvite(mapping, request.inviteId, request.id, "ACCEPTED", actor.email);
    appendAudit(spreadsheet, actor.email, "ACCESS_REQUEST_APPROVED", request.id, {
      tenantId: String(tenant.id),
      tenancyId: tenancyId,
      unitId: String(unit.id)
    }, now);
    RentEase.Notifications.notifyEmail(
      mapping,
      request.email,
      "ACCESS_APPROVED",
      "ACCESS_REQUEST",
      request.id,
      "Your tenant access request was approved."
    );
    RentEase.Notifications.notifyPropertyMembers(
      mapping,
      "ACCESS_REQUEST_APPROVED",
      request.id,
      "A tenant access request was approved."
    );
    updateRequest(spreadsheet, request, {
      status: "APPROVED",
      unitId: String(unit.id),
      tenantId: String(tenant.id),
      tenancyId: tenancyId,
      reviewedBy: actor.email,
      reviewedAtEpochMillis: nowEpoch,
      rejectionReason: "",
      reviewClientRequestId: String(clientRequestId || "")
    }, actor.email, now);
    return {
      requestId: String(request.id),
      status: "APPROVED",
      tenantId: String(tenant.id),
      tenancyId: tenancyId
    };
  }

  function reject(mapping, actor, payload, clientRequestId) {
    var request = findRequest(mapping, payload.requestId);
    if (String(request.status).toUpperCase() === "REJECTED" &&
        String(request.reviewClientRequestId) === String(clientRequestId)) {
      return {
        requestId: String(request.id),
        status: "REJECTED",
        rejectionReason: String(request.rejectionReason || "")
      };
    }
    requirePending(request);
    var reason = String(payload.reason || "").trim();
    if (!reason) throw apiError("REJECTION_REASON_REQUIRED", "A rejection reason is required.", 400);
    if (reason.length > 1000) {
      throw apiError("ACCESS_REQUEST_INVALID", "Rejection reason is too long.", 400);
    }
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var now = new Date().toISOString();
    var nowEpoch = Date.now();
    RentEase.Registry.completeAccessInvite(mapping, request.inviteId, request.id, "ACTIVE", actor.email);
    appendAudit(spreadsheet, actor.email, "ACCESS_REQUEST_REJECTED", request.id, { reason: reason }, now);
    RentEase.Notifications.notifyEmail(
      mapping,
      request.email,
      "ACCESS_REJECTED",
      "ACCESS_REQUEST",
      request.id,
      "Your tenant access request was rejected: " + reason
    );
    RentEase.Notifications.notifyPropertyMembers(
      mapping,
      "ACCESS_REQUEST_REJECTED",
      request.id,
      "A tenant access request was rejected."
    );
    updateRequest(spreadsheet, request, {
      status: "REJECTED",
      reviewedBy: actor.email,
      reviewedAtEpochMillis: nowEpoch,
      rejectionReason: reason,
      reviewClientRequestId: String(clientRequestId || "")
    }, actor.email, now);
    return { requestId: String(request.id), status: "REJECTED", rejectionReason: reason };
  }

  function findRequest(mapping, requestId) {
    if (!requestId) throw apiError("ACCESS_REQUEST_REQUIRED", "An access request ID is required.", 400);
    var row = readRows(getSheet(mapping, "AccessRequests")).find(function (entry) {
      return String(entry.id) === String(requestId) &&
        String(entry.deleted).toLowerCase() !== "true";
    });
    if (!row) throw apiError("ACCESS_REQUEST_NOT_FOUND", "Access request was not found.", 404);
    return row;
  }

  function requirePending(request) {
    if (ACCESS_REQUEST_STATUSES.indexOf(String(request.status || "").toUpperCase()) < 0) {
      throw apiError("ACCESS_REQUEST_INVALID", "Access request status is invalid.", 409);
    }
    if (String(request.status).toUpperCase() !== "PENDING") {
      throw apiError("ACCESS_REQUEST_ALREADY_REVIEWED", "This access request has already been reviewed.", 409);
    }
  }

  function resolveTenant(spreadsheet, mapping, request, payload) {
    var tenants = readRows(getSheet(mapping, "Tenants"));
    var tenantId = String(payload.tenantId || "");
    if (tenantId) {
      var existing = tenants.find(function (row) {
        return String(row.id) === tenantId && String(row.deleted).toLowerCase() !== "true";
      });
      if (!existing || String(existing.propertyId) !== String(mapping.propertyId)) {
        throw apiError("TENANT_NOT_FOUND", "Selected tenant was not found in this property.", 404);
      }
      if (RentEase.Registry.normalizeEmail(existing.email) !== RentEase.Registry.normalizeEmail(request.email)) {
        throw apiError("TENANT_EMAIL_MISMATCH", "Selected tenant email does not match the access request.", 409);
      }
      return existing;
    }
    var generatedId = "access-" + request.id + "-tenant";
    var generated = tenants.find(function (row) {
      return String(row.id) === generatedId && String(row.deleted).toLowerCase() !== "true";
    });
    if (generated) return generated;
    var name = String(request.name || "").trim();
    if (!name) throw apiError("ACCESS_REQUEST_INVALID", "Tenant name is missing.", 400);
    return {
      id: generatedId,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
      updatedBy: "system",
      deleted: false,
      displayName: name,
      email: RentEase.Registry.normalizeEmail(request.email),
      phone: String(request.phone || ""),
      propertyId: mapping.propertyId,
      createdAtEpochMillis: Date.now(),
      updatedAtEpochMillis: Date.now()
    };
  }

  function addTenantMember(spreadsheet, tenant, email, displayName, actorEmail, now, requestId) {
    var sheet = getSheet(spreadsheet, "Members");
    var normalizedEmail = RentEase.Registry.normalizeEmail(email);
    var activeMember = readRows(sheet).find(function (row) {
      return RentEase.Registry.normalizeEmail(row.email) === normalizedEmail &&
        String(row.deleted).toLowerCase() !== "true";
    });
    if (activeMember) {
      if (String(activeMember.id) === "access-" + requestId + "-member" &&
          String(activeMember.role).toLowerCase() === "tenant") return;
      throw apiError("MEMBER_EXISTS", "This email already has property membership.", 409);
    }
    appendRow(sheet, "Members", {
      id: "access-" + requestId + "-member",
      email: normalizedEmail,
      displayName: String(displayName || tenant.displayName || ""),
      role: "tenant",
      createdAt: now,
      updatedAt: now,
      updatedBy: actorEmail,
      deleted: false
    });
  }

  function updateRequest(spreadsheet, request, changes, actorEmail, now) {
    var sheet = spreadsheet.getSheetByName("AccessRequests");
    var rowNumber = findRowNumber(sheet, "id", request.id);
    var headers = sheet.getRange(1, 1, 1, sheet.getLastColumn()).getValues()[0].map(String);
    var updated = Object.assign({}, request, changes, {
      updatedAt: now,
      updatedBy: actorEmail
    });
    sheet.getRange(rowNumber, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return updated[header]; })]);
  }

  function appendAudit(spreadsheet, actorEmail, action, recordId, details, now) {
    var sheet = getSheet(spreadsheet, "AuditLog");
    var auditId = "audit-" + String(recordId) + "-" + String(action).toLowerCase();
    if (readRows(sheet).some(function (row) { return String(row.id) === auditId; })) return;
    appendRow(sheet, "AuditLog", {
      id: auditId,
      createdAt: now,
      updatedAt: now,
      updatedBy: actorEmail,
      deleted: false,
      actorEmail: actorEmail,
      action: action,
      recordType: "AccessRequest",
      recordId: String(recordId),
      details: JSON.stringify(details)
    });
  }

  function appendRecord(spreadsheet, tabName, record, actorEmail, now) {
    var sheet = getSheet(spreadsheet, tabName);
    if (readRows(sheet).some(function (row) { return String(row.id) === String(record.id); })) return;
    record.updatedBy = actorEmail;
    record.updatedAt = now;
    record.createdAt = now;
    record.deleted = false;
    appendRow(sheet, tabName, record);
  }

  function appendRow(sheet, tabName, record) {
    var headers = RentEase.Schema.headersFor(tabName);
    sheet.getRange(sheet.getLastRow() + 1, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return record[header]; })]);
  }

  function getSheet(mapping, name) {
    var spreadsheet = mapping && typeof mapping.getSheetByName === "function"
      ? mapping
      : SpreadsheetApp.openById(mapping.spreadsheetId);
    var sheet = spreadsheet.getSheetByName(name);
    if (!sheet) throw apiError("PROPERTY_NOT_READY", name + " tab is missing.", 503);
    return sheet;
  }

  function findActiveById(spreadsheet, tabName, id, label) {
    if (!id) throw apiError("REFERENCE_REQUIRED", label + " ID is required.", 400);
    var row = readRows(spreadsheet.getSheetByName(tabName)).find(function (entry) {
      return String(entry.id) === String(id) && String(entry.deleted).toLowerCase() !== "true";
    });
    if (!row) throw apiError("REFERENCE_NOT_FOUND", label + " was not found.", 404);
    return row;
  }

  function findRowNumber(sheet, header, value) {
    var rows = readRows(sheet);
    var index = rows.findIndex(function (row) { return String(row[header]) === String(value); });
    if (index < 0) throw apiError("ACCESS_REQUEST_NOT_FOUND", "Access request was not found.", 404);
    return index + 2;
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

  function requirePositiveInteger(value, name) {
    var number = Number(value);
    if (!Number.isSafeInteger(number) || number <= 0) {
      throw apiError("ACCESS_REQUEST_INVALID", name + " must be a positive minor-unit amount.", 400);
    }
    return number;
  }

  function requireIsoDate(value, name) {
    var date = String(value || "");
    if (!/^\d{4}-\d{2}-\d{2}$/.test(date) ||
        new Date(date + "T00:00:00.000Z").toISOString().slice(0, 10) !== date) {
      throw apiError("ACCESS_REQUEST_INVALID", name + " must be a valid ISO date.", 400);
    }
    return date;
  }

  function optionalIsoDate(value, name) {
    return value == null || value === "" ? "" : requireIsoDate(value, name);
  }

  return {
    listRecords: listRecords,
    getRequestStatus: getRequestStatus,
    approve: approve,
    reject: reject
  };
})();
