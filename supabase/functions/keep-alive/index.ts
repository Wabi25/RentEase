import { jsonResponse, requireCronSecret } from "../_shared/http.ts";

Deno.serve(async (request: Request): Promise<Response> => {
  if (request.method !== "POST") {
    return jsonResponse(405, { error: "Method not allowed" });
  }
  const unauthorized = requireCronSecret(request, "keep-alive");
  if (unauthorized) return unauthorized;
  return jsonResponse(200, { status: "healthy" });
});
