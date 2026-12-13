import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ReactFlowProvider } from "@xyflow/react";
import { useNavigate, useParams } from "react-router";
import { api } from "../api";
import { Builder } from "../Builder";
import { useCatalog } from "../hooks";
import { ErrorNote, Loading } from "../ui";

/** /workflows/new and /workflows/:id/edit: the drag-and-drop builder, full height. */
export function WorkflowEditor() {
  const { id } = useParams();
  const navigate = useNavigate();
  const client = useQueryClient();
  const catalog = useCatalog();
  const workflow = useQuery({ queryKey: ["workflow", id], queryFn: () => api.workflow(id!), enabled: !!id, staleTime: Infinity });

  if (catalog.error || workflow.error) return <div className="p-6"><ErrorNote error={catalog.error ?? workflow.error} /></div>;
  if (!catalog.data || (id && !workflow.data)) return <Loading />;
  return (
    // The builder uses React Flow hooks (drop position, etc.) outside the canvas itself.
    <ReactFlowProvider key={id ?? "new"}>
    <Builder
      catalog={catalog.data}
      workflow={workflow.data ?? null}
      back={id ? { to: `/workflows/${id}`, label: "Workflow" } : { to: "/workflows", label: "Workflows" }}
      onSaved={(savedId) => {
        client.invalidateQueries({ queryKey: ["workflows"] });
        client.invalidateQueries({ queryKey: ["workflow", savedId] });
        if (!id) navigate(`/workflows/${savedId}/edit`, { replace: true });
      }}
    />
    </ReactFlowProvider>
  );
}
