var RentEase = RentEase || {};

RentEase.Management = (function () {
  var INVITE_LIFETIME_DAYS = 7;
  var MEMBER_ROLES = ["admin", "viewer", "tenant"];

  function createPropertyUnderLock(propertyId, actor, payload) {
    var draft = normalizeProperty(payload);
    if (!/^[A-Za-z0-9_-]{1,128}$/.test(propertyId)) {
      throw apiError("PROPERTY_ID_INVALID", "Property ID is invalid.", 400);
    }

    var existingMapping = findMapping(propertyId);
    if (existingMapping) {
      if (existingMapping.ownerEmail !== actor.email) {
        throw apiError("PROPERTY_CONFLICT", "Property ID is already registered.", 409);
      }
      return readProperty(existingMapping);
    }

    var folder;
    var spreadsheet;
    try {
      folder = DriveApp.createFolder("RentEase - " + draft.name);
      spreadsheet = SpreadsheetApp.create("RentEase - " + draft.name);
      RentEase.Registry.initializePropertySpreadsheet(spreadsheet.getId());
      var defaultSheet = spreadsheet.getSheetByName("Sheet1");
      if (defaultSheet && spreadsheet.getSheets().length > 1) {
        spreadsheet.deleteSheet(defaultSheet);
      }

      var mapping = {
        propertyId: propertyId,
        spreadsheetId: spreadsheet.getId(),
        driveFolderId: folder.getId(),
        ownerEmail: actor.email
      };
      appendProperty(mapping, actor, draft);
      appendMember(spreadsheet, actor.email, actor.displayName, "owner", actor.email);
      DriveApp.getFileById(spreadsheet.getId()).moveTo(folder);
      appendRegistryMapping(mapping, actor.email);
      return readProperty(mapping);
    } catch (error) {
      if (spreadsheet) {
        try {
          DriveApp.getFileById(spreadsheet.getId()).setTrashed(true);
        } catch (cleanupError) {
          console.error("Could not clean up incomplete property spreadsheet: " + cleanupError);
        }
      }
      if (folder) {
        try {
          folder.setTrashed(true);
        } catch (cleanupError) {
          console.error("Could not clean up incomplete property folder: " + cleanupError);
        }
      }
      throw error;
    }
  }

  function listMyProperties(email) {
    var sheet = RentEase.Registry.getRegistrySpreadsheet()
      .getSheetByName(RentEase.Schema.REGISTRY_PROPERTIES);
    if (!sheet) throw apiError("REGISTRY_NOT_READY", "Registry Properties tab is missing.", 503);
    return readRows(sheet).filter(function (row) {
      return row.deleted !== true;
    }).map(function (row) {
      var mapping = mappingFromRow(row);
      var member = RentEase.Registry.getMember(mapping, email);
      return member ? Object.assign(readProperty(mapping), { role: member.role }) : null;
    }).filter(Boolean);
  }

  function updatePropertyUnderLock(mapping, actor, payload, action) {
    var sheet = propertySheet(mapping, "Properties");
    var propertyRow = findRow(sheet, "propertyId", mapping.propertyId);
    if (!propertyRow || propertyRow.deleted === true) {
      throw apiError("PROPERTY_NOT_FOUND", "Property was not found.", 404);
    }

    var updated;
    if (action === "archiveProperty") {
      updated = Object.assign({}, propertyRow, {
        archivedAtEpochMillis: propertyRow.archivedAtEpochMillis || Date.now()
      });
    } else if (action === "restoreProperty") {
      updated = Object.assign({}, propertyRow, { archivedAtEpochMillis: "" });
    } else {
      if (propertyRow.archivedAtEpochMillis) {
        throw apiError("PROPERTY_ARCHIVED", "Restore the property before editing it.", 409);
      }
      updated = Object.assign({}, propertyRow, normalizeProperty(payload));
    }

    updated.updatedAt = new Date().toISOString();
    updated.updatedBy = actor.email;
    writeRow(sheet, "propertyId", mapping.propertyId, updated, "Properties");
    return propertyRecord(updated);
  }

  function listMembers(mapping) {
    return readRows(propertySheet(mapping, "Members")).filter(function (row) {
      return row.deleted !== true;
    }).map(function (row) {
      return {
        id: String(row.id),
        email: RentEase.Registry.normalizeEmail(row.email),
        displayName: String(row.displayName || ""),
        role: String(row.role || "").toLowerCase(),
        createdAt: String(row.createdAt || "")
      };
    });
  }

  function setMemberRoleUnderLock(mapping, actor, targetEmail, nextRole) {
    var normalizedEmail = normalizeInviteEmail(targetEmail);
    var role = String(nextRole || "").toLowerCase();
    if (MEMBER_ROLES.indexOf(role) < 0) {
      throw apiError("INVALID_ROLE", "Owner is not assignable, and the requested role is invalid.", 400);
    }
    var sheet = propertySheet(mapping, "Members");
    var member = findRow(sheet, "email", normalizedEmail);
    if (!member || member.deleted === true) {
      throw apiError("MEMBER_NOT_FOUND", "Active property member was not found.", 404);
    }
    if (String(member.role).toLowerCase() === "owner" || normalizedEmail === actor.email) {
      throw apiError("MEMBER_ROLE_PROTECTED", "The owner role and your own membership cannot be changed.", 403);
    }
    requireGrantPermission(actor.role, role);
    var updated = Object.assign({}, member, {
      role: role,
      updatedAt: new Date().toISOString(),
      updatedBy: actor.email
    });
    writeRow(sheet, "email", normalizedEmail, updated, "Members");
    return memberRecord(updated);
  }

  function removeMemberUnderLock(mapping, actor, targetEmail) {
    var normalizedEmail = normalizeInviteEmail(targetEmail);
    var sheet = propertySheet(mapping, "Members");
    var member = findRow(sheet, "email", normalizedEmail);
    if (!member || member.deleted === true) {
      throw apiError("MEMBER_NOT_FOUND", "Active property member was not found.", 404);
    }
    if (String(member.role).toLowerCase() === "owner" || normalizedEmail === actor.email) {
      throw apiError("MEMBER_ROLE_PROTECTED", "The owner role and your own membership cannot be removed.", 403);
    }
    requireGrantPermission(actor.role, String(member.role).toLowerCase());
    var updated = Object.assign({}, member, {
      deleted: true,
      updatedAt: new Date().toISOString(),
      updatedBy: actor.email
    });
    writeRow(sheet, "email", normalizedEmail, updated, "Members");
    return { email: normalizedEmail, removed: true };
  }

  function createInviteUnderLock(mapping, actor, payload) {
    var email = normalizeInviteEmail(payload.email);
    var role = String(payload.role || "").toLowerCase();
    if (MEMBER_ROLES.indexOf(role) < 0) {
      throw apiError("INVALID_ROLE", "The requested invitation role is invalid.", 400);
    }
    requireGrantPermission(actor.role, role);
    if (RentEase.Registry.getMember(mapping, email)) {
      throw apiError("MEMBER_EXISTS", "This email already has property access.", 409);
    }

    var code = Utilities.getUuid();
    var sheet = propertySheet(mapping, "Invites");
    var now = new Date();
    var invite = {
      id: Utilities.getUuid(),
      createdAt: now.toISOString(),
      updatedAt: now.toISOString(),
      updatedBy: actor.email,
      deleted: false,
      codeHash: hashInviteCode(code),
      role: role,
      expiresAt: new Date(now.getTime() + INVITE_LIFETIME_DAYS * 24 * 60 * 60 * 1000).toISOString(),
      status: "ACTIVE",
      email: email
    };
    appendRow(sheet, "Invites", invite);
    try {
      MailApp.sendEmail({
        to: email,
        subject: "Invitation to join " + propertyName(mapping),
        body: invitationBody(mapping, invite, code)
      });
    } catch (error) {
      invite.status = "REVOKED";
      invite.updatedAt = new Date().toISOString();
      writeRow(sheet, "id", invite.id, invite, "Invites");
      throw apiError("EMAIL_DELIVERY_FAILED", "Invitation email could not be sent.", 502);
    }
    return inviteRecord(invite);
  }

  function listInvites(mapping) {
    var now = Date.now();
    return readRows(propertySheet(mapping, "Invites")).filter(function (row) {
      return row.deleted !== true;
    }).map(function (row) {
      var record = inviteRecord(row);
      if (record.status === "ACTIVE" && Date.parse(record.expiresAt) <= now) {
        record.status = "EXPIRED";
      }
      return record;
    });
  }

  function revokeInviteUnderLock(mapping, actor, inviteId) {
    var sheet = propertySheet(mapping, "Invites");
    var invite = findRow(sheet, "id", String(inviteId || ""));
    if (!invite || invite.deleted === true) {
      throw apiError("INVITE_NOT_FOUND", "Invitation was not found.", 404);
    }
    if (String(invite.status).toUpperCase() !== "ACTIVE") {
      throw apiError("INVITE_NOT_ACTIVE", "Only active invitations can be revoked.", 409);
    }
    var updated = Object.assign({}, invite, {
      status: "REVOKED",
      updatedAt: new Date().toISOString(),
      updatedBy: actor.email
    });
    writeRow(sheet, "id", invite.id, updated, "Invites");
    return inviteRecord(updated);
  }

  function acceptInviteUnderLock(mapping, actor, request, payload) {
    var invite = RentEase.Registry.getActiveInvite(
      mapping,
      payload.inviteCode,
      actor.email,
      ["admin", "viewer"]
    );
    var members = propertySheet(mapping, "Members");
    var existingMember = findRow(members, "email", actor.email);
    if (existingMember && existingMember.deleted !== true) {
      throw apiError("MEMBER_EXISTS", "This account already has property access.", 409);
    }
    var consent = RentEase.Registry.recordConsentUnderLock(
      actor.email,
      actor.displayName,
      String(payload.privacyNoticeVersion || "")
    );
    appendMember(members.getParent(), actor.email, actor.displayName, invite.role, actor.email);
    updateInviteStatus(mapping, invite.id, "ACCEPTED", actor.email);
    return {
      propertyId: mapping.propertyId,
      role: invite.role,
      consent: consent
    };
  }

  function acceptTenantInviteUnderLock(mapping, actor, invite, request) {
    updateInviteStatus(mapping, invite.id, "ACCEPTED", actor.email);
  }

  function hasPendingMemberInvite(email) {
    var registrySheet = RentEase.Registry.getRegistrySpreadsheet()
      .getSheetByName(RentEase.Schema.REGISTRY_PROPERTIES);
    if (!registrySheet) return false;
    var normalizedEmail = RentEase.Registry.normalizeEmail(email);
    return readRows(registrySheet).filter(function (row) {
      return row.deleted !== true;
    }).some(function (row) {
      var mapping = mappingFromRow(row);
      var inviteSheet = propertySheet(mapping, "Invites");
      return readRows(inviteSheet).some(function (invite) {
        return invite.deleted !== true &&
          RentEase.Registry.normalizeEmail(invite.email) === normalizedEmail &&
          ["admin", "viewer"].indexOf(String(invite.role).toLowerCase()) >= 0 &&
          String(invite.status).toUpperCase() === "ACTIVE" &&
          Date.parse(String(invite.expiresAt)) > Date.now();
      });
    });
  }

  function requireGrantPermission(actorRole, targetRole) {
    var allowed = actorRole === "owner"
      ? ["admin", "viewer", "tenant"]
      : actorRole === "admin"
        ? ["viewer", "tenant"]
        : [];
    if (allowed.indexOf(targetRole) < 0) {
      throw apiError("FORBIDDEN", "Your role cannot grant the requested access.", 403);
    }
  }

  function normalizeProperty(payload) {
    var name = String(payload.name || "").trim();
    var currencyCode = String(payload.currencyCode || "").trim().toUpperCase();
    var timeZoneId = String(payload.timeZoneId || "").trim();
    if (!name || name.length > 120) {
      throw apiError("PROPERTY_NAME_INVALID", "Property name must be between 1 and 120 characters.", 400);
    }
    if (!/^[A-Z]{3}$/.test(currencyCode)) {
      throw apiError("CURRENCY_INVALID", "A three-letter ISO currency code is required.", 400);
    }
    try {
      new Intl.NumberFormat("en", { style: "currency", currency: currencyCode });
      new Intl.DateTimeFormat("en", { timeZone: timeZoneId });
    } catch (error) {
      throw apiError("PROPERTY_SETTINGS_INVALID", "Currency or IANA time zone is invalid.", 400);
    }
    return {
      name: name,
      currencyCode: currencyCode,
      timeZoneId: timeZoneId,
      street: optionalText(payload.street, "street"),
      city: optionalText(payload.city, "city"),
      region: optionalText(payload.region, "region"),
      postalCode: optionalText(payload.postalCode, "postal code")
    };
  }

  function optionalText(value, label) {
    var text = String(value || "").trim();
    if (text.length > 200) {
      throw apiError("PROPERTY_ADDRESS_INVALID", "Property " + label + " is too long.", 400);
    }
    return text;
  }

  function normalizeInviteEmail(value) {
    var email = RentEase.Registry.normalizeEmail(value);
    if (email.length > 254 || !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email)) {
      throw apiError("EMAIL_INVALID", "A valid email address is required.", 400);
    }
    return email;
  }

  function appendProperty(mapping, actor, draft) {
    var sheet = SpreadsheetApp.openById(mapping.spreadsheetId).getSheetByName("Properties");
    var now = new Date().toISOString();
    appendRow(sheet, "Properties", {
      id: mapping.propertyId,
      createdAt: now,
      updatedAt: now,
      updatedBy: actor.email,
      deleted: false,
      propertyId: mapping.propertyId,
      name: draft.name,
      currencyCode: draft.currencyCode,
      timeZoneId: draft.timeZoneId,
      street: draft.street,
      city: draft.city,
      region: draft.region,
      postalCode: draft.postalCode,
      archivedAtEpochMillis: ""
    });
  }

  function appendMember(spreadsheet, email, displayName, role, actorEmail) {
    var sheet = spreadsheet.getSheetByName("Members");
    var now = new Date().toISOString();
    appendRow(sheet, "Members", {
      id: Utilities.getUuid(),
      createdAt: now,
      updatedAt: now,
      updatedBy: actorEmail,
      deleted: false,
      email: email,
      displayName: displayName || "",
      role: role
    });
  }

  function appendRegistryMapping(mapping, actorEmail) {
    var sheet = RentEase.Registry.getRegistrySpreadsheet()
      .getSheetByName(RentEase.Schema.REGISTRY_PROPERTIES);
    if (!sheet) throw apiError("REGISTRY_NOT_READY", "Registry Properties tab is missing.", 503);
    appendRow(sheet, "Registry", {
      id: Utilities.getUuid(),
      propertyId: mapping.propertyId,
      spreadsheetId: mapping.spreadsheetId,
      driveFolderId: mapping.driveFolderId,
      ownerEmail: mapping.ownerEmail,
      createdAt: new Date().toISOString(),
      updatedAt: new Date().toISOString(),
      updatedBy: actorEmail,
      deleted: false
    });
    CacheService.getScriptCache().remove("registry:" + mapping.propertyId);
  }

  function findMapping(propertyId) {
    var sheet = RentEase.Registry.getRegistrySpreadsheet()
      .getSheetByName(RentEase.Schema.REGISTRY_PROPERTIES);
    if (!sheet) throw apiError("REGISTRY_NOT_READY", "Registry Properties tab is missing.", 503);
    var row = readRows(sheet).find(function (entry) {
      return String(entry.propertyId) === String(propertyId) && entry.deleted !== true;
    });
    return row ? mappingFromRow(row) : null;
  }

  function mappingFromRow(row) {
    return {
      propertyId: String(row.propertyId),
      spreadsheetId: String(row.spreadsheetId),
      driveFolderId: String(row.driveFolderId),
      ownerEmail: RentEase.Registry.normalizeEmail(row.ownerEmail)
    };
  }

  function readProperty(mapping) {
    var row = findRow(propertySheet(mapping, "Properties"), "propertyId", mapping.propertyId);
    if (!row || row.deleted === true) {
      throw apiError("PROPERTY_NOT_FOUND", "Property was not found.", 404);
    }
    return propertyRecord(row);
  }

  function propertyRecord(row) {
    return {
      id: String(row.propertyId),
      name: String(row.name || ""),
      street: String(row.street || ""),
      city: String(row.city || ""),
      region: String(row.region || ""),
      postalCode: String(row.postalCode || ""),
      currencyCode: String(row.currencyCode || ""),
      timeZoneId: String(row.timeZoneId || ""),
      archivedAtEpochMillis: row.archivedAtEpochMillis === "" ||
        row.archivedAtEpochMillis === null || row.archivedAtEpochMillis === undefined
        ? null
        : Number(row.archivedAtEpochMillis),
      createdAtEpochMillis: Date.parse(String(row.createdAt || "")) || 0,
      updatedAtEpochMillis: Date.parse(String(row.updatedAt || "")) || 0
    };
  }

  function memberRecord(row) {
    return {
      id: String(row.id),
      email: RentEase.Registry.normalizeEmail(row.email),
      displayName: String(row.displayName || ""),
      role: String(row.role || "").toLowerCase(),
      createdAt: String(row.createdAt || "")
    };
  }

  function inviteRecord(row) {
    return {
      id: String(row.id),
      email: RentEase.Registry.normalizeEmail(row.email),
      role: String(row.role || "").toLowerCase(),
      expiresAt: row.expiresAt instanceof Date
        ? row.expiresAt.toISOString()
        : String(row.expiresAt || ""),
      status: String(row.status || "").toUpperCase()
    };
  }

  function propertyName(mapping) {
    return readProperty(mapping).name;
  }

  function invitationBody(mapping, invite, code) {
    var onboarding = invite.role === "tenant"
      ? "Open RentEase, choose the tenant option, and enter the property ID and invitation code to request access."
      : "Open RentEase, choose the invited-member option, and enter the property ID and invitation code.";
    return [
      "You have been invited to join " + propertyName(mapping) + " on RentEase.",
      "",
      "Role: " + invite.role,
      "Property ID: " + mapping.propertyId,
      "Invitation code: " + code,
      "Expires: " + invite.expiresAt,
      "",
      onboarding,
      "This code is bound to " + invite.email + " and can be used once."
    ].join("\n");
  }

  function updateInviteStatus(mapping, inviteId, status, actorEmail) {
    var sheet = propertySheet(mapping, "Invites");
    var invite = findRow(sheet, "id", inviteId);
    if (!invite) throw apiError("INVITE_NOT_FOUND", "Invitation was not found.", 404);
    invite.status = status;
    invite.updatedAt = new Date().toISOString();
    invite.updatedBy = actorEmail;
    writeRow(sheet, "id", inviteId, invite, "Invites");
  }

  function hashInviteCode(code) {
    var digest = Utilities.computeDigest(
      Utilities.DigestAlgorithm.SHA_256,
      String(code),
      Utilities.Charset.UTF_8
    );
    return digest.map(function (byte) {
      var unsigned = (byte + 256) % 256;
      return ("0" + unsigned.toString(16)).slice(-2);
    }).join("");
  }

  function propertySheet(mapping, name) {
    var sheet = SpreadsheetApp.openById(mapping.spreadsheetId).getSheetByName(name);
    if (!sheet) throw apiError("PROPERTY_NOT_READY", "Property " + name + " tab is missing.", 503);
    return sheet;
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

  function findRow(sheet, header, value) {
    var normalized = header === "email" ? RentEase.Registry.normalizeEmail(value) : String(value);
    return readRows(sheet).find(function (row) {
      var candidate = header === "email"
        ? RentEase.Registry.normalizeEmail(row[header])
        : String(row[header]);
      return candidate === normalized;
    }) || null;
  }

  function appendRow(sheet, tabName, valuesByHeader) {
    var headers = tabName === "Registry"
      ? RentEase.Schema.REGISTRY_HEADERS
      : RentEase.Schema.headersFor(tabName);
    sheet.getRange(sheet.getLastRow() + 1, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return valuesByHeader[header]; })]);
  }

  function writeRow(sheet, key, value, updated, tabName) {
    var rowNumber = rowNumberFor(sheet, key, value);
    if (!rowNumber) throw apiError("RECORD_NOT_FOUND", "Record was not found.", 404);
    var headers = RentEase.Schema.headersFor(tabName);
    sheet.getRange(rowNumber, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return updated[header]; })]);
  }

  function rowNumberFor(sheet, key, value) {
    var lastRow = sheet.getLastRow();
    if (lastRow < 2) return 0;
    var values = sheet.getRange(1, 1, lastRow, sheet.getLastColumn()).getValues();
    var headers = values[0].map(String);
    var column = headers.indexOf(key);
    if (column < 0) throw apiError("PROPERTY_NOT_READY", "Sheet schema is invalid.", 503);
    var normalized = key === "email" ? RentEase.Registry.normalizeEmail(value) : String(value);
    for (var index = 1; index < values.length; index += 1) {
      var candidate = key === "email"
        ? RentEase.Registry.normalizeEmail(values[index][column])
        : String(values[index][column]);
      if (candidate === normalized) return index + 1;
    }
    return 0;
  }

  return {
    createPropertyUnderLock: createPropertyUnderLock,
    listMyProperties: listMyProperties,
    updatePropertyUnderLock: updatePropertyUnderLock,
    listMembers: listMembers,
    setMemberRoleUnderLock: setMemberRoleUnderLock,
    removeMemberUnderLock: removeMemberUnderLock,
    createInviteUnderLock: createInviteUnderLock,
    listInvites: listInvites,
    revokeInviteUnderLock: revokeInviteUnderLock,
    acceptInviteUnderLock: acceptInviteUnderLock,
    acceptTenantInviteUnderLock: acceptTenantInviteUnderLock,
    hasPendingMemberInvite: hasPendingMemberInvite
  };
})();
