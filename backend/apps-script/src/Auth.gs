var RentEase = RentEase || {};

RentEase.Auth = (function () {
  var TOKEN_INFO_URL = "https://oauth2.googleapis.com/tokeninfo";
  var TOKENINFO_TIMEOUT_MS = 10000;
  var RATE_LIMIT_PER_MINUTE = 60;
  var TENANT_ENDPOINTS = [
    "requestAccess",
    "uploadProof",
    "listMyProofs",
    "getTenantPaymentInfo",
    "listMyInvoices"
  ];
  var ENDPOINT_ROLES = {
    whoami: ["owner", "admin", "viewer"],
    listMyProperties: ["owner", "admin", "viewer"],
    updateProperty: ["owner", "admin"],
    archiveProperty: ["owner", "admin"],
    restoreProperty: ["owner", "admin"],
    listMembers: ["owner", "admin", "viewer"],
    listTenantBillingRecords: ["owner", "admin", "viewer"],
    listAccessRequests: ["owner", "admin", "viewer"],
    approveAccessRequest: ["owner", "admin"],
    rejectAccessRequest: ["owner", "admin"],
    listPaymentRecords: ["owner", "admin", "viewer"],
    listNotifications: ["owner", "admin", "viewer"],
    markNotificationRead: ["owner", "admin", "viewer"],
    getProofAsset: ["owner", "admin"],
    getTenantPaymentInfo: ["owner", "admin", "viewer", "tenant"],
    listMyInvoices: ["tenant"],
    deleteProofFiles: ["owner", "admin"],
    approveProof: ["owner", "admin"],
    rejectProof: ["owner", "admin"],
    requestProofResubmission: ["owner", "admin"],
    recordCashPayment: ["owner", "admin"],
    voidPayment: ["owner", "admin"],
    setMemberRole: ["owner", "admin"],
    removeMember: ["owner", "admin"],
    listInvites: ["owner", "admin"],
    createInvite: ["owner", "admin"],
    revokeInvite: ["owner", "admin"],
    syncTenantBilling: ["owner", "admin"],
    listInvoiceRecords: ["owner", "admin", "viewer"],
    getInvoiceSettings: ["owner", "admin", "viewer"],
    getInvoiceAsset: ["owner", "admin", "viewer"],
    saveInvoiceDraft: ["owner", "admin"],
    saveInvoiceSettings: ["owner", "admin"],
    saveInvoiceAsset: ["owner", "admin"],
    issueInvoice: ["owner", "admin"],
    voidInvoice: ["owner", "admin"],
    saveTenantPaymentInfo: ["owner", "admin"],
    requestAccess: ["tenant"],
    uploadProof: ["tenant"],
    listMyProofs: ["tenant"],
    syncOutbox: ["owner", "admin"]
  };

  function verifyIdToken(idToken) {
    if (typeof idToken !== "string" || idToken.length < 20 || idToken.length > 10000) {
      throw apiError("UNAUTHENTICATED", "A valid Google ID token is required.", 401);
    }

    var response;
    try {
      response = UrlFetchApp.fetch(TOKEN_INFO_URL + "?id_token=" + encodeURIComponent(idToken), {
        method: "get",
        muteHttpExceptions: true,
        followRedirects: true
      });
    } catch (error) {
      throw apiError("AUTH_PROVIDER_UNAVAILABLE", "Identity verification is temporarily unavailable.", 503);
    }
    if (response.getResponseCode() !== 200) {
      throw apiError("UNAUTHENTICATED", "Google ID token could not be verified.", 401);
    }

    var claims;
    try {
      claims = JSON.parse(response.getContentText());
    } catch (error) {
      throw apiError("UNAUTHENTICATED", "Google returned invalid token claims.", 401);
    }
    var expectedAudience = PropertiesService.getScriptProperties().getProperty("GOOGLE_OAUTH_CLIENT_ID");
    var expiresAt = Number(claims.exp);
    var verifiedEmail = claims.email_verified === true || claims.email_verified === "true";
    if (!expectedAudience ||
        claims.aud !== expectedAudience ||
        ["accounts.google.com", "https://accounts.google.com"].indexOf(claims.iss) < 0 ||
        !Number.isFinite(expiresAt) ||
        expiresAt <= Math.floor(Date.now() / 1000) ||
        !verifiedEmail ||
        !claims.email ||
        !claims.sub) {
      throw apiError("UNAUTHENTICATED", "Google ID token claims are invalid or expired.", 401);
    }
    return {
      subject: String(claims.sub),
      email: RentEase.Registry.normalizeEmail(claims.email),
      displayName: String(claims.name || "")
    };
  }

  function requirePropertyRole(endpoint, role) {
    var normalizedRole = String(role || "").toLowerCase();
    var allowedRoles = ENDPOINT_ROLES[endpoint];
    if (!allowedRoles || allowedRoles.indexOf(normalizedRole) < 0) {
      throw apiError("FORBIDDEN", "This role cannot use the requested endpoint.", 403);
    }
    if (normalizedRole === "tenant" && TENANT_ENDPOINTS.indexOf(endpoint) < 0) {
      throw apiError("FORBIDDEN", "Tenant access is limited to proof and access-request endpoints.", 403);
    }
  }

  function enforceRateLimit(email) {
    var minute = Math.floor(Date.now() / 60000);
    var digest = Utilities.computeDigest(
      Utilities.DigestAlgorithm.SHA_256,
      String(email).toLowerCase(),
      Utilities.Charset.UTF_8
    );
    var key = "rate:" + Utilities.base64EncodeWebSafe(digest) + ":" + minute;
    var lock = LockService.getScriptLock();
    lock.waitLock(5000);
    try {
      var cache = CacheService.getScriptCache();
      var count = Number(cache.get(key) || "0");
      if (count >= RATE_LIMIT_PER_MINUTE) {
        throw apiError("RATE_LIMITED", "Too many requests. Try again shortly.", 429);
      }
      cache.put(key, String(count + 1), 65);
    } finally {
      lock.releaseLock();
    }
  }

  return {
    verifyIdToken: verifyIdToken,
    requirePropertyRole: requirePropertyRole,
    enforceRateLimit: enforceRateLimit,
    tenantEndpoints: TENANT_ENDPOINTS.slice()
  };
})();
