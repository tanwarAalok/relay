import { Background, Controls, ReactFlow, useNodesInitialized, useNodesState, useReactFlow, type Edge } from "@xyflow/react";
import { useEffect, useMemo } from "react";
import { CanvasContext, StepNode } from "./StepNode";
import { toGraph } from "./graph";
import type { Catalog, Definition, Step } from "./types";

const nodeTypes = { step: StepNode };
const FIT = { maxZoom: 1, padding: "32px" as const };

type Props = {
  catalog: Catalog;
  definition: Definition;
  steps?: Step[];
  onSelect?: (nodeId: string | null) => void;
  height?: number;
};

/**
 * A workflow drawn read-only. Given a run's steps, it colours each node by how it went and
 * highlights the edges the run actually took. Live polling hands us a fresh (equal) definition
 * every second, so the canvas is keyed by its content and only rebuilt when it really changes.
 */
export function FlowView(props: Props) {
  return <Canvas key={JSON.stringify(props.definition)} {...props} />;
}

/** Fits once the cards are measured: fitting earlier uses no sizes and clips the graph. */
function FitWhenMeasured() {
  const measured = useNodesInitialized();
  const { fitView } = useReactFlow();
  useEffect(() => {
    if (measured) fitView(FIT);
  }, [measured, fitView]);
  return null;
}

function Canvas({ catalog, definition, steps, onSelect, height = 420 }: Props) {
  const graph = useMemo(() => toGraph(definition, catalog), [definition, catalog]);
  // React Flow must own the nodes (even read-only) to record their measured sizes, which fitting needs.
  const [nodes, , onNodesChange] = useNodesState(graph.nodes);

  const { edges, runStatus } = useMemo(() => {
    if (!steps) return { edges: graph.edges, runStatus: undefined };
    const status = new Map<string, string>();
    const taken = new Set<string>();
    steps.forEach((s, i) => {
      status.set(s.node_id, s.status);
      const next = steps[i + 1];
      if (next) taken.add(`${s.node_id}->${next.node_id}`);
    });
    const styled: Edge[] = graph.edges.map((e) => taken.has(`${e.source}->${e.target}`)
      ? { ...e, animated: true, style: { stroke: "#4f46e5", strokeWidth: 2 } }
      : { ...e, style: { stroke: "#cbd5e1" } });
    return { edges: styled, runStatus: status };
  }, [graph, steps]);

  return (
    <CanvasContext.Provider value={{ catalog, entry: definition.entry, runStatus }}>
      <div style={{ height }} className="rounded-md bg-slate-50">
        <ReactFlow
          nodes={nodes}
          edges={edges}
          nodeTypes={nodeTypes}
          onNodesChange={onNodesChange}
          nodesDraggable={false}
          nodesConnectable={false}
          onNodeClick={(_, n) => onSelect?.(n.id)}
          onPaneClick={() => onSelect?.(null)}
          defaultEdgeOptions={{ type: "smoothstep" }}
        >
          <FitWhenMeasured />
          <Background />
          <Controls showInteractive={false} />
        </ReactFlow>
      </div>
    </CanvasContext.Provider>
  );
}
