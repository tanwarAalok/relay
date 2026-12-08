import { Handle, Position, type NodeProps } from "@xyflow/react";
import { createContext, useContext } from "react";
import type { StepNode as StepNodeType } from "./graph";
import type { Catalog } from "./types";

/**
 * What every step card needs besides its own data. In the run view, {@code runStatus} maps each
 * node to how its latest step went; nodes missing from it were never reached.
 */
export const CanvasContext = createContext<{
  catalog: Catalog;
  entry: string;
  invalid?: Set<string>;
  runStatus?: Map<string, string>;
} | null>(null);

const ICONS: Record<string, string> = {
  http_request: "⇄", condition: "◇", delay: "⏱", notify: "✉", ai: "✦", approval: "✋", order_action: "⚠",
};

export function StepNode({ id, data, selected }: NodeProps<StepNodeType>) {
  const ctx = useContext(CanvasContext)!;
  const spec = ctx.catalog.nodes[data.type];
  const branches = spec?.branches.length ? spec.branches : ["next"];
  const run = ctx.runStatus;
  const classes = [
    "step", `step-${data.type}`,
    selected ? "selected" : "",
    ctx.invalid?.has(id) ? "invalid" : "",
    run ? (run.has(id) ? `run-${run.get(id)}` : "unvisited") : "",
  ];
  return (
    <div className={classes.join(" ")}>
      <Handle type="target" position={Position.Top} isConnectable={!run} />
      <div className="step-head">
        <span>{ICONS[data.type] ?? "•"}</span>
        <span className="step-type">{data.type}</span>
        {ctx.entry === id && <span className="rounded bg-indigo-50 px-1.5 text-[10px] font-medium text-indigo-700">start</span>}
        {spec?.requires_approval && <span className="rounded bg-rose-50 px-1.5 text-[10px] font-medium text-rose-700" title="Needs an approved approval earlier in the run">gated</span>}
        {run?.has(id) && <span className="text-[10px] font-medium text-slate-500">{run.get(id)}</span>}
      </div>
      <div className="step-id">{id}</div>
      {branches.map((name, i) => (
        <Handle
          key={name}
          id={name}
          type="source"
          position={Position.Bottom}
          isConnectable={!run}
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
