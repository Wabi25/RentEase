var RentEase = RentEase || {};

RentEase.Idempotency = (function () {
  function run(spreadsheet, endpoint, actorEmail, clientRequestId, mutation, requestHash) {
    if (!spreadsheet || !endpoint || !actorEmail ||
        typeof clientRequestId !== "string" || !clientRequestId.trim()) {
      throw apiError("INVALID_REQUEST", "A clientRequestId is required for writes.", 400);
    }

    var lock = LockService.getScriptLock();
    lock.waitLock(30000);
    try {
      var sheet = spreadsheet.getSheetByName("ClientRequests");
      if (!sheet) throw apiError("PROPERTY_NOT_READY", "ClientRequests tab is missing.", 503);
      var existing = findRequest(sheet, clientRequestId.trim());
      if (existing) {
        if (existing.endpoint !== endpoint || existing.actorEmail !== actorEmail) {
          throw apiError("IDEMPOTENCY_CONFLICT", "clientRequestId was already used for another request.", 409);
        }
        if (existing.requestHash && existing.requestHash !== (requestHash || "")) {
          throw apiError("IDEMPOTENCY_CONFLICT", "clientRequestId was reused with different request data.", 409);
        }
        return JSON.parse(existing.responseJson);
      }

      var result = mutation();
      var now = new Date().toISOString();
      var valuesByHeader = {
        id: Utilities.getUuid(),
        createdAt: now,
        updatedAt: now,
        updatedBy: actorEmail,
        deleted: false,
        clientRequestId: clientRequestId.trim(),
        endpoint: endpoint,
        actorEmail: actorEmail,
        requestHash: requestHash || "",
        responseJson: JSON.stringify(result)
      };
      var headers = RentEase.Schema.headersFor("ClientRequests");
      sheet.getRange(sheet.getLastRow() + 1, 1, 1, headers.length)
        .setValues([headers.map(function (header) { return valuesByHeader[header]; })]);
      return result;
    } finally {
      lock.releaseLock();
    }
  }

  function findRequest(sheet, clientRequestId) {
    var lastRow = sheet.getLastRow();
    if (lastRow < 2) return null;
    var values = sheet.getRange(1, 1, lastRow, sheet.getLastColumn()).getValues();
    var headers = values[0].map(String);
    var idIndex = headers.indexOf("clientRequestId");
    if (idIndex < 0) throw apiError("PROPERTY_NOT_READY", "ClientRequests schema is invalid.", 503);
    for (var index = 1; index < values.length; index += 1) {
      if (String(values[index][idIndex]) === clientRequestId) {
        var row = {};
        headers.forEach(function (header, column) { row[header] = values[index][column]; });
        return row;
      }
    }
    return null;
  }

  return { run: run };
})();
