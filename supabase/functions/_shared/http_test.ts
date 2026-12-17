import { equalSecret, jsonResponse, requireCronSecret } from "./http.ts";

function assertEquals<T>(actual: T, expected: T, message: string): void {
  if (actual !== expected) {
    throw new Error(
      `${message}: expected ${String(expected)}, got ${String(actual)}`,
    );
  }
}

Deno.test("jsonResponse returns JSON with the requested status", async () => {
  const response = jsonResponse(201, { status: "created" });
  assertEquals(response.status, 201, "status");
  assertEquals(
    response.headers.get("content-type"),
    "application/json; charset=utf-8",
    "content type",
  );
  assertEquals(await response.text(), '{"status":"created"}', "body");
});

Deno.test("equalSecret accepts only identical values", () => {
  assertEquals(
    equalSecret("secret-value", "secret-value"),
    true,
    "same secret",
  );
  assertEquals(
    equalSecret("secret-value", "secret-value-extra"),
    false,
    "longer input",
  );
  assertEquals(
    equalSecret("secret-value-extra", "secret-value"),
    false,
    "shorter input",
  );
  assertEquals(equalSecret("", ""), true, "empty values");
});

Deno.test("requireCronSecret rejects missing or invalid secrets and accepts a match", () => {
  const previous = Deno.env.get("CRON_SECRET");
  try {
    Deno.env.delete("CRON_SECRET");
    const missing = requireCronSecret(
      new Request("https://local.test"),
      "daily-jobs",
    );
    assertEquals(missing?.status, 503, "missing configured secret");

    Deno.env.set("CRON_SECRET", "test-cron-secret");
    const invalid = requireCronSecret(
      new Request("https://local.test", {
        headers: { "x-cron-secret": "wrong" },
      }),
      "daily-jobs",
    );
    assertEquals(invalid?.status, 401, "invalid supplied secret");

    const valid = requireCronSecret(
      new Request("https://local.test", {
        headers: { "x-cron-secret": "test-cron-secret" },
      }),
      "daily-jobs",
    );
    assertEquals(valid, null, "matching supplied secret");
  } finally {
    if (previous === undefined) Deno.env.delete("CRON_SECRET");
    else Deno.env.set("CRON_SECRET", previous);
  }
});
