var RentEase = RentEase || {};

RentEase.Registry = (function () {
  var CACHE_SECONDS = 60;

  function getRegistrySpreadsheet() {
    var id = PropertiesService.getScriptProperties().getProperty("REGISTRY_SPREADSHEET_ID");
    if (!id) throw new Error("REGISTRY_SPREADSHEET_ID is not configured.");
    return SpreadsheetApp.openById(id);
  }

  function initializeRegistrySpreadsheet(spreadsheetId) {
    if (!spreadsheetId) throw new Error("A Registry spreadsheet ID is required.");
    var spreadsheet = SpreadsheetApp.openById(spreadsheetId);
    ensureSheet(spreadsheet, RentEase.Schema.REGISTRY_PROPERTIES, RentEase.Schema.REGISTRY_HEADERS);
    ensureSheet(spreadsheet, RentEase.Schema.REGISTRY_USERS, RentEase.Schema.REGISTRY_USER_HEADERS);
    ensureSheet(
      spreadsheet,
      RentEase.Schema.REGISTRY_REQUESTS,
      RentEase.Schema.headersFor("ClientRequests")
    );
    PropertiesService.getScriptProperties().setProperty("REGISTRY_SPREADSHEET_ID", spreadsheetId);
  }

  function initializePropertySpreadsheet(spreadsheetId) {
    if (!spreadsheetId) throw new Error("A property spreadsheet ID is required.");
    var spreadsheet = SpreadsheetApp.openById(spreadsheetId);
    migratePropertySpreadsheet(spreadsheet);
    Object.keys(RentEase.Schema.PROPERTY_TABS).forEach(function (tabName) {
      ensureSheet(spreadsheet, tabName, RentEase.Schema.headersFor(tabName));
    });
    writeSchemaVersion(spreadsheet);
  }

  function registerProperty(mapping) {
    validateMapping(mapping);
    var lock = LockService.getScriptLock();
    lock.waitLock(30000);
    try {
      var sheet = getRegistrySpreadsheet().getSheetByName(RentEase.Schema.REGISTRY_PROPERTIES);
      if (!sheet) throw new Error("Registry Properties tab is missing.");
      var existing = readRows(sheet).some(function (row) {
        return row.propertyId === mapping.propertyId && row.deleted !== true;
      });
      if (existing) throw new Error("Property is already registered.");

      var now = new Date().toISOString();
      sheet.getRange(sheet.getLastRow() + 1, 1, 1, RentEase.Schema.REGISTRY_HEADERS.length)
        .setValues([[
          Utilities.getUuid(),
          mapping.propertyId,
          mapping.spreadsheetId,
          mapping.driveFolderId,
          normalizeEmail(mapping.ownerEmail),
          now,
          now,
          normalizeEmail(mapping.ownerEmail),
          false
        ]]);
      CacheService.getScriptCache().remove("registry:" + mapping.propertyId);
    } finally {
      lock.releaseLock();
    }
  }

  function getProperty(propertyId) {
    if (!propertyId) throw apiError("PROPERTY_REQUIRED", "A property ID is required.", 400);
    var cache = CacheService.getScriptCache();
    var cached = cache.get("registry:" + propertyId);
    if (cached) return JSON.parse(cached);

    var sheet = getRegistrySpreadsheet().getSheetByName(RentEase.Schema.REGISTRY_PROPERTIES);
    if (!sheet) throw apiError("REGISTRY_NOT_READY", "Registry Properties tab is missing.", 503);
    var row = readRows(sheet).find(function (entry) {
      return entry.propertyId === propertyId && entry.deleted !== true;
    });
    if (!row) throw apiError("PROPERTY_NOT_FOUND", "Property was not found.", 404);
    var mapping = {
      propertyId: row.propertyId,
      spreadsheetId: row.spreadsheetId,
      driveFolderId: row.driveFolderId,
      ownerEmail: normalizeEmail(row.ownerEmail)
    };
    cache.put("registry:" + propertyId, JSON.stringify(mapping), CACHE_SECONDS);
    return mapping;
  }

  function listActivePropertyMappings() {
    var sheet = getRegistrySpreadsheet().getSheetByName(RentEase.Schema.REGISTRY_PROPERTIES);
    if (!sheet) throw apiError("REGISTRY_NOT_READY", "Registry Properties tab is missing.", 503);
    return readRows(sheet).filter(function (row) {
      return String(row.deleted).toLowerCase() !== "true";
    }).map(function (row) {
      return {
        propertyId: String(row.propertyId),
        spreadsheetId: String(row.spreadsheetId),
        driveFolderId: String(row.driveFolderId),
        ownerEmail: normalizeEmail(row.ownerEmail)
      };
    });
  }

  function getMember(mapping, email) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var sheet = spreadsheet.getSheetByName("Members");
    if (!sheet) throw apiError("PROPERTY_NOT_READY", "Property Members tab is missing.", 503);
    var normalizedEmail = normalizeEmail(email);
    var matches = readRows(sheet).filter(function (row) {
      return normalizeEmail(row.email) === normalizedEmail && row.deleted !== true;
    });
    if (matches.length > 1) {
      throw apiError("MEMBERSHIP_CONFLICT", "Multiple active memberships were found.", 409);
    }
    if (!matches.length) return null;
    var role = String(matches[0].role || "").toLowerCase();
    if (["owner", "admin", "viewer", "tenant"].indexOf(role) < 0) {
      throw apiError("INVALID_ROLE", "Membership role is invalid.", 403);
    }
    return {
      id: matches[0].id,
      email: normalizedEmail,
      displayName: matches[0].displayName || "",
      role: role
    };
  }

  function getMemberRolesAcrossProperties(email) {
    var normalizedEmail = normalizeEmail(email);
    var sheet = getRegistrySpreadsheet().getSheetByName(RentEase.Schema.REGISTRY_PROPERTIES);
    if (!sheet) throw apiError("REGISTRY_NOT_READY", "Registry Properties tab is missing.", 503);
    var roles = [];
    readRows(sheet).filter(function (row) {
      return row.deleted !== true;
    }).forEach(function (row) {
      var ownerEmail = normalizeEmail(row.ownerEmail);
      if (ownerEmail === normalizedEmail) roles.push("owner");
      var member = getMember({
        propertyId: row.propertyId,
        spreadsheetId: row.spreadsheetId,
        driveFolderId: row.driveFolderId,
        ownerEmail: ownerEmail
      }, normalizedEmail);
      if (member) roles.push(member.role);
    });
    return Array.from(new Set(roles));
  }

  function currentPrivacyNoticeVersion() {
    return PropertiesService.getScriptProperties().getProperty("PRIVACY_NOTICE_VERSION") || "1";
  }

  function getUserConsent(email) {
    var sheet = getRegistrySpreadsheet().getSheetByName(RentEase.Schema.REGISTRY_USERS);
    if (!sheet) throw apiError("REGISTRY_NOT_READY", "Registry Users tab is missing.", 503);
    var normalizedEmail = normalizeEmail(email);
    var matches = readRows(sheet).filter(function (row) {
      return normalizeEmail(row.email) === normalizedEmail && row.deleted !== true;
    });
    if (matches.length > 1) {
      throw apiError("USER_RECORD_CONFLICT", "Multiple active user records were found.", 409);
    }
    return matches[0] || null;
  }

  function recordConsentUnderLock(email, displayName, version) {
    if (version !== currentPrivacyNoticeVersion()) {
      throw apiError("NOTICE_VERSION_MISMATCH", "Please review the current privacy notice.", 409);
    }
    var sheet = getRegistrySpreadsheet().getSheetByName(RentEase.Schema.REGISTRY_USERS);
    if (!sheet) throw apiError("REGISTRY_NOT_READY", "Registry Users tab is missing.", 503);
    var normalizedEmail = normalizeEmail(email);
    var existing = getUserConsent(normalizedEmail);
    var now = new Date().toISOString();
    var acceptedAt = existing && String(existing.privacyNoticeVersion) === version
      ? String(existing.privacyAcceptedAt)
      : now;
    var values = [
      existing ? existing.id : Utilities.getUuid(),
      existing ? existing.createdAt : now,
      now,
      normalizedEmail,
      false,
      normalizedEmail,
      displayName || (existing && existing.displayName) || "",
      version,
      acceptedAt
    ];
    var rowNumber = existing
      ? findRowNumber(sheet, "email", normalizedEmail)
      : sheet.getLastRow() + 1;
    sheet.getRange(rowNumber, 1, 1, RentEase.Schema.REGISTRY_USER_HEADERS.length).setValues([values]);
    return { version: version, acceptedAt: acceptedAt };
  }

  function requireCurrentConsent(email) {
    var consent = getUserConsent(email);
    if (!consent || String(consent.privacyNoticeVersion) !== currentPrivacyNoticeVersion()) {
      throw apiError("CONSENT_REQUIRED", "Accept the current privacy notice before continuing.", 428);
    }
    return {
      version: String(consent.privacyNoticeVersion),
      acceptedAt: String(consent.privacyAcceptedAt)
    };
  }

  function getActiveInvite(mapping, inviteCode, expectedEmail, allowedRoles) {
    if (!inviteCode || !String(inviteCode).trim()) {
      throw apiError("INVITE_REQUIRED", "An invitation code is required.", 400);
    }
    var sheet = SpreadsheetApp.openById(mapping.spreadsheetId).getSheetByName("Invites");
    if (!sheet) throw apiError("PROPERTY_NOT_READY", "Property Invites tab is missing.", 503);
    var digest = Utilities.computeDigest(
      Utilities.DigestAlgorithm.SHA_256,
      String(inviteCode).trim(),
      Utilities.Charset.UTF_8
    );
    var codeHash = digest.map(function (byte) {
      var unsigned = (byte + 256) % 256;
      return ("0" + unsigned.toString(16)).slice(-2);
    }).join("");
    var invite = readRows(sheet).find(function (row) {
      return row.codeHash === codeHash &&
        String(row.status).toUpperCase() === "ACTIVE" &&
        row.deleted !== true;
    });
    if (!invite) throw apiError("INVITE_INVALID", "Invitation code is invalid or inactive.", 403);
    if (expectedEmail && normalizeEmail(invite.email) !== normalizeEmail(expectedEmail)) {
      throw apiError("INVITE_EMAIL_MISMATCH", "This invitation belongs to another email address.", 403);
    }
    if (allowedRoles && allowedRoles.indexOf(String(invite.role).toLowerCase()) < 0) {
      throw apiError("INVITE_ROLE_INVALID", "This invitation cannot be used for this access flow.", 403);
    }
    var expiresAt = invite.expiresAt instanceof Date
      ? invite.expiresAt.getTime()
      : Date.parse(String(invite.expiresAt));
    if (!Number.isFinite(expiresAt) || expiresAt <= Date.now()) {
      throw apiError("INVITE_EXPIRED", "Invitation code has expired.", 403);
    }
    return invite;
  }

  function createAccessRequestUnderLock(mapping, request, actor, clientRequestId) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var sheet = spreadsheet.getSheetByName("AccessRequests");
    if (!sheet) throw apiError("PROPERTY_NOT_READY", "Property AccessRequests tab is missing.", 503);
    var requests = readRows(sheet);
    var existing = requests.find(function (row) {
      return String(row.clientRequestId) === String(clientRequestId);
    });
    var consent = recordConsentUnderLock(actor.email, actor.displayName, request.privacyNoticeVersion);
    if (existing) {
      if (normalizeEmail(existing.email) !== actor.email) {
        throw apiError("IDEMPOTENCY_CONFLICT", "clientRequestId belongs to another user.", 409);
      }
      return { requestId: existing.id, status: "Submitted", consent: consent };
    }

    var pending = requests.find(function (row) {
      return normalizeEmail(row.email) === actor.email &&
        String(row.status).toUpperCase() === "PENDING" &&
        String(row.deleted).toLowerCase() !== "true";
    });
    if (pending) {
      return { requestId: pending.id, status: "Submitted", consent: consent };
    }

    var invite = getActiveInvite(mapping, request.inviteCode, actor.email, ["tenant"]);
    var now = new Date().toISOString();
    var requestId = Utilities.getUuid();
    var columns = RentEase.Schema.headersFor("AccessRequests");
    var valuesByHeader = {
      id: requestId,
      createdAt: now,
      updatedAt: now,
      updatedBy: actor.email,
      deleted: false,
      email: actor.email,
      name: String(request.name || "").trim(),
      phone: String(request.phone || "").trim(),
      unitRequested: String(request.unitRequested || "").trim(),
      inviteId: String(invite.id || ""),
      status: "PENDING",
      clientRequestId: clientRequestId,
      privacyNoticeVersion: consent.version,
      privacyAcceptedAt: consent.acceptedAt,
      reviewedBy: "",
      reviewedAtEpochMillis: "",
      rejectionReason: ""
    };
    sheet.getRange(sheet.getLastRow() + 1, 1, 1, columns.length)
      .setValues([columns.map(function (column) { return valuesByHeader[column]; })]);
    updateInviteStatus(mapping, invite.id, "PENDING", actor.email, requestId);
    RentEase.Notifications.notifyPropertyMembers(
      mapping,
      "ACCESS_REQUEST",
      requestId,
      String(request.name || "").trim() + " requested tenant access."
    );
    return { requestId: requestId, status: "Submitted", consent: consent };
  }

  function updateInviteStatus(mapping, inviteId, status, actorEmail, reservedByRequestId) {
    var sheet = SpreadsheetApp.openById(mapping.spreadsheetId).getSheetByName("Invites");
    if (!sheet) throw apiError("PROPERTY_NOT_READY", "Property Invites tab is missing.", 503);
    var rowNumber = findRowNumber(sheet, "id", inviteId);
    if (!rowNumber) throw apiError("INVITE_NOT_FOUND", "Invitation was not found.", 404);
    var rows = sheet.getRange(rowNumber, 1, 1, sheet.getLastColumn()).getValues();
    var headers = sheet.getRange(1, 1, 1, sheet.getLastColumn()).getValues()[0].map(String);
    var valuesByHeader = {};
    headers.forEach(function (header, index) { valuesByHeader[header] = rows[0][index]; });
    valuesByHeader.status = status;
    valuesByHeader.reservedByRequestId = status === "PENDING"
      ? String(reservedByRequestId || "")
      : "";
    valuesByHeader.updatedAt = new Date().toISOString();
    valuesByHeader.updatedBy = actorEmail;
    sheet.getRange(rowNumber, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return valuesByHeader[header]; })]);
  }

  function getReservedAccessInvite(mapping, inviteId, requestId) {
    var sheet = SpreadsheetApp.openById(mapping.spreadsheetId).getSheetByName("Invites");
    if (!sheet) throw apiError("PROPERTY_NOT_READY", "Property Invites tab is missing.", 503);
    var invite = readRows(sheet).find(function (row) {
      return String(row.id) === String(inviteId) &&
        String(row.deleted).toLowerCase() !== "true";
    });
    if (!invite ||
        String(invite.status).toUpperCase() !== "PENDING" ||
        String(invite.reservedByRequestId) !== String(requestId)) {
      throw apiError("ACCESS_INVITE_STATE_INVALID", "The invitation is no longer reserved for this access request.", 409);
    }
    return invite;
  }

  function completeAccessInvite(mapping, inviteId, requestId, status, actorEmail) {
    var sheet = SpreadsheetApp.openById(mapping.spreadsheetId).getSheetByName("Invites");
    if (!sheet) throw apiError("PROPERTY_NOT_READY", "Property Invites tab is missing.", 503);
    var invite = readRows(sheet).find(function (row) {
      return String(row.id) === String(inviteId) &&
        String(row.deleted).toLowerCase() !== "true";
    });
    if (!invite) throw apiError("INVITE_NOT_FOUND", "Invitation was not found.", 404);
    if (String(invite.status).toUpperCase() === String(status).toUpperCase() &&
        !String(invite.reservedByRequestId || "")) return;
    if (String(status).toUpperCase() === "ACTIVE" &&
        String(invite.status).toUpperCase() === "REVOKED") return;
    getReservedAccessInvite(mapping, inviteId, requestId);
    updateInviteStatus(mapping, inviteId, status, actorEmail);
  }

  function findRowNumber(sheet, headerName, value) {
    var lastRow = sheet.getLastRow();
    if (lastRow < 2) throw apiError("USER_NOT_FOUND", "Registry user row was not found.", 404);
    var rows = sheet.getRange(1, 1, lastRow, sheet.getLastColumn()).getValues();
    var headers = rows[0].map(String);
    var column = headers.indexOf(headerName);
    if (column < 0) throw apiError("REGISTRY_NOT_READY", "Registry Users schema is invalid.", 503);
    for (var index = 1; index < rows.length; index += 1) {
      if (normalizeEmail(rows[index][column]) === value) return index + 1;
    }
    throw apiError("USER_NOT_FOUND", "Registry user row was not found.", 404);
  }

  function readRows(sheet) {
    var lastRow = sheet.getLastRow();
    var lastColumn = sheet.getLastColumn();
    if (lastRow < 2 || lastColumn < 1) return [];
    var values = sheet.getRange(1, 1, lastRow, lastColumn).getValues();
    var headers = values[0].map(String);
    return values.slice(1).map(function (row) {
      var result = {};
      headers.forEach(function (header, index) { result[header] = row[index]; });
      return result;
    });
  }

  function ensureSheet(spreadsheet, name, headers) {
    var sheet = spreadsheet.getSheetByName(name) || spreadsheet.insertSheet(name);
    if (sheet.getLastRow() === 0) {
      sheet.getRange(1, 1, 1, headers.length).setValues([headers]);
      return;
    }
    var existing = sheet.getRange(1, 1, 1, sheet.getLastColumn()).getValues()[0].map(String);
    if (existing.join("\u001f") !== headers.join("\u001f")) {
      throw new Error("Header mismatch in " + name + "; refusing to alter existing data.");
    }
  }

  function migratePropertySpreadsheet(spreadsheet) {
    var settings = spreadsheet.getSheetByName("Settings");
    if (!settings) return;
    var versionRow = readRows(settings).find(function (row) {
      return row.key === "schemaVersion";
    });
    if (!versionRow) return;
    var version = Number(versionRow.value);
    if (!Number.isInteger(version) || version < 1 || version > RentEase.Schema.VERSION) {
      throw new Error("Property spreadsheet schema version is not supported.");
    }

    while (version < RentEase.Schema.VERSION) {
      if (version === 1) {
        migratePropertySchemaV1ToV2(spreadsheet);
      } else if (version === 2) {
        migratePropertySchemaV2ToV3(spreadsheet);
      } else if (version === 3) {
        migratePropertySchemaV3ToV4(spreadsheet);
      } else if (version === 4) {
        migratePropertySchemaV4ToV5(spreadsheet);
      } else if (version === 5) {
        migratePropertySchemaV5ToV6(spreadsheet);
      } else {
        throw new Error("Property spreadsheet schema version is not supported.");
      }
      version += 1;
      writePropertySchemaVersion(settings, version);
    }
  }

  function migratePropertySchemaV1ToV2(spreadsheet) {
    appendSchemaColumns(
      spreadsheet.getSheetByName("Properties"),
      RentEase.Schema.COMMON_HEADERS.concat([
        "propertyId", "name", "currencyCode", "timeZoneId",
        "street", "city", "region", "postalCode", "archivedAtEpochMillis"
      ])
    );
    appendSchemaColumns(
      spreadsheet.getSheetByName("Invites"),
      RentEase.Schema.COMMON_HEADERS.concat(["codeHash", "role", "expiresAt", "status", "email"])
    );
  }

  function migratePropertySchemaV2ToV3(spreadsheet) {
    appendSchemaColumnsIfPresent(
      spreadsheet,
      "Units",
      RentEase.Schema.headersFor("Units")
    );
    appendSchemaColumnsIfPresent(
      spreadsheet,
      "Tenants",
      RentEase.Schema.headersFor("Tenants")
    );
    appendSchemaColumnsIfPresent(
      spreadsheet,
      "Charges",
      RentEase.Schema.headersFor("Charges")
    );
  }

  function migratePropertySchemaV3ToV4(spreadsheet) {
    appendSchemaColumnsIfPresent(spreadsheet, "Invoices", RentEase.Schema.headersFor("Invoices"));
    appendSchemaColumnsIfPresent(spreadsheet, "InvoiceLines", RentEase.Schema.headersFor("InvoiceLines"));
    appendSchemaColumnsIfPresent(spreadsheet, "Counters", RentEase.Schema.headersFor("Counters"));
  }

  function migratePropertySchemaV4ToV5(spreadsheet) {
    [
      "Invites",
      "AccessRequests",
      "RentScheduleVersions",
      "PaymentProofs",
      "Notifications"
    ].forEach(function (name) {
      appendSchemaColumnsIfPresent(spreadsheet, name, RentEase.Schema.headersFor(name));
    });
    appendSchemaColumnsIfPresent(
      spreadsheet,
      "Payments",
      RentEase.Schema.headersFor("Payments").filter(function (header) { return header !== "voidReason"; })
    );
    normalizeLegacyAccessRequests(spreadsheet);
  }

  function migratePropertySchemaV5ToV6(spreadsheet) {
    appendSchemaColumnsIfPresent(spreadsheet, "Payments", RentEase.Schema.headersFor("Payments"));
  }

  function normalizeLegacyAccessRequests(spreadsheet) {
    var requestsSheet = spreadsheet.getSheetByName("AccessRequests");
    var invitesSheet = spreadsheet.getSheetByName("Invites");
    if (!requestsSheet || !invitesSheet) return;
    var inviteIds = readRows(invitesSheet).map(function (invite) { return String(invite.id); });
    readRows(requestsSheet).forEach(function (request) {
      if (String(request.status).toLowerCase() !== "submitted" ||
          String(request.deleted).toLowerCase() === "true") return;
      writeRowById(requestsSheet, request.id, {
        status: "PENDING",
        updatedAt: new Date().toISOString(),
        updatedBy: "schema-migration"
      });
      if (request.inviteId && inviteIds.indexOf(String(request.inviteId)) >= 0) {
        writeRowById(invitesSheet, request.inviteId, {
          status: "PENDING",
          reservedByRequestId: String(request.id),
          updatedAt: new Date().toISOString(),
          updatedBy: "schema-migration"
        });
      }
    });
  }

  function writeRowById(sheet, id, changes) {
    var rowNumber = findRowNumber(sheet, "id", id);
    var values = sheet.getRange(rowNumber, 1, 1, sheet.getLastColumn()).getValues()[0];
    var headers = sheet.getRange(1, 1, 1, sheet.getLastColumn()).getValues()[0].map(String);
    var record = {};
    headers.forEach(function (header, index) { record[header] = values[index]; });
    Object.keys(changes).forEach(function (key) { record[key] = changes[key]; });
    sheet.getRange(rowNumber, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return record[header]; })]);
  }

  function appendSchemaColumnsIfPresent(spreadsheet, name, headers) {
    var sheet = spreadsheet.getSheetByName(name);
    if (sheet) appendSchemaColumns(sheet, headers);
  }

  function writePropertySchemaVersion(settings, version) {
    var values = settings.getRange(1, 1, settings.getLastRow(), settings.getLastColumn()).getValues();
    var headers = values[0].map(String);
    var keyColumn = headers.indexOf("key");
    var valueColumn = headers.indexOf("value");
    if (keyColumn < 0 || valueColumn < 0) {
      throw new Error("Property Settings schema is invalid.");
    }
    var rowIndex = values.slice(1).findIndex(function (row) {
      return String(row[keyColumn]) === "schemaVersion";
    });
    if (rowIndex < 0) throw new Error("Property schema version row is missing.");
    settings.getRange(rowIndex + 2, valueColumn + 1, 1, 1).setValues([[version]]);
  }

  function appendSchemaColumns(sheet, expectedHeaders) {
    if (!sheet) throw new Error("A property schema tab is missing.");
    var existing = sheet.getRange(1, 1, 1, sheet.getLastColumn()).getValues()[0].map(String);
    if (existing.length > expectedHeaders.length ||
        existing.some(function (header, index) { return header !== expectedHeaders[index]; })) {
      throw new Error("Header mismatch in " + sheet.getName() + "; refusing to alter existing data.");
    }
    var appended = expectedHeaders.slice(existing.length);
    if (appended.length) {
      sheet.getRange(1, existing.length + 1, 1, appended.length).setValues([appended]);
    }
  }

  function writeSchemaVersion(spreadsheet) {
    var sheet = spreadsheet.getSheetByName("Settings");
    var rows = readRows(sheet);
    var version = rows.find(function (row) { return row.key === "schemaVersion"; });
    if (version) {
      if (String(version.value) !== String(RentEase.Schema.VERSION)) {
        throw new Error("Property spreadsheet schema version is not supported.");
      }
      return;
    }
    var now = new Date().toISOString();
    sheet.getRange(sheet.getLastRow() + 1, 1, 1, RentEase.Schema.headersFor("Settings").length)
      .setValues([[
        Utilities.getUuid(),
        now,
        now,
        "system",
        false,
        "schemaVersion",
        RentEase.Schema.VERSION
      ]]);
  }

  function validateMapping(mapping) {
    if (!mapping || !mapping.propertyId || !mapping.spreadsheetId ||
        !mapping.driveFolderId || !mapping.ownerEmail) {
      throw new Error("Property mapping requires propertyId, spreadsheetId, driveFolderId, and ownerEmail.");
    }
  }

  function normalizeEmail(email) {
    return String(email || "").trim().toLowerCase();
  }

  return {
    getRegistrySpreadsheet: getRegistrySpreadsheet,
    getProperty: getProperty,
    listActivePropertyMappings: listActivePropertyMappings,
    getMember: getMember,
    getMemberRolesAcrossProperties: getMemberRolesAcrossProperties,
    getUserConsent: getUserConsent,
    requireCurrentConsent: requireCurrentConsent,
    recordConsentUnderLock: recordConsentUnderLock,
    currentPrivacyNoticeVersion: currentPrivacyNoticeVersion,
    getActiveInvite: getActiveInvite,
    createAccessRequestUnderLock: createAccessRequestUnderLock,
    updateInviteStatus: updateInviteStatus,
    getReservedAccessInvite: getReservedAccessInvite,
    completeAccessInvite: completeAccessInvite,
    initializePropertySpreadsheet: initializePropertySpreadsheet,
    initializeRegistrySpreadsheet: initializeRegistrySpreadsheet,
    registerProperty: registerProperty,
    normalizeEmail: normalizeEmail
  };
})();

function setupRegistry() {
  var properties = PropertiesService.getScriptProperties();
  var spreadsheetId = properties.getProperty("REGISTRY_SPREADSHEET_ID");
  if (!spreadsheetId) {
    throw new Error("Set REGISTRY_SPREADSHEET_ID before running setupRegistry().");
  }
  RentEase.Registry.initializeRegistrySpreadsheet(spreadsheetId);
  return "RentEase Registry tabs initialized.";
}
