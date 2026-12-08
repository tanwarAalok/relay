// Shapes of the API's JSON (snake_case, as the API contract uses).

export interface ParamSpec {
  type: string; // string | number | boolean | object
  required: boolean;
  templatable: boolean;
  enum: string[];
  description: string | null;
}

export interface NodeTypeSpec {
  type: string;
  description: string | null;
  side_effect: boolean;
  requires_approval: boolean;
  params: Record<string, ParamSpec>;
  branches: string[]; // empty: a single "next" edge
}

export interface TriggerTypeSpec {
  type: string;
  description: string | null;
  config: Record<string, ParamSpec>;
}

export interface Catalog {
  nodes: Record<string, NodeTypeSpec>;
  triggers: Record<string, TriggerTypeSpec>;
}

export interface WorkflowNode {
  id: string;
  type: string;
  params: Record<string, unknown>;
  [edge: string]: unknown; // next | on_true | on_false
}

export interface Position {
  x: number;
  y: number;
}

export interface Definition {
  id: string;
  name?: string;
  description?: string;
  trigger: { type: string; [config: string]: unknown };
  entry: string;
  limits?: Record<string, number>;
  nodes: WorkflowNode[];
  /** Builder-only: where each node sits on the canvas. The engine ignores it. */
  layout?: Record<string, Position>;
}

export interface WorkflowSummary {
  id: string;
  name: string;
  description: string | null;
  status: "draft" | "published";
  has_draft: boolean;
  trigger: string | null;
  updated_at: string;
}

export interface Workflow {
  id: string;
  name: string;
  description: string | null;
  status: "draft" | "published";
  has_draft: boolean;
  published_definition: Definition | null;
  draft_definition: Definition | null;
  version: number;
  created_at: string;
  updated_at: string;
}

export interface ValidationError {
  code: string;
  message: string;
}

export type RunStatus = "queued" | "running" | "waiting_approval" | "succeeded" | "failed" | "cancelled";

export interface RunSummary {
  run_id: string;
  workflow_id: string;
  status: RunStatus;
  trigger: "manual" | "webhook";
  current_node_id: string | null;
  steps_executed: number;
  ai_tokens_used: number;
  error_code: string | null;
  created_at: string;
  finished_at: string | null;
}

export interface Step {
  sequence: number;
  node_id: string;
  node_type: string;
  status: "running" | "waiting" | "succeeded" | "failed";
  attempts: number;
  input: unknown;
  output: unknown;
  error?: { code: string; message: string };
  idempotency_key: string | null;
  approval_id?: string;
  input_tokens?: number;
  output_tokens?: number;
  started_at: string;
  finished_at: string | null;
  duration_ms: number | null;
}

export interface Run {
  run_id: string;
  workflow_id: string;
  status: RunStatus;
  trigger: "manual" | "webhook";
  input: unknown;
  current_node_id: string | null;
  steps_executed: number;
  max_steps: number;
  ai_tokens_used: number;
  error?: { code: string; message: string };
  steps: Step[];
  definition_snapshot: Definition;
  created_at: string;
  started_at: string | null;
  finished_at: string | null;
}

export interface Approval {
  id: string;
  run_id: string;
  node_id: string;
  message: string;
  status: "pending" | "approved" | "rejected" | "closed";
  decided_by: string | null;
  decided_at: string | null;
  created_at: string;
}

export const TERMINAL: RunStatus[] = ["succeeded", "failed", "cancelled"];
