import dagre from "@dagrejs/dagre";
import type { Edge, Node } from "@xyflow/react";
import type { Catalog, Definition, Position, WorkflowNode } from "./types";

/** What a canvas node carries: the workflow node minus its edges (edges live on the canvas). */
export interface StepData extends Record<string, unknown> {
  type: string;
  params: Record<string, unknown>;
}

export type StepNode = Node<StepData, "step">;

export const NODE_WIDTH = 220;
export const NODE_HEIGHT = 84;

/** The outgoing edge names of a node type: its branches, or the single "next". */
export function edgeNames(catalog: Catalog, type: string): string[] {
  const branches = catalog.nodes[type]?.branches ?? [];
  return branches.length > 0 ? branches : ["next"];
}

export function toGraph(definition: Definition, catalog: Catalog): { nodes: StepNode[]; edges: Edge[] } {
  const edges: Edge[] = [];
  for (const node of definition.nodes) {
    for (const name of edgeNames(catalog, node.type)) {
      const target = node[name];
      if (typeof target === "string" && target !== "") {
        edges.push(edge(node.id, name, target));
      }
    }
  }
  const positions = { ...autoLayout(definition.nodes.map((n) => n.id), edges), ...(definition.layout ?? {}) };
  const nodes: StepNode[] = definition.nodes.map((n) => ({
    id: n.id,
    type: "step",
    position: positions[n.id] ?? { x: 0, y: 0 },
    data: { type: n.type, params: n.params ?? {} },
  }));
  return { nodes, edges };
}

export function edge(source: string, name: string, target: string): Edge {
  return {
    id: `${source}:${name}`,
    source,
    sourceHandle: name,
    target,
    label: name === "next" ? undefined : name.replace("on_", ""),
  };
}

/** Back to the definition the API stores. Every edge name is written, null when unconnected. */
export function toDefinition(
  meta: Omit<Definition, "nodes" | "layout" | "entry">,
  entry: string,
  nodes: StepNode[],
  edges: Edge[],
  catalog: Catalog,
): Definition {
  const out: WorkflowNode[] = nodes.map((n) => {
    const node: WorkflowNode = { id: n.id, type: n.data.type, params: n.data.params };
    for (const name of edgeNames(catalog, n.data.type)) {
      node[name] = edges.find((e) => e.source === n.id && e.sourceHandle === name)?.target ?? null;
    }
    return node;
  });
  const layout: Record<string, Position> = {};
  for (const n of nodes) {
    layout[n.id] = { x: Math.round(n.position.x), y: Math.round(n.position.y) };
  }
  return { ...meta, entry, nodes: out, layout };
}

/** Renames a node and everything that points at it. */
export function renameNode(
  from: string,
  to: string,
  nodes: StepNode[],
  edges: Edge[],
  entry: string,
): { nodes: StepNode[]; edges: Edge[]; entry: string } {
  return {
    nodes: nodes.map((n) => (n.id === from ? { ...n, id: to } : n)),
    edges: edges.map((e) => {
      const source = e.source === from ? to : e.source;
      return edge(source, e.sourceHandle ?? "next", e.target === from ? to : e.target);
    }),
    entry: entry === from ? to : entry,
  };
}

/** A fresh id for a new node of this type: approval, approval_2, approval_3... */
export function nextId(type: string, taken: Set<string>): string {
  if (!taken.has(type)) return type;
  let i = 2;
  while (taken.has(`${type}_${i}`)) i++;
  return `${type}_${i}`;
}

/** Top-to-bottom layout for nodes the definition has no saved position for. */
function autoLayout(ids: string[], edges: Edge[]): Record<string, Position> {
  const g = new dagre.graphlib.Graph();
  g.setGraph({ rankdir: "TB", nodesep: 60, ranksep: 70 });
  g.setDefaultEdgeLabel(() => ({}));
  for (const id of ids) g.setNode(id, { width: NODE_WIDTH, height: NODE_HEIGHT });
  for (const e of edges) g.setEdge(e.source, e.target);
  dagre.layout(g);
  const out: Record<string, Position> = {};
  for (const id of ids) {
    const p = g.node(id);
    out[id] = { x: p.x - NODE_WIDTH / 2, y: p.y - NODE_HEIGHT / 2 };
  }
  return out;
}
