import { jsonResponse } from "../_shared/http.ts";

Deno.serve(async (request: Request): Promise<Response> => {
  if (request.method !== "POST") {
    return jsonResponse(405, { error: "Method not allowed" });
  }
  const authorization = request.headers.get("authorization");
  const apiKey = Deno.env.get("SUPABASE_ANON_KEY");
  const projectUrl = Deno.env.get("SUPABASE_URL");
  if (!authorization?.startsWith("Bearer ") || !apiKey || !projectUrl) {
    return jsonResponse(401, {
      error: "Authenticated Supabase session required",
    });
  }

  const identity = await fetch(`${projectUrl}/auth/v1/user`, {
    headers: { apikey: apiKey, authorization },
  });
  if (!identity.ok) {
    return jsonResponse(401, { error: "Invalid Supabase session" });
  }

  return jsonResponse(501, {
    error: "Push provider delivery is not implemented in Stage 0",
  });
});
