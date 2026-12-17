var RentEase = RentEase || {};

RentEase.Api = (function () {
  var API_VERSION = 1;
  var NOT_IMPLEMENTED_ENDPOINTS = ["syncOutbox"];

  function handleRequest(rawRequest) {
    try {
      var request = typeof rawRequest === "string" ? JSON.parse(rawRequest) : rawRequest;
      if (!request || typeof request !== "object" || Array.isArray(request)) {
        throw apiError("INVALID_REQUEST", "Request body must be a JSON object.", 400);
      }
      var endpoint = String(request.endpoint || "");
      if (endpoint === "health") {
        return success({ service: "RentEase Apps Script API", apiVersion: API_VERSION });
      }
      if (!endpoint) throw apiError("ENDPOINT_REQUIRED", "An endpoint is required.", 400);

      var actor = RentEase.Auth.verifyIdToken(request.idToken);
      RentEase.Auth.enforceRateLimit(actor.email);
      var payload = request.payload && typeof request.payload === "object"
        ? request.payload
        : {};

      if (endpoint === "acceptConsent") {
        return acceptConsent(request, payload, actor);
      }
      if (endpoint === "requestAccess") {
        return requestAccess(request, payload, actor);
      }
      if (endpoint === "acceptInvite") {
        return acceptInvite(request, payload, actor);
      }
      if (endpoint === "createProperty") {
        return createProperty(request, payload, actor);
      }
      if (endpoint === "listMyProperties") {
        RentEase.Registry.requireCurrentConsent(actor.email);
        var roles = RentEase.Registry.getMemberRolesAcrossProperties(actor.email);
        if (roles.length && !roles.some(function (role) {
          return ["owner", "admin", "viewer"].indexOf(role) >= 0;
        })) {
          throw apiError("FORBIDDEN", "A manager or viewer membership is required.", 403);
        }
        return success({ properties: RentEase.Management.listMyProperties(actor.email) });
      }

      var propertyId = String(request.propertyId || "");
      if (!propertyId) {
        throw apiError("PROPERTY_REQUIRED", "A property ID is required.", 400);
      }
      var mapping = RentEase.Registry.getProperty(propertyId);
      var member = RentEase.Registry.getMember(mapping, actor.email);
      if (!member) throw apiError("FORBIDDEN", "Active property membership is required.", 403);
      var consent = RentEase.Registry.requireCurrentConsent(actor.email);
      RentEase.Auth.requirePropertyRole(endpoint, member.role);

      if (endpoint === "whoami") {
        return success({
          user: {
            id: actor.subject,
            email: actor.email,
            displayName: actor.displayName || member.displayName
          },
          property: { id: propertyId, role: member.role },
          consent: consent
        });
      }
      if (NOT_IMPLEMENTED_ENDPOINTS.indexOf(endpoint) >= 0) {
        throw apiError("ENDPOINT_NOT_IMPLEMENTED", "This endpoint is not available in this build stage.", 501);
      }
      if (endpoint === "listMembers") {
        return success({ members: RentEase.Management.listMembers(mapping) });
      }
      if (endpoint === "listTenantBillingRecords") {
        return success({ records: RentEase.TenantBilling.listRecords(mapping) });
      }
      if (endpoint === "listAccessRequests") {
        return success(RentEase.AccessRequests.listRecords(mapping, payload));
      }
      if (endpoint === "listNotifications") {
        return success(RentEase.Notifications.listForEmail(
          mapping,
          actor.email,
          payload.sinceEpochMillis
        ));
      }
      if (endpoint === "listPaymentRecords") {
        return success(RentEase.Payments.listRecords(mapping, payload, actor.email));
      }
      if (endpoint === "listMyProofs") {
        return success(RentEase.Payments.listMyProofs(mapping, actor, payload));
      }
      if (endpoint === "getTenantPaymentInfo") {
        return success(RentEase.Invoices.getTenantPaymentInfo(mapping));
      }
      if (endpoint === "listMyInvoices") {
        return success(RentEase.Invoices.listTenantRecords(mapping, actor.email));
      }
      if (endpoint === "getProofAsset") {
        return success(RentEase.Payments.getProofAsset(mapping, payload));
      }
      if (endpoint === "listInvoiceRecords") {
        return success(RentEase.Payments.addInvoicePaymentStatuses(
          mapping,
          RentEase.Invoices.listRecords(mapping, payload)
        ));
      }
      if (endpoint === "getInvoiceSettings") {
        return success({ settings: RentEase.Invoices.getSettings(mapping) });
      }
      if (endpoint === "getInvoiceAsset") {
        return success(RentEase.Invoices.getAsset(mapping, payload.assetId));
      }
      if (endpoint === "listInvites") {
        return success({ invites: RentEase.Management.listInvites(mapping) });
      }
      if (endpoint === "syncTenantBilling") {
        return syncTenantBilling(request, payload, actor, mapping);
      }
      if ([
        "saveInvoiceDraft",
        "saveInvoiceSettings",
        "saveTenantPaymentInfo",
        "saveInvoiceAsset",
        "issueInvoice",
        "voidInvoice"
      ].indexOf(endpoint) >= 0) {
        return mutateInvoice(request, payload, actor, mapping, endpoint);
      }
      if (["approveAccessRequest", "rejectAccessRequest", "markNotificationRead"].indexOf(endpoint) >= 0) {
        return mutateAccessAndNotifications(request, payload, actor, mapping, endpoint);
      }
      if ([
        "uploadProof",
        "approveProof",
        "rejectProof",
        "requestProofResubmission",
        "recordCashPayment",
        "voidPayment",
        "deleteProofFiles"
      ].indexOf(endpoint) >= 0) {
        return mutatePayment(request, payload, actor, mapping, endpoint);
      }
      if ([
        "updateProperty",
        "archiveProperty",
        "restoreProperty",
        "setMemberRole",
        "removeMember",
        "createInvite",
        "revokeInvite"
      ].indexOf(endpoint) >= 0) {
        return mutateProperty(request, payload, actor, mapping, endpoint);
      }
      throw apiError("ENDPOINT_NOT_FOUND", "Endpoint was not found.", 404);
    } catch (error) {
      if (!error || !error.apiError) {
        console.error("Unhandled API error: " + (error && error.stack ? error.stack : error));
      }
      var normalized = error && error.apiError
        ? error
        : apiError("INTERNAL", "The request could not be completed.", 500);
      return failure(normalized);
    }
  }

  function acceptConsent(request, payload, actor) {
    var roles = RentEase.Registry.getMemberRolesAcrossProperties(actor.email);
    var hasLandlordRole = roles.some(function (role) {
      return role === "owner" || role === "admin" || role === "viewer";
    });
    if (!hasLandlordRole && roles.length > 0 && roles.indexOf("tenant") >= 0) {
      throw apiError("FORBIDDEN", "Tenant consent is recorded through requestAccess.", 403);
    }
    if (!hasLandlordRole && roles.length > 0 &&
        !RentEase.Management.hasPendingMemberInvite(actor.email)) {
      throw apiError("FORBIDDEN", "An active owner, manager or viewer membership is required.", 403);
    }
    requireClientRequestId(request);
    var fingerprint = requestFingerprint("acceptConsent", "", payload);
    var registry = RentEase.Registry.getRegistrySpreadsheet();
    var result = RentEase.Idempotency.run(
      registry,
      "acceptConsent",
      actor.email,
      request.clientRequestId,
      function () {
        var consent = RentEase.Registry.recordConsentUnderLock(
          actor.email,
          actor.displayName,
          String(payload.privacyNoticeVersion || "")
        );
        return {
          user: { id: actor.subject, email: actor.email },
          consent: consent
        };
      },
      fingerprint
    );
    return success(result);
  }

  function createProperty(request, payload, actor) {
    RentEase.Registry.requireCurrentConsent(actor.email);
    var roles = RentEase.Registry.getMemberRolesAcrossProperties(actor.email);
    if (roles.length && !roles.some(function (role) {
      return ["owner", "admin", "viewer"].indexOf(role) >= 0;
    })) {
      throw apiError("FORBIDDEN", "Tenant accounts cannot create properties.", 403);
    }
    requireClientRequestId(request);
    var propertyId = String(request.propertyId || payload.propertyId || "");
    if (!propertyId) throw apiError("PROPERTY_REQUIRED", "A property ID is required.", 400);
    var registry = RentEase.Registry.getRegistrySpreadsheet();
    var result = RentEase.Idempotency.run(
      registry,
      "createProperty",
      actor.email,
      request.clientRequestId,
      function () {
        return RentEase.Management.createPropertyUnderLock(propertyId, actor, payload);
      },
      requestFingerprint("createProperty", propertyId, payload)
    );
    return success(result);
  }

  function acceptInvite(request, payload, actor) {
    requireClientRequestId(request);
    var propertyId = String(request.propertyId || "");
    if (!propertyId) throw apiError("PROPERTY_REQUIRED", "A property ID is required.", 400);
    if (!String(payload.inviteCode || "").trim()) {
      throw apiError("INVITE_REQUIRED", "An invitation code is required.", 400);
    }
    if (!String(payload.privacyNoticeVersion || "").trim()) {
      throw apiError("CONSENT_REQUIRED", "Accept the current privacy notice to continue.", 428);
    }
    var mapping = RentEase.Registry.getProperty(propertyId);
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var result = RentEase.Idempotency.run(
      spreadsheet,
      "acceptInvite",
      actor.email,
      request.clientRequestId,
      function () {
        return RentEase.Management.acceptInviteUnderLock(mapping, actor, request, payload);
      },
      requestFingerprint("acceptInvite", propertyId, payload)
    );
    return success(result);
  }

  function requestAccess(request, payload, actor) {
    var propertyId = String(request.propertyId || "");
    if (!propertyId) throw apiError("PROPERTY_REQUIRED", "A property ID is required.", 400);
    var mapping = RentEase.Registry.getProperty(propertyId);
    if (String(payload.operation || "").toLowerCase() === "status") {
      RentEase.Registry.requireCurrentConsent(actor.email);
      return success(RentEase.AccessRequests.getRequestStatus(
        mapping,
        actor.email,
        payload.requestId
      ));
    }
    requireClientRequestId(request);
    requireAccessRequestFields(payload);
    var existingMember = RentEase.Registry.getMember(mapping, actor.email);
    if (existingMember && existingMember.role !== "tenant") {
      throw apiError("FORBIDDEN", "Only an invited tenant can request property access.", 403);
    }
    if (existingMember && existingMember.role === "tenant") {
      throw apiError("ACCESS_ALREADY_GRANTED", "Tenant access has already been approved.", 409);
    }
    RentEase.Auth.requirePropertyRole("requestAccess", "tenant");
    var fingerprint = requestFingerprint("requestAccess", propertyId, payload);
    var propertySpreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var result = RentEase.Idempotency.run(
      propertySpreadsheet,
      "requestAccess",
      actor.email,
      request.clientRequestId,
      function () {
        return RentEase.Registry.createAccessRequestUnderLock(
          mapping,
          payload,
          actor,
          request.clientRequestId
        );
      },
      fingerprint
    );
    return success(result);
  }

  function mutateAccessAndNotifications(request, payload, actor, mapping, endpoint) {
    requireClientRequestId(request);
    var fingerprint = requestFingerprint(endpoint, mapping.propertyId, payload);
    var result = RentEase.Idempotency.run(
      SpreadsheetApp.openById(mapping.spreadsheetId),
      endpoint,
      actor.email,
      request.clientRequestId,
      function () {
        if (endpoint === "approveAccessRequest") {
          return RentEase.AccessRequests.approve(mapping, actor, payload, request.clientRequestId);
        }
        if (endpoint === "rejectAccessRequest") {
          return RentEase.AccessRequests.reject(mapping, actor, payload, request.clientRequestId);
        }
        if (endpoint === "markNotificationRead") {
          return RentEase.Notifications.markRead(mapping, actor.email, payload.notificationId);
        }
        throw apiError("ENDPOINT_NOT_FOUND", "Endpoint was not found.", 404);
      },
      fingerprint
    );
    return success(result);
  }

  function mutatePayment(request, payload, actor, mapping, endpoint) {
    requireClientRequestId(request);
    var fingerprint = requestFingerprint(endpoint, mapping.propertyId, payload);
    var result = RentEase.Idempotency.run(
      SpreadsheetApp.openById(mapping.spreadsheetId),
      endpoint,
      actor.email,
      request.clientRequestId,
      function () {
        if (endpoint === "uploadProof") {
          return RentEase.Payments.uploadProof(mapping, actor, payload, request.clientRequestId);
        }
        if (endpoint === "approveProof") {
          return RentEase.Payments.approveProof(mapping, actor, payload);
        }
        if (endpoint === "rejectProof") {
          return RentEase.Payments.rejectProof(mapping, actor, payload, "REJECTED");
        }
        if (endpoint === "requestProofResubmission") {
          return RentEase.Payments.rejectProof(mapping, actor, payload, "RESUBMISSION_REQUESTED");
        }
        if (endpoint === "recordCashPayment") {
          return RentEase.Payments.recordCashPayment(mapping, actor, payload, request.clientRequestId);
        }
        if (endpoint === "voidPayment") {
          return RentEase.Payments.voidPayment(mapping, actor, payload);
        }
        if (endpoint === "deleteProofFiles") {
          return RentEase.Payments.deleteProofFiles(mapping, actor, payload);
        }
        throw apiError("ENDPOINT_NOT_FOUND", "Endpoint was not found.", 404);
      },
      fingerprint
    );
    return success(result);
  }

  function mutateProperty(request, payload, actor, mapping, endpoint) {
    requireClientRequestId(request);
    var member = RentEase.Registry.getMember(mapping, actor.email);
    if (!member) throw apiError("FORBIDDEN", "Active property membership is required.", 403);
    var authorizedActor = Object.assign({}, actor, { role: member.role });
    var fingerprint = requestFingerprint(endpoint, mapping.propertyId, payload);
    var result = RentEase.Idempotency.run(
      SpreadsheetApp.openById(mapping.spreadsheetId),
      endpoint,
      actor.email,
      request.clientRequestId,
      function () {
        if (endpoint === "updateProperty" ||
            endpoint === "archiveProperty" ||
            endpoint === "restoreProperty") {
          return RentEase.Management.updatePropertyUnderLock(mapping, authorizedActor, payload, endpoint);
        }

        if (endpoint === "setMemberRole") {
          return RentEase.Management.setMemberRoleUnderLock(
            mapping,
            authorizedActor,
            payload.targetEmail,
            payload.role
          );
        }
        if (endpoint === "removeMember") {
          return RentEase.Management.removeMemberUnderLock(mapping, authorizedActor, payload.targetEmail);
        }
        if (endpoint === "createInvite") {
          return RentEase.Management.createInviteUnderLock(mapping, authorizedActor, payload);
        }
        if (endpoint === "revokeInvite") {
          return RentEase.Management.revokeInviteUnderLock(mapping, authorizedActor, payload.inviteId);
        }
        throw apiError("ENDPOINT_NOT_FOUND", "Endpoint was not found.", 404);
      },
      fingerprint
    );
    return success(result);
  }

  function syncTenantBilling(request, payload, actor, mapping) {
    requireClientRequestId(request);
    var fingerprint = requestFingerprint("syncTenantBilling", mapping.propertyId, payload);
    var result = RentEase.Idempotency.run(
      SpreadsheetApp.openById(mapping.spreadsheetId),
      "syncTenantBilling",
      actor.email,
      request.clientRequestId,
      function () {
        return RentEase.TenantBilling.syncRecord(mapping, actor, payload);
      },
      fingerprint
    );
    return success(result);
  }

  function mutateInvoice(request, payload, actor, mapping, endpoint) {
    requireClientRequestId(request);
    var fingerprint = requestFingerprint(endpoint, mapping.propertyId, payload);
    var result = RentEase.Idempotency.run(
      SpreadsheetApp.openById(mapping.spreadsheetId),
      endpoint,
      actor.email,
      request.clientRequestId,
      function () {
        if (endpoint === "saveInvoiceDraft") {
          return RentEase.Invoices.saveDraft(mapping, actor, payload);
        }
        if (endpoint === "saveInvoiceSettings") {
          return RentEase.Invoices.saveSettings(mapping, actor, payload.settings);
        }
        if (endpoint === "saveTenantPaymentInfo") {
          return RentEase.Invoices.saveTenantPaymentInfo(mapping, actor, payload);
        }
        if (endpoint === "saveInvoiceAsset") {
          return RentEase.Invoices.saveAsset(mapping, actor, payload);
        }
        if (endpoint === "issueInvoice") {
          return RentEase.Invoices.issue(mapping, actor, payload.invoiceId);
        }
        if (endpoint === "voidInvoice") {
          return RentEase.Invoices.voidInvoice(
            mapping,
            actor,
            payload.invoiceId,
            payload.reason,
            payload.replacementInvoiceId
          );
        }
        throw apiError("ENDPOINT_NOT_FOUND", "Endpoint was not found.", 404);
      },
      fingerprint
    );
    return success(result);
  }

  function requireClientRequestId(request) {
    if (typeof request.clientRequestId !== "string" || !request.clientRequestId.trim()) {
      throw apiError("CLIENT_REQUEST_ID_REQUIRED", "Mutating requests require clientRequestId.", 400);
    }
  }

  function requireAccessRequestFields(payload) {
    if (!String(payload.inviteCode || "").trim()) {
      throw apiError("INVITE_REQUIRED", "An invitation code is required.", 400);
    }
    if (!String(payload.name || "").trim()) {
      throw apiError("NAME_REQUIRED", "Your name is required.", 400);
    }
    if (!String(payload.unitRequested || "").trim()) {
      throw apiError("UNIT_REQUIRED", "The requested unit is required.", 400);
    }
    if (!String(payload.privacyNoticeVersion || "").trim()) {
      throw apiError("CONSENT_REQUIRED", "Accept the current privacy notice to request access.", 428);
    }
  }

  function requestFingerprint(endpoint, propertyId, payload) {
    var canonical = JSON.stringify({
      endpoint: endpoint,
      propertyId: propertyId,
      payload: sortObject(payload)
    });
    var digest = Utilities.computeDigest(
      Utilities.DigestAlgorithm.SHA_256,
      canonical,
      Utilities.Charset.UTF_8
    );
    return digest.map(function (byte) {
      var unsigned = (byte + 256) % 256;
      return ("0" + unsigned.toString(16)).slice(-2);
    }).join("");
  }

  function sortObject(value) {
    if (Array.isArray(value)) return value.map(sortObject);
    if (!value || typeof value !== "object") return value;
    var sorted = {};
    Object.keys(value).sort().forEach(function (key) {
      sorted[key] = sortObject(value[key]);
    });
    return sorted;
  }

  function doPost(event) {
    var body = event && event.postData && event.postData.contents;
    var response = handleRequest(body || "");
    return ContentService.createTextOutput(JSON.stringify(response))
      .setMimeType(ContentService.MimeType.JSON);
  }

  function doGet(event) {
    var endpoint = event && event.parameter && event.parameter.endpoint;
    var response = endpoint === "health"
      ? success({ service: "RentEase Apps Script API", apiVersion: API_VERSION })
      : failure(apiError("METHOD_NOT_ALLOWED", "Use POST for API requests.", 405));
    return ContentService.createTextOutput(JSON.stringify(response))
      .setMimeType(ContentService.MimeType.JSON);
  }

  function success(data) {
    return { ok: true, data: data };
  }

  function failure(error) {
    return {
      ok: false,
      error: {
        code: error.code || "INTERNAL",
        message: error.message || "The request could not be completed.",
        status: error.status || 500
      }
    };
  }

  return {
    handleRequest: handleRequest,
    doPost: doPost,
    doGet: doGet
  };
})();

function doPost(event) {
  return RentEase.Api.doPost(event);
}

function doGet(event) {
  return RentEase.Api.doGet(event);
}

function apiError(code, message, status) {
  var error = new Error(message);
  error.apiError = true;
  error.code = code;
  error.status = status;
  return error;
}
