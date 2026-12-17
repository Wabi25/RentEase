import { jsonResponse, requireCronSecret } from "../_shared/http.ts";

Deno.serve(async (request: Request): Promise<Response> => {
  if (request.method !== "POST") {
    return jsonResponse(405, { error: "Method not allowed" });
  }
  const unauthorized = requireCronSecret(request, "daily-jobs");
  if (unauthorized) return unauthorized;
  return jsonResponse(501, {
    error: "Daily rental jobs are not implemented in Stage 0",
  });
});
