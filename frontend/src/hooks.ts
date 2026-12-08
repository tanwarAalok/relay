import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "./api";

export const useCatalog = () => useQuery({ queryKey: ["catalog"], queryFn: api.catalog, staleTime: Infinity });

export const useWorkflows = () => useQuery({ queryKey: ["workflows"], queryFn: api.workflows });

/** workflow id → name, for showing names where the API gives ids. */
export function useWorkflowNames(): (id: string) => string {
  const { data } = useWorkflows();
  return (id) => data?.find((w) => w.id === id)?.name ?? id;
}

/** Approve or reject, then refresh whatever shows approvals or runs. */
export function useDecision() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, approve }: { id: string; approve: boolean }) => (approve ? api.approve(id) : api.reject(id)),
    onSettled: () => {
      client.invalidateQueries({ queryKey: ["approvals"] });
      client.invalidateQueries({ queryKey: ["runs"] });
      client.invalidateQueries({ queryKey: ["run"] });
    },
  });
}
