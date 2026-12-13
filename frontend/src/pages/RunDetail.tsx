import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ChevronDown, ChevronRight, Hand, OctagonX } from "lucide-react";
import { useState } from "react";
import { Link, useParams } from "react-router";
import { api } from "../api";
import { FlowView } from "../FlowView";
import { between, dateTime, duration, timeAgo } from "../format";
import { useCatalog, useDecision, useWorkflowNames } from "../hooks";
import { TERMINAL, type Step } from "../types";
import { Button, Card, ErrorNote, Json, Loading, Page, StatusBadge, Tag } from "../ui";

const BACK = { to: "/runs", label: "Runs" };

export function RunDetail() {
  const { id = "" } = useParams();
  const client = useQueryClient();
  const run = useQuery({
    queryKey: ["run", id],
    queryFn: () => api.run(id),
    // Poll while it can still change; a finished run never does.
    refetchInterval: (q) => {
      const status = q.state.data?.status;
      return status && TERMINAL.includes(status) ? false : status === "waiting_approval" ? 3000 : 1000;
    },
  });
  const catalog = useCatalog();
  const name = useWorkflowNames();
  const decide = useDecision();
  const cancel = useMutation({
    mutationFn: () => api.cancel(id),
    onSettled: () => client.invalidateQueries({ queryKey: ["run", id] }),
  });
  const [selected, setSelected] = useState<string | null>(null);

  if (run.error) return <Page title="Run" back={BACK}><ErrorNote error={run.error} /></Page>;
  if (!run.data || !catalog.data) return <Loading />;
  const r = run.data;
  const finished = TERMINAL.includes(r.status);
  const waiting = r.steps.find((s) => s.status === "waiting" && s.approval_id);
  const shown = selected ? r.steps.filter((s) => s.node_id === selected) : r.steps;

  return (
    <Page
      back={BACK}
      title={<span className="flex items-center gap-3">{name(r.workflow_id)} <StatusBadge status={r.status} /></span>}
      subtitle={<span className="font-mono">{r.run_id}</span>}
      actions={!finished && (
        <Button variant="danger" busy={cancel.isPending} onClick={() => cancel.mutate()}><OctagonX className="size-4" /> Cancel run</Button>
      )}
    >
      <ErrorNote error={cancel.error ?? decide.error} />
      {r.error && (
        <div className="rounded-md bg-rose-50 px-4 py-3 text-sm text-rose-900 ring-1 ring-rose-200">
          <span className="font-mono font-medium">{r.error.code}</span>: {r.error.message}
        </div>
      )}
      {waiting && r.status === "waiting_approval" && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-md bg-amber-50 px-4 py-3 ring-1 ring-amber-200">
          <div className="flex items-center gap-3 text-sm text-amber-900">
            <Hand className="size-5" />
            <span>Paused at <b>{waiting.node_id}</b>: {(waiting.input as { message?: string } | null)?.message ?? "waiting for a decision."}</span>
          </div>
          <div className="flex gap-2">
            <Button variant="danger" busy={decide.isPending} onClick={() => decide.mutate({ id: waiting.approval_id!, approve: false })}>Reject</Button>
            <Button variant="success" busy={decide.isPending} onClick={() => decide.mutate({ id: waiting.approval_id!, approve: true })}>Approve</Button>
          </div>
        </div>
      )}

      <div className="grid grid-cols-2 gap-4 rounded-lg bg-white p-4 text-sm shadow-sm ring-1 ring-slate-200 sm:grid-cols-3 lg:grid-cols-6">
        <Fact label="Workflow"><Link to={`/workflows/${r.workflow_id}`} className="text-indigo-600 hover:underline">{r.workflow_id}</Link></Fact>
        <Fact label="Trigger">{r.trigger}</Fact>
        <Fact label="Started">{timeAgo(r.created_at)}</Fact>
        <Fact label="Duration">{duration(between(r.created_at, r.finished_at))}{!finished && " so far"}</Fact>
        <Fact label="Steps">{r.steps_executed} of max {r.max_steps}</Fact>
        <Fact label="AI tokens">{r.ai_tokens_used.toLocaleString()}</Fact>
      </div>

      <div className="grid grid-cols-1 gap-6 xl:grid-cols-5">
        <Card title="Path taken" className="xl:col-span-2"
          actions={selected && <button className="text-xs text-indigo-600 hover:underline" onClick={() => setSelected(null)}>Show all steps</button>}>
          <FlowView catalog={catalog.data} definition={r.definition_snapshot} steps={r.steps} onSelect={setSelected} height={460} />
          <p className="mt-2 text-xs text-slate-500">Click a step to filter the timeline. Faded steps were never reached.</p>
        </Card>
        <div className="space-y-3 xl:col-span-3">
          <Card title="Input"><Json value={r.input} /></Card>
          <h2 className="pt-2 text-sm font-semibold text-slate-800">Timeline {selected && <span className="font-normal text-slate-500">· {selected}</span>}</h2>
          {shown.length === 0 && <p className="text-sm text-slate-500">{selected ? "This step never ran." : "No steps yet: the run is queued."}</p>}
          {shown.map((s) => <StepRow key={s.sequence} step={s} />)}
        </div>
      </div>
    </Page>
  );
}

function Fact({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div>
      <div className="text-xs uppercase tracking-wide text-slate-400">{label}</div>
      <div className="mt-0.5 font-medium text-slate-800">{children}</div>
    </div>
  );
}

function StepRow({ step: s }: { step: Step }) {
  const [open, setOpen] = useState(s.status === "failed");
  return (
    <div className="rounded-lg bg-white shadow-sm ring-1 ring-slate-200">
      <button className="flex w-full items-center gap-3 px-4 py-3 text-left" onClick={() => setOpen(!open)}>
        {open ? <ChevronDown className="size-4 text-slate-400" /> : <ChevronRight className="size-4 text-slate-400" />}
        <span className="w-6 text-xs text-slate-400">#{s.sequence}</span>
        <span className="font-mono text-sm font-medium">{s.node_id}</span>
        <Tag>{s.node_type}</Tag>
        <span className="flex-1" />
        {s.attempts > 1 && <Tag tone="amber">{s.attempts} attempts</Tag>}
        <span className="text-xs text-slate-500">{duration(s.duration_ms)}</span>
        <StatusBadge status={s.status} />
      </button>
      {open && (
        <div className="space-y-3 border-t border-slate-100 px-4 py-3 text-sm">
          {s.error && <ErrorNote error={`${s.error.code}: ${s.error.message}`} />}
          <div className="flex flex-wrap gap-x-6 gap-y-1 text-xs text-slate-500">
            <span>started {dateTime(s.started_at)}</span>
            {s.idempotency_key && <span>idempotency key <code className="text-slate-700">{s.idempotency_key}</code></span>}
            {s.input_tokens != null && <span>tokens {s.input_tokens} in / {s.output_tokens} out</span>}
          </div>
          <div className="grid grid-cols-1 gap-3 lg:grid-cols-2">
            <div><div className="mb-1 text-xs font-medium text-slate-500">Input</div><Json value={s.input} /></div>
            <div><div className="mb-1 text-xs font-medium text-slate-500">Output</div><Json value={s.output} /></div>
          </div>
        </div>
      )}
    </div>
  );
}
