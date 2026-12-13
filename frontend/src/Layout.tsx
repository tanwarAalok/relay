import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Activity, CheckCircle2, LayoutDashboard, LogOut, Workflow } from "lucide-react";
import { NavLink, Outlet } from "react-router";
import { api } from "./api";

const NAV = [
  { to: "/", label: "Dashboard", icon: LayoutDashboard, end: true },
  { to: "/workflows", label: "Workflows", icon: Workflow },
  { to: "/runs", label: "Runs", icon: Activity },
  { to: "/approvals", label: "Approvals", icon: CheckCircle2 },
];

export function Layout() {
  const client = useQueryClient();
  const user = useQuery({ queryKey: ["session"], queryFn: api.session, staleTime: Infinity });
  const pending = useQuery({ queryKey: ["approvals", "pending"], queryFn: () => api.approvals("pending"), refetchInterval: 5000 });
  const signOut = async () => {
    await api.signOut();
    // keep the session query itself: App is subscribed to it, and clear() would orphan that subscription
    client.setQueryData(["session"], null);
    client.removeQueries({ predicate: (q) => q.queryKey[0] !== "session" });
  };
  return (
    <div className="flex h-screen">
      <aside className="flex w-56 shrink-0 flex-col bg-slate-900 text-slate-300">
        <div className="flex items-center gap-2 px-5 py-5">
          <span className="grid size-8 place-items-center rounded-lg bg-indigo-500 font-bold text-white">R</span>
          <div>
            <div className="text-sm font-semibold text-white">Relay</div>
            <div className="text-xs text-slate-400">Workflow orchestrator</div>
          </div>
        </div>
        <nav className="flex-1 space-y-0.5 px-3">
          {NAV.map(({ to, label, icon: Icon, end }) => (
            <NavLink
              key={to}
              to={to}
              end={end}
              className={({ isActive }) =>
                `flex items-center gap-3 rounded-md px-3 py-2 text-sm font-medium transition ${
                  isActive ? "bg-slate-800 text-white" : "hover:bg-slate-800/60 hover:text-white"}`}
            >
              <Icon className="size-4" />
              <span className="flex-1">{label}</span>
              {to === "/approvals" && (pending.data?.length ?? 0) > 0 && (
                <span className="rounded-full bg-amber-400 px-1.5 text-xs font-semibold text-slate-900">{pending.data!.length}</span>
              )}
            </NavLink>
          ))}
        </nav>
        <div className="m-3 border-t border-slate-800 pt-3">
          <div className="flex items-center gap-2 px-3 pb-2 text-sm text-slate-300">
            <span className="grid size-6 place-items-center rounded-full bg-slate-700 text-xs font-semibold uppercase text-white">
              {user.data?.[0]}
            </span>
            <span className="truncate">{user.data}</span>
          </div>
          <button onClick={signOut} className="flex w-full items-center gap-3 rounded-md px-3 py-2 text-sm text-slate-400 hover:bg-slate-800 hover:text-white">
            <LogOut className="size-4" /> Sign out
          </button>
        </div>
      </aside>
      <main className="min-w-0 flex-1 overflow-y-auto">
        <Outlet />
      </main>
    </div>
  );
}
