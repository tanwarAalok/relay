import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { api } from "../api";
import { Button, ErrorNote } from "../ui";

const INPUT =
  "mt-1 w-full rounded-md border border-slate-300 px-3 py-2 text-sm focus:border-indigo-500 focus:outline-2 focus:outline-indigo-200";

export function Login() {
  const [mode, setMode] = useState<"signIn" | "signUp">("signIn");
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const client = useQueryClient();
  const submit = useMutation({
    mutationFn: () => (mode === "signIn" ? api.signIn(username, password) : api.signUp(username, password)),
    onSuccess: (session) => client.setQueryData(["session"], session.username),
  });
  const demoUser = useQuery({ queryKey: ["demo-user"], queryFn: api.demoUser, staleTime: Infinity }).data;
  const demo = useMutation({
    mutationFn: api.signInAsDemo,
    onSuccess: (session) => client.setQueryData(["session"], session.username),
  });
  const signingUp = mode === "signUp";
  const switchMode = () => {
    setMode(signingUp ? "signIn" : "signUp");
    submit.reset();
  };

  return (
    <div className="flex min-h-screen items-center justify-center bg-slate-900 px-4">
      <form
        className="w-full max-w-sm space-y-5 rounded-xl bg-white p-8 shadow-xl"
        onSubmit={(e) => { e.preventDefault(); submit.mutate(); }}
      >
        <div className="flex items-center gap-3">
          <span className="grid size-10 place-items-center rounded-lg bg-indigo-600 text-lg font-bold text-white">R</span>
          <div>
            <h1 className="text-lg font-semibold">{signingUp ? "Create your account" : "Sign in to Relay"}</h1>
            <p className="text-sm text-slate-500">AI workflow orchestrator</p>
          </div>
        </div>
        <label className="block">
          <span className="text-sm font-medium text-slate-700">Username</span>
          <input autoFocus autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} className={INPUT} />
          {signingUp && <span className="mt-1 block text-xs text-slate-500">3–32 letters, digits, ".", "_" or "-".</span>}
        </label>
        <label className="block">
          <span className="text-sm font-medium text-slate-700">Password</span>
          <input
            type="password"
            autoComplete={signingUp ? "new-password" : "current-password"}
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            className={INPUT}
          />
          {signingUp && <span className="mt-1 block text-xs text-slate-500">At least 8 characters.</span>}
        </label>
        <ErrorNote error={submit.error} />
        <Button type="submit" variant="primary" className="w-full py-2" busy={submit.isPending} disabled={!username || !password}>
          {signingUp ? "Create account" : "Sign in"}
        </Button>
        {demoUser && (
          <>
            <div className="flex items-center gap-3 text-xs text-slate-400">
              <span className="h-px flex-1 bg-slate-200" />or<span className="h-px flex-1 bg-slate-200" />
            </div>
            <ErrorNote error={demo.error} />
            <Button type="button" className="w-full py-2" busy={demo.isPending} onClick={() => demo.mutate()}>
              Try the demo (no sign-up)
            </Button>
          </>
        )}
        <p className="text-center text-sm text-slate-500">
          {signingUp ? "Already have an account?" : "New to Relay?"}{" "}
          <button type="button" onClick={switchMode} className="font-medium text-indigo-600 hover:underline">
            {signingUp ? "Sign in" : "Create an account"}
          </button>
        </p>
      </form>
    </div>
  );
}
