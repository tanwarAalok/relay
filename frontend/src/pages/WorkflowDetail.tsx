import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Pencil, Trash2 } from "lucide-react";
import { Link, useNavigate, useParams } from "react-router";
import { api } from "../api";
import { FlowView } from "../FlowView";
import { duration, between, timeAgo } from "../format";
import { useCatalog } from "../hooks";
import { RunButton } from "../RunDialog";
import { Button, Card, Empty, ErrorNote, Loading, Page, StatusBadge, Table, Tag, cell } from "../ui";

const BACK = { to: "/workflows", label: "Workflows" };

export function WorkflowDetail() {
  const { id = "" } = useParams();
  const workflow = useQuery({ queryKey: ["workflow", id], queryFn: () => api.workflow(id) });
  const runs = useQuery({ queryKey: ["runs", "workflow", id], queryFn: () => api.runs({ workflowId: id, limit: 20 }), refetchInterval: 3000 });
  const catalog = useCatalog();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const remove = useMutation({
    mutationFn: () => api.deleteWorkflow(id),
    onSuccess: () => {
      queryClient.invalidateQueries();
      navigate("/workflows");
    },
  });

  if (workflow.error) return <Page title="Workflow" back={BACK}><ErrorNote error={workflow.error} /></Page>;
  if (!workflow.data || !catalog.data) return <Loading />;
  const w = workflow.data;
  const definition = w.published_definition ?? w.draft_definition!;
  const trigger = definition.trigger;
  const runnable = w.status === "published" && trigger.type === "manual";
  const hookUrl = `${window.location.origin}${import.meta.env.DEV ? "/api" : ""}/hooks/${w.id}`;

  return (
    <Page
      back={BACK}
      title={<span className="flex items-center gap-3">{w.name} <StatusBadge status={w.status} /></span>}
      subtitle={<><span className="font-mono">{w.id}</span>{w.description && <> · {w.description}</>}</>}
      actions={<>
        <Link to={`/workflows/${w.id}/edit`}><Button><Pencil className="size-4" /> Edit</Button></Link>
        {runnable && <RunButton workflowId={w.id} />}
        <Button variant="danger" busy={remove.isPending} onClick={() => {
          if (confirm(`Delete "${w.name}" and all of its run history? This can't be undone.`)) remove.mutate();
        }}><Trash2 className="size-4" /> Delete</Button>
      </>}
    >
      {remove.error && <ErrorNote error={remove.error} />}
      {w.has_draft && (
        <div className="rounded-md bg-amber-50 px-4 py-3 text-sm text-amber-900 ring-1 ring-amber-200">
          This workflow has unpublished changes. Runs use the {w.published_definition ? "published version shown here" : "draft only after it's published"}.{" "}
          <Link to={`/workflows/${w.id}/edit`} className="font-medium underline">Open the editor</Link>
        </div>
      )}

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
        <Card title="Flow" className="lg:col-span-2">
          <FlowView catalog={catalog.data} definition={definition} />
        </Card>
        <Card title="How it starts">
          <div className="space-y-3 text-sm text-slate-600">
            <Tag tone="indigo">{trigger.type}</Tag>
            {trigger.type === "manual" && <p>Start it with <b>Run</b>, or <code className="text-xs">POST /workflows/{w.id}/trigger</code>. The input becomes <code>{"{{trigger.body}}"}</code>.</p>}
            {trigger.type === "webhook" && <>
              <p>Any system can start it with an HTTP POST. The JSON body becomes <code>{"{{trigger.body}}"}</code>.</p>
              <pre className="overflow-x-auto rounded-md bg-slate-900 p-3 text-xs leading-relaxed text-slate-100">{`curl -X POST ${hookUrl} \\
  -H 'Content-Type: application/json' \\
  -H 'X-Relay-Secret: <the workflow's secret>' \\
  -d '{"hello": "world"}'`}</pre>
            </>}
            {trigger.type === "schedule" && <p>Runs on the cron schedule <code className="rounded bg-slate-100 px-1">{String(trigger.cron)}</code>.</p>}
            <div className="border-t border-slate-100 pt-3 text-xs text-slate-500">
              {definition.nodes.length} steps · max {definition.limits?.max_steps ?? "default"} steps per run · updated {timeAgo(w.updated_at)}
            </div>
          </div>
        </Card>
      </div>

      <Card title="Recent runs" padded={false}>
        {runs.isPending ? <Loading /> : runs.data!.length === 0 ? <Empty title="No runs yet" /> : (
          <Table head={["Run", "Status", "Trigger", "Steps", "Duration", "Started"]}>
            {runs.data!.map((r) => (
              <tr key={r.run_id} className="hover:bg-slate-50">
                <td className={cell}><Link to={`/runs/${r.run_id}`} className="font-mono text-xs text-indigo-600 hover:underline">{r.run_id}</Link></td>
                <td className={cell}><StatusBadge status={r.status} /></td>
                <td className={cell}>{r.trigger}</td>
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
