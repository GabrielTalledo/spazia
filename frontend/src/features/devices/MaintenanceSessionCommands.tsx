// Órdenes de la sesión (FE-62, SPEC-030 §2.3): la lista cerrada agrupada en «Revisar» y «Actuar», con opciones cerradas
// por orden (nunca texto libre) y confirmación antes de reiniciar el agente. Base: `OrdersPanel` de la consola de flota.
import { useQuery } from "@tanstack/react-query";
import { Send } from "lucide-react";
import { useId, useState, type ReactNode } from "react";
import { listVariables } from "../../api/endpoints";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "../../components/ui/AlertDialog";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { variableName } from "../../routes/panel/lib/format";
import { NativeSelect } from "../spaces/NativeSelect";
import type { MaintenanceCommandRequest } from "./MaintenanceSessionApi";
import {
  COMMANDS,
  DEFAULT_PARAMS,
  LEVELS,
  LINE_OPTIONS,
  SERVICES,
  SERVICE_KEY,
  commandHintKey,
  commandKey,
  isEnvironmental,
  requestOf,
  type CommandSpec,
  type ParamValues,
} from "./MaintenanceSessionModel";
import { useOpener } from "../assets/useReturnFocus";

interface Props {
  spaceId: string | null | undefined;
  /** Motivo por el que no se puede enviar ahora (límite u orden en curso); nulo si se puede. */
  blocked: string | null;
  busy: boolean;
  onRun: (body: MaintenanceCommandRequest) => void;
}

function Params({
  spec,
  p,
  set,
  variables,
}: {
  spec: CommandSpec;
  p: ParamValues;
  set: (c: Partial<ParamValues>) => void;
  variables: string[];
}) {
  const id = useId();
  const select = (label: string, key: string, control: ReactNode) => (
    <label key={key} htmlFor={`${id}-${key}`} className="flex min-w-0 flex-col gap-0.5 text-xs text-fg-2">
      {label}
      {control}
    </label>
  );
  const service = select(
    t("maint.param.service"),
    "svc",
    <NativeSelect
      id={`${id}-svc`}
      value={p.service}
      onChange={(e) => set({ service: e.target.value as ParamValues["service"] })}
    >
      {SERVICES.map((s) => (
        <option key={s} value={s}>
          {t(SERVICE_KEY[s])}
        </option>
      ))}
    </NativeSelect>,
  );
  if (spec.params === "service") return <div className="grid gap-2 sm:grid-cols-2">{service}</div>;
  if (spec.params === "logs")
    return (
      <div className="grid gap-2 sm:grid-cols-3">
        {service}
        {select(
          t("maint.param.level"),
          "lvl",
          <NativeSelect
            id={`${id}-lvl`}
            value={p.level}
            onChange={(e) => set({ level: e.target.value as ParamValues["level"] })}
          >
            {LEVELS.map((l) => (
              <option key={l} value={l}>
                {t(`maint.level.${l}`)}
              </option>
            ))}
          </NativeSelect>,
        )}
        {select(
          t("maint.param.lines"),
          "lines",
          <NativeSelect id={`${id}-lines`} value={p.lines} onChange={(e) => set({ lines: Number(e.target.value) })}>
            {LINE_OPTIONS.map((n) => (
              <option key={n} value={n}>
                {n}
              </option>
            ))}
          </NativeSelect>,
        )}
      </div>
    );
  return (
    <div className="grid gap-2 sm:grid-cols-2">
      {select(
        t("maint.param.variable"),
        "var",
        <NativeSelect id={`${id}-var`} value={p.variable} onChange={(e) => set({ variable: e.target.value })}>
          {variables.map((code) => (
            <option key={code} value={code}>
              {variableName(code)}
            </option>
          ))}
        </NativeSelect>,
      )}
    </div>
  );
}

function CommandRow({ spec, props, variables }: { spec: CommandSpec; props: Props; variables: string[] }) {
  const [p, setP] = useState<ParamValues>({ ...DEFAULT_PARAMS, variable: variables[0] ?? "" });
  const [confirming, setConfirming] = useState(false);
  const opener = useOpener();
  const params = { ...p, variable: p.variable || (variables[0] ?? "") };
  const body = requestOf(spec, params);
  const name = t(commandKey(spec.type));
  const send = () => (spec.confirm ? (opener.remember(), setConfirming(true)) : body && props.onRun(body));
  return (
    <li className="flex flex-col gap-2 rounded-inner border border-border bg-surface p-2 transition-colors duration-(--dur-fast) hover:border-border-strong">
      <div className="flex items-start gap-2">
        <div className="min-w-0 flex-1">
          <p className="text-sm font-medium text-fg">{name}</p>
          <p className="text-xs text-fg-2">{t(commandHintKey(spec.type))}</p>
        </div>
        <Button
          variant={spec.group === "act" ? "outline" : "default"}
          disabled={Boolean(props.blocked) || props.busy || !body}
          aria-label={t("maint.runNamed", { name })}
          onClick={send}
        >
          <Send size={14} aria-hidden="true" />
          {t("maint.run")}
        </Button>
      </div>
      {spec.params ? (
        <Params spec={spec} p={params} set={(c) => setP((x) => ({ ...x, ...c }))} variables={variables} />
      ) : null}
      {spec.confirm ? (
        <AlertDialog open={confirming} onOpenChange={setConfirming}>
          <AlertDialogContent onCloseAutoFocus={opener.restore}>
            <AlertDialogHeader>
              <AlertDialogTitle>{t("maint.restartTitle")}</AlertDialogTitle>
              <AlertDialogDescription>{t("maint.restartBody")}</AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>{t("maint.keep")}</AlertDialogCancel>
              <AlertDialogAction onClick={() => body && props.onRun(body)}>
                {t("maint.restartConfirm")}
              </AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      ) : null}
    </li>
  );
}

export function SessionCommands(props: Props) {
  const vars = useQuery({
    queryKey: ["variables", props.spaceId],
    queryFn: ({ signal }) => listVariables(props.spaceId as string, { signal }),
    enabled: Boolean(props.spaceId),
    staleTime: 60_000,
  });
  const variables = (vars.data ?? []).filter((v) => v.enabled && isEnvironmental(v.code)).map((v) => v.code);
  const shown = COMMANDS.filter((c) => c.params !== "sensor" || variables.length > 0);
  return (
    <section aria-labelledby="maint-cmds" className="flex flex-col gap-2">
      <h4 id="maint-cmds" className="text-sm font-semibold text-fg">
        {t("maint.commands")}
      </h4>
      {props.blocked ? (
        <p role="status" className="rounded-inner bg-warn-bg px-2 py-1.5 text-sm text-warn-fg">
          {props.blocked}
        </p>
      ) : null}
      {(["read", "act"] as const).map((group) => (
        <div key={group} className="flex flex-col gap-1.5">
          <p className="text-xs font-medium tracking-wide text-fg-2 uppercase">{t(`maint.group.${group}`)}</p>
          <ul className="grid gap-1.5 @2xl:grid-cols-2">
            {shown
              .filter((c) => c.group === group)
              .map((spec) => (
                <CommandRow key={spec.type} spec={spec} props={props} variables={variables} />
              ))}
          </ul>
        </div>
      ))}
    </section>
  );
}
