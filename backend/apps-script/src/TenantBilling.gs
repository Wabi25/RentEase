var RentEase = RentEase || {};

RentEase.TenantBilling = (function () {
  var TABLES = {
    units: {
      sheet: "Units",
      fields: ["name", "monthlyDefaultRentMinor", "createdAtEpochMillis", "updatedAtEpochMillis"]
    },
    tenants: {
      sheet: "Tenants",
      fields: ["displayName", "email", "phone", "propertyId", "createdAtEpochMillis", "updatedAtEpochMillis"]
    },
    tenancies: {
      sheet: "Tenancies",
      fields: ["propertyId", "unitId", "moveInDate", "moveOutDate", "createdAtEpochMillis", "updatedAtEpochMillis"]
    },
    tenancyTenantLinks: {
      sheet: "TenancyTenantLinks",
      fields: ["tenancyId", "tenantId", "moveInDate", "moveOutDate"]
    },
    tenantRentShareVersions: {
      sheet: "TenantRentShareVersions",
      fields: ["tenancyId", "tenancyTenantLinkId", "effectiveFromDate", "effectiveToDate", "amountPerCycleMinor"]
    },
    rentScheduleVersions: {
      sheet: "RentScheduleVersions",
      fields: [
        "seriesId", "tenancyId", "amountPerCycleMinor", "cadence", "firstDueDate",
        "firstPeriodStartDate", "firstPeriodEndDate", "effectiveFromDate", "effectiveToDate",
        "createdAtEpochMillis", "graceDays", "lateFeeAmountMinor"
      ]
    },
    additionalChargeRuleVersions: {
      sheet: "AdditionalChargeRuleVersions",
      fields: [
        "seriesId", "tenancyId", "description", "amountPerOccurrenceMinor", "cadence",
        "firstDueDate", "effectiveFromDate", "effectiveToDate", "createdAtEpochMillis"
      ]
    },
    chargeEntries: {
      sheet: "Charges",
      fields: [
        "tenancyId", "kind", "status", "description", "amountMinor", "dueDate", "propertyId",
        "scheduleVersionId", "occurrenceKey", "periodStartDate", "periodEndDate",
        "originalChargeId", "correctionReason", "createdAtEpochMillis", "postedAtEpochMillis"
      ]
    },
    chargeTenantAllocations: {
      sheet: "ChargeAllocations",
      fields: ["chargeId", "tenantId", "amountMinor"]
    }
  };
  var CADENCES = ["WEEKLY", "BIWEEKLY", "MONTHLY", "QUARTERLY", "YEARLY", "ONE_OFF"];
  var CHARGE_KINDS = ["RENT", "ADDITIONAL", "REVERSAL", "ADJUSTMENT"];

  function syncRecord(mapping, actor, payload) {
    var target = parseResourcePath(mapping.propertyId, payload.resourcePath);
    var record = payload.record;
    if (!record || typeof record !== "object" || Array.isArray(record)) {
      throw apiError("INVALID_RECORD", "A tenant or billing record is required.", 400);
    }
    if (String(record.id || "") !== target.id) {
      throw apiError("INVALID_RECORD", "Record ID must match its resource path.", 400);
    }
    var table = TABLES[target.collection];
    requireAllowedFields(record, table.fields.concat(["id", "propertyId"]));
    if (record.propertyId != null && String(record.propertyId) !== mapping.propertyId) {
      throw apiError("PROPERTY_MISMATCH", "Record belongs to another property.", 403);
    }

    function getPropertyTimeZone(spreadsheet, propertyId) {
      var properties = spreadsheet.getSheetByName("Properties");
      if (!properties) return "UTC";
      var property = readRows(properties).find(function (row) {
        return String(row.propertyId) === String(propertyId);
      });
      return property && property.timeZoneId || "UTC";
    }

    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var sheet = spreadsheet.getSheetByName(table.sheet);
    if (!sheet) throw apiError("PROPERTY_NOT_READY", table.sheet + " tab is missing.", 503);
    var stored = readRows(sheet);
    var existingIndex = stored.findIndex(function (row) { return String(row.id) === target.id; });
    var existing = existingIndex < 0 ? null : stored[existingIndex];

    var timeZoneId = getPropertyTimeZone(spreadsheet, mapping.propertyId);
    validateRecord(
      mapping, spreadsheet, target.collection, target.id, record, existing, stored, timeZoneId
    );
    if (target.collection === "chargeTenantAllocations" && Number(record.amountMinor) === 0 && existing) {
      if (existing) {
        var charge = findById(spreadsheet, "Charges", record.chargeId);
        if (String(existing.deleted).toLowerCase() === "true") return { id: target.id, deleted: true };
        if (charge && String(charge.status).toUpperCase() === "DRAFT") {
          writeRow(sheet, existingIndex + 2, rowValues(sheet, existing, actor, {}, true));
          return { id: target.id, deleted: true };
        }
        if (!charge || String(charge.status).toUpperCase() !== "DRAFT") {
          throw apiError("POSTED_RECORD_IMMUTABLE", "Posted charge allocations cannot be removed.", 409);
        }
      }
    }

    var values = rowValues(sheet, existing, actor, record, false);
    if (existingIndex < 0) {
      sheet.getRange(sheet.getLastRow() + 1, 1, 1, values.length).setValues([values]);
    } else {
      writeRow(sheet, existingIndex + 2, values);
    }
    return { id: target.id, synced: true };
  }

  function listRecords(mapping) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var propertyRow = readRows(spreadsheet.getSheetByName("Properties")).find(function (row) {
      return String(row.propertyId) === String(mapping.propertyId);
    });
    var timeZoneId = propertyRow && propertyRow.timeZoneId || "UTC";
    var result = {};
    Object.keys(TABLES).forEach(function (collection) {
      var sheet = spreadsheet.getSheetByName(TABLES[collection].sheet);
      if (!sheet) throw apiError("PROPERTY_NOT_READY", TABLES[collection].sheet + " tab is missing.", 503);
      result[collection] = readRows(sheet)
        .filter(function (row) { return String(row.deleted).toLowerCase() !== "true"; })
        .map(function (row) { return serializeRecord(row, timeZoneId); });
    });
    filterIncompleteCorrections(result);
    return result;
  }

  function filterIncompleteCorrections(records) {
    var chargesById = {};
    records.chargeEntries.forEach(function (charge) { chargesById[String(charge.id)] = charge; });
    var allocationsByCharge = {};
    records.chargeTenantAllocations.forEach(function (allocation) {
      var chargeId = String(allocation.chargeId);
      allocationsByCharge[chargeId] = allocationsByCharge[chargeId] || [];
      allocationsByCharge[chargeId].push(allocation);
    });

    var visibleChargeIds = {};
    records.chargeEntries.forEach(function (charge) {
      var kind = String(charge.kind);
      if (kind !== "REVERSAL" && kind !== "ADJUSTMENT") {
        visibleChargeIds[String(charge.id)] = true;
        return;
      }
      var allocations = allocationsByCharge[String(charge.id)] || [];
      if (kind === "ADJUSTMENT") {
        var sum = allocations.reduce(function (total, allocation) {
          return total + Number(allocation.amountMinor);
        }, 0);
        if (sum === Number(charge.amountMinor)) visibleChargeIds[String(charge.id)] = true;
        return;
      }
      var original = chargesById[String(charge.originalChargeId)];
      if (!original) return;
      var originalAllocations = allocationsByCharge[String(original.id)] || [];
      var exactReverse = allocations.length === originalAllocations.length &&
        originalAllocations.every(function (originalAllocation) {
          return allocations.some(function (allocation) {
            return String(allocation.tenantId) === String(originalAllocation.tenantId) &&
              Number(allocation.amountMinor) === -Number(originalAllocation.amountMinor);
          });
        });
      if (exactReverse) visibleChargeIds[String(charge.id)] = true;
    });

    records.chargeEntries = records.chargeEntries.filter(function (charge) {
      return visibleChargeIds[String(charge.id)];
    });
    records.chargeTenantAllocations = records.chargeTenantAllocations.filter(function (allocation) {
      return visibleChargeIds[String(allocation.chargeId)];
    });
  }

  function serializeRecord(record, timeZoneId) {
    var result = Object.assign({}, record);
    [
      "moveInDate", "moveOutDate", "effectiveFromDate", "effectiveToDate",
      "firstDueDate", "firstPeriodStartDate", "firstPeriodEndDate",
      "dueDate", "periodStartDate", "periodEndDate"
    ].forEach(function (field) {
      if (!(result[field] instanceof Date)) return;
      result[field] = typeof Utilities.formatDate === "function"
        ? Utilities.formatDate(result[field], timeZoneId, "yyyy-MM-dd")
        : result[field].toISOString().slice(0, 10);
    });
    return result;
  }

  function parseResourcePath(propertyId, resourcePath) {
    var parts = String(resourcePath || "").split("/");
    if (parts.length !== 4 || parts[0] !== "properties" || parts[1] !== propertyId ||
        !TABLES[parts[2]] || !/^[A-Za-z0-9_-]{1,128}$/.test(parts[3])) {
      throw apiError("RESOURCE_NOT_ALLOWED", "Tenant/billing resource path is not allowed.", 403);
    }
    return { collection: parts[2], id: parts[3] };
  }

  function validateRecord(mapping, spreadsheet, collection, id, record, existing, storedRows, timeZoneId) {
    if (collection === "units") {
      requiredText(record.name, "name");
      optionalNonNegativeInteger(record.monthlyDefaultRentMinor, "monthlyDefaultRentMinor");
      return;
    }
    if (collection === "tenants") {
      requiredText(record.displayName, "displayName");
      if (record.propertyId !== mapping.propertyId) {
        throw apiError("PROPERTY_MISMATCH", "Tenant belongs to another property.", 403);
      }
      optionalText(record.email, "email");
      optionalText(record.phone, "phone");
      return;
    }
    if (collection === "tenancies") {
      if (record.propertyId !== mapping.propertyId) {
        throw apiError("PROPERTY_MISMATCH", "Tenancy belongs to another property.", 403);
      }
      requireParent(spreadsheet, "Units", record.unitId, "Unit");
      requireIsoDate(record.moveInDate, "moveInDate");
      optionalIsoDate(record.moveOutDate, "moveOutDate");
      if (record.moveOutDate && record.moveOutDate < record.moveInDate) {
        invalid("moveOutDate cannot precede moveInDate.");
      }
      if (existing && String(existing.unitId) !== String(record.unitId)) {
        immutable("A tenancy cannot be moved to another unit.");
      }
      return;
    }
    if (collection === "tenancyTenantLinks") {
      var tenancy = requireParent(spreadsheet, "Tenancies", record.tenancyId, "Tenancy");
      var tenant = requireParent(spreadsheet, "Tenants", record.tenantId, "Tenant");
      if (String(tenant.propertyId) !== String(tenancy.propertyId)) {
        throw apiError("PROPERTY_MISMATCH", "Tenant belongs to another property.", 403);
      }
      requireIsoDate(record.moveInDate, "moveInDate");
      optionalIsoDate(record.moveOutDate, "moveOutDate");
      if (record.moveOutDate && record.moveOutDate < record.moveInDate) {
        invalid("Tenant move-out cannot precede move-in.");
      }
      if (record.moveInDate < String(tenancy.moveInDate) ||
          (tenancy.moveOutDate && record.moveInDate > String(tenancy.moveOutDate)) ||
          (tenancy.moveOutDate && record.moveOutDate &&
            String(record.moveOutDate) > String(tenancy.moveOutDate))) {
        invalid("Tenant occupancy must fall within the tenancy.");
      }
      return;
    }
    if (collection === "tenantRentShareVersions") {
      var link = requireParent(spreadsheet, "TenancyTenantLinks", record.tenancyTenantLinkId, "Tenancy tenant link");
      if (String(link.tenancyId) !== String(record.tenancyId)) invalid("Rent share tenancy does not match its link.");
      requireIsoDate(record.effectiveFromDate, "effectiveFromDate");
      optionalIsoDate(record.effectiveToDate, "effectiveToDate");
      nonNegativeInteger(record.amountPerCycleMinor, "amountPerCycleMinor");
      assertVersionUpdate(existing, record, ["effectiveToDate", "amountPerCycleMinor"], timeZoneId);
      return;
    }
    if (collection === "rentScheduleVersions") {
      requireParent(spreadsheet, "Tenancies", record.tenancyId, "Tenancy");
      requireAmount(record.amountPerCycleMinor, "amountPerCycleMinor");
      requireCadence(record.cadence, false);
      requireIsoDate(record.firstDueDate, "firstDueDate");
      requireIsoDate(record.firstPeriodStartDate, "firstPeriodStartDate");
      requireIsoDate(record.firstPeriodEndDate, "firstPeriodEndDate");
      requireIsoDate(record.effectiveFromDate, "effectiveFromDate");
      optionalIsoDate(record.effectiveToDate, "effectiveToDate");
      if (record.graceDays != null && record.graceDays !== "") {
        var graceDays = Number(record.graceDays);
        if (!Number.isSafeInteger(graceDays) || graceDays < 0 || graceDays > 365) {
          invalid("Grace days must be between 0 and 365.");
        }
      }
      if (record.lateFeeAmountMinor != null && record.lateFeeAmountMinor !== "") {
        nonNegativeInteger(record.lateFeeAmountMinor, "lateFeeAmountMinor");
      }
      if (record.firstPeriodEndDate < record.firstPeriodStartDate) invalid("First rent period is invalid.");
      assertVersionUpdate(existing, record, ["effectiveToDate"], timeZoneId);
      return;
    }
    if (collection === "additionalChargeRuleVersions") {
      requireParent(spreadsheet, "Tenancies", record.tenancyId, "Tenancy");
      requiredText(record.description, "description");
      requireAmount(record.amountPerOccurrenceMinor, "amountPerOccurrenceMinor");
      requireCadence(record.cadence, true);
      requireIsoDate(record.firstDueDate, "firstDueDate");
      requireIsoDate(record.effectiveFromDate, "effectiveFromDate");
      optionalIsoDate(record.effectiveToDate, "effectiveToDate");
      assertVersionUpdate(existing, record, ["effectiveToDate"], timeZoneId);
      return;
    }
    if (collection === "chargeEntries") {
      validateCharge(spreadsheet, id, record, existing, storedRows, timeZoneId);
      return;
    }
    if (collection === "chargeTenantAllocations") {
      validateAllocation(spreadsheet, id, record, existing);
      return;
    }
    throw apiError("RESOURCE_NOT_ALLOWED", "Tenant/billing resource type is not allowed.", 403);
  }

  function validateCharge(spreadsheet, id, record, existing, storedRows, timeZoneId) {
    var tenancy = requireParent(spreadsheet, "Tenancies", record.tenancyId, "Tenancy");
    if (record.propertyId !== tenancy.propertyId) {
      throw apiError("PROPERTY_MISMATCH", "Charge belongs to another property.", 403);
    }
    if (["RENT", "ADDITIONAL"].indexOf(String(record.kind)) < 0 &&
        ["REVERSAL", "ADJUSTMENT"].indexOf(String(record.kind)) < 0) invalid("Charge kind is invalid.");
    if (["DRAFT", "POSTED"].indexOf(String(record.status)) < 0) invalid("Charge status is invalid.");
    requiredText(record.description, "description");
    requireIsoDate(record.dueDate, "dueDate");
    optionalIsoDate(record.periodStartDate, "periodStartDate");
    optionalIsoDate(record.periodEndDate, "periodEndDate");
    if (record.periodStartDate && record.periodEndDate && record.periodEndDate < record.periodStartDate) {
      invalid("Charge period is invalid.");
    }
    if (record.status === "DRAFT" && Number(record.amountMinor) <= 0) invalid("Draft charge must be positive.");
    if (!Number.isSafeInteger(Number(record.amountMinor)) || Number(record.amountMinor) === 0) {
      invalid("Charge amount must be a non-zero integer in minor units.");
    }
    if (record.status === "POSTED" && !record.postedAtEpochMillis) {
      invalid("Posted charge requires postedAtEpochMillis.");
    }
    if (record.status === "DRAFT" && record.postedAtEpochMillis != null) {
      invalid("Draft charge cannot have postedAtEpochMillis.");
    }

    var kind = String(record.kind);
    if (kind === "REVERSAL" || kind === "ADJUSTMENT") {
      var original = requireParent(spreadsheet, "Charges", record.originalChargeId, "Original charge");
      if (String(original.status) !== "POSTED" || String(original.kind) === "REVERSAL" ||
          String(original.tenancyId) !== String(record.tenancyId)) {
        invalid("Correction must reference a posted charge in the same tenancy.");
      }
      requiredText(record.correctionReason, "correctionReason");
      if (kind === "REVERSAL") {
        if (Number(record.amountMinor) !== -Number(original.amountMinor) ||
            storedRows.some(function (row) {
              return String(row.originalChargeId) === String(record.originalChargeId) &&
                String(row.kind) === "REVERSAL" && String(row.id) !== id &&
                String(row.deleted).toLowerCase() !== "true";
            })) {
          invalid("A posted charge can be reversed exactly once for its full amount.");
        }
      }
      if (record.status !== "POSTED") invalid("Corrections must be posted immediately.");
    } else if (record.status === "POSTED" && (!existing ||
        ["DRAFT", "POSTED"].indexOf(String(existing.status)) < 0)) {
      invalid("Rent and additional charges must be posted from a draft.");
    }

    if (record.status === "POSTED" && kind !== "REVERSAL" && kind !== "ADJUSTMENT" &&
        (!existing || String(existing.status) !== "POSTED")) {
      var allocations = readRows(spreadsheet.getSheetByName("ChargeAllocations")).filter(function (row) {
        return String(row.chargeId) === id && String(row.deleted).toLowerCase() !== "true";
      });
      var allocatedMinor = allocations.reduce(function (sum, allocation) {
        return sum + Number(allocation.amountMinor);
      }, 0);
      if (!allocations.length || allocatedMinor !== Number(record.amountMinor)) {
        invalid("Posted charge allocations must equal the charge amount.");
      }
    }

    if (existing && String(existing.status) === "POSTED") {
      var fields = TABLES.chargeEntries.fields;
      fields.forEach(function (field) {
        if (normalizeCell(existing[field], timeZoneId) !== normalizeCell(record[field], timeZoneId)) {
          immutable("Posted charges cannot be edited.");
        }
      });
    } else if (existing) {
      ["tenancyId", "kind", "dueDate", "periodStartDate", "periodEndDate",
        "scheduleVersionId", "occurrenceKey", "originalChargeId"].forEach(function (field) {
        if (normalizeCell(existing[field], timeZoneId) !== normalizeCell(record[field], timeZoneId)) {
          immutable("Draft charge identity and period fields cannot be changed.");
        }
      });
    }

    if (record.occurrenceKey) {
      var duplicate = storedRows.some(function (row) {
        return String(row.occurrenceKey) === String(record.occurrenceKey) &&
          String(row.id) !== id && String(row.deleted).toLowerCase() !== "true";
      });
      if (duplicate) throw apiError("DUPLICATE_OCCURRENCE", "This billing occurrence already exists.", 409);
    }
  }

  function validateAllocation(spreadsheet, id, record, existing) {
    var charge = requireParent(spreadsheet, "Charges", record.chargeId, "Charge");
    var tenant = requireParent(spreadsheet, "Tenants", record.tenantId, "Tenant");
    if (String(tenant.propertyId) !== String(charge.propertyId)) {
      throw apiError("PROPERTY_MISMATCH", "Allocation tenant belongs to another property.", 403);
    }
    if (!Number.isSafeInteger(Number(record.amountMinor))) {
      invalid("Allocation amount must be an integer in minor units.");
    }
    var chargeKind = String(charge.kind);
    if (String(charge.status) !== "DRAFT" &&
        ["REVERSAL", "ADJUSTMENT"].indexOf(chargeKind) < 0) {
      throw apiError("POSTED_RECORD_IMMUTABLE", "Posted charge allocations cannot be changed.", 409);
    }
    if (chargeKind === "RENT" || chargeKind === "ADDITIONAL") {
      if (Number(record.amountMinor) < 0) invalid("Draft allocations cannot be negative.");
    } else if (chargeKind === "ADJUSTMENT" &&
        ((Number(charge.amountMinor) > 0 && Number(record.amountMinor) < 0) ||
          (Number(charge.amountMinor) < 0 && Number(record.amountMinor) > 0))) {
      invalid("Adjustment allocations must use the same sign as the adjustment.");
    }
    var link = readRows(spreadsheet.getSheetByName("TenancyTenantLinks")).find(function (row) {
      return String(row.tenancyId) === String(charge.tenancyId) &&
        String(row.tenantId) === String(record.tenantId) &&
        String(row.deleted).toLowerCase() !== "true";
    });
    if (!link) invalid("Allocation tenant is not linked to the charge tenancy.");
    if (String(charge.kind) === "REVERSAL") {
      var original = requireParent(spreadsheet, "Charges", charge.originalChargeId, "Original charge");
      var originalAllocation = readRows(spreadsheet.getSheetByName("ChargeAllocations")).find(function (row) {
        return String(row.chargeId) === String(original.id) &&
          String(row.tenantId) === String(record.tenantId) &&
          String(row.deleted).toLowerCase() !== "true";
      });
      if (!originalAllocation || Number(record.amountMinor) !== -Number(originalAllocation.amountMinor)) {
        invalid("Reversal allocations must exactly reverse the original tenant amounts.");
      }
    }
    if (existing && String(existing.chargeId) !== String(record.chargeId)) {
      immutable("An allocation cannot be moved to another charge.");
    }
    if (existing && String(charge.status) === "POSTED" &&
        Number(existing.amountMinor) !== Number(record.amountMinor)) {
      throw apiError("POSTED_RECORD_IMMUTABLE", "Posted charge allocations cannot be changed.", 409);
    }
  }

  function requireParent(spreadsheet, sheetName, id, label) {
    if (!id) throw apiError("REFERENCE_REQUIRED", label + " ID is required.", 400);
    var row = findById(spreadsheet, sheetName, id);
    if (!row || String(row.deleted).toLowerCase() === "true") {
      throw apiError("REFERENCE_NOT_FOUND", label + " was not found.", 404);
    }
    return row;
  }

  function findById(spreadsheet, sheetName, id) {
    var sheet = spreadsheet.getSheetByName(sheetName);
    if (!sheet) throw apiError("PROPERTY_NOT_READY", sheetName + " tab is missing.", 503);
    return readRows(sheet).find(function (row) { return String(row.id) === String(id); }) || null;
  }

  function readRows(sheet) {
    var lastRow = sheet.getLastRow();
    var lastColumn = sheet.getLastColumn();
    if (lastRow < 2 || lastColumn < 1) return [];
    var values = sheet.getRange(1, 1, lastRow, lastColumn).getValues();
    var headers = values[0].map(String);
    return values.slice(1).map(function (row) {
      var record = {};
      headers.forEach(function (header, index) { record[header] = row[index]; });
      return record;
    });
  }

  function rowValues(sheet, existing, actor, record, deleted) {
    var headers = sheet.getRange(1, 1, 1, sheet.getLastColumn()).getValues()[0].map(String);
    var now = new Date().toISOString();
    var values = Object.assign({}, existing || {}, record, {
      createdAt: existing ? existing.createdAt : now,
      updatedAt: now,
      updatedBy: actor.email,
      deleted: deleted
    });
    return headers.map(function (header) {
      var value = values[header];
      return value == null ? "" : value;
    });
  }

  function writeRow(sheet, rowNumber, values) {
    sheet.getRange(rowNumber, 1, 1, values.length).setValues([values]);
  }

  function requireAllowedFields(record, allowed) {
    var unexpected = Object.keys(record).filter(function (field) {
      return allowed.indexOf(field) < 0;
    });
    if (unexpected.length) {
      throw apiError("FIELD_NOT_ALLOWED", "Record contains unsupported fields.", 400);
    }
  }

  function assertVersionUpdate(existing, record, mutableFields, timeZoneId) {
    if (!existing) return;
    Object.keys(record).forEach(function (field) {
      if (field !== "id" && mutableFields.indexOf(field) < 0 &&
          normalizeCell(existing[field], timeZoneId) !== normalizeCell(record[field], timeZoneId)) {
        immutable("Versioned terms cannot be edited; create a new effective-dated version.");
      }
    });
  }

  function normalizeCell(value, timeZoneId) {
    if (value instanceof Date) {
      return typeof Utilities.formatDate === "function"
        ? Utilities.formatDate(value, timeZoneId || "UTC", "yyyy-MM-dd")
        : value.toISOString().slice(0, 10);
    }
    return value == null || value === "" ? "" : String(value);
  }

  function requiredText(value, field) {
    if (typeof value !== "string" || !value.trim()) invalid(field + " is required.");
  }

  function optionalText(value, field) {
    if (value != null && typeof value !== "string") invalid(field + " must be text.");
  }

  function requireAmount(value, field) {
    nonNegativeInteger(value, field);
    if (Number(value) <= 0) invalid(field + " must be greater than zero.");
  }

  function optionalNonNegativeInteger(value, field) {
    if (value != null && value !== "") nonNegativeInteger(value, field);
  }

  function nonNegativeInteger(value, field) {
    if (!Number.isSafeInteger(Number(value)) || Number(value) < 0) {
      invalid(field + " must be a non-negative integer in minor units.");
    }
  }

  function requireCadence(value, allowOneOff) {
    var allowed = allowOneOff ? CADENCES : CADENCES.filter(function (cadence) {
      return cadence !== "ONE_OFF";
    });
    if (allowed.indexOf(String(value)) < 0) invalid("Billing cadence is invalid.");
  }

  function requireIsoDate(value, field) {
    if (typeof value !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(value)) invalid(field + " must be an ISO date.");
    var date = new Date(value + "T00:00:00.000Z");
    if (isNaN(date.getTime()) || date.toISOString().slice(0, 10) !== value) invalid(field + " must be a valid ISO date.");
  }

  function optionalIsoDate(value, field) {
    if (value != null && value !== "") requireIsoDate(value, field);
  }

  function invalid(message) {
    throw apiError("INVALID_RECORD", message, 400);
  }

  function immutable(message) {
    throw apiError("POSTED_RECORD_IMMUTABLE", message, 409);
  }

  return {
    syncRecord: syncRecord,
    listRecords: listRecords
  };
})();
