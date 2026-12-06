import type { Catalog, Definition, ValidationError, Workflow } from "./types";

/** Calls the console's builder endpoints; the session cookie authenticates them. */
const BASE = "/console/api";

export class ApiError extends Error {
  constructor(
    message: string,
    readonly code: string,
    readonly details: ValidationError[],
  ) {
    super(message);
  }
}

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const response = await fetch(BASE + path, {
    method,
    headers: body === undefined ? {} : { "Content-Type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (response.redirected && response.url.includes("/console/login")) {
    throw new ApiError("Your session ended. Sign in again (unsaved changes are kept in this tab).", "signed_out", []);
  }
  const json = await response.json().catch(() => null);
  if (!response.ok) {
    const error = json?.error ?? {};
    throw new ApiError(error.message ?? `Request failed (${response.status})`, error.code ?? "error", error.details ?? []);
  }
  return json as T;
}

export const api = {
  catalog: () => call<Catalog>("GET", "/catalog"),
  workflow: (id: string) => call<Workflow>("GET", `/workflows/${encodeURIComponent(id)}`),
  validate: (definition: Definition) =>
    call<{ valid: boolean; errors: ValidationError[] }>("POST", "/workflows/validate", definition),
  create: (definition: Definition) => call<Workflow>("POST", "/workflows", definition),
  save: (definition: Definition) => call<Workflow>("PUT", `/workflows/${encodeURIComponent(definition.id)}`, definition),
  publish: (id: string) => call<Workflow>("POST", `/workflows/${encodeURIComponent(id)}/publish`),
};
