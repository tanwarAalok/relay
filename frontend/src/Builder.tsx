import {
  Background, Controls, MiniMap, ReactFlow, addEdge, useReactFlow,
  type Connection, type Edge, type EdgeChangeset, type NodeChangeset,
} from "@xyflow/react";
import { useCallback, useMemo, useState } from "react";
import { ApiError, api } from "./api";
import { CanvasContext, StepNode } from "./StepNode";
import { ParamField } from "./ParamField";
import { edge, nextId, renameNode, toDefinition, toGraph, type StepNode as StepNodeType } from "./graph";
import type { Catalog, Definition, ParamSpec, ValidationError, Workflow } from "./types";

const nodeTypes = { step: StepNode };
const ID_PATTERN = /^[a-z][a-z0-9_]*$/;

/** The server's param maps carry no order, so show required fields first, then by name. */
const requiredFirst = (params: Record<string, ParamSpec>) =>
  Object.entries(params).sort(([a, pa], [b, pb]) => Number(pb.required) - Number(pa.required) || a.localeCompare(b));

type Meta = Omit<Definition, "nodes" | "layout" | "entry">;
type Status = { kind: "ok" | "error" | "busy"; text: string; errors?: ValidationError[] } | null;

export function Builder({ catalog, workflow }: { catalog: Catalog; workflow: Workflow | null }) {
  const initial: Definition = workflow?.draft_definition ?? workflow?.published_definition ?? {
    id: "", name: "", trigger: { type: "manual" }, entry: "", nodes: [],
  };
  const graph = useMemo(() => toGraph(initial, catalog), []); // eslint-disable-line react-hooks/exhaustive-deps
  const { nodes: _n, layout: _l, entry: initialEntry, ...initialMeta } = initial;

  const [saved, setSaved] = useState(workflow !== null);
  const [meta, setMeta] = useState<Meta>(initialMeta);
  const [entry, setEntry] = useState(initialEntry);
  const [nodes, setNodes] = useState<StepNodeType[]>(graph.nodes);
  const [edges, setEdges] = useState<Edge[]>(graph.edges);
  const [selected, setSelected] = useState<string | null>(null);
  const [status, setStatus] = useState<Status>(null);
  const [published, setPublished] = useState(workflow?.status === "published" && !workflow.has_draft);
  const flow = useReactFlow();

  const definition = () => toDefinition(meta, entry, nodes, edges, catalog);
  const dirty = () => setPublished(false);

  // Selecting or measuring a node isn't an edit; moving, adding or deleting one is.
  const onNodesChange = useCallback((changes: NodeChangeset<StepNodeType>) => {
    const edit = changes.toArray().some((c) => c.type !== "select" && c.type !== "dimensions");
    setNodes((ns) => changes.applyTo(ns));
    if (edit) dirty();
  }, []);
  const onEdgesChange = useCallback((changes: EdgeChangeset<Edge>) => {
    const edit = changes.toArray().some((c) => c.type !== "select");
    setEdges((es) => changes.applyTo(es));
    if (edit) dirty();
  }, []);
  // One edge per handle: connecting "next" again replaces the old target.
  const onConnect = useCallback((c: Connection) => {
    const name = c.sourceHandle ?? "next";
    setEdges((es) => addEdge(edge(c.source, name, c.target), es.filter((e) => !(e.source === c.source && e.sourceHandle === name))));
    dirty();
  }, []);

  const onDrop = (event: React.DragEvent) => {
    event.preventDefault();
    const type = event.dataTransfer.getData("application/relay-node");
    if (!type) return;
    const id = nextId(type, new Set(nodes.map((n) => n.id)));
    const position = flow.screenToFlowPosition({ x: event.clientX, y: event.clientY });
    setNodes((ns) => [...ns, { id, type: "step", position, data: { type, params: {} } }]);
    if (!entry) setEntry(id);
    setSelected(id);
    dirty();
  };

  const run = async (label: string, action: () => Promise<void>) => {
    setStatus({ kind: "busy", text: label + "…" });
    try {
      await action();
    } catch (e) {
      const err = e instanceof ApiError ? e : new ApiError(String(e), "error", []);
      setStatus({ kind: "error", text: err.message, errors: err.details });
    }
  };

  const validate = () => run("Checking", async () => {
    const result = await api.validate(definition());
    setStatus(result.valid
      ? { kind: "ok", text: "Valid: ready to publish." }
      : { kind: "error", text: `${result.errors.length} problem(s) to fix before publishing.`, errors: result.errors });
  });

  const save = () => run("Saving", async () => {
    if (saved) {
      await api.save(definition());
    } else {
      await api.create(definition());
      setSaved(true);
      history.replaceState(null, "", `/console/workflows/${encodeURIComponent(meta.id)}/edit`);
    }
    setStatus({ kind: "ok", text: "Draft saved. Triggers keep using the published version until you publish." });
  });

  const publish = () => run("Publishing", async () => {
    if (saved) await api.save(definition());
    else { await api.create(definition()); setSaved(true); }
    await api.publish(meta.id);
    setPublished(true);
    history.replaceState(null, "", `/console/workflows/${encodeURIComponent(meta.id)}/edit`);
    setStatus({ kind: "ok", text: "Published: new runs use this version." });
  });

  const invalid = useMemo(() => {
    const ids = new Set<string>();
    for (const e of status?.errors ?? []) {
      for (const m of e.message.matchAll(/'([^']+)'/g)) ids.add(m[1]);
    }
    return ids;
  }, [status]);

  const node = nodes.find((n) => n.id === selected) ?? null;
  const updateParams = (params: Record<string, unknown>) => {
    setNodes((ns) => ns.map((n) => (n.id === selected ? { ...n, data: { ...n.data, params } } : n)));
    dirty();
  };
  const rename = (to: string) => {
    if (!node || to === node.id || !ID_PATTERN.test(to) || nodes.some((n) => n.id === to)) return false;
    const next = renameNode(node.id, to, nodes, edges, entry);
    setNodes(next.nodes); setEdges(next.edges); setEntry(next.entry); setSelected(to);
    dirty();
    return true;
  };
  const remove = () => {
    if (!node) return;
    setNodes((ns) => ns.filter((n) => n.id !== node.id));
    setEdges((es) => es.filter((e) => e.source !== node.id && e.target !== node.id));
    if (entry === node.id) setEntry(nodes.find((n) => n.id !== node.id)?.id ?? "");
    setSelected(null);
    dirty();
  };

  return (
    <CanvasContext.Provider value={{ catalog, entry, invalid }}>
      <div className="builder">
        <header className="toolbar">
          <div className="title">
            <strong>{meta.name || "Untitled workflow"}</strong>
            <code>{meta.id || "no id yet"}</code>
            <span className={`badge status-${published ? "published" : "draft"}`}>{published ? "published" : "draft"}</span>
          </div>
          <div className="buttons">
            <button className="secondary" onClick={validate} disabled={status?.kind === "busy"}>Validate</button>
            <button className="secondary" onClick={save} disabled={status?.kind === "busy" || !meta.id}>Save draft</button>
            <button className="approve" onClick={publish} disabled={status?.kind === "busy" || !meta.id}>Publish</button>
          </div>
        </header>
        {status && (
          <div className={`status status-${status.kind}`} role="status">
            {status.text}
            {status.errors && status.errors.length > 0 && (
              <ul>{status.errors.map((e, i) => <li key={i}><code>{e.code}</code> {e.message}</li>)}</ul>
            )}
          </div>
        )}
        <div className="workspace">
          <Palette catalog={catalog} />
          <div className="canvas" onDragOver={(e) => { e.preventDefault(); e.dataTransfer.dropEffect = "move"; }} onDrop={onDrop}>
            <ReactFlow
              nodes={nodes}
              edges={edges}
              nodeTypes={nodeTypes}
              onNodesChange={onNodesChange}
              onEdgesChange={onEdgesChange}
              onConnect={onConnect}
              onNodeClick={(_, n) => setSelected(n.id)}
              onPaneClick={() => setSelected(null)}
              fitView
              fitViewOptions={{ maxZoom: 1 }}
              defaultEdgeOptions={{ type: "smoothstep" }}
            >
              <Background />
              <Controls />
              <MiniMap pannable zoomable />
            </ReactFlow>
            {nodes.length === 0 && <div className="canvas-empty">Drag a step from the left to start.</div>}
          </div>
          <aside className="inspector">
            {node
              ? <NodeInspector
                  key={node.id}
                  catalog={catalog}
                  node={node}
                  isEntry={entry === node.id}
                  onParams={updateParams}
                  onRename={rename}
                  onMakeEntry={() => { setEntry(node.id); dirty(); }}
                  onRemove={remove}
                />
              : <WorkflowInspector catalog={catalog} meta={meta} locked={saved} onChange={(m) => { setMeta(m); dirty(); }} />}
          </aside>
        </div>
      </div>
    </CanvasContext.Provider>
  );
}

function Palette({ catalog }: { catalog: Catalog }) {
  return (
    <aside className="palette">
      <h3>Steps</h3>
      <p className="help">Drag onto the canvas, then connect the dots.</p>
      {Object.values(catalog.nodes).sort((a, b) => a.type.localeCompare(b.type)).map((spec) => (
        <div
          key={spec.type}
          className={`palette-item step-${spec.type}`}
          draggable
          onDragStart={(e) => { e.dataTransfer.setData("application/relay-node", spec.type); e.dataTransfer.effectAllowed = "move"; }}
          title={spec.description ?? spec.type}
        >
          <strong>{spec.type}</strong>
          {spec.requires_approval && <span className="tag gated">gated</span>}
          {spec.side_effect && <span className="tag">side effect</span>}
        </div>
      ))}
    </aside>
  );
}

function NodeInspector({ catalog, node, isEntry, onParams, onRename, onMakeEntry, onRemove }: {
  catalog: Catalog;
  node: StepNodeType;
  isEntry: boolean;
  onParams: (params: Record<string, unknown>) => void;
  onRename: (to: string) => boolean;
  onMakeEntry: () => void;
  onRemove: () => void;
}) {
  const spec = catalog.nodes[node.data.type];
  const [id, setId] = useState(node.id);
  const set = (name: string, value: unknown) => {
    const params = { ...node.data.params };
    if (value === undefined) delete params[name]; else params[name] = value;
    onParams(params);
  };
  return (
    <div>
      <h3>{node.data.type} step</h3>
      {spec?.description && <p className="help">{spec.description}</p>}
      <label className="field"><span className="field-label">Step id</span>
        <input
          value={id}
          onChange={(e) => setId(e.target.value)}
          onBlur={() => { if (!onRename(id)) setId(node.id); }}
        />
        <span className="help">Lowercase letters, digits, _. Other steps refer to it as {"{{steps." + node.id + ".output}}"}.</span>
      </label>
      {requiredFirst(spec?.params ?? {}).map(([name, p]) => (
        <ParamField key={name} name={name} spec={p} value={node.data.params[name]} onChange={(v) => set(name, v)} />
      ))}
      <div className="buttons">
        {!isEntry && <button className="secondary" onClick={onMakeEntry}>Start here</button>}
        <button className="danger" onClick={onRemove}>Delete step</button>
      </div>
    </div>
  );
}

function WorkflowInspector({ catalog, meta, locked, onChange }: {
  catalog: Catalog;
  meta: Meta;
  locked: boolean;
  onChange: (meta: Meta) => void;
}) {
  const trigger = catalog.triggers[meta.trigger.type];
  const setTrigger = (name: string, value: unknown) => {
    const next = { ...meta.trigger };
    if (value === undefined) delete next[name]; else next[name] = value;
    onChange({ ...meta, trigger: next });
  };
  const maxSteps = meta.limits?.max_steps;
  return (
    <div>
      <h3>Workflow</h3>
      <p className="help">Click a step to edit it. Click the canvas to come back here.</p>
      <label className="field"><span className="field-label">Id<span className="req"> *</span></span>
        <input value={meta.id} disabled={locked} placeholder="wf_my_flow" onChange={(e) => onChange({ ...meta, id: e.target.value.trim() })} />
        <span className="help">{locked ? "Fixed once saved." : "Lowercase letters, digits, _. Cannot change after saving."}</span>
      </label>
      <label className="field"><span className="field-label">Name<span className="req"> *</span></span>
        <input value={meta.name ?? ""} onChange={(e) => onChange({ ...meta, name: e.target.value })} />
      </label>
      <label className="field"><span className="field-label">Description</span>
        <textarea rows={2} value={meta.description ?? ""} onChange={(e) => onChange({ ...meta, description: e.target.value || undefined })} />
      </label>
      <label className="field"><span className="field-label">Trigger</span>
        <select value={meta.trigger.type} onChange={(e) => onChange({ ...meta, trigger: { type: e.target.value } })}>
          {Object.keys(catalog.triggers).map((t) => <option key={t} value={t}>{t}</option>)}
        </select>
        {trigger?.description && <span className="help">{trigger.description}</span>}
      </label>
      {requiredFirst(trigger?.config ?? {}).map(([name, p]) => (
        <ParamField key={meta.trigger.type + name} name={name} spec={p} value={meta.trigger[name]} onChange={(v) => setTrigger(name, v)} />
      ))}
      <label className="field"><span className="field-label">Max steps per run</span>
        <input
          type="number"
          min={1}
          value={maxSteps ?? ""}
          placeholder="default"
          onChange={(e) => onChange({ ...meta, limits: e.target.value === "" ? undefined : { ...meta.limits, max_steps: Number(e.target.value) } })}
        />
        <span className="help">Caps loops: a run fails once it has executed this many steps.</span>
      </label>
    </div>
  );
}
