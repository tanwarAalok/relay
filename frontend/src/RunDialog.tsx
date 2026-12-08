import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Play } from "lucide-react";
import { useRef, useState } from "react";
import { useNavigate } from "react-router";
import { api } from "./api";
import { Button, ErrorNote } from "./ui";

/** "Run" for a manual workflow: asks for the JSON input, starts the run, opens it. */
export function RunButton({ workflowId, variant = "primary" }: { workflowId: string; variant?: "primary" | "secondary" }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [input, setInput] = useState("{\n  \n}");
  const [parseError, setParseError] = useState<string | null>(null);
  const navigate = useNavigate();
  const client = useQueryClient();
  const start = useMutation({
    mutationFn: (body: unknown) => api.trigger(workflowId, body),
    onSuccess: (run) => {
      client.invalidateQueries({ queryKey: ["runs"] });
      dialog.current?.close();
      navigate(`/runs/${run.run_id}`);
    },
  });
  const submit = () => {
    try {
      const body = input.trim() === "" ? {} : JSON.parse(input);
      setParseError(null);
      start.mutate(body);
    } catch (e) {
      setParseError(`Input is not valid JSON: ${(e as Error).message}`);
    }
  };
  return (
    <>
      <Button variant={variant} onClick={() => dialog.current?.showModal()}>
        <Play className="size-4" /> Run
      </Button>
      <dialog ref={dialog} className="m-auto w-full max-w-lg rounded-lg p-0 shadow-xl backdrop:bg-slate-900/40">
        <div className="space-y-3 p-5">
          <h2 className="text-base font-semibold">Run <code className="text-indigo-700">{workflowId}</code></h2>
          <p className="text-sm text-slate-500">
            The input becomes <code>{"{{trigger.body}}"}</code>: steps read fields as <code>{"{{trigger.body.name}}"}</code>.
          </p>
          <textarea
            className="h-44 w-full rounded-md border border-slate-300 p-2 font-mono text-sm focus:border-indigo-500 focus:outline-2 focus:outline-indigo-200"
            value={input}
            onChange={(e) => setInput(e.target.value)}
            spellCheck={false}
          />
          <ErrorNote error={parseError ?? start.error} />
          <div className="flex justify-end gap-2">
            <Button variant="ghost" onClick={() => dialog.current?.close()}>Cancel</Button>
            <Button variant="primary" busy={start.isPending} onClick={submit}><Play className="size-4" /> Start run</Button>
          </div>
        </div>
      </dialog>
    </>
  );
}
