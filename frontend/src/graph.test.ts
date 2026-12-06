import { describe, expect, it } from "vitest";
import { edgeNames, nextId, renameNode, toDefinition, toGraph } from "./graph";
import type { Catalog, Definition } from "./types";

const spec = (branches: string[] = []) => ({
  type: "", description: null, side_effect: false, requires_approval: false, params: {}, branches,
});
const catalog: Catalog = {
  nodes: { notify: spec(), condition: spec(["on_true", "on_false"]), approval: spec() },
  triggers: {},
};

const triage: Definition = {
  id: "wf_t",
  name: "T",
  trigger: { type: "manual" },
  entry: "check",
  nodes: [
    { id: "check", type: "condition", params: { left: "a", op: "equals", right: "b" }, on_true: "gate", on_false: "tell" },
    { id: "gate", type: "approval", params: { message: "ok?" }, next: "tell" },
    { id: "tell", type: "notify", params: { channel: "chat" }, next: null },
  ],
};

describe("graph conversion", () => {
  it("turns edge fields into canvas edges, one handle per branch", () => {
    const { nodes, edges } = toGraph(triage, catalog);
    expect(nodes.map((n) => n.id)).toEqual(["check", "gate", "tell"]);
    expect(edges.map((e) => `${e.source}.${e.sourceHandle}->${e.target}`).sort()).toEqual([
      "check.on_false->tell", "check.on_true->gate", "gate.next->tell",
    ]);
  });

  it("round-trips: graph back to the same definition (plus layout)", () => {
    const { nodes, edges } = toGraph(triage, catalog);
    const { nodes: _n, entry, ...meta } = triage;
    const back = toDefinition(meta, entry, nodes, edges, catalog);
    expect(back.nodes).toEqual(triage.nodes);
    expect(Object.keys(back.layout ?? {})).toEqual(["check", "gate", "tell"]);
  });

  it("lays out top to bottom when no positions are saved", () => {
    const { nodes } = toGraph(triage, catalog);
    const y = Object.fromEntries(nodes.map((n) => [n.id, n.position.y]));
    expect(y.check).toBeLessThan(y.gate);
    expect(y.gate).toBeLessThan(y.tell);
  });

  it("keeps saved positions", () => {
    const { nodes } = toGraph({ ...triage, layout: { gate: { x: 500, y: 7 } } }, catalog);
    expect(nodes.find((n) => n.id === "gate")?.position).toEqual({ x: 500, y: 7 });
  });

  it("writes unconnected edges as null", () => {
    const { nodes } = toGraph(triage, catalog);
    const back = toDefinition({ id: "wf_t", trigger: { type: "manual" } }, "check", nodes, [], catalog);
    expect(back.nodes[0]).toMatchObject({ on_true: null, on_false: null });
    expect(back.nodes[1]).toMatchObject({ next: null });
  });

  it("renames a node everywhere it is referenced", () => {
    const { nodes, edges } = toGraph(triage, catalog);
    const renamed = renameNode("gate", "manager_ok", nodes, edges, "check");
    expect(renamed.nodes.map((n) => n.id)).toContain("manager_ok");
    expect(renamed.edges.map((e) => e.target)).toContain("manager_ok");
    expect(renamed.edges.map((e) => e.source)).toContain("manager_ok");
    expect(renameNode("check", "start", nodes, edges, "check").entry).toBe("start");
  });

  it("names edges and new ids predictably", () => {
    expect(edgeNames(catalog, "condition")).toEqual(["on_true", "on_false"]);
    expect(edgeNames(catalog, "notify")).toEqual(["next"]);
    expect(nextId("notify", new Set(["notify", "notify_2"]))).toBe("notify_3");
  });
});
