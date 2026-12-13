import { useQuery } from "@tanstack/react-query";
import { CheckCircle2 } from "lucide-react";
import { Link, useSearchParams } from "react-router";
import { api } from "../api";
import { dateTime, timeAgo } from "../format";
import { useDecision } from "../hooks";
import { Button, Card, Empty, ErrorNote, Loading, Page, StatusBadge } from "../ui";

const TABS = ["pending", "approved", "rejected", "closed"];

export function Approvals() {
  const [params, setParams] = useSearchParams();
  const tab = params.get("status") ?? "pending";
  const approvals = useQuery({ queryKey: ["approvals", tab], queryFn: () => api.approvals(tab), refetchInterval: 5000 });
  const decide = useDecision();

  return (
    <Page title="Approvals" subtitle="Sensitive steps wait here for a person to decide.">
      <div className="flex gap-1 border-b border-slate-200">
        {TABS.map((t) => (
          <button key={t} onClick={() => setParams({ status: t })}
            className={`-mb-px border-b-2 px-3 py-2 text-sm font-medium capitalize ${t === tab ? "border-indigo-600 text-indigo-700" : "border-transparent text-slate-500 hover:text-slate-800"}`}>
            {t}
          </button>
        ))}
      </div>
      <ErrorNote error={approvals.error ?? decide.error} />
      {approvals.isPending ? <Loading /> : approvals.data!.length === 0 ? (
        <Card><Empty icon={<CheckCircle2 className="size-10" />} title={tab === "pending" ? "All caught up" : `No ${tab} approvals`} /></Card>
      ) : (
        <div className="space-y-3">
          {approvals.data!.map((a) => (
            <div key={a.id} className="flex flex-wrap items-center gap-4 rounded-lg bg-white px-5 py-4 shadow-sm ring-1 ring-slate-200">
              <div className="min-w-0 flex-1">
                <p className="font-medium text-slate-900">{a.message}</p>
                <p className="mt-1 text-xs text-slate-500">
                  step <code>{a.node_id}</code> · <Link to={`/runs/${a.run_id}`} className="text-indigo-600 hover:underline">run {a.run_id}</Link> · asked {timeAgo(a.created_at)}
                  {a.decided_at && <> · {a.status} by {a.decided_by ?? "—"} at {dateTime(a.decided_at)}</>}
                </p>
              </div>
              {a.status === "pending" ? (
                <div className="flex gap-2">
                  <Button variant="danger" onClick={() => decide.mutate({ id: a.id, approve: false })}>Reject</Button>
                  <Button variant="success" onClick={() => decide.mutate({ id: a.id, approve: true })}>Approve</Button>
                </div>
              ) : <StatusBadge status={a.status} />}
            </div>
          ))}
        </div>
      )}
    </Page>
  );
}
