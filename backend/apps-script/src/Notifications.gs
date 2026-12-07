var RentEase = RentEase || {};

RentEase.Notifications = (function () {
  function notifyPropertyMembers(mapping, kind, recordId, message) {
    var spreadsheet = SpreadsheetApp.openById(mapping.spreadsheetId);
    var sheet = spreadsheet.getSheetByName("Members");
    if (!sheet) throw apiError("PROPERTY_NOT_READY", "Property Members tab is missing.", 503);
    var emails = readRows(sheet)
      .filter(function (row) {
        return String(row.deleted).toLowerCase() !== "true";
      })
      .map(function (row) { return RentEase.Registry.normalizeEmail(row.email); })
      .filter(function (email, index, values) { return email && values.indexOf(email) === index; });
    notifyEmails(mapping, emails, kind, "PROPERTY", recordId, message);
  }

  function notifyEmail(mapping, email, kind, recordType, recordId, message) {
    notifyEmails(
      mapping,
      [RentEase.Registry.normalizeEmail(email)],
      kind,
      recordType,
      recordId,
      message
    );
  }

  function notifyEmails(mapping, emails, kind, recordType, recordId, message) {
    var sheet = getSheet(mapping, "Notifications");
    var now = Date.now();
    var existing = readRows(sheet);
    var normalized = emails.filter(function (email, index, values) {
      return email && values.indexOf(email) === index;
    });
    normalized.forEach(function (email) {
      var alreadyExists = existing.some(function (row) {
        return RentEase.Registry.normalizeEmail(row.email) === email &&
          String(row.kind) === String(kind || "") &&
          String(row.recordType) === String(recordType || "") &&
          String(row.recordId) === String(recordId || "") &&
          String(row.deleted).toLowerCase() !== "true";
      });
      if (alreadyExists) return;
      appendRow(sheet, {
        id: Utilities.getUuid(),
        createdAt: new Date(now).toISOString(),
        updatedAt: new Date(now).toISOString(),
        updatedBy: "system",
        deleted: false,
        email: email,
        kind: String(kind || ""),
        message: String(message || ""),
        readAt: "",
        recordType: String(recordType || ""),
        recordId: String(recordId || ""),
        createdAtEpochMillis: now,
        updatedAtEpochMillis: now
      });
      existing.push({
        email: email,
        kind: kind,
        recordType: recordType,
        recordId: recordId,
        deleted: false
      });
      sendFallbackEmail(email, kind, message);
    });
  }

  function listForEmail(mapping, email, sinceEpochMillis) {
    var since = sinceEpochMillis == null ? null : Number(sinceEpochMillis);
    if (since != null && (!Number.isSafeInteger(since) || since < 0)) {
      throw apiError("CURSOR_INVALID", "Notification sync cursor is invalid.", 400);
    }
    var normalizedEmail = RentEase.Registry.normalizeEmail(email);
    var records = readRows(getSheet(mapping, "Notifications"))
      .filter(function (row) {
        return RentEase.Registry.normalizeEmail(row.email) === normalizedEmail &&
          String(row.deleted).toLowerCase() !== "true" &&
          (since == null || Number(row.updatedAtEpochMillis || 0) >= since);
      })
      .map(function (row) {
        return {
          id: String(row.id),
          kind: String(row.kind || ""),
          message: String(row.message || ""),
          readAt: String(row.readAt || ""),
          recordType: String(row.recordType || ""),
          recordId: String(row.recordId || ""),
          createdAtEpochMillis: Number(row.createdAtEpochMillis || 0),
          updatedAtEpochMillis: Number(row.updatedAtEpochMillis || 0)
        };
      });
    return { notifications: records, nextCursorEpochMillis: Date.now() };
  }

  function markRead(mapping, email, notificationId) {
    if (!notificationId) throw apiError("NOTIFICATION_REQUIRED", "A notification ID is required.", 400);
    var sheet = getSheet(mapping, "Notifications");
    var rows = readRows(sheet);
    var index = rows.findIndex(function (row) {
      return String(row.id) === String(notificationId) &&
        RentEase.Registry.normalizeEmail(row.email) === RentEase.Registry.normalizeEmail(email) &&
        String(row.deleted).toLowerCase() !== "true";
    });
    if (index < 0) throw apiError("NOTIFICATION_NOT_FOUND", "Notification was not found.", 404);
    if (rows[index].readAt) return { id: String(notificationId), read: true };
    var rowNumber = index + 2;
    var headers = sheet.getRange(1, 1, 1, sheet.getLastColumn()).getValues()[0].map(String);
    var valuesByHeader = rows[index];
    valuesByHeader.readAt = new Date().toISOString();
    valuesByHeader.updatedAt = valuesByHeader.readAt;
    valuesByHeader.updatedAtEpochMillis = Date.now();
    valuesByHeader.updatedBy = RentEase.Registry.normalizeEmail(email);
    sheet.getRange(rowNumber, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return valuesByHeader[header]; })]);
    return { id: String(notificationId), read: true };
  }

  function sendFallbackEmail(email, kind, message) {
    if (String(PropertiesService.getScriptProperties().getProperty(
      "NOTIFICATION_EMAIL_FALLBACK"
    ) || "").toLowerCase() !== "true") return;
    try {
      if (MailApp.getRemainingDailyQuota() < 1) return;
      MailApp.sendEmail({
        to: email,
        subject: "RentEase notification: " + String(kind || "update"),
        body: String(message || "Your RentEase account has an update.")
      });
    } catch (error) {
      console.warn("Optional notification email failed for " + email + ": " + error);
    }
  }

  function getSheet(mapping, name) {
    var sheet = SpreadsheetApp.openById(mapping.spreadsheetId).getSheetByName(name);
    if (!sheet) throw apiError("PROPERTY_NOT_READY", name + " tab is missing.", 503);
    return sheet;
  }

  function readRows(sheet) {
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

  function appendRow(sheet, record) {
    var headers = RentEase.Schema.headersFor("Notifications");
    sheet.getRange(sheet.getLastRow() + 1, 1, 1, headers.length)
      .setValues([headers.map(function (header) { return record[header]; })]);
  }

  return {
    notifyPropertyMembers: notifyPropertyMembers,
    notifyEmail: notifyEmail,
    listForEmail: listForEmail,
    markRead: markRead
  };
})();
