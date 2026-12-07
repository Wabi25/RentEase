var RentEase = RentEase || {};

RentEase.Schema = {
  VERSION: 4,
  REGISTRY_PROPERTIES: "Properties",
  REGISTRY_USERS: "Users",
  REGISTRY_REQUESTS: "ClientRequests",
  COMMON_HEADERS: ["id", "createdAt", "updatedAt", "updatedBy", "deleted"],
  REGISTRY_HEADERS: [
    "id",
    "propertyId",
    "spreadsheetId",
    "driveFolderId",
    "ownerEmail",
    "createdAt",
    "updatedAt",
    "updatedBy",
    "deleted"
  ],
  REGISTRY_USER_HEADERS: [
    "id",
    "createdAt",
    "updatedAt",
    "updatedBy",
    "deleted",
    "email",
    "displayName",
    "privacyNoticeVersion",
    "privacyAcceptedAt"
  ],
  PROPERTY_TABS: {
    Users: ["email", "displayName"],
    Properties: [
      "propertyId",
      "name",
      "currencyCode",
      "timeZoneId",
      "street",
      "city",
      "region",
      "postalCode",
      "archivedAtEpochMillis"
    ],
    Members: ["email", "displayName", "role"],
    Invites: ["codeHash", "role", "expiresAt", "status", "email"],
    AccessRequests: [
      "email",
      "name",
      "phone",
      "unitRequested",
      "inviteId",
      "status",
      "clientRequestId",
      "privacyNoticeVersion",
      "privacyAcceptedAt"
    ],
    Units: ["name", "monthlyDefaultRentMinor", "createdAtEpochMillis", "updatedAtEpochMillis"],
    Tenants: [
      "displayName",
      "email",
      "phone",
      "propertyId",
      "createdAtEpochMillis",
      "updatedAtEpochMillis"
    ],
    Tenancies: [
      "propertyId",
      "unitId",
      "moveInDate",
      "moveOutDate",
      "createdAtEpochMillis",
      "updatedAtEpochMillis"
    ],
    TenancyTenantLinks: ["tenancyId", "tenantId", "moveInDate", "moveOutDate"],
    TenantRentShareVersions: [
      "tenancyId",
      "tenancyTenantLinkId",
      "effectiveFromDate",
      "effectiveToDate",
      "amountPerCycleMinor"
    ],
    RentScheduleVersions: [
      "seriesId",
      "tenancyId",
      "amountPerCycleMinor",
      "cadence",
      "firstDueDate",
      "firstPeriodStartDate",
      "firstPeriodEndDate",
      "effectiveFromDate",
      "effectiveToDate",
      "createdAtEpochMillis"
    ],
    AdditionalChargeRuleVersions: [
      "seriesId",
      "tenancyId",
      "description",
      "amountPerOccurrenceMinor",
      "cadence",
      "firstDueDate",
      "effectiveFromDate",
      "effectiveToDate",
      "createdAtEpochMillis"
    ],
    Charges: [
      "tenancyId",
      "kind",
      "status",
      "description",
      "amountMinor",
      "dueDate",
      "propertyId",
      "scheduleVersionId",
      "occurrenceKey",
      "periodStartDate",
      "periodEndDate",
      "originalChargeId",
      "correctionReason",
      "createdAtEpochMillis",
      "postedAtEpochMillis"
    ],
    ChargeAllocations: ["chargeId", "tenantId", "amountMinor"],
    Invoices: [
      "tenancyId",
      "tenantId",
      "invoiceNumber",
      "status",
      "issueDate",
      "dueDate",
      "coveredStartDate",
      "coveredEndDate",
      "totalAmountMinor",
      "settingsJson",
      "voidReason",
      "replacementInvoiceId",
      "generationKey",
      "updatedAtEpochMillis"
    ],
    InvoiceLines: ["invoiceId", "chargeId", "tenantId", "amountMinor", "description"],
    Counters: ["propertyId", "year", "nextValue"],
    Payments: ["tenantId", "amountMinor", "paidAt", "method", "status"],
    PaymentProofs: ["tenantId", "amountMinor", "paidAt", "method", "status"],
    Expenses: ["categoryId", "vendorId", "amountMinor", "date"],
    RecurringExpenses: ["categoryId", "vendorId", "amountMinor", "cadence"],
    Categories: ["name", "kind"],
    Vendors: ["name", "phone", "email"],
    MaintenanceRequests: ["unitId", "tenantId", "description", "status"],
    MeterReadings: ["unitId", "meterType", "reading", "readAt"],
    Settings: ["key", "value"],
    Notifications: ["email", "kind", "message", "readAt"],
    AuditLog: ["actorEmail", "action", "recordType", "recordId", "details"],
    ClientRequests: ["clientRequestId", "endpoint", "actorEmail", "requestHash", "responseJson"]
  }
};

RentEase.Schema.headersFor = function (tabName) {
  var columns = RentEase.Schema.PROPERTY_TABS[tabName];
  if (!columns) throw new Error("Unknown property tab: " + tabName);
  return RentEase.Schema.COMMON_HEADERS.concat(columns);
};
