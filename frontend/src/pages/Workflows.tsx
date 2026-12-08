import { Clock, Hand, Plus, Webhook, Workflow as WorkflowIcon } from "lucide-react";
import { Link } from "react-router";
import { timeAgo } from "../format";
import { useWorkflows } from "../hooks";
import { RunButton } from "../RunDialog";
import { Button, Card, Empty, ErrorNote, Loading, Page, StatusBadge, Tag } from "../ui";

export const TRIGGER_ICONS: Record<string, typeof Webhook> = { webhook: Webhook, schedule: Clock, manual: Hand };

export function Workflows() {
  const workflows = useWorkflows();
  return (
    <Page title="Workflows" subtitle="What runs when something happens."
      actions={<Link to="/workflows/new"><Button variant="primary"><Plus className="size-4" /> New workflow</Button></Link>}>
      <ErrorNote error={workflows.error} />
      {workflows.isPending ? <Loading /> : workflows.data!.length === 0 ? (
        <Card><Empty icon={<WorkflowIcon className="size-10" />} title="No workflows yet">Create one to get started.</Empty></Card>
      ) : (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-3">
          {workflows.data!.map((w) => {
            const Icon = TRIGGER_ICONS[w.trigger ?? ""] ?? Hand;
            return (
              <div key={w.id} className="flex flex-col rounded-lg bg-white p-4 shadow-sm ring-1 ring-slate-200 transition hover:ring-indigo-300">
                <Link to={`/workflows/${w.id}`} className="flex-1">
                  <div className="flex items-start justify-between gap-2">
                    <h3 className="font-semibold text-slate-900">{w.name}</h3>
                    <StatusBadge status={w.status} />
                  </div>
                  <p className="mt-1 font-mono text-xs text-slate-400">{w.id}</p>
                  <p className="mt-2 line-clamp-2 text-sm text-slate-600">{w.description || "No description."}</p>
                </Link>
                <div className="mt-4 flex items-center justify-between gap-2 border-t border-slate-100 pt-3">
                  <div className="flex items-center gap-2 text-xs text-slate-500">
                    <Tag><Icon className="mr-1 size-3" />{w.trigger ?? "?"}</Tag>
                    {w.has_draft && <Tag tone="amber">unpublished changes</Tag>}
                    <span>{timeAgo(w.updated_at)}</span>
                  </div>
                  <div className="flex gap-1.5">
                    <Link to={`/workflows/${w.id}/edit`}><Button className="px-2 py-1 text-xs">Edit</Button></Link>
                    {w.trigger === "manual" && w.status === "published" && <RunButton workflowId={w.id} variant="secondary" />}
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </Page>
  );
}
