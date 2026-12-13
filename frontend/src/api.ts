import type { Approval, Catalog, Definition, Run, RunStatus, RunSummary, ValidationError, Workflow, WorkflowSummary } from "./types";

// In development the Vite server proxies /api to Spring; in production Spring serves this app itself.
const BASE = import.meta.env.DEV ? "/api" : "";

/** Fired when the API answers 401: the app swaps to the sign-in page. */
export const SIGNED_OUT = "relay:signed-out";

export class ApiError extends Error {
  constructor(
    message: string,
    readonly status: number,
    readonly code: string,
    readonly details: ValidationError[],
  ) {
    super(message);
  }
}

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const response = await fetch(BASE + path, {
    method,
    credentials: "same-origin",
    // The API accepts the session cookie only with this header: a cross-site page can't send it.
    headers: { "X-Relay-Client": "web", ...(body === undefined ? {} : { "Content-Type": "application/json" }) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (response.status === 204) return undefined as T;
  const json = await response.json().catch(() => null);
  if (!response.ok) {
    if (response.status === 401 && !path.startsWith("/auth/")) window.dispatchEvent(new Event(SIGNED_OUT));
    const error = json?.error ?? {};
    throw new ApiError(error.message ?? `Request failed (${response.status})`, response.status, error.code ?? "error", error.details ?? []);
  }
  return json as T;
}

const id = encodeURIComponent;

type Session = { signed_in: boolean; username: string };

export const api = {
  /** The signed-in username, or null. */
  session: () => call<Session>("GET", "/auth/session").then((s) => s.username, () => null),
  signIn: (username: string, password: string) => call<Session>("POST", "/auth/session", { username, password }),
  signUp: (username: string, password: string) => call<Session>("POST", "/auth/signup", { username, password }),
  // the demo account's name when this deployment offers the demo sign-in, else null
  // (only a 404 means "no demo"; other failures, like a server still waking up, are retried)
  demoUser: () =>
    call<{ username: string }>("GET", "/auth/demo").then(
      (d) => d.username,
      (e) => { if (e instanceof ApiError && e.status === 404) return null; throw e; },
    ),
  signInAsDemo: () => call<Session>("POST", "/auth/demo"),
  signOut: () => call<void>("DELETE", "/auth/session"),

  catalog: () => call<Catalog>("GET", "/catalog"),
  workflows: () => call<WorkflowSummary[]>("GET", "/workflows"),
  workflow: (workflowId: string) => call<Workflow>("GET", `/workflows/${id(workflowId)}`),
  validate: (definition: Definition) => call<{ valid: boolean; errors: ValidationError[] }>("POST", "/workflows/validate", definition),
  create: (definition: Definition) => call<Workflow>("POST", "/workflows", definition),
  save: (definition: Definition) => call<Workflow>("PUT", `/workflows/${id(definition.id)}`, definition),
  deleteWorkflow: (workflowId: string) => call<void>("DELETE", `/workflows/${id(workflowId)}`),
  publish: (workflowId: string) => call<Workflow>("POST", `/workflows/${id(workflowId)}/publish`),
  trigger: (workflowId: string, input: unknown) =>
    call<{ run_id: string; status: RunStatus }>("POST", `/workflows/${id(workflowId)}/trigger`, { input }),

  runs: (filter: { workflowId?: string; status?: string; limit?: number } = {}) => {
    const query = new URLSearchParams();
    if (filter.workflowId) query.set("workflow_id", filter.workflowId);
    if (filter.status) query.set("status", filter.status);
    query.set("limit", String(filter.limit ?? 50));
    return call<RunSummary[]>("GET", `/runs?${query}`);
  },
  run: (runId: string) => call<Run>("GET", `/runs/${id(runId)}`),
  cancel: (runId: string) => call<{ status: RunStatus; cancel_requested: boolean }>("POST", `/runs/${id(runId)}/cancel`),

  approvals: (status = "pending") => call<Approval[]>("GET", `/approvals?status=${status}`),
  approve: (approvalId: string) => call<Approval>("POST", `/approvals/${id(approvalId)}/approve`),
  reject: (approvalId: string) => call<Approval>("POST", `/approvals/${id(approvalId)}/reject`),
};
