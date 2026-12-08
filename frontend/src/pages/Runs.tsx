import { useQuery } from "@tanstack/react-query";
import { Activity } from "lucide-react";
import { Link, useSearchParams } from "react-router";
import { api } from "../api";
import { between, duration, timeAgo } from "../format";
import { useWorkflowNames, useWorkflows } from "../hooks";
import { Card, Empty, ErrorNote, Loading, Page, StatusBadge, Table, cell } from "../ui";

const STATUSES = ["queued", "running", "waiting_approval", "succeeded", "failed", "cancelled"];
const select = "rounded-md border border-slate-300 bg-white px-2 py-1.5 text-sm";

export function Runs() {
  const [params, setParams] = useSearchParams();
  const status = params.get("status") ?? "";
  const workflowId = params.get("workflow") ?? "";
  const runs = useQuery({
    queryKey: ["runs", "list", status, workflowId],
    queryFn: () => api.runs({ status, workflowId, limit: 100 }),
    refetchInterval: 3000,
  });
  const workflows = useWorkflows();
  const name = useWorkflowNames();
  const set = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value); else next.delete(key);
    setParams(next);
  };

  return (
    <Page title="Runs" subtitle="Every execution, newest first. Updates live.">
      <div className="flex flex-wrap gap-3">
        <select className={select} value={status} onChange={(e) => set("status", e.target.value)} aria-label="Status">
          <option value="">All statuses</option>
          {STATUSES.map((s) => <option key={s} value={s}>{s.replace("_", " ")}</option>)}
        </select>
        <select className={select} value={workflowId} onChange={(e) => set("workflow", e.target.value)} aria-label="Workflow">
          <option value="">All workflows</option>
          {workflows.data?.map((w) => <option key={w.id} value={w.id}>{w.name}</option>)}
        </select>
      </div>
      <ErrorNote error={runs.error} />
      <Card padded={false}>
        {runs.isPending ? <Loading /> : runs.data!.length === 0 ? <Empty icon={<Activity className="size-10" />} title="No runs match" /> : (
          <Table head={["Run", "Workflow", "Status", "At step", "Steps", "Duration", "Started"]}>
            {runs.data!.map((r) => (
              <tr key={r.run_id} className="hover:bg-slate-50">
                <td className={cell}>
                  <Link to={`/runs/${r.run_id}`} className="font-mono text-xs text-indigo-600 hover:underline">{r.run_id}</Link>
                  <div className="text-xs text-slate-400">{r.trigger}</div>
                </td>
                <td className={cell}><Link to={`/workflows/${r.workflow_id}`} className="hover:text-indigo-600">{name(r.workflow_id)}</Link></td>
                <td className={cell}>
                  <StatusBadge status={r.status} />
                  {r.error_code && <div className="mt-1 font-mono text-xs text-rose-600">{r.error_code}</div>}
                </td>
                <td className={`${cell} font-mono text-xs`}>{r.current_node_id ?? "—"}</td>
                <td className={cell}>{r.steps_executed}</td>
                <td className={cell}>{duration(between(r.created_at, r.finished_at))}</td>
                <td className={`${cell} whitespace-nowrap text-slate-500`}>{timeAgo(r.created_at)}</td>
              </tr>
            ))}
          </Table>
        )}
      </Card>
    </Page>
  );
}
