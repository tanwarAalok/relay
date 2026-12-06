// Shapes of the server's JSON (snake_case, as the API contract uses).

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

export interface Workflow {
  id: string;
  name: string;
  description: string | null;
  status: "draft" | "published";
  has_draft: boolean;
  published_definition: Definition | null;
  draft_definition: Definition | null;
}

export interface ValidationError {
  code: string;
  message: string;
}
