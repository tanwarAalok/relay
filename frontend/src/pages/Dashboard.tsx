import { useQuery } from "@tanstack/react-query";
import { AlertTriangle, CheckCircle2, Hand, Plus, Zap } from "lucide-react";
import type { ReactNode } from "react";
import { Link } from "react-router";
import { api } from "../api";
import { timeAgo } from "../format";
import { useDecision, useWorkflowNames, useWorkflows } from "../hooks";
import { Button, Card, Empty, Loading, Page, StatusBadge, Table, cell } from "../ui";

function Stat({ label, value, icon, tone, to }: { label: string; value: ReactNode; icon: ReactNode; tone: string; to: string }) {
  return (
    <Link to={to} className="flex items-center gap-4 rounded-lg bg-white p-4 shadow-sm ring-1 ring-slate-200 transition hover:ring-indigo-300">
      <span className={`grid size-10 place-items-center rounded-lg ${tone}`}>{icon}</span>
      <div>
        <div className="text-2xl font-semibold text-slate-900">{value}</div>
        <div className="text-sm text-slate-500">{label}</div>
      </div>
    </Link>
  );
}

export function Dashboard() {
  const runs = useQuery({ queryKey: ["runs", "dashboard"], queryFn: () => api.runs({ limit: 100 }), refetchInterval: 3000 });
  const pending = useQuery({ queryKey: ["approvals", "pending"], queryFn: () => api.approvals("pending"), refetchInterval: 5000 });
  const workflows = useWorkflows();
  const name = useWorkflowNames();
  const decide = useDecision();

  const all = runs.data ?? [];
  const count = (...statuses: string[]) => all.filter((r) => statuses.includes(r.status)).length;
  const finished = count("succeeded", "failed");
  const successRate = finished ? `${Math.round((count("succeeded") / finished) * 100)}%` : "—";

  if (workflows.data?.length === 0) {
    return (
      <Page title="Welcome to Relay">
        <Card>
          <Empty icon={<Zap className="size-10" />} title="No workflows yet">
            Build your first one on the canvas: drag steps, connect them, publish.
            <div className="mt-4"><Link to="/workflows/new"><Button variant="primary"><Plus className="size-4" /> New workflow</Button></Link></div>
          </Empty>
        </Card>
      </Page>
    );
  }

  return (
    <Page title="Dashboard" subtitle="Across the last 100 runs. Updates live."
      actions={<Link to="/workflows/new"><Button variant="primary"><Plus className="size-4" /> New workflow</Button></Link>}>
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Stat label="Running now" value={count("queued", "running")} icon={<Zap className="size-5" />} tone="bg-blue-50 text-blue-600" to="/runs?status=running" />
        <Stat label="Waiting for approval" value={pending.data?.length ?? "—"} icon={<Hand className="size-5" />} tone="bg-amber-50 text-amber-600" to="/approvals" />
        <Stat label="Failed" value={count("failed")} icon={<AlertTriangle className="size-5" />} tone="bg-rose-50 text-rose-600" to="/runs?status=failed" />
        <Stat label="Success rate" value={successRate} icon={<CheckCircle2 className="size-5" />} tone="bg-emerald-50 text-emerald-600" to="/runs?status=succeeded" />
      </div>

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        <Card title="Recent runs" className="lg:col-span-2" padded={false} actions={<Link to="/runs" className="text-sm text-indigo-600 hover:underline">All runs</Link>}>
          {runs.isPending ? <Loading /> : all.length === 0 ? <Empty title="No runs yet">Start one from a workflow's page.</Empty> : (
            <Table head={["Workflow", "Status", "Steps", "Started"]}>
              {all.slice(0, 8).map((r) => (
                <tr key={r.run_id} className="hover:bg-slate-50">
                  <td className={cell}><Link to={`/runs/${r.run_id}`} className="font-medium text-slate-800 hover:text-indigo-600">{name(r.workflow_id)}</Link>
                    <div className="font-mono text-xs text-slate-400">{r.run_id}</div></td>
                  <td className={cell}><StatusBadge status={r.status} /></td>
                  <td className={cell}>{r.steps_executed}</td>
                  <td className={`${cell} whitespace-nowrap text-slate-500`}>{timeAgo(r.created_at)}</td>
                </tr>
              ))}
            </Table>
          )}
        </Card>

        <Card title="Needs your decision" padded={false} actions={<Link to="/approvals" className="text-sm text-indigo-600 hover:underline">Inbox</Link>}>
          {pending.isPending ? <Loading /> : pending.data!.length === 0 ? <Empty title="Nothing waiting" /> : (
            <ul className="divide-y divide-slate-100">
              {pending.data!.slice(0, 5).map((a) => (
                <li key={a.id} className="space-y-2 px-4 py-3">
                  <p className="text-sm text-slate-800">{a.message}</p>
                  <div className="flex items-center justify-between gap-2">
                    <Link to={`/runs/${a.run_id}`} className="text-xs text-slate-500 hover:text-indigo-600">{timeAgo(a.created_at)} · view run</Link>
                    <div className="flex gap-1.5">
                      <Button variant="danger" className="px-2 py-1 text-xs" onClick={() => decide.mutate({ id: a.id, approve: false })}>Reject</Button>
                      <Button variant="success" className="px-2 py-1 text-xs" onClick={() => decide.mutate({ id: a.id, approve: true })}>Approve</Button>
                    </div>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </Card>
      </div>
    </Page>
  );
}
