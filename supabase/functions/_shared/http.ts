export function jsonResponse(
  status: number,
  body: Record<string, unknown>,
): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

export function equalSecret(expected: string, actual: string): boolean {
  const encoder = new TextEncoder();
  const left = encoder.encode(expected);
  const right = encoder.encode(actual);
  let difference = left.length ^ right.length;
  const maxLength = Math.max(left.length, right.length);
  for (let index = 0; index < maxLength; index += 1) {
    difference |= (left[index] ?? 0) ^ (right[index] ?? 0);
  }
  return difference === 0;
}

export function requireCronSecret(
  request: Request,
  name: string,
): Response | null {
  const configured = Deno.env.get("CRON_SECRET");
  if (!configured) {
    return jsonResponse(503, {
      error: "Scheduled function secret is not configured",
    });
  }
  const supplied = request.headers.get("x-cron-secret") ?? "";
  if (!equalSecret(configured, supplied)) {
    return jsonResponse(401, { error: "Unauthorized" });
  }
  return null;
}
