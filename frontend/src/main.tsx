import { QueryClient, QueryClientProvider, useQuery, useQueryClient } from "@tanstack/react-query";
import "@xyflow/react/dist/style.css";
import "./index.css";
import { StrictMode, useEffect } from "react";
import { createRoot } from "react-dom/client";
import { RouterProvider, createBrowserRouter, useRouteError } from "react-router";
import { SIGNED_OUT, api } from "./api";
import { Layout } from "./Layout";
import { Approvals } from "./pages/Approvals";
import { Dashboard } from "./pages/Dashboard";
import { Login } from "./pages/Login";
import { RunDetail } from "./pages/RunDetail";
import { Runs } from "./pages/Runs";
import { WorkflowDetail } from "./pages/WorkflowDetail";
import { WorkflowEditor } from "./pages/WorkflowEditor";
import { Workflows } from "./pages/Workflows";
import { ErrorNote, Loading } from "./ui";

const queryClient = new QueryClient({
  defaultOptions: { queries: { retry: 1, refetchOnWindowFocus: true, staleTime: 2000 } },
});

function CrashPage() {
  const error = useRouteError();
  console.error(error);
  return (
    <div className="mx-auto max-w-xl space-y-3 p-10">
      <h1 className="text-lg font-semibold">Something went wrong on this page</h1>
      <ErrorNote error={error} />
      <a href={import.meta.env.BASE_URL} className="text-sm text-indigo-600 hover:underline">Back to the dashboard</a>
    </div>
  );
}

const router = createBrowserRouter(
  [
    {
      element: <Layout />,
      errorElement: <CrashPage />,
      children: [
        { path: "/", element: <Dashboard /> },
        { path: "/workflows", element: <Workflows /> },
        { path: "/workflows/new", element: <WorkflowEditor /> },
        { path: "/workflows/:id", element: <WorkflowDetail /> },
        { path: "/workflows/:id/edit", element: <WorkflowEditor /> },
        { path: "/runs", element: <Runs /> },
        { path: "/runs/:id", element: <RunDetail /> },
        { path: "/approvals", element: <Approvals /> },
        { path: "*", element: <div className="p-10 text-slate-500">Page not found.</div> },
      ],
    },
  ],
  { basename: import.meta.env.BASE_URL.replace(/\/$/, "") },
);

/** Shows sign-in until the API accepts our session; any 401 later sends us back to it. */
function App() {
  const client = useQueryClient();
  const session = useQuery({ queryKey: ["session"], queryFn: api.session, staleTime: Infinity });
  useEffect(() => {
    const signedOut = () => client.setQueryData(["session"], false);
    window.addEventListener(SIGNED_OUT, signedOut);
    return () => window.removeEventListener(SIGNED_OUT, signedOut);
  }, [client]);
  if (session.isPending) return <Loading />;
  if (!session.data) return <Login />;
  return <RouterProvider router={router} />;
}

createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <App />
    </QueryClientProvider>
  </StrictMode>,
);
