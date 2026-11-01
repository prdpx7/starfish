export class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

export function apiKeyClient(name, base, key) {
  return async (path, options = {}) => {
    if (!base || !key) throw new ApiError(503, `${name} is not connected.`);
    try {
      return (
        await upstream(base + "/api/v3" + path, {
          ...options,
          headers: { "X-Api-Key": key },
        })
      ).data;
    } catch (error) {
      if ([401, 403].includes(error.upstreamStatus))
        throw new ApiError(503, `${name} connection needs owner attention.`);
      throw error;
    }
  };
}
export async function upstream(
  url,
  { headers = {}, body, method = "GET" } = {},
) {
  const r = await fetch(url, {
    method,
    headers: {
      Accept: "application/json",
      ...headers,
      ...(body ? { "Content-Type": "application/json" } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(12_000),
    redirect: "error",
  });
  if (!r.ok) {
    const error = new ApiError(
      r.status === 401 || r.status === 403 ? r.status : 502,
      r.status === 401
        ? "Your service session expired. Sign in again."
        : r.status === 403
          ? "Your account cannot perform this action."
          : "An upstream service could not complete this action.",
    );
    error.upstreamStatus = r.status;
    throw error;
  }
  return {
    data: r.status === 204 ? null : await r.json(),
    cookies: r.headers.getSetCookie?.() || [],
  };
}
