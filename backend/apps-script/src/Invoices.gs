var RentEase = RentEase || {};

RentEase.Invoices = (function () {
  var SETTINGS_KEY = "invoiceDefaults";
  var TEMPLATES = ["CLASSIC", "MODERN", "MINIMAL"];
  var ACCENT_COLORS = ["#1565C0", "#00897B", "#6D4C41", "#5E35B1", "#EF6C00"];
  var MIME_TYPES = ["image/png", "image/jpeg"];
  var MAX_ASSET_BYTES = 1024 * 1024;
  var INVOICE_FIELDS = [
    "tenancyId", "tenantId", "invoiceNumber", "status", "issueDate", "dueDate",
    "coveredStartDate", "coveredEndDate", "totalAmountMinor", "settingsJson",
    "voidReason", "replacementInvoiceId", "generationKey", "updatedAtEpochMillis"
  ];
  var LINE_FIELDS = ["invoiceId", "chargeId", "tenantId", "amountMinor", "description"];

  function getSettings(mapping) {
    var stored = readSetting(mapping, SETTINGS_KEY);
    if (!stored) return defaultSettings(mapping);
    try {
      return normalizeSettings(mapping, JSON.parse(String(stored.value)), false);
    } catch (error) {
      throw apiError("INVOICE_SETTINGS_INVALID", "Stored invoice settings are invalid.", 503);
    }
  }

  function saveSettings(mapping, actor, value) {
    var settings = normalizeSettings(mapping, value, true);
    writeSetting(mapping, SETTINGS_KEY, JSON.stringify(settings), actor.email);
    return settings;
  }

  function saveAsset(mapping, actor, payload) {
    var type = String(payload.assetType || "");
    if (type !== "logo" && type !== "signature") {
      throw apiError("ASSET_TYPE_INVALID", "Choose a logo or signature asset.", 400);
    }
    var mimeType = String(payload.mimeType || "").toLowerCase();
    if (MIME_TYPES.indexOf(mimeType) < 0) {
      throw apiError("ASSET_TYPE_INVALID", "Only PNG and JPEG invoice assets are supported.", 400);
    }
    var encoded = String(payload.base64Data || "");
    if (!encoded || !/^[A-Za-z0-9+/]+={0,2}$/.test(encoded) ||
        encoded.length > Math.ceil(MAX_ASSET_BYTES * 4 / 3) + 8) {
      throw apiError("ASSET_SIZE_INVALID", "Invoice asset data is invalid or too large.", 400);
    }
    var bytes;
    try {
      bytes = Utilities.base64Decode(encoded);
    } catch (error) {
      throw apiError("ASSET_SIZE_INVALID", "Invoice asset data is invalid.", 400);
    }
    if (!bytes.length || bytes.length > MAX_ASSET_BYTES) {
      throw apiError("ASSET_SIZE_INVALID", "Invoice assets must be smaller than 1 MiB.", 400);
    }
    var fileName = type + "-" + Utilities.getUuid() + (mimeType === "image/png" ? ".png" : ".jpg");
    var blob = Utilities.newBlob(bytes, mimeType, fileName);
    var file = DriveApp.getFolderById(mapping.driveFolderId).createFile(blob);
    return {
      assetId: file.getId(),
      assetType: type,
      mimeType: mimeType,
      name: fileName
    };
  }

  function getAsset(mapping, assetId) {
    var id = String(assetId || "");
    var settings = getSettings(mapping);
    if (!id || !assetReferenced(mapping, settings, id)) {
      throw apiError("ASSET_NOT_FOUND", "Invoice asset was not found.", 404);
    }
    var file;
    try {
      file = DriveApp.getFileById(id);
    } catch (error) {
      throw apiError("ASSET_NOT_FOUND", "Invoice asset was not found.", 404);
    }
    if (!hasParentFolder(file, mapping.driveFolderId)) {
      throw apiError("ASSET_NOT_FOUND", "Invoice asset was not found.", 404);
    }
    var blob = file.getBlob();
    var bytes = blob.getBytes();
    if (bytes.length > MAX_ASSET_BYTES || MIME_TYPES.indexOf(blob.getContentType()) < 0) {
      throw apiError("ASSET_INVALID", "Invoice asset is not a supported image.", 409);
    }
    return {
      assetId: id,
      mimeType: blob.getContentType(),
      base64Data: Utilities.base64Encode(bytes)
    };
  }

  function saveDraft(mapping, actor, payload) {
    var invoice = payload.invoice;
    var lines = payload.lines;
    if (!invoice || typeof invoice !== "object" || Array.isArray(invoice) || !Array.isArray(lines)) {
      throw apiError("INVOICE_INVALID", "An invoice draft and its lines are required.", 400);
    }
    requireOnlyKeys(invoice, [
      "id", "propertyId", "tenancyId", "tenantId", "status", "issueDate", "dueDate",
      "coveredStartDate", "coveredEndDate", "generationKey", "deleted", "settings"
    ]);
    var id = requiredId(invoice.id, "invoice ID");
    var normalized = normalizeDraft(mapping, invoice, lines);
    var sheet = getSheet(mapping, "Invoices");
    var allInvoices = readRows(sheet);
    var index = allInvoices.findIndex(function (row) { return String(row.id) === id; });
    var existing = index < 0 ? null : allInvoices[index];
    if (existing && String(existing.status) !== "DRAFT") {
      throw apiError("INVOICE_IMMUTABLE", "Issued or void invoices cannot be edited.", 409);
    }
    if (invoice.deleted === true || String(invoice.deleted).toLowerCase() === "true") {
      if (!existing) return { id: id, deleted: true };
      setDeleted(sheet, "Invoices", index + 2, existing, actor.email);
      setInvoiceLinesDeleted(mapping, id, actor.email);
      return { id: id, deleted: true };
    }
    if (normalized.generationKey) {
      var collision = allInvoices.find(function (row) {
        return String(row.generationKey || "") === normalized.generationKey &&
          String(row.id) !== id &&
          String(row.deleted).toLowerCase() !== "true" &&
          String(row.status) !== "VOID";
      });
      if (collision) {
        throw apiError("DUPLICATE_GENERATED_INVOICE", "A draft already exists for this billing cycle.", 409);
      }
    }

    var now = Date.now();
    var valuesByHeader = Object.assign({}, existing || {}, normalized, {
      id: id,
      createdAt: existing ? existing.createdAt : new Date(now).toISOString(),
      updatedAt: new Date(now).toISOString(),
      updatedBy: actor.email,
      deleted: false,
      updatedAtEpochMillis: now
    });
    writeRecord(sheet, "Invoices", index, valuesByHeader);
    writeInvoiceLines(mapping, actor.email, id, normalized.lines);
    return {
      invoice: invoiceRecord(valuesByHeader),
      lines: listLines(mapping, id)
    };
  }

  function issue(mapping, actor, invoiceId) {
    var id = requiredId(invoiceId, "invoice ID");
    var sheet = getSheet(mapping, "Invoices");
    var rows = readRows(sheet);
    var index = rows.findIndex(function (row) { return String(row.id) === id; });
    if (index < 0) throw apiError("INVOICE_NOT_FOUND", "Invoice was not found.", 404);
    var invoice = rows[index];
    if (String(invoice.status) === "ISSUED") return invoiceRecord(invoice);
    if (String(invoice.status) !== "DRAFT" ||
        String(invoice.deleted).toLowerCase() === "true") {
      throw apiError("INVOICE_NOT_ISSUABLE", "Only an active invoice draft can be issued.", 409);
    }
    var lines = listLines(mapping, id);
    if (!lines.length) throw apiError("INVOICE_EMPTY", "Add at least one charge before issuing.", 400);
    var total = 0;
    lines.forEach(function (line) {
      var charge = requireParent(mapping, "Charges", line.chargeId, "Charge");
      if (String(charge.tenancyId) !== String(invoice.tenancyId) ||
          String(charge.status) !== "POSTED") {
        throw apiError("CHARGES_NOT_POSTED", "All invoice charges must be posted before issue.", 409);
      }
      validateLineAllocation(mapping, invoice, line, charge);
      total = safeAdd(total, Number(line.amountMinor));
      if (hasIssuedAllocation(mapping, id, line.chargeId, line.tenantId)) {
        throw apiError(
          "ALLOCATION_ALREADY_INVOICED",
          "A posted charge allocation can appear on only one active invoice.",
          409
        );
      }
    });
    var issueDate = requireIsoDate(invoice.issueDate, "issueDate");
    var dueDate = requireIsoDate(invoice.dueDate, "dueDate");
    if (dueDate < issueDate) {
      throw apiError("INVOICE_DATES_INVALID", "The due date cannot precede the issue date.", 400);
    }
    var year = issueDate.slice(0, 4);
    var sequence = nextSequence(mapping, year);
    var updated = Object.assign({}, invoice, {
      invoiceNumber: formatInvoiceNumber(year, sequence),
      status: "ISSUED",
      totalAmountMinor: total,
      updatedAt: new Date().toISOString(),
      updatedAtEpochMillis: Date.now(),
      updatedBy: actor.email
    });
    writeRecord(sheet, "Invoices", index, updated);
    writeCounter(mapping, actor.email, year, sequence + 1);
    return invoiceRecord(updated);
  }

  function voidInvoice(mapping, actor, invoiceId, reason, replacementInvoiceId) {
    var id = requiredId(invoiceId, "invoice ID");
    var text = requiredText(reason, "reason", 500);
    var sheet = getSheet(mapping, "Invoices");
    var rows = readRows(sheet);
    var index = rows.findIndex(function (row) { return String(row.id) === id; });
    if (index < 0) throw apiError("INVOICE_NOT_FOUND", "Invoice was not found.", 404);
    var invoice = rows[index];
    if (String(invoice.status) === "VOID") return invoiceRecord(invoice);
    if (String(invoice.status) !== "ISSUED") {
      throw apiError("INVOICE_NOT_VOIDABLE", "Only an issued invoice can be voided.", 409);
    }
    var replacement = String(replacementInvoiceId || "");
    if (replacement && replacement === id) {
      throw apiError("INVOICE_REPLACEMENT_INVALID", "An invoice cannot replace itself.", 400);
    }
    if (replacement) {
      var replacementInvoice = rows.find(function (row) {
        return String(row.id) === replacement;
      });
      if (!replacementInvoice ||
          String(replacementInvoice.status) !== "DRAFT" ||
          String(replacementInvoice.deleted).toLowerCase() === "true" ||
          String(replacementInvoice.propertyId) !== String(invoice.propertyId) ||
          String(replacementInvoice.tenancyId) !== String(invoice.tenancyId) ||
          String(replacementInvoice.tenantId) !== String(invoice.tenantId)) {
        throw apiError(
          "INVOICE_REPLACEMENT_INVALID",
          "Replacement must be an active draft for the same tenant and tenancy.",
          409
        );
      }
    }
    var updated = Object.assign({}, invoice, {
      status: "VOID",
      voidReason: text,
      replacementInvoiceId: replacement,
      updatedAt: new Date().toISOString(),
      updatedAtEpochMillis: Date.now(),
      updatedBy: actor.email
    });
    writeRecord(sheet, "Invoices", index, updated);
    return invoiceRecord(updated);
  }

  function listRecords(mapping, payload) {
    var since = payload && payload.sinceEpochMillis != null
      ? Number(payload.sinceEpochMillis)
      : null;
    if (since != null && (!Number.isSafeInteger(since) || since < 0)) {
      throw apiError("CURSOR_INVALID", "Invoice sync cursor is invalid.", 400);
    }
    var invoices = readRows(getSheet(mapping, "Invoices"))
      .filter(function (row) {
        return since == null
          ? String(row.deleted).toLowerCase() !== "true"
          : rowEpoch(row) >= since;
      })
      .map(invoiceRecord);
    var lines = readRows(getSheet(mapping, "InvoiceLines"))
      .filter(function (row) {
        return since == null
          ? String(row.deleted).toLowerCase() !== "true"
          : rowEpoch(row) >= since;
      })
      .map(lineRecord);
    var cursor = Date.now();
    return {
      records: { invoices: invoices, invoiceLines: lines },
      settings: getSettings(mapping),
      nextCursorEpochMillis: cursor
    };
  }

  function getTenantPaymentInfo(mapping) {
    var settings = getSettings(mapping);
    return {
      paymentInfo: {
        qrText: settings.qrText,
        instructions: settings.paymentInstructions,
        currencyCode: settings.currencyCode
      }
    };
  }

  function saveTenantPaymentInfo(mapping, actor, payload) {
    var settings = getSettings(mapping);
    settings.qrText = limitedText(payload.qrText, "QR text", 1024);
    settings.paymentInstructions = limitedText(payload.instructions, "payment instructions", 1200);
    settings = normalizeSettings(mapping, settings, true);
    writeSetting(mapping, SETTINGS_KEY, JSON.stringify(settings), actor.email);
    return {
      paymentInfo: {
        qrText: settings.qrText,
        instructions: settings.paymentInstructions,
        currencyCode: settings.currencyCode
      }
    };
  }

  function listTenantRecords(mapping, email) {
    var approvedRequests = readRows(getSheet(mapping, "AccessRequests")).filter(function (row) {
      return String(row.status || "").toUpperCase() === "APPROVED" &&
        RentEase.Registry.normalizeEmail(row.email) === RentEase.Registry.normalizeEmail(email) &&
        String(row.deleted).toLowerCase() !== "true";
    });
    var tenantIds = {};
    approvedRequests.forEach(function (row) {
      if (row.tenantId) tenantIds[String(row.tenantId)] = true;
    });
    var result = listRecords(mapping, {});
    var invoices = result.records.invoices.filter(function (invoice) {
      return invoice.status === "ISSUED" &&
        String(invoice.deleted).toLowerCase() !== "true" &&
        tenantIds[String(invoice.tenantId)];
    });
    var invoiceIds = {};
    invoices.forEach(function (invoice) { invoiceIds[String(invoice.id)] = true; });
    return {
      records: {
        invoices: invoices,
        invoiceLines: result.records.invoiceLines.filter(function (line) {
          return invoiceIds[String(line.invoiceId)] &&
            String(line.deleted).toLowerCase() !== "true";
        })
      },
      settings: result.settings
    };
  }

  function normalizeDraft(mapping, invoice, lines) {
    if (String(invoice.propertyId || "") !== mapping.propertyId) {
      throw apiError("PROPERTY_MISMATCH", "Invoice belongs to another property.", 403);
    }
    if (String(invoice.status || "DRAFT") !== "DRAFT") {
      throw apiError("INVOICE_INVALID", "New and editable invoices must be drafts.", 400);
    }
    var tenancy = requireParent(mapping, "Tenancies", invoice.tenancyId, "Tenancy");
    var tenant = requireParent(mapping, "Tenants", invoice.tenantId, "Tenant");
    if (String(tenancy.propertyId) !== mapping.propertyId ||
        String(tenant.propertyId) !== mapping.propertyId) {
      throw apiError("PROPERTY_MISMATCH", "Invoice tenant or tenancy belongs to another property.", 403);
    }
    var issueDate = requireIsoDate(invoice.issueDate, "issueDate");
    var dueDate = requireIsoDate(invoice.dueDate, "dueDate");
    var coveredStartDate = requireIsoDate(invoice.coveredStartDate, "coveredStartDate");
    var coveredEndDate = requireIsoDate(invoice.coveredEndDate, "coveredEndDate");
    if (dueDate < issueDate || coveredEndDate < coveredStartDate) {
      throw apiError("INVOICE_DATES_INVALID", "Invoice and coverage date ranges are invalid.", 400);
    }
    var generationKey = String(invoice.generationKey || "");
    if (generationKey.length > 240) {
      throw apiError("INVOICE_INVALID", "Invoice generation key is too long.", 400);
    }
    var normalizedLines = [];
    var seen = {};
    var total = 0;
    lines.forEach(function (line) {
      if (!line || typeof line !== "object" || Array.isArray(line)) {
        throw apiError("INVOICE_LINE_INVALID", "An invoice line is invalid.", 400);
      }
      requireOnlyKeys(line, ["chargeId", "tenantId", "amountMinor"]);
      if (String(line.tenantId || invoice.tenantId) !== String(invoice.tenantId)) {
        throw apiError("INVOICE_LINE_INVALID", "Invoice lines must belong to the invoice tenant.", 400);
      }
      var chargeId = requiredId(line.chargeId, "charge ID");
      if (seen[chargeId]) {
        throw apiError("INVOICE_LINE_DUPLICATE", "A charge can appear only once on an invoice.", 400);
      }
      seen[chargeId] = true;
      var charge = requireParent(mapping, "Charges", chargeId, "Charge");
      validateLineAllocation(mapping, invoice, {
        chargeId: chargeId,
        tenantId: String(invoice.tenantId),
        amountMinor: line.amountMinor
      }, charge);
      var amount = Number(line.amountMinor);
      total = safeAdd(total, amount);
      normalizedLines.push({
        chargeId: chargeId,
        tenantId: String(invoice.tenantId),
        amountMinor: amount,
        description: String(charge.description || "")
      });
    });
    var settings = lineSettings(mapping, invoice);
    return {
      propertyId: mapping.propertyId,
      tenancyId: String(invoice.tenancyId),
      tenantId: String(invoice.tenantId),
      invoiceNumber: "",
      status: "DRAFT",
      issueDate: issueDate,
      dueDate: dueDate,
      coveredStartDate: coveredStartDate,
      coveredEndDate: coveredEndDate,
      totalAmountMinor: total,
      settingsJson: JSON.stringify(settings),
      voidReason: "",
      replacementInvoiceId: "",
      generationKey: generationKey,
      lines: normalizedLines
    };
  }

  function lineSettings(mapping, invoice) {
    if (invoice.settings && typeof invoice.settings === "object" && !Array.isArray(invoice.settings)) {
      return normalizeSettings(mapping, invoice.settings, true);
    }
    return getSettings(mapping);
  }

  function validateLineAllocation(mapping, invoice, line, charge) {
    if (String(charge.propertyId) !== mapping.propertyId ||
        String(charge.tenancyId) !== String(invoice.tenancyId)) {
      throw apiError("INVOICE_LINE_INVALID", "Invoice line charge does not belong to this tenancy.", 400);
    }
    var allocation = readRows(getSheet(mapping, "ChargeAllocations")).find(function (row) {
      return String(row.chargeId) === String(line.chargeId) &&
        String(row.tenantId) === String(line.tenantId) &&
        String(row.deleted).toLowerCase() !== "true";
    });
    if (!allocation || Number(allocation.amountMinor) !== Number(line.amountMinor) ||
        !Number.isSafeInteger(Number(line.amountMinor)) || Number(line.amountMinor) === 0) {
      throw apiError("INVOICE_LINE_INVALID", "Invoice line must match an existing tenant charge allocation.", 400);
    }
  }

  function hasIssuedAllocation(mapping, invoiceId, chargeId, tenantId) {
    var activeIds = {};
    readRows(getSheet(mapping, "Invoices")).forEach(function (invoice) {
      if (String(invoice.id) !== invoiceId &&
          String(invoice.status) === "ISSUED" &&
          String(invoice.deleted).toLowerCase() !== "true") {
        activeIds[String(invoice.id)] = true;
      }
    });
    return readRows(getSheet(mapping, "InvoiceLines")).some(function (line) {
      return activeIds[String(line.invoiceId)] &&
        String(line.deleted).toLowerCase() !== "true" &&
        String(line.chargeId) === String(chargeId) &&
        String(line.tenantId) === String(tenantId);
    });
  }

  function nextSequence(mapping, year) {
    var max = 0;
    readRows(getSheet(mapping, "Invoices")).forEach(function (row) {
      var match = /^INV-(\d{4})-(\d+)$/.exec(String(row.invoiceNumber || ""));
      if (match && match[1] === year) max = Math.max(max, Number(match[2]));
    });
    return max + 1;
  }

  function writeCounter(mapping, actorEmail, year, nextValue) {
    var sheet = getSheet(mapping, "Counters");
    var rows = readRows(sheet);
    var index = rows.findIndex(function (row) {
      return String(row.propertyId) === mapping.propertyId && String(row.year) === year;
    });
    var now = Date.now();
    var value = {
      id: index < 0 ? Utilities.getUuid() : rows[index].id,
      propertyId: mapping.propertyId,
      year: year,
      nextValue: nextValue,
      createdAt: index < 0 ? new Date(now).toISOString() : rows[index].createdAt,
      updatedAt: new Date(now).toISOString(),
      updatedBy: actorEmail,
      deleted: false
    };
    writeRecord(sheet, "Counters", index, value);
  }

  function writeInvoiceLines(mapping, actorEmail, invoiceId, lines) {
    var sheet = getSheet(mapping, "InvoiceLines");
    var rows = readRows(sheet);
    var existing = rows.map(function (row, index) {
      return { row: row, index: index };
    }).filter(function (item) { return String(item.row.invoiceId) === invoiceId; });
    var now = Date.now();
    var retained = {};
    lines.forEach(function (line) {
      var previous = existing.find(function (item) {
        return String(item.row.chargeId) === line.chargeId &&
          String(item.row.tenantId) === line.tenantId;
      });
      var record = Object.assign({}, previous ? previous.row : {}, line, {
        id: previous ? previous.row.id : Utilities.getUuid(),
        invoiceId: invoiceId,
        createdAt: previous ? previous.row.createdAt : new Date(now).toISOString(),
        updatedAt: new Date(now).toISOString(),
        updatedBy: actorEmail,
        updatedAtEpochMillis: now,
        deleted: false
      });
      writeRecord(sheet, "InvoiceLines", previous ? previous.index : -1, record);
      retained[line.chargeId + "\u001f" + line.tenantId] = true;
    });
    existing.forEach(function (item) {
      var key = String(item.row.chargeId) + "\u001f" + String(item.row.tenantId);
      if (!retained[key] && String(item.row.deleted).toLowerCase() !== "true") {
        setDeleted(sheet, "InvoiceLines", item.index + 2, item.row, actorEmail);
      }
    });
  }

  function setInvoiceLinesDeleted(mapping, invoiceId, actorEmail) {
    var sheet = getSheet(mapping, "InvoiceLines");
    readRows(sheet).forEach(function (row, index) {
      if (String(row.invoiceId) === invoiceId && String(row.deleted).toLowerCase() !== "true") {
        setDeleted(sheet, "InvoiceLines", index + 2, row, actorEmail);
      }
    });
  }

  function setDeleted(sheet, tabName, rowNumber, existing, actorEmail) {
    var updated = Object.assign({}, existing, {
      deleted: true,
      updatedAt: new Date().toISOString(),
      updatedAtEpochMillis: Date.now(),
      updatedBy: actorEmail
    });
    writeRecord(sheet, tabName, rowNumber - 2, updated);
  }

  function writeRecord(sheet, tabName, index, record) {
    var headers = RentEase.Schema.headersFor(tabName);
    var values = headers.map(function (header) { return record[header] == null ? "" : record[header]; });
    var rowNumber = index < 0 ? sheet.getLastRow() + 1 : index + 2;
    sheet.getRange(rowNumber, 1, 1, headers.length).setValues([values]);
  }

  function listLines(mapping, invoiceId) {
    return readRows(getSheet(mapping, "InvoiceLines"))
      .filter(function (row) {
        return String(row.invoiceId) === invoiceId &&
          String(row.deleted).toLowerCase() !== "true";
      })
      .map(lineRecord);
  }

  function invoiceRecord(row) {
    return {
      id: String(row.id),
      propertyId: String(row.propertyId || ""),
      tenancyId: String(row.tenancyId || ""),
      tenantId: String(row.tenantId || ""),
      invoiceNumber: String(row.invoiceNumber || ""),
      status: String(row.status || "DRAFT"),
      issueDate: dateCell(row.issueDate),
      dueDate: dateCell(row.dueDate),
      coveredStartDate: dateCell(row.coveredStartDate),
      coveredEndDate: dateCell(row.coveredEndDate),
      totalAmountMinor: Number(row.totalAmountMinor || 0),
      settingsJson: String(row.settingsJson || ""),
      voidReason: String(row.voidReason || ""),
      replacementInvoiceId: String(row.replacementInvoiceId || ""),
      generationKey: String(row.generationKey || ""),
      createdAtEpochMillis: row.createdAtEpochMillis == null
        ? Date.parse(String(row.createdAt || "")) || 0
        : Number(row.createdAtEpochMillis),
      updatedAtEpochMillis: rowEpoch(row),
      deleted: String(row.deleted).toLowerCase() === "true"
    };
  }

  function lineRecord(row) {
    return {
      id: String(row.id || ""),
      invoiceId: String(row.invoiceId || ""),
      chargeId: String(row.chargeId || ""),
      tenantId: String(row.tenantId || ""),
      amountMinor: Number(row.amountMinor || 0),
      description: String(row.description || ""),
      updatedAtEpochMillis: rowEpoch(row),
      deleted: String(row.deleted).toLowerCase() === "true"
    };
  }

  function normalizeSettings(mapping, value, verifyAssets) {
    if (!value || typeof value !== "object" || Array.isArray(value)) {
      throw apiError("INVOICE_SETTINGS_INVALID", "Invoice settings must be an object.", 400);
    }
    var template = String(value.template || "CLASSIC").toUpperCase();
    var accentColor = String(value.accentColor || "#1565C0").toUpperCase();
    var currencyDisplay = String(value.currencyDisplay || "CODE").toUpperCase();
    var paperSize = String(value.paperSize || "A4").toUpperCase();
    if (TEMPLATES.indexOf(template) < 0 ||
        ACCENT_COLORS.indexOf(accentColor) < 0 ||
        ["SYMBOL", "CODE"].indexOf(currencyDisplay) < 0 ||
        ["A4", "LETTER"].indexOf(paperSize) < 0) {
      throw apiError("INVOICE_SETTINGS_INVALID", "A template, color, currency display, or paper size is invalid.", 400);
    }
    var settings = {
      template: template,
      accentColor: accentColor,
      currencyDisplay: currencyDisplay,
      currencyCode: propertyCurrency(mapping),
      contactName: limitedText(value.contactName, "contact name", 120),
      contactEmail: limitedText(value.contactEmail, "contact email", 254),
      contactPhone: limitedText(value.contactPhone, "contact phone", 60),
      paymentInstructions: limitedText(value.paymentInstructions, "payment instructions", 1200),
      qrText: limitedText(value.qrText, "QR text", 1024),
      footer: limitedText(value.footer, "footer", 1000),
      paperSize: paperSize,
      logoAssetId: String(value.logoAssetId || ""),
      signatureAssetId: String(value.signatureAssetId || "")
    };
    if (settings.contactEmail &&
        !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(settings.contactEmail)) {
      throw apiError("INVOICE_SETTINGS_INVALID", "Contact email is invalid.", 400);
    }
    if (verifyAssets) {
      [settings.logoAssetId, settings.signatureAssetId].filter(Boolean).forEach(function (assetId) {
        var file;
        try {
          file = DriveApp.getFileById(assetId);
        } catch (error) {
          throw apiError("ASSET_NOT_FOUND", "An invoice asset was not found.", 400);
        }
        if (!hasParentFolder(file, mapping.driveFolderId)) {
          throw apiError("ASSET_NOT_FOUND", "An invoice asset is outside this property folder.", 403);
        }
      });
    }
    return settings;
  }

  function defaultSettings(mapping) {
    return {
      template: "CLASSIC",
      accentColor: "#1565C0",
      currencyDisplay: "CODE",
      currencyCode: propertyCurrency(mapping),
      contactName: "",
      contactEmail: "",
      contactPhone: "",
      paymentInstructions: "",
      qrText: "",
      footer: "",
      paperSize: "A4",
      logoAssetId: "",
      signatureAssetId: ""
    };
  }

  function propertyCurrency(mapping) {
    var row = readRows(getSheet(mapping, "Properties")).find(function (item) {
      return String(item.propertyId) === mapping.propertyId;
    });
    return String(row && row.currencyCode || "PHP");
  }

  function readSetting(mapping, key) {
    return readRows(getSheet(mapping, "Settings")).find(function (row) {
      return String(row.key) === key && String(row.deleted).toLowerCase() !== "true";
    }) || null;
  }

  function writeSetting(mapping, key, value, actorEmail) {
    var sheet = getSheet(mapping, "Settings");
    var rows = readRows(sheet);
    var index = rows.findIndex(function (row) { return String(row.key) === key; });
    var now = Date.now();
    writeRecord(sheet, "Settings", index, {
      id: index < 0 ? Utilities.getUuid() : rows[index].id,
      createdAt: index < 0 ? new Date(now).toISOString() : rows[index].createdAt,
      updatedAt: new Date(now).toISOString(),
      updatedBy: actorEmail,
      deleted: false,
      key: key,
      value: value
    });
  }

  function requireParent(mapping, tabName, id, label) {
    var row = readRows(getSheet(mapping, tabName)).find(function (item) {
      return String(item.id) === String(id) &&
        String(item.deleted).toLowerCase() !== "true";
    });
    if (!row) throw apiError("INVOICE_REFERENCE_NOT_FOUND", label + " was not found.", 404);
    return row;
  }

  function getSheet(mapping, tabName) {
    var sheet = SpreadsheetApp.openById(mapping.spreadsheetId).getSheetByName(tabName);
    if (!sheet) throw apiError("PROPERTY_NOT_READY", tabName + " tab is missing.", 503);
    return sheet;
  }

  function readRows(sheet) {
    var lastRow = sheet.getLastRow();
    var lastColumn = sheet.getLastColumn();
    if (lastRow < 2 || lastColumn < 1) return [];
    var values = sheet.getRange(1, 1, lastRow, lastColumn).getValues();
    var headers = values[0].map(String);
    return values.slice(1).map(function (row) {
      var item = {};
      headers.forEach(function (header, index) { item[header] = row[index]; });
      return item;
    });
  }

  function hasParentFolder(file, folderId) {
    var parents = file.getParents();
    while (parents.hasNext()) {
      if (String(parents.next().getId()) === String(folderId)) return true;
    }
    return false;
  }

  function assetReferenced(mapping, settings, assetId) {
    if ([settings.logoAssetId, settings.signatureAssetId].indexOf(assetId) >= 0) return true;
    return readRows(getSheet(mapping, "Invoices")).some(function (row) {
      if (String(row.deleted).toLowerCase() === "true" || !row.settingsJson) return false;
      try {
        var snapshot = JSON.parse(String(row.settingsJson));
        return [snapshot.logoAssetId, snapshot.signatureAssetId].indexOf(assetId) >= 0;
      } catch (error) {
        return false;
      }
    });
  }

  function limitedText(value, label, maxLength) {
    var text = String(value || "").trim();
    if (text.length > maxLength) {
      throw apiError("INVOICE_SETTINGS_INVALID", "Invoice " + label + " is too long.", 400);
    }
    return text;
  }

  function requiredText(value, label, maxLength) {
    var text = String(value || "").trim();
    if (!text || text.length > maxLength) {
      throw apiError("INVOICE_INVALID", "A valid invoice " + label + " is required.", 400);
    }
    return text;
  }

  function requiredId(value, label) {
    var id = String(value || "");
    if (!/^[A-Za-z0-9_-]{1,128}$/.test(id)) {
      throw apiError("INVOICE_INVALID", "A valid " + label + " is required.", 400);
    }
    return id;
  }

  function requireOnlyKeys(value, allowed) {
    Object.keys(value).forEach(function (key) {
      if (allowed.indexOf(key) < 0) {
        throw apiError("INVOICE_INVALID", "Unexpected invoice field: " + key, 400);
      }
    });
  }

  function requireIsoDate(value, label) {
    var text = String(value || "");
    if (!/^\d{4}-\d{2}-\d{2}$/.test(text) ||
        isNaN(Date.parse(text + "T00:00:00Z")) ||
        new Date(text + "T00:00:00Z").toISOString().slice(0, 10) !== text) {
      throw apiError("INVOICE_DATES_INVALID", "Invoice " + label + " must be an ISO date.", 400);
    }
    return text;
  }

  function safeAdd(left, right) {
    var total = left + right;
    if (!Number.isSafeInteger(total)) {
      throw apiError("INVOICE_TOTAL_INVALID", "Invoice total exceeds the supported money range.", 400);
    }
    return total;
  }

  function formatInvoiceNumber(year, sequence) {
    return "INV-" + year + "-" + ("0000" + sequence).slice(-4);
  }

  function rowEpoch(row) {
    return Number(row.updatedAtEpochMillis || Date.parse(String(row.updatedAt || "")) || 0);
  }

  function dateCell(value) {
    if (value instanceof Date) return Utilities.formatDate(value, "UTC", "yyyy-MM-dd");
    return String(value || "");
  }

  return {
    getSettings: getSettings,
    saveSettings: saveSettings,
    saveAsset: saveAsset,
    getAsset: getAsset,
    saveDraft: saveDraft,
    issue: issue,
    voidInvoice: voidInvoice,
    listRecords: listRecords,
    getTenantPaymentInfo: getTenantPaymentInfo,
    saveTenantPaymentInfo: saveTenantPaymentInfo,
    listTenantRecords: listTenantRecords
  };
})();
