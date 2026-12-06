import { Handle, Position, type NodeProps } from "@xyflow/react";
import { createContext, useContext } from "react";
import type { StepNode as StepNodeType } from "./graph";
import type { Catalog } from "./types";

/** What every step card needs besides its own data: the catalog, the entry id, nodes with errors. */
export const CanvasContext = createContext<{ catalog: Catalog; entry: string; invalid: Set<string> } | null>(null);

const ICONS: Record<string, string> = {
  http_request: "⇄", condition: "◇", delay: "⏱", notify: "✉", ai: "✦", approval: "✋", order_action: "⚠",
};

export function StepNode({ id, data, selected }: NodeProps<StepNodeType>) {
  const ctx = useContext(CanvasContext)!;
  const spec = ctx.catalog.nodes[data.type];
  const branches = spec?.branches.length ? spec.branches : ["next"];
  const classes = ["step", `step-${data.type}`, selected ? "selected" : "", ctx.invalid.has(id) ? "invalid" : ""];
  return (
    <div className={classes.join(" ")}>
      <Handle type="target" position={Position.Top} />
      <div className="step-head">
        <span className="step-icon">{ICONS[data.type] ?? "•"}</span>
        <span className="step-type">{data.type}</span>
        {ctx.entry === id && <span className="tag start">start</span>}
        {spec?.requires_approval && <span className="tag gated" title="Needs an approved approval earlier in the run">gated</span>}
      </div>
      <div className="step-id">{id}</div>
      {branches.map((name, i) => (
        <Handle
          key={name}
          id={name}
          type="source"
          position={Position.Bottom}
          style={branches.length > 1 ? { left: `${((i + 1) * 100) / (branches.length + 1)}%` } : undefined}
          className={`handle-${name}`}
          title={name}
        />
      ))}
      {branches.length > 1 && (
        <div className="branch-labels">
          {branches.map((name) => <span key={name}>{name.replace("on_", "")}</span>)}
        </div>
      )}
    </div>
  );
}
