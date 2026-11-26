// Pestaña «Configuración» (FE-55, RF-04, CP-15; SPEC-009 R6–R9): formulario validado con las reglas del esquema, comparación
// deseada y reportada y seguimiento de la aplicación (relee cada 5 s hasta confirmar o 60 s).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { TriangleAlert } from "lucide-react";
import { useRef, useState, type ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { WriteError, putConfig, type ConfigDoc, type DeviceNode, type NodeConfigView } from "./api";
import { ConfigCompare } from "./ConfigCompare";
import { dkeys, useNodeConfig, useNow } from "./hooks";
import { FIELDS, getPath, setPath, validateField, type FieldDef } from "./validation";

const WATCH_MS = 60_000;
type Draft = Record<string, string | boolean>;

const initialDraft = (doc: ConfigDoc): Draft =>
  Object.fromEntries(
    FIELDS.map((f) => {
      const v = getPath(doc, f.path) ?? f.fallback;
      return [f.path, f.type === "bool" ? v === true : v === undefined ? "" : String(v)];
    }),
  );

const parse = (f: FieldDef, v: string | boolean): unknown =>
  f.type === "int" ? (typeof v === "string" && v.trim() !== "" ? Number(v) : Number.NaN) : v;

function Banner({ since, appliedS }: { since: number | null; appliedS: number | null }) {
  const ahora = useNow(1000);
  if (since === null) return null;
  const vencida = appliedS === null && ahora - since > WATCH_MS;
  const texto =
    appliedS !== null
      ? t("devices.config.applied", { s: appliedS })
      : vencida
        ? t("devices.config.notConfirmed")
        : t("devices.config.applying", { s: Math.max(0, Math.round((ahora - since) / 1000)) });
  return (
    <p
      role="status"
      className="rounded-control bg-sunken px-2 py-1 text-sm text-fg transition-opacity duration-(--dur-base)"
    >
      {texto}
    </p>
  );
}

interface FormProps {
  node: DeviceNode;
  view: NodeConfigView;
  admin: boolean;
  onSaved: (v: NodeConfigView) => void;
  onConflict: () => void;
  /** Contenido que va entre los campos y la barra fija (seguimiento y comparación). */
  children?: ReactNode;
}

function ConfigForm({ node, view, admin, onSaved, onConflict, children }: FormProps) {
  const desired = view.desired as ConfigDoc;
  const base = initialDraft(desired);
  const [draft, setDraft] = useState<Draft>(base);
  const [servidor, setServidor] = useState<Record<string, string>>({});
  const [aviso, setAviso] = useState<string | null>(null);
  const refs = useRef<Record<string, HTMLInputElement | null>>({});
  const errores: Record<string, string> = {};
  for (const f of FIELDS) {
    const e = validateField(f, parse(f, draft[f.path]));
    if (e) errores[f.path] = e;
  }
  const sucio = FIELDS.some((f) => draft[f.path] !== base[f.path]);

  const guardar = useMutation({
    mutationFn: () => {
      let doc: ConfigDoc = { ...desired, version: Number(desired.version ?? 0) + 1 };
      for (const f of FIELDS) if (draft[f.path] !== base[f.path]) doc = setPath(doc, f.path, parse(f, draft[f.path]));
      return putConfig(node.node_id, node.space_id, admin, doc);
    },
    onSuccess: (nuevo) => {
      setServidor({});
      setAviso(null);
      onSaved(nuevo);
    },
    onError: (error) => {
      if (error instanceof WriteError && error.status === 422) {
        const porCampo: Record<string, string> = {};
        for (const e of error.problem.errors ?? []) porCampo[e.field] = e.message;
        setServidor(porCampo);
        setAviso(t("devices.config.invalid"));
      } else if (error instanceof WriteError && error.status === 409) {
        setAviso(t("devices.config.conflict"));
        onConflict();
      } else setAviso(t("devices.config.saveError"));
    },
  });

  const intentar = () => {
    const primero = FIELDS.find((f) => errores[f.path]);
    if (primero) {
      setAviso(t("devices.config.invalid"));
      refs.current[primero.path]?.focus();
      return;
    }
    guardar.mutate();
  };
  const cambiar = (path: string, valor: string | boolean) => {
    setDraft((d) => ({ ...d, [path]: valor }));
    setServidor(({ [path]: _quitado, ...resto }) => resto);
  };

  return (
    <form
      data-testid="node-config-form"
      aria-label={t("devices.config.formLabel")}
      noValidate
      className="flex flex-col gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        intentar();
      }}
    >
      <div className="grid grid-cols-1 items-start gap-x-4 gap-y-3 min-[900px]:grid-cols-2">
        {FIELDS.map((f) => {
          const mensaje = servidor[f.path] ?? errores[f.path];
          const id = `cfg-${f.path}`;
          if (f.type === "bool")
            return (
              <label key={f.path} className="flex min-h-(--control-h) items-center gap-2 self-center text-sm text-fg">
                <input
                  type="checkbox"
                  data-testid={`config-field-${f.path}`}
                  checked={draft[f.path] === true}
                  onChange={(e) => cambiar(f.path, e.target.checked)}
                  className="size-4 accent-(--accent)"
                />
                {t(f.label)}
              </label>
            );
          return (
            <div key={f.path} className="flex flex-col gap-1">
              <label htmlFor={id} className="text-sm text-fg-2">
                {t(f.label)}
              </label>
              <input
                id={id}
                ref={(el) => {
                  refs.current[f.path] = el;
                }}
                data-testid={`config-field-${f.path}`}
                type={f.type === "int" ? "number" : "text"}
                inputMode={f.type === "int" ? "numeric" : undefined}
                min={f.min}
                max={f.max}
                value={String(draft[f.path])}
                aria-invalid={mensaje ? "true" : undefined}
                aria-describedby={`${id}-msg`}
                onChange={(e) => cambiar(f.path, e.target.value)}
                className="num h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg aria-invalid:border-critical"
              />
              <span
                id={`${id}-msg`}
                className={mensaje ? "min-h-4 text-xs text-critical-fg" : "min-h-4 text-xs text-fg-3"}
              >
                {mensaje ?? (f.type === "int" ? t("devices.field.range", { min: f.min ?? "", max: f.max ?? "" }) : "")}
              </span>
            </div>
          );
        })}
      </div>
      {aviso ? (
        <p role="alert" className="text-sm text-critical-fg">
          {aviso}
        </p>
      ) : null}
      {children}
      <div
        data-testid="config-actions"
        className="sticky bottom-0 z-10 mt-2 flex gap-2 border-t border-border bg-surface py-2"
      >
        <Button type="submit" data-testid="config-save" disabled={guardar.isPending || !sucio}>
          {guardar.isPending ? t("devices.config.saving") : t("devices.config.save")}
        </Button>
        {sucio ? (
          <Button
            type="button"
            variant="ghost"
            onClick={() => {
              setDraft(base);
              setServidor({});
              setAviso(null);
            }}
          >
            {t("devices.config.discard")}
          </Button>
        ) : null}
      </div>
    </form>
  );
}

export function ConfigTab({ node, admin }: { node: DeviceNode; admin: boolean }) {
  const cliente = useQueryClient();
  const [desde, setDesde] = useState<number | null>(null);
  const consulta = useNodeConfig(node.node_id, desde);
  const vista = consulta.data;
  const aplicadaS =
    desde !== null && vista?.in_sync ? Math.max(1, Math.round((consulta.dataUpdatedAt - desde) / 1000)) : null;

  if (consulta.isPending) return <Skeleton className="h-64" />;
  if (!vista)
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("devices.config.loadError")}
        action={<Button onClick={() => void consulta.refetch()}>{t("state.retry")}</Button>}
      />
    );
  const guardada = (nueva: NodeConfigView) => {
    cliente.setQueryData(dkeys.config(node.node_id), nueva);
    setDesde(Date.now());
  };
  const version = Number((vista.desired as ConfigDoc).version ?? 0);
  return (
    <div className="flex flex-col gap-3">
      <p className="num text-sm text-fg-2">{t("devices.config.version", { n: version })}</p>
      <ConfigForm
        key={version}
        node={node}
        view={vista}
        admin={admin}
        onSaved={guardada}
        onConflict={() => void consulta.refetch()}
      >
        <Banner since={desde} appliedS={aplicadaS} />
        <ConfigCompare
          desired={vista.desired as ConfigDoc}
          reported={vista.reported as ConfigDoc | null}
          inSync={vista.in_sync}
        />
      </ConfigForm>
    </div>
  );
}
