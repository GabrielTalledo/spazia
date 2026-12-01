// Acceso con el estándar OGC SensorThings 1.1 (FE-89, ADR-0026, SPEC-030 R13-R16): interruptor apagado por omisión, con
// confirmación, segundo factor y auditoría en el servidor; la dirección se copia al portapapeles. Base: `Switches` de ai-admin.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Check, Copy, Globe2, TriangleAlert } from "lucide-react";
import { useState } from "react";
import type { components } from "../../api/schema";
import { getJson, sendJson } from "../../api/http";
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
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { Switch } from "../../components/ui/Switch";
import { registerMessages, t } from "../../i18n";
import { assetsMessages } from "../../i18n/es/assets";
import { TotpCancelled } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
import { useOpener } from "../assets/useReturnFocus";
import { formatDateTime } from "../../lib/datetime";
import { tx } from "./messages";

registerMessages(assetsMessages);

type FeatureSwitch = components["schemas"]["FeatureSwitch"];
const KEY = "sensorthings_facade" satisfies FeatureSwitch["switch_key"];
const QUERY = ["feature-switches", KEY] as const;
const PATH = "/api/sta/v1.1";
const PREVIOUS_PATH = "/sensorthings/v1.1";

const loadSwitch = async ({ signal }: { signal: AbortSignal }) => {
  const page = await getJson<{ items: FeatureSwitch[] }>("/api/v1/feature-switches", { signal });
  return page.items.find((s) => s.switch_key === KEY) ?? null;
};
const saveSwitch = (enabled: boolean) =>
  sendJson<FeatureSwitch>("PUT", `/api/v1/feature-switches/${KEY}`, {
    enabled,
  } satisfies components["schemas"]["FeatureSwitchWrite"]);

function Address() {
  const [copied, setCopied] = useState(false);
  const url = `${window.location.origin}${PATH}`;
  const copy = async () => {
    await navigator.clipboard?.writeText(url).catch(() => undefined);
    setCopied(true);
    window.setTimeout(() => setCopied(false), 2000);
  };
  return (
    <div className="flex flex-col gap-1">
      <span className="text-xs text-fg-2">{t("sensorthings.address")}</span>
      <div className="flex min-w-0 items-center gap-1 rounded-control border border-border bg-sunken pl-2.5">
        <code className="min-w-0 flex-1 truncate font-mono text-sm text-fg">{url}</code>
        <Button variant="ghost" onClick={() => void copy()} aria-label={t("sensorthings.copy")}>
          {copied ? (
            <Check size={14} aria-hidden="true" className="text-ok-fg" />
          ) : (
            <Copy size={14} aria-hidden="true" />
          )}
          <span className="hidden sm:inline">{t(copied ? "sensorthings.copied" : "sensorthings.copy")}</span>
        </Button>
      </div>
    </div>
  );
}

export function SensorThingsPanel({ run }: { run: <T>(action: () => Promise<T>) => Promise<T> }) {
  const client = useQueryClient();
  const query = useQuery({ queryKey: QUERY, queryFn: loadSwitch, staleTime: 15_000 });
  const save = useMutation({
    mutationFn: (enabled: boolean) => run(() => saveSwitch(enabled)),
    onSuccess: (s) => client.setQueryData(QUERY, s),
    onSettled: () => client.invalidateQueries({ queryKey: ["feature-switches"] }),
  });
  // Se conserva el último pedido al cerrar para que el diálogo no cambie de texto mientras sale.
  const [ask, setAsk] = useState({ open: false, enabled: true });
  const opener = useOpener();
  const asking = ask.enabled;
  const [note, setNote] = useState<{ text: string; error?: boolean } | null>(null);
  const sw = query.data;
  const on = sw?.enabled === true;
  const confirm = (enabled: boolean) => {
    setNote(null);
    save.mutate(enabled, {
      onSuccess: () => setNote({ text: t(enabled ? "sensorthings.enabled" : "sensorthings.disabled") }),
      onError: (e) => {
        if (!(e instanceof TotpCancelled)) setNote({ text: t("sensorthings.saveError"), error: true });
      },
    });
  };
  return (
    <Module title={t("sensorthings.title")} hint={t("sensorthings.hint")} icon={Globe2}>
      {query.isPending ? (
        <Skeleton className="h-20" />
      ) : query.isError ? (
        <p role="alert" className="flex items-center gap-2 text-sm text-critical-fg">
          <TriangleAlert size={14} aria-hidden="true" />
          {t("sensorthings.error")}
          <Button variant="ghost" onClick={() => void query.refetch()}>
            {t("state.retry")}
          </Button>
        </p>
      ) : (
        <div className="flex flex-col gap-3">
          <div className="flex items-center gap-3">
            <label htmlFor="sta-switch" className="min-w-0 flex-1 text-sm font-medium text-fg">
              {t("sensorthings.switch")}
            </label>
            <Badge tone={on ? "ok" : "nodata"}>{t(on ? "sensorthings.on" : "sensorthings.off")}</Badge>
            <Switch
              id="sta-switch"
              checked={on}
              disabled={save.isPending}
              onCheckedChange={(v) => (opener.remember(), setAsk({ open: true, enabled: v }))}
            />
          </div>
          <p className="text-sm text-fg-2">{t("sensorthings.about")}</p>
          <Address />
          <p className="text-xs break-all text-fg-3">
            {tx("sensorthings.previous", { url: `${window.location.origin}${PREVIOUS_PATH}` })}
          </p>
          {!on ? <p className="text-xs text-fg-2">{t("sensorthings.offNote")}</p> : null}
          {sw?.updated_at ? (
            <p className="num text-xs text-fg-3">
              {sw.updated_by_name
                ? t("sensorthings.changed", {
                    date: formatDateTime(sw.updated_at, { year: "always" }),
                    name: sw.updated_by_name,
                  })
                : t("sensorthings.changedAnon", { date: formatDateTime(sw.updated_at, { year: "always" }) })}
            </p>
          ) : null}
          <Toast text={note?.text ?? null} error={note?.error} collapse />
        </div>
      )}
      <AlertDialog open={ask.open} onOpenChange={(o) => setAsk((a) => ({ ...a, open: o }))}>
        <AlertDialogContent onCloseAutoFocus={opener.restore}>
          <AlertDialogHeader>
            <AlertDialogTitle>{t(asking ? "sensorthings.enableTitle" : "sensorthings.disableTitle")}</AlertDialogTitle>
            <AlertDialogDescription>
              {t(asking ? "sensorthings.enableBody" : "sensorthings.disableBody")}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>{t("sensorthings.cancel")}</AlertDialogCancel>
            <AlertDialogAction onClick={() => confirm(asking)}>
              {t(asking ? "sensorthings.enableConfirm" : "sensorthings.disableConfirm")}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </Module>
  );
}
