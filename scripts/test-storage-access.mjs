import { randomBytes, randomUUID } from "node:crypto";
import { execSync } from "node:child_process";

function readLocalSupabaseEnvironment() {
  const command =
    process.platform === "win32"
      ? "npx.cmd supabase status --output env"
      : "npx supabase status --output env";
  let output;

  try {
    output = execSync(command, {
      encoding: "utf8",
      stdio: ["ignore", "pipe", "pipe"],
      windowsHide: true,
      timeout: 20_000,
    });
  } catch {
    throw new Error("Could not read local Supabase status; start the local stack first.");
  }

  const values = new Map();
  for (const line of output.split(/\r?\n/)) {
    const match = line.match(/^([A-Z][A-Z0-9_]*)=(?:"([^"]*)"|'([^']*)'|(.+))$/);
    if (match) values.set(match[1], match[2] ?? match[3] ?? match[4]);
  }

  const apiUrl = values.get("API_URL");
  const anonKey = values.get("ANON_KEY");
  const serviceRoleKey = values.get("SERVICE_ROLE_KEY");
  if (!apiUrl || !anonKey || !serviceRoleKey) {
    throw new Error("Local Supabase status did not contain the required API values.");
  }

  const parsedUrl = new URL(apiUrl);
  if (
    parsedUrl.protocol !== "http:" ||
    !["127.0.0.1", "localhost", "::1", "[::1]"].includes(parsedUrl.hostname)
  ) {
    throw new Error("Refusing to send test requests to a non-local Supabase URL.");
  }

  return { apiUrl, anonKey, serviceRoleKey };
}

const { apiUrl, anonKey, serviceRoleKey } = readLocalSupabaseEnvironment();
const checks = [];
const createdUsers = [];
const uploadedObjects = [];
let ownerId;

function check(name, passed) {
  checks.push({ name, passed: Boolean(passed) });
  console.log(`${passed ? "PASS" : "FAIL"} ${name}`);
}

async function request(path, { key, token = key, method = "GET", body, headers = {} }) {
  const requestHeaders = {
    apikey: key,
    authorization: `Bearer ${token}`,
    ...headers,
  };

  let requestBody = body;
  if (body !== undefined && !Buffer.isBuffer(body) && typeof body !== "string") {
    requestHeaders["content-type"] = "application/json";
    requestBody = JSON.stringify(body);
  }

  return fetch(new URL(path, apiUrl), {
    method,
    headers: requestHeaders,
    body: requestBody,
  });
}

async function responseJson(response) {
  try {
    return await response.json();
  } catch {
    return null;
  }
}

async function requireOk(response, label) {
  if (!response.ok) {
    throw new Error(`${label} failed with HTTP ${response.status}.`);
  }
  return responseJson(response);
}

async function createAuthUser(label) {
  const email = `storage-${label}-${randomUUID()}@example.test`;
  const password = randomBytes(32).toString("base64url");
  const created = await requireOk(
    await request("/auth/v1/admin/users", {
      key: serviceRoleKey,
      method: "POST",
      body: { email, password, email_confirm: true },
    }),
    `Create local ${label} user`,
  );
  const user = created?.user ?? created;
  if (!user?.id) throw new Error(`Local ${label} user response did not contain an ID.`);
  createdUsers.push(user.id);

  const session = await requireOk(
    await request("/auth/v1/token?grant_type=password", {
      key: anonKey,
      method: "POST",
      body: { email, password },
    }),
    `Sign in local ${label} user`,
  );
  if (!session?.access_token) {
    throw new Error(`Local ${label} sign-in response did not contain an access token.`);
  }
  return { id: user.id, accessToken: session.access_token, email };
}

async function insertRow(table, row) {
  const response = await request(`/rest/v1/${table}`, {
    key: serviceRoleKey,
    method: "POST",
    headers: { prefer: "return=representation" },
    body: row,
  });
  const rows = await requireOk(response, `Create local ${table} fixture`);
  if (!Array.isArray(rows) || !rows[0]) {
    throw new Error(`Local ${table} fixture response did not contain a row.`);
  }
  return rows[0];
}

function encodeObjectPath(path) {
  return path.split("/").map(encodeURIComponent).join("/");
}

async function listObjects(user, prefix) {
  const response = await request("/storage/v1/object/list/rental-proofs", {
    key: anonKey,
    token: user.accessToken,
    method: "POST",
    body: { prefix, limit: 100, offset: 0 },
  });
  return { response, objects: response.ok ? await responseJson(response) : null };
}

async function uploadObject(path, bytes) {
  const response = await request(
    `/storage/v1/object/rental-proofs/${encodeObjectPath(path)}`,
    {
      key: serviceRoleKey,
      method: "POST",
      headers: { "content-type": "image/png", "x-upsert": "false" },
      body: bytes,
    },
  );
  uploadedObjects.push(path);
  await requireOk(response, "Upload local Storage fixture");
}

async function runChecks() {
  const owner = await createAuthUser("owner");
  const tenantA = await createAuthUser("tenant-a");
  const tenantB = await createAuthUser("tenant-b");
  ownerId = owner.id;

  const property = await insertRow("properties", {
    owner_id: owner.id,
    name: "Local Storage API integration fixture",
    address: "Local-only test address",
    client_mutation_id: randomUUID(),
  });
  const tenantARow = await insertRow("tenants", {
    owner_id: owner.id,
    property_id: property.id,
    name: "Local Storage API tenant A",
    email: tenantA.email,
    client_mutation_id: randomUUID(),
  });
  const tenantBRow = await insertRow("tenants", {
    owner_id: owner.id,
    property_id: property.id,
    name: "Local Storage API tenant B",
    email: tenantB.email,
    client_mutation_id: randomUUID(),
  });

  await insertRow("account_memberships", {
    owner_id: owner.id,
    user_id: tenantA.id,
    role: "tenant",
    tenant_id: tenantARow.id,
  });
  await insertRow("account_memberships", {
    owner_id: owner.id,
    user_id: tenantB.id,
    role: "tenant",
    tenant_id: tenantBRow.id,
  });

  const objectBytes = Buffer.from(
    "89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000b49444154789c636000020000050001a5f645400000000049454e44ae426082",
    "hex",
  );
  const ownObjectPath = `${owner.id}/${tenantARow.id}/own-proof.png`;
  const siblingObjectPath = `${owner.id}/${tenantBRow.id}/sibling-proof.png`;

  for (const [tenant, objectPath] of [
    [tenantARow, ownObjectPath],
    [tenantBRow, siblingObjectPath],
  ]) {
    await insertRow("proofs", {
      owner_id: owner.id,
      tenant_id: tenant.id,
      object_path: objectPath,
      mime_type: "image/png",
      size_bytes: objectBytes.length,
      submitted_by: tenant === tenantARow ? tenantA.id : tenantB.id,
      status: "pending",
      client_mutation_id: randomUUID(),
    });
    await uploadObject(objectPath, objectBytes);
  }

  const ownListing = await listObjects(tenantA, `${owner.id}/${tenantARow.id}/`);
  const ownNames = Array.isArray(ownListing.objects)
    ? ownListing.objects.map((object) => object?.name)
    : [];
  check(
    "storage API lists tenant's own proof object",
    ownListing.response.ok && ownNames.includes("own-proof.png"),
  );

  const siblingListing = await listObjects(tenantA, `${owner.id}/${tenantBRow.id}/`);
  const siblingNames = Array.isArray(siblingListing.objects)
    ? siblingListing.objects.map((object) => object?.name)
    : [];
  check(
    "storage API does not list sibling tenant's proof object",
    !siblingListing.response.ok || !siblingNames.includes("sibling-proof.png"),
  );

  const ownDownload = await request(
    `/storage/v1/object/authenticated/rental-proofs/${encodeObjectPath(ownObjectPath)}`,
    { key: anonKey, token: tenantA.accessToken },
  );
  const ownBytes = Buffer.from(await ownDownload.arrayBuffer());
  check(
    "storage API downloads tenant's own proof object",
    ownDownload.status === 200 && ownBytes.equals(objectBytes),
  );

  const siblingDownload = await request(
    `/storage/v1/object/authenticated/rental-proofs/${encodeObjectPath(siblingObjectPath)}`,
    { key: anonKey, token: tenantA.accessToken },
  );
  const siblingBytes = Buffer.from(await siblingDownload.arrayBuffer());
  check(
    "storage API denies download of sibling tenant's proof object",
    !siblingDownload.ok && !siblingBytes.equals(objectBytes),
  );

  if (checks.some((result) => !result.passed)) {
    throw new Error("One or more local Storage API access checks failed.");
  }
}

async function deleteIfPresent(path, label, notFoundIsOkay = false) {
  const response = await request(path, {
    key: serviceRoleKey,
    method: "DELETE",
  });
  if (!response.ok && !(notFoundIsOkay && response.status === 404)) {
    throw new Error(`Cleanup for ${label} failed with HTTP ${response.status}.`);
  }
}

async function cleanup() {
  for (const objectPath of uploadedObjects) {
    await deleteIfPresent(
      `/storage/v1/object/rental-proofs/${encodeObjectPath(objectPath)}`,
      "Storage object",
      true,
    );
  }

  if (ownerId) {
    for (const table of ["proofs", "account_memberships", "tenants", "properties"]) {
      await deleteIfPresent(
        `/rest/v1/${table}?owner_id=eq.${encodeURIComponent(ownerId)}`,
        `${table} fixtures`,
      );
    }
  }

  for (const userId of createdUsers.reverse()) {
    await deleteIfPresent(
      `/auth/v1/admin/users/${encodeURIComponent(userId)}`,
      "Auth fixture user",
    );
  }
}

let testFailure;
try {
  await runChecks();
} catch (error) {
  testFailure = error;
  console.error(`Storage API test error: ${error.message}`);
} finally {
  try {
    await cleanup();
  } catch (error) {
    testFailure ??= error;
    console.error(`Storage API cleanup error: ${error.message}`);
  }
}

if (testFailure) {
  process.exitCode = 1;
} else {
  console.log(`Storage API integration passed (${checks.length} checks).`);
}
