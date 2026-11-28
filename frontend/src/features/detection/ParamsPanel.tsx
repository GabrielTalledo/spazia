// Parámetros del conteo (FE-67, SPEC-024 R2): valores del bloque de visión con los rangos del contrato; el servidor responde
// 422 con el puntero del campo y aquí se muestra junto a él. Solo administración escribe. Base: ConfigTab de dispositivos.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { SlidersHorizontal } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { Skeleton } from "../../components/ui/Skeleton";
import { getNodeConfig, putConfig, WriteError } from "../devices/api";
import { Module, Switch, Toast } from "../notifications/parts";
import {
  conflictKey,
  fieldError,
  getPath,
  INPUT_SIZES,
  parseField,
  pointerPath,
  problemCode,
  setPath,
  VISION_FIELDS,
  type VisionField,
} from "./model";
import { tx } from "./text";

const GRUPOS = [
  ["count", "detection.params.groupCount"],
  ["detect", "detection.params.groupDetect"],
  ["view", "detection.params.groupView"],
] as const;
const INPUT =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg num";

interface ProblemaCampo {
  errors?: { pointer?: string; detail?: string }[];
}

export function ParamsPanel({ nodeId, spaceId, admin }: { nodeId: string; spaceId: string | null; admin: boolean }) {
  const cliente = useQueryClient();
  const clave = ["detection", "config", nodeId];
  const config = useQuery({ queryKey: clave, queryFn: ({ signal }) => getNodeConfig(nodeId, { signal }) });
  const [edicion, setEdicion] = useState<Record<string, string | boolean>>({});
  const [servidor, setServidor] = useState<Record<string, string>>({});
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const deseado = (config.data?.desired ?? {}) as Record<string, unknown>;

  const valor = (f: VisionField): string | boolean => {
    if (f.path in edicion) return edicion[f.path] as string | boolean;
    const v = getPath(deseado, f.path) ?? f.fallback;
    return f.kind === "bool" ? v === true : String(v);
  };
  const local = (f: VisionField) => {
    const e = fieldError(f, valor(f));
    return e ? tx(e.key, { min: e.min ?? "", max: e.max ?? "" }) : "";
  };
  const hayError = VISION_FIELDS.some((f) => local(f));

  const guardar = useMutation({
    mutationFn: () => {
      let doc: Record<string, unknown> = deseado;
      for (const f of VISION_FIELDS) doc = setPath(doc, f.path, parseField(f, valor(f)));
      return putConfig(nodeId, spaceId, true, doc);
    },
    onSuccess: (vista) => {
      cliente.setQueryData(clave, vista);
      setEdicion({});
      setServidor({});
      setAviso({ text: tx("detection.params.saved") });
    },
    onError: (e) => {
      const estado = e instanceof WriteError ? e.status : 0;
      if (estado === 409 && problemCode(e) === "agent_params_schema_unavailable") {
        setAviso({ text: tx(conflictKey(e, "detection.params.conflict")), error: true });
        return;
      }
      if (estado === 409) {
        void cliente.invalidateQueries({ queryKey: clave });
        setEdicion({});
        setAviso({ text: tx("detection.params.conflict"), error: true });
        return;
      }
      const lista = e instanceof WriteError ? ((e.problem as ProblemaCampo).errors ?? []) : [];
      const nuevos: Record<string, string> = {};
      for (const x of lista) if (x.pointer && x.detail) nuevos[pointerPath(x.pointer)] = x.detail;
      setServidor(nuevos);
      setAviso({ text: tx(estado === 422 ? "detection.params.invalid" : "detection.err.generic"), error: true });
    },
  });

  const cambiar = (f: VisionField, v: string | boolean) => {
    setEdicion({ ...edicion, [f.path]: v });
    if (servidor[f.path]) setServidor({ ...servidor, [f.path]: "" });
  };

  return (
    <Module
      title={tx("detection.params.title")}
      hint={tx("detection.params.hint")}
      icon={SlidersHorizontal}
      action={
        config.data ? (
          <Badge tone={config.data.in_sync ? "ok" : "warn"}>
            {tx(config.data.in_sync ? "detection.params.synced" : "detection.params.pending")}
          </Badge>
        ) : null
      }
    >
      {config.isPending ? (
        <Skeleton className="h-40" />
      ) : config.isError ? (
        <div role="alert" className="flex items-center gap-2 text-sm text-critical-fg">
          {tx("detection.loadError")}
          <Button variant="outline" onClick={() => void config.refetch()}>
            {tx("detection.retry")}
          </Button>
        </div>
      ) : (
        <form
          className="flex flex-col gap-4"
          noValidate
          onSubmit={(e) => {
            e.preventDefault();
            if (hayError) setAviso({ text: tx("detection.params.invalid"), error: true });
            else guardar.mutate();
          }}
        >
          {!admin ? <p className="text-sm text-fg-2">{tx("detection.params.readOnly")}</p> : null}
          {GRUPOS.map(([grupo, titulo]) => (
            <fieldset key={grupo} disabled={!admin} className="flex flex-col gap-2">
              <legend className="mb-1 text-sm font-medium text-fg">{tx(titulo)}</legend>
              <div className="grid gap-(--gap) sm:grid-cols-2 xl:grid-cols-3">
                {VISION_FIELDS.filter((f) => f.group === grupo).map((f) => {
                  const id = `vf-${f.path.replace(/\./g, "-")}`;
                  const v = valor(f);
                  if (f.kind === "bool")
                    return (
                      <div
                        key={f.path}
                        className="flex items-center justify-between gap-2 rounded-control border border-border px-2 py-1.5"
                      >
                        <span className="text-sm font-medium text-fg">{tx(f.key)}</span>
                        <Switch
                          checked={v === true}
                          label={tx(f.key)}
                          disabled={!admin}
                          onChange={(c) => cambiar(f, c)}
                        />
                      </div>
                    );
                  const tocado = f.path in edicion;
                  const error = servidor[f.path] || (tocado ? local(f) : "") || undefined;
                  const ayuda =
                    f.kind === "window"
                      ? tx("detection.field.activeHint")
                      : f.min !== undefined
                        ? tx("detection.params.range", { min: f.min, max: f.max ?? "" })
                        : undefined;
                  return (
                    <Field key={f.path} id={id} label={tx(f.key)} hint={ayuda} error={error}>
                      {f.kind === "size" ? (
                        <select
                          id={id}
                          value={String(v)}
                          onChange={(e) => cambiar(f, e.target.value)}
                          className={INPUT}
                        >
                          {INPUT_SIZES.map((n) => (
                            <option key={n} value={n}>
                              {n}
                            </option>
                          ))}
                        </select>
                      ) : (
                        <input
                          id={id}
                          inputMode={f.kind === "window" ? "text" : "decimal"}
                          value={String(v)}
                          aria-invalid={Boolean(error)}
                          aria-describedby={
                            [ayuda ? `${id}-hint` : "", error ? `${id}-err` : ""].filter(Boolean).join(" ") || undefined
                          }
                          onChange={(e) => cambiar(f, e.target.value)}
                          className={INPUT}
                        />
                      )}
                    </Field>
                  );
                })}
              </div>
            </fieldset>
          ))}
          <div className="flex items-center gap-3">
            {admin ? (
              <Button type="submit" disabled={guardar.isPending || Object.keys(edicion).length === 0}>
                {tx("detection.params.save")}
              </Button>
            ) : null}
            {aviso ? <Toast text={aviso.text} error={aviso.error} /> : null}
          </div>
        </form>
      )}
    </Module>
  );
}
