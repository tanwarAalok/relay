import { useState } from "react";
import type { ParamSpec } from "./types";

/** One input generated from a catalog param spec. Objects are edited as JSON text. */
export function ParamField({ name, spec, value, onChange }: {
  name: string;
  spec: ParamSpec;
  value: unknown;
  onChange: (value: unknown) => void;
}) {
  const label = (
    <span className="field-label">
      {name}{spec.required && <span className="req"> *</span>}
      {spec.templatable && <span className="hint" title="Can use {{trigger.body.x}} or {{steps.<id>.output.x}}"> {"{{ }}"}</span>}
    </span>
  );
  const help = spec.description && <span className="help">{spec.description}</span>;

  if (spec.enum.length > 0) {
    return (
      <label className="field">{label}
        <select value={typeof value === "string" ? value : ""} onChange={(e) => onChange(e.target.value || undefined)}>
          <option value="">—</option>
          {spec.enum.map((v) => <option key={v} value={v}>{v}</option>)}
        </select>{help}
      </label>
    );
  }
  if (spec.type === "boolean") {
    return (
      <label className="field inline">
        <input type="checkbox" checked={value === true} onChange={(e) => onChange(e.target.checked)} />{label}{help}
      </label>
    );
  }
  if (spec.type === "number") {
    return (
      <label className="field">{label}
        <input
          type="number"
          value={typeof value === "number" ? value : ""}
          onChange={(e) => onChange(e.target.value === "" ? undefined : Number(e.target.value))}
        />{help}
      </label>
    );
  }
  if (spec.type === "object") return <JsonField label={label} help={help} value={value} onChange={onChange} />;

  const long = name === "prompt" || name === "message" || name === "body";
  return (
    <label className="field">{label}
      {long
        ? <textarea rows={4} value={typeof value === "string" ? value : ""} onChange={(e) => onChange(e.target.value || undefined)} />
        : <input value={typeof value === "string" ? value : ""} onChange={(e) => onChange(e.target.value || undefined)} />}
      {help}
    </label>
  );
}

/** JSON text that only updates the value once it parses. The parent keys it per node, so it resets on reselect. */
function JsonField({ label, help, value, onChange }: {
  label: React.ReactNode;
  help: React.ReactNode;
  value: unknown;
  onChange: (value: unknown) => void;
}) {
  const [text, setText] = useState(() => (value === undefined ? "" : JSON.stringify(value, null, 2)));
  const [error, setError] = useState<string | null>(null);
  return (
    <label className="field">{label}
      <textarea
        rows={6}
        className="mono"
        value={text}
        onChange={(e) => {
          setText(e.target.value);
          if (e.target.value.trim() === "") { setError(null); onChange(undefined); return; }
          try { onChange(JSON.parse(e.target.value)); setError(null); } catch (err) { setError((err as Error).message); }
        }}
      />
      {error ? <span className="field-error">{error}</span> : help}
    </label>
  );
}
