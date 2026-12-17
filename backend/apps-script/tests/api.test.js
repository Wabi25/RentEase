const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const root = path.resolve(__dirname, "..");
const seed = JSON.parse(fs.readFileSync(path.join(__dirname, "fixtures", "dev-seed.json"), "utf8"));
const sheetStore = new Map();
const scriptProperties = new Map([
  ["REGISTRY_SPREADSHEET_ID", seed.registryId],
  ["GOOGLE_OAUTH_CLIENT_ID", "rentease-web-client-id"]
]);
const cacheStore = new Map();
const driveFiles = new Map();
const driveFolders = new Map();
const queuedLockedRequests = [];
const deferredRequestResults = [];
let tokenInfo = {};
let nextCreatedId = 0;
let failEmailDelivery = false;
let scriptLockDepth = 0;
let scriptLockAcquisitions = 0;
let maxScriptLockDepth = 0;
let pendingAccessRequestId = "";
let approvedAccessResult = null;
const sentEmails = [];

class FakeSheet {
  constructor(name, rows = []) {
    this.name = name;
    this.rows = rows.map((row) => row.slice());
  }

  getName() {
    return this.name;
  }

  getParent() {
    return this.parent;
  }

  getLastRow() {
    return this.rows.length;
  }

  getLastColumn() {
    return this.rows.reduce((max, row) => Math.max(max, row.length), 0);
  }

  getRange(row, column, rowCount, columnCount) {
    const sheet = this;
    return {
      getValues() {
        return Array.from({ length: rowCount }, (_, rowOffset) =>
          Array.from({ length: columnCount }, (_, columnOffset) =>
            sheet.rows[row - 1 + rowOffset]?.[column - 1 + columnOffset] ?? ""
          )
        );
      },
      setValues(values) {
        if (sheet.failNextWrite) {
          sheet.failNextWrite = false;
          throw new Error("Injected spreadsheet write failure");
        }
        if (sheet.beforeNextWrite) {
          const beforeNextWrite = sheet.beforeNextWrite;
          sheet.beforeNextWrite = null;
          beforeNextWrite();
        }
        values.forEach((valueRow, rowOffset) => {
          const index = row - 1 + rowOffset;
          while (sheet.rows.length <= index) sheet.rows.push([]);
          valueRow.forEach((value, columnOffset) => {
            sheet.rows[index][column - 1 + columnOffset] = value;
          });
        });
      }
    };
  }
}

function fakeFolder(id) {
  if (driveFolders.has(id)) return driveFolders.get(id);
  const folder = {
    getId: () => id,
    setTrashed() {},
    createFile(blob) {
      const fileId = `drive-file-${++nextCreatedId}`;
      const file = fakeFile(fileId, blob, id);
      driveFiles.set(fileId, file);
      return file;
    }
  };
  driveFolders.set(id, folder);
  return folder;
}

function fakeFile(id, blob, parentId) {
  return {
    getId: () => id,
    moveTo(folder) { this.parentId = folder.getId(); },
    setTrashed() {},
    getParents() {
      let available = Boolean(this.parentId || parentId);
      const currentParent = this.parentId || parentId;
      return {
        hasNext: () => available,
        next: () => {
          available = false;
          return { getId: () => currentParent };
        }
      };
    },
    getBlob: () => blob || {
      getBytes: () => [],
      getContentType: () => "application/octet-stream"
    }
  };
}

class FakeSpreadsheet {
  constructor(sheets, id = "") {
    this.sheets = sheets;
    this.id = id;
    this.sheets.forEach((sheet) => { sheet.parent = this; });
  }

  getSheetByName(name) {
    return this.sheets.get(name) || null;
  }

  insertSheet(name) {
    const sheet = new FakeSheet(name);
    sheet.parent = this;
    this.sheets.set(name, sheet);
    return sheet;
  }

  getSheets() {
    return Array.from(this.sheets.values());
  }

  deleteSheet(sheet) {
    this.sheets.delete(sheet.getName());
  }

  getId() {
    return this.id;
  }
}

function sheetFromRows(rows, name = "Sheet") {
  return new FakeSheet(name, rows);
}

const common = ["id", "createdAt", "updatedAt", "updatedBy", "deleted"];
const registry = new FakeSpreadsheet(new Map([
  ["Properties", sheetFromRows([
    ["id", "propertyId", "spreadsheetId", "driveFolderId", "ownerEmail", "createdAt", "updatedAt", "updatedBy", "deleted"],
    ["registry-property", seed.propertyId, seed.spreadsheetId, seed.driveFolderId, seed.ownerEmail, "2026-01-01", "2026-01-01", seed.ownerEmail, false]
  ])],
  ["Users", sheetFromRows([[
    "id", "createdAt", "updatedAt", "updatedBy", "deleted", "email", "displayName",
    "privacyNoticeVersion", "privacyAcceptedAt"
  ], [
    "tenant-user", "2026-01-01", "2026-01-01", "tenant@example.test", false,
    "tenant@example.test", "Dev Tenant", "1", "2026-01-01T00:00:00.000Z"
  ]])],
  ["ClientRequests", sheetFromRows([common.concat([
    "clientRequestId", "endpoint", "actorEmail", "requestHash", "responseJson"
  ])])]
]));
const memberHeaders = common.concat(["email", "displayName", "role"]);
const memberRows = [memberHeaders].concat(seed.members.map((member) => [
  member.id, "2026-01-01", "2026-01-01", seed.ownerEmail, false,
  member.email, member.displayName, member.role
]));
const property = new FakeSpreadsheet(new Map([
  ["Properties", sheetFromRows([
    common.concat(["propertyId", "name", "currencyCode", "timeZoneId", "street", "city", "region", "postalCode", "archivedAtEpochMillis"]),
    [
      "property-row", "2026-01-01", "2026-01-01", seed.ownerEmail, false, seed.propertyId,
      "Development Property", "PHP", "Asia/Manila", "", "", "", "", ""
    ]
  ], "Properties")],
  ["Members", sheetFromRows(memberRows)],
  ["Invites", sheetFromRows([common.concat([
    "codeHash", "role", "expiresAt", "status", "email", "reservedByRequestId"
  ]), [
    "invite-1", "2026-01-01", "2026-01-01", seed.ownerEmail, false,
    "01020304", "tenant", new Date(Date.now() + 60 * 60 * 1000), "ACTIVE", "applicant@example.test", ""
  ]], "Invites")],
  ["AccessRequests", sheetFromRows([common.concat([
    "email", "name", "phone", "unitRequested", "inviteId", "status", "clientRequestId",
    "privacyNoticeVersion", "privacyAcceptedAt", "unitId", "tenantId", "tenancyId",
    "reviewedBy", "reviewedAtEpochMillis", "rejectionReason", "reviewClientRequestId"
  ])])],
  ["ClientRequests", sheetFromRows([common.concat([
    "clientRequestId", "endpoint", "actorEmail", "requestHash", "responseJson"
  ])])]
]));
sheetStore.set(seed.registryId, registry);
sheetStore.set(seed.spreadsheetId, property);

const fakeContext = {
  console,
  Date,
  JSON,
  Math,
  Number,
  String,
  Array,
  Object,
  Error,
  Map,
  isFinite,
  encodeURIComponent,
  PropertiesService: {
    getScriptProperties: () => ({
      getProperty: (key) => scriptProperties.get(key) || null,
      setProperty: (key, value) => scriptProperties.set(key, value)
    })
  },
  SpreadsheetApp: {
    openById: (id) => {
      if (!sheetStore.has(id)) throw new Error(`Unknown test spreadsheet: ${id}`);
      return sheetStore.get(id);
    },
    create: () => {
      const id = `created-sheet-${++nextCreatedId}`;
      const spreadsheet = new FakeSpreadsheet(new Map([
        ["Sheet1", new FakeSheet("Sheet1")]
      ]), id);
      sheetStore.set(id, spreadsheet);
      return spreadsheet;
    }
  },
  DriveApp: {
    createFolder: () => {
      const id = `created-folder-${++nextCreatedId}`;
      return fakeFolder(id);
    },
    getFolderById: (id) => fakeFolder(id),
    getFileById: (id) => {
      return driveFiles.get(id) || fakeFile(id, null, null);
    }
  },
  MailApp: {
    getRemainingDailyQuota: () => 100,
    sendEmail: (message) => {
      if (failEmailDelivery) throw new Error("Mail service unavailable");
      sentEmails.push(message);
    }
  },
  CacheService: {
    getScriptCache: () => ({
      get: (key) => cacheStore.get(key) || null,
      put: (key, value) => cacheStore.set(key, value),
      remove: (key) => cacheStore.delete(key)
    })
  },
  LockService: {
    getScriptLock: () => ({
      waitLock: () => {
        if (scriptLockDepth !== 0) throw new Error("Script lock was re-entered.");
        scriptLockDepth++;
        scriptLockAcquisitions++;
        maxScriptLockDepth = Math.max(maxScriptLockDepth, scriptLockDepth);
      },
      releaseLock: () => {
        if (scriptLockDepth !== 1) throw new Error("Script lock was not held.");
        scriptLockDepth--;
        if (scriptLockDepth === 0) {
          while (queuedLockedRequests.length > 0) {
            deferredRequestResults.push(queuedLockedRequests.shift()());
          }
        }
      }
    })
  },
  Utilities: {
    DigestAlgorithm: { SHA_256: "SHA_256" },
    Charset: { UTF_8: "UTF-8" },
    computeDigest: (_algorithm, value) => {
      const text = String(value);
      if (text === "test-invite") return [1, 2, 3, 4];
      let hash = 2166136261;
      for (let index = 0; index < text.length; index += 1) {
        hash = Math.imul(hash ^ text.charCodeAt(index), 16777619) >>> 0;
      }
      return [hash >>> 24, (hash >>> 16) & 255, (hash >>> 8) & 255, hash & 255];
    },
    base64EncodeWebSafe: (bytes) => Buffer.from(bytes).toString("base64url"),
    base64Decode: (text) => Array.from(Buffer.from(text, "base64")),
    base64Encode: (bytes) => Buffer.from(bytes).toString("base64"),
    newBlob: (bytes, mimeType, name) => ({
      bytes: Array.from(bytes),
      name,
      getBytes() { return this.bytes; },
      getContentType: () => mimeType
    }),
    getUuid: (() => {
      let next = 0;
      return () => `test-uuid-${++next}`;
    })(),
    formatDate: (date, _timeZone, pattern) => {
      if (pattern !== "yyyy-MM-dd") throw new Error("Unsupported test date pattern");
      return date.toISOString().slice(0, 10);
    }
  },
  UrlFetchApp: {
    fetch: (url) => {
      assert.match(url, /^https:\/\/oauth2\.googleapis\.com\/tokeninfo\?id_token=/);
      return {
        getResponseCode: () => tokenInfo.status || 200,
        getContentText: () => JSON.stringify(tokenInfo.claims || {})
      };
    }
  },
  ContentService: {
    MimeType: { JSON: "application/json" },
    createTextOutput: (text) => ({
      text,
      setMimeType() { return this; }
    })
  }
};

const sourceFiles = fs.readdirSync(path.join(root, "src"))
  .filter((name) => name.endsWith(".gs"))
  .sort();
sourceFiles.forEach((name) => {
  const contents = fs.readFileSync(path.join(root, "src", name), "utf8");
  vm.runInNewContext(contents, fakeContext, { filename: name });
});
fakeContext.RentEase.Registry.initializePropertySpreadsheet(seed.spreadsheetId);

function claims(email, overrides = {}) {
  return {
    aud: "rentease-web-client-id",
    iss: "https://accounts.google.com",
    exp: String(Math.floor(Date.now() / 1000) + 3600),
    email,
    email_verified: "true",
    sub: `subject-${email}`,
    name: "Test User",
    ...overrides
  };
}

function request(
  endpoint,
  email,
  idToken = "valid-test-id-token-1234567890",
  payload = {},
  overrides = {}
) {
  const execute = () => {
    tokenInfo = { status: 200, claims: claims(email) };
    return fakeContext.RentEase.Api.handleRequest({
      endpoint,
      propertyId: seed.propertyId,
      idToken,
      clientRequestId: "client-request-1",
      payload,
      ...overrides
    });
  };
  if (scriptLockDepth !== 0) {
    queuedLockedRequests.push(execute);
    return null;
  }
  return execute();
}

function createInvoiceFixture(prefix, posted = true) {
  const propertyId = seed.propertyId;
  const unitId = `${prefix}-unit`;
  const tenantId = `${prefix}-tenant`;
  const tenancyId = `${prefix}-tenancy`;
  const chargeId = `${prefix}-charge`;
  const syncRecord = (collection, id, record, suffix) => request(
    "syncTenantBilling",
    "owner@example.test",
    undefined,
    { resourcePath: `properties/${propertyId}/${collection}/${id}`, record },
    { clientRequestId: `${prefix}-${suffix}` }
  );
  syncRecord("units", unitId, {
    id: unitId,
    propertyId,
    name: `${prefix} unit`,
    monthlyDefaultRentMinor: 125000,
    createdAtEpochMillis: 100,
    updatedAtEpochMillis: 100
  }, "unit");
  syncRecord("tenants", tenantId, {
    id: tenantId,
    propertyId,
    displayName: `${prefix} tenant`,
    email: null,
    phone: null,
    createdAtEpochMillis: 100,
    updatedAtEpochMillis: 100
  }, "tenant");
  syncRecord("tenancies", tenancyId, {
    id: tenancyId,
    propertyId,
    unitId,
    moveInDate: "2026-01-01",
    moveOutDate: null,
    createdAtEpochMillis: 100,
    updatedAtEpochMillis: 100
  }, "tenancy");
  syncRecord("tenancyTenantLinks", `${prefix}-link`, {
    id: `${prefix}-link`,
    tenancyId,
    tenantId,
    moveInDate: "2026-01-01",
    moveOutDate: null
  }, "link");
  const charge = {
    id: chargeId,
    propertyId,
    tenancyId,
    scheduleVersionId: null,
    occurrenceKey: `${prefix}-occurrence`,
    kind: "RENT",
    status: "DRAFT",
    description: `${prefix} rent`,
    amountMinor: 125000,
    dueDate: "2026-01-31",
    periodStartDate: "2026-01-01",
    periodEndDate: "2026-01-31",
    originalChargeId: null,
    correctionReason: null,
    createdAtEpochMillis: 100,
    postedAtEpochMillis: null
  };
  syncRecord("chargeEntries", chargeId, charge, "charge");
  syncRecord("chargeTenantAllocations", `${chargeId}_${tenantId}`, {
    id: `${chargeId}_${tenantId}`,
    propertyId,
    chargeId,
    tenantId,
    amountMinor: 125000
  }, "allocation");
  if (posted) {
    syncRecord("chargeEntries", chargeId, {
      ...charge,
      status: "POSTED",
      postedAtEpochMillis: 200
    }, "post");
  }
  return { propertyId, tenantId, tenancyId, chargeId };
}

function syncBillingRecord(collection, id, record, clientRequestId, email = "owner@example.test") {
  return request("syncTenantBilling", email, undefined, {
    resourcePath: `properties/${seed.propertyId}/${collection}/${id}`,
    record
  }, { clientRequestId });
}

function saveInvoiceDraft(fixture, invoiceId, clientRequestId) {
  return request("saveInvoiceDraft", "owner@example.test", undefined, {
    invoice: {
      id: invoiceId,
      propertyId: fixture.propertyId,
      tenancyId: fixture.tenancyId,
      tenantId: fixture.tenantId,
      status: "DRAFT",
      issueDate: "2026-01-01",
      dueDate: "2026-01-31",
      coveredStartDate: "2026-01-01",
      coveredEndDate: "2026-01-31",
      settings: {
        template: "CLASSIC",
        accentColor: "#1565C0",
        currencyDisplay: "CODE",
        paperSize: "A4"
      }
    },
    lines: [{
      chargeId: fixture.chargeId,
      tenantId: fixture.tenantId,
      amountMinor: 125000
    }]
  }, { clientRequestId });
}

function test(name, callback) {
  for (const key of cacheStore.keys()) {
    if (key.startsWith("rate:")) cacheStore.delete(key);
  }
  callback();
  process.stdout.write(`ok - ${name}\n`);
}

test("setupRegistry initializes the configured Registry spreadsheet", () => {
  assert.equal(fakeContext.setupRegistry(), "RentEase Registry tabs initialized.");
  assert.equal(
    scriptProperties.get("REGISTRY_SPREADSHEET_ID"),
    seed.registryId,
  );
  assert.ok(registry.getSheetByName("Properties"));
  assert.ok(registry.getSheetByName("Users"));
});

test("health is public and versioned", () => {
  const result = fakeContext.RentEase.Api.handleRequest({ endpoint: "health" });
  assert.equal(result.ok, true);
  assert.equal(result.data.apiVersion, 1);
});

test("valid Google token grants a member identity response", () => {
  tokenInfo = { status: 200, claims: claims("owner@example.test") };
  const consent = fakeContext.RentEase.Api.handleRequest({
    endpoint: "acceptConsent",
    idToken: "valid-test-id-token-1234567890",
    clientRequestId: "consent-1",
    payload: { privacyNoticeVersion: "1" }
  });
  tokenInfo = { status: 200, claims: claims("owner@example.test") };
  assert.equal(consent.ok, true, JSON.stringify(consent));
  const result = request("whoami", "owner@example.test");
  assert.equal(result.ok, true);
  assert.equal(result.data.property.role, "owner");
  assert.equal(result.data.user.email, "owner@example.test");
});

test("token audience, expiry, issuer and verified email are enforced", () => {
  const invalidCases = [
    claims("owner@example.test", { aud: "another-client" }),
    claims("owner@example.test", { exp: "1" }),
    claims("owner@example.test", { iss: "https://evil.example" }),
    claims("owner@example.test", { email_verified: "false" })
  ];
  invalidCases.forEach((invalid) => {
    tokenInfo = { status: 200, claims: invalid };
    const result = fakeContext.RentEase.Api.handleRequest({
      endpoint: "whoami", propertyId: seed.propertyId, idToken: "valid-test-id-token-1234567890"
    });
    assert.equal(result.ok, false);
    assert.equal(result.error.code, "UNAUTHENTICATED");
  });
});

test("tenant role can only pass the three explicitly allowed endpoint gates", () => {
  const access = request("requestAccess", "applicant@example.test", undefined, {
    inviteCode: "test-invite",
    name: "Dev Tenant",
    phone: "555-0101",
    unitRequested: "Unit 1",
    privacyNoticeVersion: "1"
  });
  assert.equal(access.ok, true, JSON.stringify(access));
  assert.equal(access.data.status, "Submitted");
  assert.equal(access.data.consent.version, "1");
  pendingAccessRequestId = access.data.requestId;
  const requestRows = property.getSheetByName("AccessRequests").getLastRow();
  const retry = request("requestAccess", "applicant@example.test", undefined, {
    inviteCode: "test-invite",
    name: "Dev Tenant",
    phone: "555-0101",
    unitRequested: "Unit 1",
    privacyNoticeVersion: "1"
  });
  assert.equal(retry.data.requestId, access.data.requestId);
  assert.equal(property.getSheetByName("AccessRequests").getLastRow(), requestRows);
  const status = request("requestAccess", "applicant@example.test", undefined, {
    operation: "status",
    requestId: access.data.requestId
  });
  assert.equal(status.data.status, "PENDING");
  assert.equal(status.data.propertyId, seed.propertyId);

  const consentAttempt = request("acceptConsent", "applicant@example.test", undefined, {
    privacyNoticeVersion: "1"
  });

  assert.equal(consentAttempt.ok, true);
  assert.equal(request("whoami", "applicant@example.test").error.code, "FORBIDDEN");
  ["uploadProof", "listMyProofs"].forEach((endpoint) => {
    const result = request(endpoint, "tenant@example.test", undefined, {}, {
      clientRequestId: `tenant-${endpoint}`
    });
    assert.equal(result.error.code, "TENANT_NOT_FOUND");
  });
  ["whoami", "syncOutbox", "listMyProperties", "readInvoices"].forEach((endpoint) => {
    const result = request(endpoint, "tenant@example.test");
    assert.equal(result.error.code, "FORBIDDEN");
  });
  const viewerConsent = request("acceptConsent", "viewer@example.test", undefined, {
    privacyNoticeVersion: "1"
  }, {
    clientRequestId: "viewer-invite-list-consent"
  });
  assert.equal(viewerConsent.ok, true);
  assert.equal(request("listInvites", "viewer@example.test").error.code, "FORBIDDEN");
  const createProperty = request("createProperty", "tenant@example.test", undefined, {
    name: "Tenant cannot create",
    currencyCode: "PHP",
    timeZoneId: "Asia/Manila"
  }, {
    propertyId: "tenant-created-property",
    clientRequestId: "tenant-create-property"
  });
  assert.equal(createProperty.error.code, "FORBIDDEN");
});

test("access approval creates the tenant only after first manager approval", () => {
  const adminConsent = request("acceptConsent", "admin@example.test", undefined, {
    privacyNoticeVersion: "1"
  }, { clientRequestId: "admin-consent-stage5" });
  assert.equal(adminConsent.ok, true, JSON.stringify(adminConsent));
  const unitId = "access-approval-unit";
  const unit = request("syncTenantBilling", "owner@example.test", undefined, {
    resourcePath: `properties/${seed.propertyId}/units/${unitId}`,
    record: {
      id: unitId,
      propertyId: seed.propertyId,
      name: "Unit A",
      monthlyDefaultRentMinor: 125000,
      createdAtEpochMillis: 1,
      updatedAtEpochMillis: 1
    }
  }, { clientRequestId: "access-approval-unit-create" });
  assert.equal(unit.ok, true, JSON.stringify(unit));
  assert.equal(fakeContext.RentEase.Registry.getMember(
    fakeContext.RentEase.Registry.getProperty(seed.propertyId),
    "applicant@example.test"
  ), null);

  const payload = {
    requestId: pendingAccessRequestId,
    unitId,
    moveInDate: "2026-01-01",
    moveOutDate: "",
    rentAmountMinor: 125000,
    cadence: "MONTHLY",
    firstDueDate: "2026-01-05",
    firstPeriodStartDate: "2026-01-01",
    firstPeriodEndDate: "2026-01-31",
    effectiveFromDate: "2026-01-01",
    graceDays: 3,
    lateFeeAmountMinor: 2500
  };
  const requestsSheet = property.getSheetByName("AccessRequests");
  requestsSheet.beforeNextWrite = () => {
    request("approveAccessRequest", "admin@example.test", undefined, payload, {
      clientRequestId: "access-approval-second"
    });
  };
  const approved = request("approveAccessRequest", "owner@example.test", undefined, payload, {
    clientRequestId: "access-approval-first"
  });
  approvedAccessResult = approved.data;
  const concurrentResult = deferredRequestResults.shift();
  assert.equal(approved.ok, true, JSON.stringify(approved));
  assert.equal(concurrentResult.ok, false);
  assert.equal(concurrentResult.error.code, "ACCESS_REQUEST_ALREADY_REVIEWED");
  assert.equal(approved.data.status, "APPROVED");
  assert.equal(
    fakeContext.RentEase.Registry.getMember(
      fakeContext.RentEase.Registry.getProperty(seed.propertyId),
      "applicant@example.test"
    ).role,
    "tenant"
  );
  const tenantStatus = request("requestAccess", "applicant@example.test", undefined, {
    operation: "status",
    requestId: pendingAccessRequestId
  });
  assert.equal(tenantStatus.ok, true, JSON.stringify(tenantStatus));
  assert.equal(tenantStatus.data.status, "APPROVED");
  const otherConsent = request("acceptConsent", "other@example.test", undefined, {
    privacyNoticeVersion: "1"
  }, {
    clientRequestId: "access-status-other-consent"
  });
  assert.equal(otherConsent.ok, true, JSON.stringify(otherConsent));
  const otherUserStatus = request("requestAccess", "other@example.test", undefined, {
    operation: "status",
    requestId: pendingAccessRequestId
  });
  assert.equal(otherUserStatus.ok, false);
  assert.equal(otherUserStatus.error.code, "ACCESS_REQUEST_NOT_FOUND");
  const inviteSheet = property.getSheetByName("Invites");
  const inviteHeaders = inviteSheet.getRange(1, 1, 1, inviteSheet.getLastColumn()).getValues()[0];
  const inviteValues = inviteSheet.getRange(2, 1, 1, inviteSheet.getLastColumn()).getValues()[0];
  assert.equal(inviteValues[inviteHeaders.indexOf("status")], "ACCEPTED");
  assert.equal(inviteValues[inviteHeaders.indexOf("reservedByRequestId")], "");
});

test("tenant proofs upload privately, preserve revisions, and create partial charge payments", () => {
  const tenantId = approvedAccessResult.tenantId;
  const tenancyId = approvedAccessResult.tenancyId;
  const chargeId = "stage5-rent-charge";
  const charge = {
    id: chargeId,
    propertyId: seed.propertyId,
    tenancyId,
    scheduleVersionId: `access-${pendingAccessRequestId}-schedule`,
    occurrenceKey: "stage5-rent-charge-occurrence",
    kind: "RENT",
    status: "DRAFT",
    description: "January rent",
    amountMinor: 1000,
    dueDate: "2020-01-31",
    periodStartDate: "2020-01-01",
    periodEndDate: "2020-01-31",
    originalChargeId: null,
    correctionReason: null,
    createdAtEpochMillis: 100,
    postedAtEpochMillis: null
  };
  assert.equal(syncBillingRecord("chargeEntries", chargeId, charge, "stage5-charge-draft").ok, true);
  assert.equal(syncBillingRecord(
    "chargeTenantAllocations",
    `${chargeId}_${tenantId}`,
    {
      id: `${chargeId}_${tenantId}`,
      propertyId: seed.propertyId,
      chargeId,
      tenantId,
      amountMinor: 1000
    },
    "stage5-charge-allocation"
  ).ok, true);
  assert.equal(syncBillingRecord("chargeEntries", chargeId, {
    ...charge,
    status: "POSTED",
    postedAtEpochMillis: 200
  }, "stage5-charge-post").ok, true);
  const oldestChargeId = "stage5-oldest-rent-charge";
  const oldestCharge = {
    ...charge,
    id: oldestChargeId,
    occurrenceKey: "stage5-oldest-rent-occurrence",
    description: "December rent",
    amountMinor: 300,
    dueDate: "2019-12-31",
    periodStartDate: "2019-12-01",
    periodEndDate: "2019-12-31"
  };
  assert.equal(syncBillingRecord(
    "chargeEntries",
    oldestChargeId,
    oldestCharge,
    "stage5-oldest-charge-draft"
  ).ok, true);
  assert.equal(syncBillingRecord(
    "chargeTenantAllocations",
    `${oldestChargeId}_${tenantId}`,
    {
      id: `${oldestChargeId}_${tenantId}`,
      propertyId: seed.propertyId,
      chargeId: oldestChargeId,
      tenantId,
      amountMinor: 300
    },
    "stage5-oldest-charge-allocation"
  ).ok, true);
  assert.equal(syncBillingRecord("chargeEntries", oldestChargeId, {
    ...oldestCharge,
    status: "POSTED",
    postedAtEpochMillis: 200
  }, "stage5-oldest-charge-post").ok, true);

  const dueSnapshot = request("listMyProofs", "applicant@example.test", undefined, {}, {
    clientRequestId: "stage5-proof-list-due"
  });
  assert.equal(dueSnapshot.ok, true, JSON.stringify(dueSnapshot));
  assert.equal(dueSnapshot.data.dueOptions.length, 2);
  assert.deepEqual(Object.keys(dueSnapshot.data.dueOptions[0]).sort(), [
    "chargeId", "dueDate", "label", "periodLabel"
  ]);
  assert.equal("amountMinor" in dueSnapshot.data.dueOptions[0], false);

  const pdfBase64 = Buffer.from("%PDF-1.4\nproof\n%%EOF").toString("base64");
  const proofPayload = {
    chargeIds: [chargeId, oldestChargeId],
    amountMinor: 700,
    paidAt: "2020-01-20",
    method: "BANK_TRANSFER",
    reference: "TX-STAGE5-001",
    note: "January rent transfer",
    files: [{
      name: "receipt.pdf",
      mimeType: "application/pdf",
      contentBase64: pdfBase64
    }]
  };
  const firstProof = request("uploadProof", "applicant@example.test", undefined, proofPayload, {
    clientRequestId: "stage5-proof-upload-one"
  });
  assert.equal(firstProof.ok, true, JSON.stringify(firstProof));
  const fileCount = property.getSheetByName("ProofFiles").getLastRow();
  const retryProof = request("uploadProof", "applicant@example.test", undefined, proofPayload, {
    clientRequestId: "stage5-proof-upload-one"
  });
  assert.equal(JSON.stringify(retryProof), JSON.stringify(firstProof));
  assert.equal(property.getSheetByName("ProofFiles").getLastRow(), fileCount);

  const secondProof = request("uploadProof", "applicant@example.test", undefined, proofPayload, {
    clientRequestId: "stage5-proof-upload-two"
  });
  assert.equal(secondProof.ok, true, JSON.stringify(secondProof));
  const reviewQueue = request("listPaymentRecords", "owner@example.test", undefined, {}, {
    clientRequestId: "stage5-proof-review-list"
  });
  const duplicate = reviewQueue.data.proofs.find((proof) => proof.id === firstProof.data.proofId);
  assert.deepEqual(duplicate.duplicateProofIds, [secondProof.data.proofId]);
  assert.equal(duplicate.amountMismatch, true);

  const mismatch = request("approveProof", "owner@example.test", undefined, {
    proofId: firstProof.data.proofId,
    approvedAmountMinor: 500,
    allocations: [{ chargeId, amountMinor: 400 }]
  }, { clientRequestId: "stage5-proof-approve-mismatch" });
  assert.equal(mismatch.error.code, "PAYMENT_ALLOCATION_TOTAL_MISMATCH");
  const approved = request("approveProof", "owner@example.test", undefined, {
    proofId: firstProof.data.proofId,
    approvedAmountMinor: 500
  }, { clientRequestId: "stage5-proof-approve-valid" });
  assert.equal(approved.ok, true, JSON.stringify(approved));
  const approvedAllocations = request("listPaymentRecords", "owner@example.test").data.allocations
    .filter((allocation) => allocation.paymentId === approved.data.paymentId)
    .map(({ chargeId: allocatedChargeId, amountMinor }) => ({ chargeId: allocatedChargeId, amountMinor }));
  assert.deepEqual(approvedAllocations, [
    { chargeId: oldestChargeId, amountMinor: 300 },
    { chargeId, amountMinor: 200 }
  ]);

  const invoiceId = "stage5-payment-invoice";
  const draft = request("saveInvoiceDraft", "owner@example.test", undefined, {
    invoice: {
      id: invoiceId,
      propertyId: seed.propertyId,
      tenancyId,
      tenantId,
      status: "DRAFT",
      issueDate: "2020-01-01",
      dueDate: "2020-01-31",
      coveredStartDate: "2020-01-01",
      coveredEndDate: "2020-01-31",
      settings: {
        template: "CLASSIC",
        accentColor: "#1565C0",
        currencyDisplay: "CODE",
        paperSize: "A4"
      }
    },
    lines: [{ chargeId, tenantId, amountMinor: 1000 }]
  }, { clientRequestId: "stage5-invoice-draft" });
  assert.equal(draft.ok, true, JSON.stringify(draft));
  const issued = request("issueInvoice", "owner@example.test", undefined, {
    invoiceId
  }, { clientRequestId: "stage5-invoice-issue" });
  assert.equal(issued.ok, true, JSON.stringify(issued));
  const partialStatus = request("listInvoiceRecords", "owner@example.test", undefined, {}, {
    clientRequestId: "stage5-invoice-partial-status"
  }).data.records.invoices.find((invoice) => invoice.id === invoiceId);
  assert.equal(partialStatus.paymentStatus, "OVERDUE");
  assert.equal(partialStatus.outstandingAmountMinor, 800);

  const requested = request("requestProofResubmission", "owner@example.test", undefined, {
    proofId: secondProof.data.proofId,
    reason: "Please attach a clearer receipt."
  }, { clientRequestId: "stage5-proof-resubmit-request" });
  assert.equal(requested.data.status, "RESUBMISSION_REQUESTED");
  const resubmitted = request("uploadProof", "applicant@example.test", undefined, {
    ...proofPayload,
    chargeIds: [chargeId],
    amountMinor: 700,
    supersedesProofId: secondProof.data.proofId
  }, { clientRequestId: "stage5-proof-upload-revision" });
  assert.equal(resubmitted.ok, true, JSON.stringify(resubmitted));
  assert.equal(resubmitted.data.revisionNumber, 2);
  const submissions = request("listMyProofs", "applicant@example.test", undefined, {}, {
    clientRequestId: "stage5-proof-list-history"
  }).data.proofs;
  assert.equal(submissions.some((proof) =>
    proof.id === secondProof.data.proofId &&
    proof.status === "RESUBMISSION_REQUESTED" &&
    proof.rejectionReason === "Please attach a clearer receipt."
  ), true);
  assert.equal(submissions.some((proof) =>
    proof.id === resubmitted.data.proofId && proof.revisionNumber === 2
  ), true);

  const cash = request("recordCashPayment", "admin@example.test", undefined, {
    tenantId,
    tenancyId,
    amountMinor: 800,
    paidAt: "2020-01-31",
    allocations: [{ chargeId, amountMinor: 800 }],
    note: "Cash remainder"
  }, { clientRequestId: "stage5-cash-payment" });
  assert.equal(cash.ok, true, JSON.stringify(cash));
  const paidStatus = request("listInvoiceRecords", "owner@example.test", undefined, {}, {
    clientRequestId: "stage5-invoice-paid-status"
  }).data.records.invoices.find((invoice) => invoice.id === invoiceId);
  assert.equal(paidStatus.paymentStatus, "PAID");
  assert.equal(paidStatus.outstandingAmountMinor, 0);

  const voidedCash = request("voidPayment", "admin@example.test", undefined, {
    paymentId: cash.data.id,
    reason: "Duplicate cash entry"
  }, { clientRequestId: "stage5-cash-payment-void" });
  assert.equal(voidedCash.ok, true, JSON.stringify(voidedCash));
  assert.equal(voidedCash.data.status, "VOID");
  const paymentRecords = request("listPaymentRecords", "owner@example.test").data;
  const voidedPayment = paymentRecords.payments.find((payment) => payment.id === cash.data.id);
  assert.equal(voidedPayment.status, "VOID");
  assert.equal(voidedPayment.voidReason, "Duplicate cash entry");
  const reopenedInvoice = request("listInvoiceRecords", "owner@example.test", undefined, {}, {
    clientRequestId: "stage5-invoice-after-payment-void"
  }).data.records.invoices.find((invoice) => invoice.id === invoiceId);
  assert.equal(reopenedInvoice.paymentStatus, "OVERDUE");
  assert.equal(reopenedInvoice.outstandingAmountMinor, 800);
  const auditSheet = property.getSheetByName("AuditLog");
  const auditRows = auditSheet.rows;
  const auditHeader = auditRows[0];
  assert.equal(
    auditRows.slice(1).some((row) =>
      row[auditHeader.indexOf("action")] === "PAYMENT_VOIDED" &&
      row[auditHeader.indexOf("recordType")] === "Payment" &&
      row[auditHeader.indexOf("recordId")] === cash.data.id
    ),
    true
  );
  const voidRetry = request("voidPayment", "admin@example.test", undefined, {
    paymentId: cash.data.id,
    reason: "Duplicate cash entry"
  }, { clientRequestId: "stage5-cash-payment-void" });
  assert.equal(voidRetry.data.status, "VOID");

  const savedPaymentInfo = request("saveTenantPaymentInfo", "owner@example.test", undefined, {
    qrText: "gcash://static-property-code",
    instructions: "Transfer to the property GCash account."
  }, { clientRequestId: "stage5-payment-info-save" });
  assert.equal(savedPaymentInfo.ok, true, JSON.stringify(savedPaymentInfo));
  const tenantPaymentInfo = request("getTenantPaymentInfo", "applicant@example.test");
  assert.equal(tenantPaymentInfo.data.paymentInfo.qrText, "gcash://static-property-code");
  assert.equal(
    tenantPaymentInfo.data.paymentInfo.instructions,
    "Transfer to the property GCash account."
  );
  assert.equal(tenantPaymentInfo.data.paymentInfo.currencyCode, "PHP");
  const tenantInvoices = request("listMyInvoices", "applicant@example.test");
  assert.equal(tenantInvoices.ok, true, JSON.stringify(tenantInvoices));
  assert.deepEqual(
    tenantInvoices.data.records.invoices.map((invoice) => invoice.id),
    [invoiceId]
  );
  assert.equal(
    tenantInvoices.data.records.invoiceLines.every((line) => line.invoiceId === invoiceId),
    true
  );
  assert.equal(
    request("saveTenantPaymentInfo", "applicant@example.test", undefined, {
      qrText: "gcash://unauthorized",
      instructions: ""
    }, { clientRequestId: "stage5-tenant-payment-info-save" }).error.code,
    "FORBIDDEN"
  );
});

test("late-fee terms are stored without automatic assessment", () => {
  const schedule = property.getSheetByName("RentScheduleVersions");
  assert.equal(schedule.rows[0].includes("graceDays"), true);
  assert.equal(schedule.rows[0].includes("lateFeeAmountMinor"), true);
  assert.equal(fakeContext.RentEase.Payments.assessLateFees, undefined);
  assert.deepEqual(Array.from(fakeContext.runBillingMaintenance()), []);
});

test("unregistered endpoints fail closed for managers and viewers", () => {
  ["owner@example.test", "admin@example.test", "viewer@example.test"].forEach((email) => {
    tokenInfo = { status: 200, claims: claims(email) };
    const consent = fakeContext.RentEase.Api.handleRequest({
      endpoint: "acceptConsent",
      idToken: "valid-test-id-token-1234567890",
      clientRequestId: `consent-${email}`,
      payload: { privacyNoticeVersion: "1" }
    });
    assert.equal(consent.ok, true);
    const result = request("notRegistered", email);
    assert.equal(result.error.code, "FORBIDDEN");
  });
});

test("consent alone does not grant property access", () => {
  const consent = request("acceptConsent", "unregistered@example.test", undefined, {
    privacyNoticeVersion: "1"
  }, {
    clientRequestId: "unregistered-consent"
  });
  assert.equal(consent.ok, true);
  const result = request("whoami", "unregistered@example.test");
  assert.equal(result.error.code, "FORBIDDEN");
});

test("consent acceptance enforces the server notice version", () => {
  const result = request("acceptConsent", "admin@example.test", undefined, {
    privacyNoticeVersion: "stale-version"
  }, {
    clientRequestId: "stale-consent-version"
  });
  assert.equal(result.error.code, "NOTICE_VERSION_MISMATCH");
});

test("a new property owner can accept consent and create the first property", () => {
  const email = "first-owner@example.test";
  tokenInfo = { status: 200, claims: claims(email) };
  const ownerConsent = fakeContext.RentEase.Api.handleRequest({
    endpoint: "acceptConsent",
    idToken: "valid-test-id-token-1234567890",
    clientRequestId: "first-owner-consent",
    payload: { privacyNoticeVersion: "1" }
  });
  assert.equal(ownerConsent.ok, true, JSON.stringify(ownerConsent));
  assert.equal(ownerConsent.data.consent.version, "1");
  const created = fakeContext.RentEase.Api.handleRequest({
    endpoint: "createProperty",
    idToken: "valid-test-id-token-1234567890",
    clientRequestId: "first-owner-property",
    propertyId: "first-owner-property",
    payload: {
      name: "First property",
      currencyCode: "PHP",
      timeZoneId: "Asia/Manila"
    }
  });
  assert.equal(created.ok, true, JSON.stringify(created));
  assert.equal(created.data.id, "first-owner-property");
  assert.equal(
    fakeContext.RentEase.Registry.getMember(
      fakeContext.RentEase.Registry.getProperty("first-owner-property"),
      email
    ).role,
    "owner"
  );
});

test("idempotent retries return the stored response without repeating the mutation", () => {
  let mutationCalls = 0;
  const mutate = () => {
    mutationCalls += 1;
    return { createdId: "record-1" };
  };
  const first = fakeContext.RentEase.Idempotency.run(
    property, "testWrite", "owner@example.test", "retry-key-1", mutate
  );
  const retry = fakeContext.RentEase.Idempotency.run(
    property, "testWrite", "owner@example.test", "retry-key-1", mutate
  );
  assert.deepEqual(JSON.parse(JSON.stringify(retry)), JSON.parse(JSON.stringify(first)));
  assert.equal(mutationCalls, 1);
  assert.throws(() => fakeContext.RentEase.Idempotency.run(
    property, "anotherWrite", "owner@example.test", "retry-key-1", mutate
  ), /clientRequestId was already used/);
});

test("tenant and billing records sync with scoped authorization and immutable posted charges", () => {
  const syncRecord = (collection, id, record, clientRequestId, email = "owner@example.test") =>
    request("syncTenantBilling", email, undefined, {
      resourcePath: `properties/${seed.propertyId}/${collection}/${id}`,
      record
    }, { clientRequestId });
  const unit = {
    id: "unit-sync-1",
    propertyId: seed.propertyId,
    name: "Unit A",
    monthlyDefaultRentMinor: 125000,
    createdAtEpochMillis: 100,
    updatedAtEpochMillis: 100
  };
  assert.equal(syncRecord("units", unit.id, unit, "tenant-billing-unit").ok, true);
  const tenant = {
    id: "tenant-sync-1",
    propertyId: seed.propertyId,
    displayName: "A. Tenant",
    email: null,
    phone: null,
    createdAtEpochMillis: 100,
    updatedAtEpochMillis: 100
  };
  assert.equal(syncRecord("tenants", tenant.id, tenant, "tenant-billing-tenant").ok, true);
  const tenancy = {
    id: "tenancy-sync-1",
    propertyId: seed.propertyId,
    unitId: unit.id,
    moveInDate: "2026-01-01",
    moveOutDate: null,
    createdAtEpochMillis: 100,
    updatedAtEpochMillis: 100
  };
  assert.equal(syncRecord("tenancies", tenancy.id, tenancy, "tenant-billing-tenancy").ok, true);
  const link = {
    id: "link-sync-1",
    tenancyId: tenancy.id,
    tenantId: tenant.id,
    moveInDate: "2026-01-01",
    moveOutDate: null
  };
  assert.equal(syncRecord("tenancyTenantLinks", link.id, link, "tenant-billing-link").ok, true);
  const charge = {
    id: "charge-sync-1",
    propertyId: seed.propertyId,
    tenancyId: tenancy.id,
    scheduleVersionId: null,
    occurrenceKey: "rent:tenancy-sync-1:2026-01-01",
    kind: "RENT",
    status: "DRAFT",
    description: "January rent",
    amountMinor: 125000,
    dueDate: "2026-01-01",
    periodStartDate: "2026-01-01",
    periodEndDate: "2026-01-31",
    originalChargeId: null,
    correctionReason: null,
    createdAtEpochMillis: 100,
    postedAtEpochMillis: null
  };
  assert.equal(syncRecord("chargeEntries", charge.id, charge, "tenant-billing-charge").ok, true);
  const allocation = {
    id: "charge-sync-1_tenant-sync-1",
    propertyId: seed.propertyId,
    chargeId: charge.id,
    tenantId: tenant.id,
    amountMinor: 125000
  };
  assert.equal(
    syncRecord("chargeTenantAllocations", allocation.id, allocation, "tenant-billing-allocation").ok,
    true
  );
  const postedCharge = {
    ...charge,
    status: "POSTED",
    postedAtEpochMillis: 200
  };
  const posted = syncRecord("chargeEntries", charge.id, postedCharge, "tenant-billing-post");
  assert.equal(posted.ok, true, JSON.stringify(posted));
  const retry = syncRecord("chargeEntries", charge.id, postedCharge, "tenant-billing-post");
  assert.deepEqual(JSON.parse(JSON.stringify(retry)), JSON.parse(JSON.stringify(posted)));
  const changedPosted = syncRecord(
    "chargeEntries",
    charge.id,
    { ...postedCharge, amountMinor: 120000 },
    "tenant-billing-edit-posted"
  );
  assert.equal(changedPosted.error.code, "POSTED_RECORD_IMMUTABLE");
  const reversal = {
    ...postedCharge,
    id: `reversal-${charge.id}`,
    occurrenceKey: null,
    kind: "REVERSAL",
    amountMinor: -charge.amountMinor,
    originalChargeId: charge.id,
    correctionReason: "Duplicate charge",
    createdAtEpochMillis: 300,
    postedAtEpochMillis: 300
  };
  const syncedReversal = syncRecord(
    "chargeEntries",
    reversal.id,
    reversal,
    "tenant-billing-reversal"
  );
  assert.equal(syncedReversal.ok, true, JSON.stringify(syncedReversal));
  const incompleteReversalSnapshot = request(
    "listTenantBillingRecords",
    "viewer@example.test",
    undefined,
    {},
    { clientRequestId: "tenant-billing-incomplete-reversal-snapshot" }
  );
  assert.equal(
    incompleteReversalSnapshot.data.records.chargeEntries.some((row) => row.id === reversal.id),
    false
  );
  const reversalAllocation = {
    id: `${reversal.id}_${tenant.id}`,
    propertyId: seed.propertyId,
    chargeId: reversal.id,
    tenantId: tenant.id,
    amountMinor: -allocation.amountMinor
  };
  assert.equal(
    syncRecord(
      "chargeTenantAllocations",
      reversalAllocation.id,
      reversalAllocation,
      "tenant-billing-reversal-allocation"
    ).ok,
    true
  );
  const adjustment = {
    ...postedCharge,
    id: "adjustment-sync-1",
    occurrenceKey: null,
    kind: "ADJUSTMENT",
    amountMinor: -500,
    originalChargeId: charge.id,
    correctionReason: "Partial correction",
    createdAtEpochMillis: 400,
    postedAtEpochMillis: 400
  };
  assert.equal(
    syncRecord("chargeEntries", adjustment.id, adjustment, "tenant-billing-adjustment").ok,
    true
  );
  const incompleteAdjustmentSnapshot = request(
    "listTenantBillingRecords",
    "viewer@example.test",
    undefined,
    {},
    { clientRequestId: "tenant-billing-incomplete-adjustment-snapshot" }
  );
  assert.equal(
    incompleteAdjustmentSnapshot.data.records.chargeEntries.some((row) => row.id === adjustment.id),
    false
  );
  const adjustmentAllocation = {
    id: `${adjustment.id}_${tenant.id}`,
    propertyId: seed.propertyId,
    chargeId: adjustment.id,
    tenantId: tenant.id,
    amountMinor: -500
  };
  assert.equal(
    syncRecord(
      "chargeTenantAllocations",
      adjustmentAllocation.id,
      adjustmentAllocation,
      "tenant-billing-adjustment-allocation"
    ).ok,
    true
  );
  const removableDraft = {
    ...charge,
    id: "charge-draft-removal",
    occurrenceKey: "additional:tenancy-sync-1:2026-02-01",
    kind: "ADDITIONAL",
    postedAtEpochMillis: null,
    description: "Water",
    amountMinor: 1000
  };
  assert.equal(
    syncRecord(
      "chargeEntries",
      removableDraft.id,
      removableDraft,
      "tenant-billing-removable-draft"
    ).ok,
    true
  );
  const removableAllocation = {
    id: `${removableDraft.id}_${tenant.id}`,
    propertyId: seed.propertyId,
    chargeId: removableDraft.id,
    tenantId: tenant.id,
    amountMinor: 1000
  };
  assert.equal(
    syncRecord(
      "chargeTenantAllocations",
      removableAllocation.id,
      removableAllocation,
      "tenant-billing-removable-allocation"
    ).ok,
    true
  );
  assert.equal(
    syncRecord(
      "chargeTenantAllocations",
      removableAllocation.id,
      { ...removableAllocation, amountMinor: 0 },
      "tenant-billing-remove-draft-allocation"
    ).data.deleted,
    true
  );

  const viewerCanRead = request("listTenantBillingRecords", "viewer@example.test", undefined, {}, {
    clientRequestId: "tenant-billing-viewer-read"
  });
  assert.equal(viewerCanRead.ok, true, JSON.stringify(viewerCanRead));
  assert.equal(viewerCanRead.data.records.tenants.some((row) => row.id === tenant.id), true);
  assert.equal(viewerCanRead.data.records.chargeEntries.some((row) => row.id === adjustment.id), true);
  assert.equal(
    viewerCanRead.data.records.chargeTenantAllocations.some((row) => row.id === removableAllocation.id),
    false
  );
  const viewerCannotWrite = syncRecord("tenants", tenant.id, tenant, "tenant-billing-viewer-write", "viewer@example.test");
  assert.equal(viewerCannotWrite.error.code, "FORBIDDEN");
  const arbitraryPath = request("syncTenantBilling", "owner@example.test", undefined, {
    resourcePath: `properties/${seed.propertyId}/payments/payment-1`,
    record: { id: "payment-1" }
  }, { clientRequestId: "tenant-billing-arbitrary-path" });
  assert.equal(arbitraryPath.error.code, "RESOURCE_NOT_ALLOWED");
});

test("invoice settings and private image assets use the property backend boundary", () => {
  const saved = request("saveInvoiceSettings", "owner@example.test", undefined, {
    settings: {
      template: "MODERN",
      accentColor: "#00897B",
      currencyDisplay: "SYMBOL",
      contactName: "Property Manager",
      contactEmail: "manager@example.test",
      contactPhone: "555-0101",
      paymentInstructions: "Bank transfer details",
      qrText: "Static bank transfer reference",
      footer: "Thank you",
      paperSize: "A4"
    }
  }, { clientRequestId: "invoice-settings-save" });
  assert.equal(saved.ok, true, JSON.stringify(saved));
  assert.equal(saved.data.template, "MODERN");
  assert.equal(saved.data.currencyCode, "PHP");

  const asset = request("saveInvoiceAsset", "owner@example.test", undefined, {
    assetType: "logo",
    mimeType: "image/png",
    base64Data: Buffer.from([1, 2, 3, 4]).toString("base64")
  }, { clientRequestId: "invoice-logo-upload" });
  assert.equal(asset.ok, true, JSON.stringify(asset));
  const withAsset = request("saveInvoiceSettings", "owner@example.test", undefined, {
    settings: { ...saved.data, logoAssetId: asset.data.assetId }
  }, { clientRequestId: "invoice-settings-logo" });
  assert.equal(withAsset.ok, true, JSON.stringify(withAsset));
  const readable = request("getInvoiceAsset", "viewer@example.test", undefined, {
    assetId: asset.data.assetId
  });
  assert.equal(readable.ok, true);
  assert.equal(readable.data.base64Data, Buffer.from([1, 2, 3, 4]).toString("base64"));
  assert.equal(
    request("saveInvoiceSettings", "viewer@example.test", undefined, {
      settings: saved.data
    }, { clientRequestId: "viewer-invoice-settings-write" }).error.code,
    "FORBIDDEN"
  );
  assert.equal(
    request("listInvoiceRecords", "tenant@example.test").error.code,
    "FORBIDDEN"
  );
  assert.equal(
    request("saveInvoiceAsset", "tenant@example.test", undefined, {
      assetType: "logo",
      mimeType: "image/png",
      base64Data: "AQID"
    }, { clientRequestId: "tenant-invoice-asset-write" }).error.code,
    "FORBIDDEN"
  );
});

test("invoice drafts can reference draft charges but only posted allocations can be issued", () => {
  const fixture = createInvoiceFixture("invoice-primary", false);
  const draft = saveInvoiceDraft(fixture, "invoice-primary", "invoice-draft-primary");
  assert.equal(draft.ok, true, JSON.stringify(draft));
  assert.equal(draft.data.invoice.status, "DRAFT");
  assert.equal(draft.data.invoice.totalAmountMinor, 125000);

  const blocked = request("issueInvoice", "owner@example.test", undefined, {
    invoiceId: "invoice-primary"
  }, { clientRequestId: "invoice-issue-blocked" });
  assert.equal(blocked.error.code, "CHARGES_NOT_POSTED");

  const charge = {
    id: fixture.chargeId,
    propertyId: fixture.propertyId,
    tenancyId: fixture.tenancyId,
    scheduleVersionId: null,
    occurrenceKey: "invoice-primary-occurrence",
    kind: "RENT",
    status: "POSTED",
    description: "invoice-primary rent",
    amountMinor: 125000,
    dueDate: "2026-01-31",
    periodStartDate: "2026-01-01",
    periodEndDate: "2026-01-31",
    originalChargeId: null,
    correctionReason: null,
    createdAtEpochMillis: 100,
    postedAtEpochMillis: 200
  };
  const posted = request("syncTenantBilling", "owner@example.test", undefined, {
    resourcePath: `properties/${fixture.propertyId}/chargeEntries/${fixture.chargeId}`,
    record: charge
  }, { clientRequestId: "invoice-primary-post-charge" });
  assert.equal(posted.ok, true, JSON.stringify(posted));

  const invoiceSheet = property.getSheetByName("Invoices");
  invoiceSheet.failNextWrite = true;
  const originalConsoleError = console.error;
  console.error = () => {};
  let failed;
  try {
    failed = request("issueInvoice", "owner@example.test", undefined, {
      invoiceId: "invoice-primary"
    }, { clientRequestId: "invoice-issue-no-gap" });
  } finally {
    console.error = originalConsoleError;
  }
  assert.equal(failed.ok, false);

  const issued = request("issueInvoice", "owner@example.test", undefined, {
    invoiceId: "invoice-primary"
  }, { clientRequestId: "invoice-issue-no-gap" });
  assert.equal(issued.ok, true, JSON.stringify(issued));
  assert.equal(issued.data.invoiceNumber, "INV-2026-0001");
  const retry = request("issueInvoice", "owner@example.test", undefined, {
    invoiceId: "invoice-primary"
  }, { clientRequestId: "invoice-issue-no-gap" });
  assert.equal(retry.data.invoiceNumber, issued.data.invoiceNumber);

  const duplicate = saveInvoiceDraft(fixture, "invoice-duplicate", "invoice-draft-duplicate");
  assert.equal(duplicate.ok, true, JSON.stringify(duplicate));
  const duplicateIssue = request("issueInvoice", "owner@example.test", undefined, {
    invoiceId: "invoice-duplicate"
  }, { clientRequestId: "invoice-issue-duplicate-allocation" });
  assert.equal(duplicateIssue.error.code, "ALLOCATION_ALREADY_INVOICED");

  const invalidReplacement = request("voidInvoice", "owner@example.test", undefined, {
    invoiceId: "invoice-primary",
    reason: "Correcting the invoice",
    replacementInvoiceId: "missing-invoice"
  }, { clientRequestId: "invoice-void-invalid-replacement" });
  assert.equal(invalidReplacement.error.code, "INVOICE_REPLACEMENT_INVALID");

  const voided = request("voidInvoice", "owner@example.test", undefined, {
    invoiceId: "invoice-primary",
    reason: "Correcting the invoice",
    replacementInvoiceId: "invoice-duplicate"
  }, { clientRequestId: "invoice-void-primary" });
  assert.equal(voided.data.status, "VOID");
  assert.equal(voided.data.invoiceNumber, "INV-2026-0001");
  assert.equal(voided.data.replacementInvoiceId, "invoice-duplicate");

  const replacement = request("issueInvoice", "owner@example.test", undefined, {
    invoiceId: "invoice-duplicate"
  }, { clientRequestId: "invoice-issue-replacement" });
  assert.equal(replacement.ok, true, JSON.stringify(replacement));
  assert.equal(replacement.data.invoiceNumber, "INV-2026-0002");

  const secondFixture = createInvoiceFixture("invoice-secondary", true);
  assert.equal(
    saveInvoiceDraft(secondFixture, "invoice-secondary", "invoice-draft-secondary").ok,
    true
  );
  const second = request("issueInvoice", "owner@example.test", undefined, {
    invoiceId: "invoice-secondary"
  }, { clientRequestId: "invoice-issue-secondary" });
  assert.equal(second.data.invoiceNumber, "INV-2026-0003");

  const delta = request("listInvoiceRecords", "viewer@example.test", undefined, {
    sinceEpochMillis: Date.now() + 10000
  });
  assert.equal(delta.ok, true);
  assert.equal(delta.data.records.invoices.length, 0);
  assert.equal(Number.isSafeInteger(delta.data.nextCursorEpochMillis), true);
});

test("interleaved invoice issue requests receive unique gap-free numbers under the script lock", () => {
  const firstFixture = createInvoiceFixture("invoice-lock-first", true);
  const secondFixture = createInvoiceFixture("invoice-lock-second", true);
  assert.equal(saveInvoiceDraft(firstFixture, "invoice-lock-first", "invoice-lock-first-draft").ok, true);
  assert.equal(saveInvoiceDraft(secondFixture, "invoice-lock-second", "invoice-lock-second-draft").ok, true);
  const priorAcquisitions = scriptLockAcquisitions;
  const invoiceSheet = property.getSheetByName("Invoices");
  invoiceSheet.beforeNextWrite = () => {
    request(
      "issueInvoice",
      "owner@example.test",
      undefined,
      { invoiceId: "invoice-lock-second" },
      { clientRequestId: "invoice-lock-second-issue" },
    );
  };
  const first = request(
      "issueInvoice",
      "owner@example.test",
      undefined,
      { invoiceId: "invoice-lock-first" },
      { clientRequestId: "invoice-lock-first-issue" },
  );
  const second = deferredRequestResults.shift();

  assert.equal(first.ok, true, JSON.stringify(first));
  assert.equal(second.ok, true, JSON.stringify(second));
  assert.deepEqual(
    [first.data.invoiceNumber, second.data.invoiceNumber].sort(),
    ["INV-2026-0004", "INV-2026-0005"],
  );
  assert.ok(scriptLockAcquisitions - priorAcquisitions >= 2);
  assert.equal(scriptLockDepth, 0);
  assert.equal(maxScriptLockDepth, 1);
});

test("property CRUD persists approved fields and provisions a per-property spreadsheet", () => {
  const propertyId = "new-property-001";
  const payload = {
    name: "West Annex",
    street: "12 Sample Road",
    city: "Manila",
    region: "Metro Manila",
    postalCode: "1000",
    currencyCode: "PHP",
    timeZoneId: "Asia/Manila"
  };
  const createRequest = {
    propertyId,
    clientRequestId: "create-property-001"
  };
  const created = request("createProperty", "owner@example.test", undefined, payload, createRequest);
  assert.equal(created.ok, true);
  assert.equal(created.data.id, propertyId);
  assert.equal(created.data.street, "12 Sample Road");
  assert.equal(created.data.currencyCode, "PHP");
  assert.equal(created.data.archivedAtEpochMillis, null);
  const retry = request("createProperty", "owner@example.test", undefined, payload, createRequest);
  assert.equal(JSON.stringify(retry.data), JSON.stringify(created.data));

  const list = request("listMyProperties", "owner@example.test");
  assert.equal(list.ok, true);
  assert.equal(list.data.properties.some((entry) => entry.id === propertyId), true);

  const archived = request("archiveProperty", "owner@example.test", undefined, {}, {
    propertyId,
    clientRequestId: "archive-property-001"
  });
  assert.equal(archived.ok, true);
  assert.equal(typeof archived.data.archivedAtEpochMillis, "number");

  const blockedUpdate = request("updateProperty", "owner@example.test", undefined, payload, {
    propertyId,
    clientRequestId: "update-archived-property"
  });
  assert.equal(blockedUpdate.error.code, "PROPERTY_ARCHIVED");

  const restored = request("restoreProperty", "owner@example.test", undefined, {}, {
    propertyId,
    clientRequestId: "restore-property-001"
  });
  assert.equal(restored.data.archivedAtEpochMillis, null);
  const updated = request("updateProperty", "owner@example.test", undefined, {
    ...payload,
    name: "West Annex Updated",
    street: ""
  }, {
    propertyId,
    clientRequestId: "update-property-001"
  });
  assert.equal(updated.data.name, "West Annex Updated");
  assert.equal(updated.data.street, "");
});

test("property spreadsheet schema migrates approved address and invite reservation columns", () => {
  const legacyProperties = sheetFromRows([
    common.concat(["propertyId", "name", "currencyCode", "timeZoneId"])
  ], "Properties");
  const legacyInvites = sheetFromRows([
    common.concat(["codeHash", "role", "expiresAt", "status"])
  ], "Invites");
  const settings = sheetFromRows([
    common.concat(["key", "value"]),
    ["schema-version", "2026-01-01", "2026-01-01", "system", false, "schemaVersion", 1]
  ], "Settings");
  const migrationSheet = new FakeSpreadsheet(new Map([
    ["Properties", legacyProperties],
    ["Invites", legacyInvites],
    ["Settings", settings]
  ]), "migration-sheet");
  sheetStore.set("migration-sheet", migrationSheet);

  fakeContext.RentEase.Registry.initializePropertySpreadsheet("migration-sheet");

  assert.deepEqual(
    legacyProperties.rows[0].slice(-5),
    ["street", "city", "region", "postalCode", "archivedAtEpochMillis"]
  );
  assert.equal(legacyInvites.rows[0].at(-1), "reservedByRequestId");
  assert.equal(settings.rows[1][6], 6);
});

test("schema v2 migration appends tenant and billing columns without moving existing data", () => {
  const units = sheetFromRows([
    common.concat(["name", "monthlyDefaultRentMinor", "createdAtEpochMillis", "updatedAtEpochMillis"]),
    ["unit-1", "2026-01-01", "2026-01-01", "owner@example.test", false, "Unit 1", 125000, 10, 10]
  ], "Units");
  const tenants = sheetFromRows([
    common.concat(["displayName", "email", "phone"]),
    ["tenant-1", "2026-01-01", "2026-01-01", "owner@example.test", false, "Tenant 1", "", "",]
  ], "Tenants");
  const charges = sheetFromRows([
    common.concat(["tenancyId", "kind", "status", "description", "amountMinor", "dueDate"]),
    ["charge-1", "2026-01-01", "2026-01-01", "owner@example.test", false, "tenancy-1", "RENT", "DRAFT", "Rent", 125000, "2026-01-01"]
  ], "Charges");
  const settings = sheetFromRows([
    common.concat(["key", "value"]),
    ["schema-version", "2026-01-01", "2026-01-01", "system", false, "schemaVersion", 2]
  ], "Settings");
  const migrationSheet = new FakeSpreadsheet(new Map([
    ["Units", units],
    ["Tenants", tenants],
    ["Charges", charges],
    ["Settings", settings]
  ]), "migration-v2-sheet");
  sheetStore.set("migration-v2-sheet", migrationSheet);

  fakeContext.RentEase.Registry.initializePropertySpreadsheet("migration-v2-sheet");

  assert.equal(units.rows[1][5], "Unit 1");
  assert.equal(units.rows[0].length, fakeContext.RentEase.Schema.headersFor("Units").length);
  assert.equal(tenants.rows[1][5], "Tenant 1");
  assert.equal(tenants.rows[0].at(-1), "updatedAtEpochMillis");
  assert.equal(charges.rows[1][5], "tenancy-1");
  assert.equal(charges.rows[0].at(-1), "postedAtEpochMillis");
  assert.equal(settings.rows[1][6], 6);
});

test("schema v3 migration appends invoice fields and preserves existing values", () => {
  const invoices = sheetFromRows([
    common.concat(["tenancyId", "tenantId", "invoiceNumber", "status", "issueDate", "dueDate"]),
    ["invoice-legacy", "2026-01-01", "2026-01-01", "owner@example.test", false,
      "tenancy-legacy", "tenant-legacy", "INV-2025-0001", "ISSUED", "2025-01-01", "2025-01-05"]
  ], "Invoices");
  const lines = sheetFromRows([
    common.concat(["invoiceId", "chargeId", "tenantId", "amountMinor"]),
    ["line-legacy", "2026-01-01", "2026-01-01", "owner@example.test", false,
      "invoice-legacy", "charge-legacy", "tenant-legacy", 1000]
  ], "InvoiceLines");
  const counters = sheetFromRows([
    common.concat(["propertyId", "year", "nextValue"])
  ], "Counters");
  const settings = sheetFromRows([
    common.concat(["key", "value"]),
    ["schema-version", "2026-01-01", "2026-01-01", "system", false, "schemaVersion", 3]
  ], "Settings");
  const migrationSheet = new FakeSpreadsheet(new Map([
    ["Invoices", invoices],
    ["InvoiceLines", lines],
    ["Counters", counters],
    ["Settings", settings]
  ]), "migration-v3-sheet");
  sheetStore.set("migration-v3-sheet", migrationSheet);

  fakeContext.RentEase.Registry.initializePropertySpreadsheet("migration-v3-sheet");

  assert.equal(invoices.rows[1][5], "tenancy-legacy");
  assert.equal(invoices.rows[1][10], "2025-01-05");
  assert.equal(invoices.rows[0].at(-1), "updatedAtEpochMillis");
  assert.equal(lines.rows[1][8], 1000);
  assert.equal(lines.rows[0].at(-1), "description");
  assert.equal(settings.rows[1][6], 6);
});

test("schema v4 migration adds Stage 5 fields including payment void metadata", () => {
  const accessRequests = sheetFromRows([
    common.concat([
      "email", "name", "phone", "unitRequested", "inviteId", "status", "clientRequestId",
      "privacyNoticeVersion", "privacyAcceptedAt"
    ]),
    ["request-legacy", "2026-01-01", "2026-01-01", "system", false,
      "legacy@example.test", "Legacy Tenant", "", "Unit A", "invite-legacy",
      "Submitted", "legacy-request", "1", "2026-01-01T00:00:00.000Z"]
  ], "AccessRequests");
  const invites = sheetFromRows([
    common.concat(["codeHash", "role", "expiresAt", "status", "email"]),
    ["invite-legacy", "2026-01-01", "2026-01-01", "system", false,
      "deadbeef", "tenant", new Date(Date.now() + 86400000), "ACCEPTED", "legacy@example.test"]
  ], "Invites");
  const rentSchedules = sheetFromRows([
    common.concat([
      "seriesId", "tenancyId", "amountPerCycleMinor", "cadence", "firstDueDate",
      "firstPeriodStartDate", "firstPeriodEndDate", "effectiveFromDate", "effectiveToDate",
      "createdAtEpochMillis"
    ]),
    ["schedule-legacy", "2026-01-01", "2026-01-01", "system", false,
      "series-legacy", "tenancy-legacy", 125000, "MONTHLY", "2026-01-05",
      "2026-01-01", "2026-01-31", "2026-01-01", "", 100]
  ], "RentScheduleVersions");
  const payments = sheetFromRows([
    common.concat(["tenantId", "amountMinor", "paidAt", "method", "status"])
  ], "Payments");
  const paymentProofs = sheetFromRows([
    common.concat(["tenantId", "amountMinor", "paidAt", "method", "status"])
  ], "PaymentProofs");
  const notifications = sheetFromRows([
    common.concat(["email", "kind", "message", "readAt"])
  ], "Notifications");
  const settings = sheetFromRows([
    common.concat(["key", "value"]),
    ["schema-version", "2026-01-01", "2026-01-01", "system", false, "schemaVersion", 4]
  ], "Settings");
  const migrationSheet = new FakeSpreadsheet(new Map([
    ["AccessRequests", accessRequests],
    ["Invites", invites],
    ["RentScheduleVersions", rentSchedules],
    ["Payments", payments],
    ["PaymentProofs", paymentProofs],
    ["Notifications", notifications],
    ["Settings", settings]
  ]), "migration-v4-sheet");
  sheetStore.set("migration-v4-sheet", migrationSheet);

  fakeContext.RentEase.Registry.initializePropertySpreadsheet("migration-v4-sheet");

  assert.equal(accessRequests.rows[1][10], "PENDING");
  assert.equal(accessRequests.rows[1][6], "Legacy Tenant");
  assert.equal(invites.rows[1][8], "PENDING");
  assert.equal(invites.rows[1][10], "request-legacy");
  assert.equal(rentSchedules.rows[1][9], "2026-01-05");
  assert.equal(rentSchedules.rows[0].at(-1), "lateFeeAmountMinor");
  assert.equal(payments.rows[0][10], "tenancyId");
  assert.equal(payments.rows[0].includes("voidReason"), true);
  assert.equal(paymentProofs.rows[0][10], "tenancyId");
  assert.equal(notifications.rows[0].at(-1), "updatedAtEpochMillis");
  assert.ok(migrationSheet.getSheetByName("ProofFiles"));
  assert.ok(migrationSheet.getSheetByName("PaymentAllocations"));
  assert.equal(settings.rows[1][6], 6);
});

test("owner/admin role grants and email-bound single-use invites are enforced", () => {
  const inviteResult = request("createInvite", "owner@example.test", undefined, {
    email: "new-admin@example.test",
    role: "admin"
  }, {
    clientRequestId: "create-admin-invite"
  });
  assert.equal(inviteResult.ok, true, JSON.stringify(inviteResult));
  assert.equal(inviteResult.data.email, "new-admin@example.test");
  assert.equal(inviteResult.data.role, "admin");
  assert.equal(inviteResult.data.status, "ACTIVE");
  assert.equal(Date.parse(inviteResult.data.expiresAt) > Date.now(), true);
  assert.equal(sentEmails.at(-1).to, "new-admin@example.test");
  const invitationCode = sentEmails.at(-1).body.match(/Invitation code: ([^\n]+)/)[1];

  const invites = request("listInvites", "owner@example.test");
  assert.equal(invites.ok, true);
  assert.equal(invites.data.invites.at(-1).email, "new-admin@example.test");
  assert.equal("codeHash" in invites.data.invites.at(-1), false);

  const wrongAccount = request("acceptInvite", "other@example.test", undefined, {
    inviteCode: invitationCode,
    privacyNoticeVersion: "1"
  }, {
    clientRequestId: "accept-wrong-account"
  });
  assert.equal(wrongAccount.error.code, "INVITE_EMAIL_MISMATCH");

  const accepted = request("acceptInvite", "new-admin@example.test", undefined, {
    inviteCode: invitationCode,
    privacyNoticeVersion: "1"
  }, {
    clientRequestId: "accept-admin-invite"
  });
  assert.equal(accepted.ok, true);
  assert.equal(accepted.data.role, "admin");
  assert.equal(accepted.data.consent.version, "1");
  assert.equal(
    property.getSheetByName("Members").rows.some((row) => row[5] === "new-admin@example.test" && row[7] === "admin"),
    true
  );

  const replay = request("acceptInvite", "new-admin@example.test", undefined, {
    inviteCode: invitationCode,
    privacyNoticeVersion: "1"
  }, {
    clientRequestId: "accept-admin-invite-again"
  });
  assert.equal(replay.error.code, "INVITE_INVALID");

  const adminGrant = request("createInvite", "new-admin@example.test", undefined, {
    email: "another-admin@example.test",
    role: "admin"
  }, {
    clientRequestId: "admin-invite-admin"
  });
  assert.equal(adminGrant.error.code, "FORBIDDEN");
});

test("member role changes and removal enforce the owner/admin grant matrix", () => {
  const adminGrant = request("setMemberRole", "admin@example.test", undefined, {
    targetEmail: "viewer@example.test",
    role: "admin"
  }, {
    clientRequestId: "admin-promote-viewer"
  });
  assert.equal(adminGrant.error.code, "FORBIDDEN");

  const ownerGrant = request("setMemberRole", "owner@example.test", undefined, {
    targetEmail: "viewer@example.test",
    role: "admin"
  }, {
    clientRequestId: "owner-promote-viewer"
  });
  assert.equal(ownerGrant.ok, true);
  assert.equal(ownerGrant.data.role, "admin");

  const adminRemoval = request("removeMember", "admin@example.test", undefined, {
    targetEmail: "viewer@example.test"
  }, {
    clientRequestId: "admin-remove-admin"
  });
  assert.equal(adminRemoval.error.code, "FORBIDDEN");

  const selfChange = request("setMemberRole", "owner@example.test", undefined, {
    targetEmail: "owner@example.test",
    role: "viewer"
  }, {
    clientRequestId: "owner-change-self"
  });
  assert.equal(selfChange.error.code, "MEMBER_ROLE_PROTECTED");

  const ownerRemoval = request("removeMember", "admin@example.test", undefined, {
    targetEmail: "owner@example.test"
  }, {
    clientRequestId: "admin-remove-owner"
  });
  assert.equal(ownerRemoval.error.code, "MEMBER_ROLE_PROTECTED");

  const tenantRemoval = request("removeMember", "admin@example.test", undefined, {
    targetEmail: "tenant@example.test"
  }, {
    clientRequestId: "admin-remove-tenant"
  });
  assert.equal(tenantRemoval.ok, true);
  assert.equal(tenantRemoval.data.removed, true);
  assert.equal(
    request("listMembers", "owner@example.test").data.members.some(
      (member) => member.email === "tenant@example.test"
    ),
    false
  );
});

test("expired invitations cannot be redeemed and email failures revoke invitations", () => {
  const expiredCreate = request("createInvite", "owner@example.test", undefined, {
    email: "expired-invite@example.test",
    role: "viewer"
  }, {
    clientRequestId: "create-expired-invite"
  });
  assert.equal(expiredCreate.ok, true);
  const expiredMail = sentEmails.at(-1);
  const expiredCode = expiredMail.body.match(/Invitation code: ([^\n]+)/)[1];
  const inviteSheet = property.getSheetByName("Invites");
  const expiresColumn = inviteSheet.rows[0].indexOf("expiresAt");
  const expiredRow = inviteSheet.rows.findIndex(
    (row) => row[inviteSheet.rows[0].indexOf("email")] === "expired-invite@example.test"
  );
  inviteSheet.rows[expiredRow][expiresColumn] = new Date(Date.now() - 1000).toISOString();
  const listed = request("listInvites", "owner@example.test");
  assert.equal(
    listed.data.invites.find((invite) => invite.email === "expired-invite@example.test").status,
    "EXPIRED"
  );
  const redemption = request("acceptInvite", "expired-invite@example.test", undefined, {
    inviteCode: expiredCode,
    privacyNoticeVersion: "1"
  }, {
    clientRequestId: "redeem-expired-invite"
  });
  assert.equal(redemption.error.code, "INVITE_EXPIRED");

  failEmailDelivery = true;
  const failedDelivery = request("createInvite", "owner@example.test", undefined, {
    email: "mail-failure@example.test",
    role: "viewer"
  }, {
    clientRequestId: "create-mail-failure-invite"
  });
  failEmailDelivery = false;
  assert.equal(failedDelivery.error.code, "EMAIL_DELIVERY_FAILED");
  const failedInvite = inviteSheet.rows.find(
    (row) => row[inviteSheet.rows[0].indexOf("email")] === "mail-failure@example.test"
  );
  assert.equal(failedInvite[inviteSheet.rows[0].indexOf("status")], "REVOKED");
});

test("revoked invitations cannot be redeemed", () => {
  const tenantInvite = request("createInvite", "owner@example.test", undefined, {
    email: "tenant-invite@example.test",
    role: "tenant"
  }, {
    clientRequestId: "create-tenant-invite"
  });
  assert.equal(tenantInvite.ok, true);
  assert.match(sentEmails.at(-1).body, /choose the tenant option/);

  const created = request("createInvite", "owner@example.test", undefined, {
    email: "revoked-invite@example.test",
    role: "viewer"
  }, {
    clientRequestId: "create-revoked-invite"
  });
  assert.equal(created.ok, true);
  const code = sentEmails.at(-1).body.match(/Invitation code: ([^\n]+)/)[1];
  const revoked = request("revokeInvite", "owner@example.test", undefined, {
    inviteId: created.data.id
  }, {
    clientRequestId: "revoke-invite"
  });
  assert.equal(revoked.ok, true);
  assert.equal(revoked.data.status, "REVOKED");
  const redemption = request("acceptInvite", "revoked-invite@example.test", undefined, {
    inviteCode: code,
    privacyNoticeVersion: "1"
  }, {
    clientRequestId: "redeem-revoked-invite"
  });
  assert.equal(redemption.error.code, "INVITE_INVALID");
});

process.stdout.write(`Seed: ${seed.propertyId}; ${seed.members.length} development roles\n`);
