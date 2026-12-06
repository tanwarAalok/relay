import { ReactFlowProvider } from "@xyflow/react";
import "@xyflow/react/dist/style.css";
import "./builder.css";
import { StrictMode, useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import { api } from "./api";
import { Builder } from "./Builder";
import type { Catalog, Workflow } from "./types";

/** Mounted by the console's builder page: <div id="builder" data-workflow-id="..."> (empty for a new one). */
function App({ workflowId }: { workflowId: string }) {
  const [loaded, setLoaded] = useState<{ catalog: Catalog; workflow: Workflow | null } | null>(null);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    Promise.all([api.catalog(), workflowId ? api.workflow(workflowId) : Promise.resolve(null)])
      .then(([catalog, workflow]) => setLoaded({ catalog, workflow }))
      .catch((e: Error) => setError(e.message));
  }, [workflowId]);
  if (error) return <p className="error">{error}</p>;
  if (!loaded) return <p className="muted">Loading…</p>;
  return (
    <ReactFlowProvider>
      <Builder catalog={loaded.catalog} workflow={loaded.workflow} />
    </ReactFlowProvider>
  );
}

const root = document.getElementById("builder");
if (root) {
  createRoot(root).render(<StrictMode><App workflowId={root.dataset.workflowId ?? ""} /></StrictMode>);
}
