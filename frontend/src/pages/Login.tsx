import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "../api";
import { Button, ErrorNote } from "../ui";

export function Login() {
  const [token, setToken] = useState("");
  const client = useQueryClient();
  const signIn = useMutation({
    mutationFn: () => api.signIn(token),
    onSuccess: () => client.setQueryData(["session"], true),
  });
  return (
    <div className="flex min-h-screen items-center justify-center bg-slate-900 px-4">
      <form
        className="w-full max-w-sm space-y-5 rounded-xl bg-white p-8 shadow-xl"
        onSubmit={(e) => { e.preventDefault(); signIn.mutate(); }}
      >
        <div className="flex items-center gap-3">
          <span className="grid size-10 place-items-center rounded-lg bg-indigo-600 text-lg font-bold text-white">R</span>
          <div>
            <h1 className="text-lg font-semibold">Relay</h1>
            <p className="text-sm text-slate-500">AI workflow orchestrator</p>
          </div>
        </div>
        <label className="block">
          <span className="text-sm font-medium text-slate-700">API token</span>
          <input
            type="password"
            autoFocus
            value={token}
            onChange={(e) => setToken(e.target.value)}
            className="mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm focus:border-indigo-500 focus:outline-2 focus:outline-indigo-200"
          />
          <span className="mt-1 block text-xs text-slate-500">
            The server's <code>RELAY_API_TOKEN</code> (<code>relay-dev-token</code> unless you set one).
          </span>
        </label>
        <ErrorNote error={signIn.error} />
        <Button type="submit" variant="primary" className="w-full py-2" busy={signIn.isPending} disabled={!token}>Sign in</Button>
      </form>
    </div>
  );
}
