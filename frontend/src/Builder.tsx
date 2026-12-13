import {
  Background, Controls, MiniMap, ReactFlow, addEdge, useReactFlow,
  type Connection, type Edge, type EdgeChangeset, type NodeChangeset,
} from "@xyflow/react";
import { useCallback, useMemo, useState } from "react";
import { ApiError, api } from "./api";
import { BackLink, Button, StatusBadge } from "./ui";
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

/** The canvas editor. {@code onSaved} runs after the first save of a new workflow, with its id. */
export function Builder({ catalog, workflow, back, onSaved }:
  { catalog: Catalog; workflow: Workflow | null; back: { to: string; label: string }; onSaved: (id: string) => void }) {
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
      const err = e instanceof ApiError ? e : new ApiError(String(e), 0, "error", []);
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
      onSaved(meta.id);
    }
    setStatus({ kind: "ok", text: "Draft saved. Triggers keep using the published version until you publish." });
  });

  const publish = () => run("Publishing", async () => {
    if (saved) await api.save(definition());
    else { await api.create(definition()); setSaved(true); onSaved(meta.id); }
    await api.publish(meta.id);
    setPublished(true);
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
      <div className="flex h-full flex-col">
        <header className="flex items-center justify-between gap-4 border-b border-slate-200 bg-white px-5 py-3">
          <div className="flex min-w-0 items-center gap-3">
            <BackLink {...back} />
            <span className="h-5 w-px bg-slate-200" />
            <strong className="truncate">{meta.name || "Untitled workflow"}</strong>
            <code className="text-xs text-slate-400">{meta.id || "no id yet"}</code>
            <StatusBadge status={published ? "published" : "draft"} />
          </div>
          <div className="flex gap-2">
            <Button onClick={validate} disabled={status?.kind === "busy"}>Validate</Button>
            <Button onClick={save} disabled={status?.kind === "busy" || !meta.id}>Save draft</Button>
            <Button variant="success" onClick={publish} disabled={status?.kind === "busy" || !meta.id}>Publish</Button>
          </div>
        </header>
        {status && (
          <div role="status" className={`border-b px-5 py-2 text-sm ${
            status.kind === "ok" ? "border-emerald-200 bg-emerald-50 text-emerald-800"
              : status.kind === "error" ? "border-rose-200 bg-rose-50 text-rose-800" : "border-slate-200 bg-slate-50 text-slate-600"}`}>
            {status.text}
            {status.errors && status.errors.length > 0 && (
              <ul className="mt-1 list-disc pl-5">{status.errors.map((e, i) => <li key={i}><code>{e.code}</code> {e.message}</li>)}</ul>
            )}
          </div>
        )}
        <div className="grid min-h-0 flex-1 grid-cols-[200px_1fr_320px]">
          <Palette catalog={catalog} />
          <div className="relative min-w-0" onDragOver={(e) => { e.preventDefault(); e.dataTransfer.dropEffect = "move"; }} onDrop={onDrop}>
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
            {nodes.length === 0 && <div className="pointer-events-none absolute inset-0 grid place-items-center text-slate-400">Drag a step from the left to start.</div>}
          </div>
          <aside className="overflow-y-auto border-l border-slate-200 bg-white p-4">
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
    <aside className="overflow-y-auto border-r border-slate-200 bg-white p-3">
      <h3 className="text-sm font-semibold">Steps</h3>
      <p className="help mb-3">Drag onto the canvas, then connect the dots.</p>
      {Object.values(catalog.nodes).sort((a, b) => a.type.localeCompare(b.type)).map((spec) => (
        <div
          key={spec.type}
          className={`mb-2 flex cursor-grab flex-wrap items-center gap-1.5 rounded-md border border-l-4 bg-white px-2.5 py-2 text-sm shadow-sm active:cursor-grabbing step-${spec.type}`}
          draggable
          onDragStart={(e) => { e.dataTransfer.setData("application/relay-node", spec.type); e.dataTransfer.effectAllowed = "move"; }}
          title={spec.description ?? spec.type}
        >
          <strong>{spec.type}</strong>
          {spec.requires_approval && <span className="rounded bg-rose-50 px-1.5 text-[10px] text-rose-700">gated</span>}
          {spec.side_effect && <span className="rounded bg-slate-100 px-1.5 text-[10px] text-slate-600">side effect</span>}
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
      <h3 className="text-base font-semibold">{node.data.type} step</h3>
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
      <div className="mt-4 flex gap-2">
        {!isEntry && <Button onClick={onMakeEntry}>Start here</Button>}
        <Button variant="danger" onClick={onRemove}>Delete step</Button>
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
      <h3 className="text-base font-semibold">Workflow</h3>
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
