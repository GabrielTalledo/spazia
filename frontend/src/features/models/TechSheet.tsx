// Ficha técnica de la versión (FE-64): tamaño, formato, compatibilidad con el programa del nodo, huellas copiables y fechas.
import { Check, Copy, FileText } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { Module } from "../notifications/parts";
import type { ModelVersion } from "./api";
import { formatSize, formatWhen } from "./format";
import { versionName } from "./model";

function Hash({ label, value }: { label: string; value: string }) {
  const [copiado, setCopiado] = useState(false);
  const copiar = async () => {
    try {
      await navigator.clipboard.writeText(value);
      setCopiado(true);
      setTimeout(() => setCopiado(false), 1600);
    } catch {
      setCopiado(false);
    }
  };
  const Icono = copiado ? Check : Copy;
  return (
    <span className="flex items-center gap-1">
      <span className="num font-mono text-xs text-fg" title={value}>
        {`${value.slice(0, 10)}…${value.slice(-6)}`}
      </span>
      <Button variant="ghost" size="icon" aria-label={t("models.copy", { what: label })} onClick={() => void copiar()}>
        <Icono size={14} aria-hidden="true" />
      </Button>
      <span role="status" className="sr-only">
        {copiado ? t("models.copied") : ""}
      </span>
    </span>
  );
}

export function TechSheet({ version }: { version: ModelVersion }) {
  const filas: [Key, string][] = [
    ["models.detail.size", formatSize(version.size_bytes)],
    ["models.detail.format", (version.format ?? "ncnn").toUpperCase()],
    ["models.detail.minAgent", version.min_agent_version ?? t("models.unknown")],
    ["models.detail.input", version.input_size ? t("models.px", { n: version.input_size }) : t("models.unknown")],
    ["models.detail.created", formatWhen(version.created_at)],
  ];
  if (version.approved_at) filas.push(["models.detail.approved", formatWhen(version.approved_at)]);
  if (version.retired_at) filas.push(["models.detail.retired", formatWhen(version.retired_at)]);
  const huellas: [Key, string | undefined][] = [
    ["models.detail.sha", version.sha256],
    ["models.detail.source", version.source_weights_sha256],
  ];
  return (
    <Module title={t("models.detail.title", { name: versionName(version) })} icon={FileText}>
      <dl className="grid gap-x-3 sm:grid-cols-2">
        {filas.map(([clave, valor]) => (
          <div key={clave} className="flex min-h-7 items-center justify-between gap-2 border-b border-border">
            <dt className="text-xs text-fg-2">{t(clave)}</dt>
            <dd className="num text-sm text-fg">{valor}</dd>
          </div>
        ))}
      </dl>
      <dl className="grid gap-1">
        {huellas.map(([clave, valor]) => (
          <div key={clave} className="flex flex-wrap items-center justify-between gap-x-2">
            <dt className="text-xs text-fg-2">{t(clave)}</dt>
            <dd>
              {valor ? (
                <Hash label={t(clave)} value={valor} />
              ) : (
                <span className="text-sm text-fg-2">{t("models.unknown")}</span>
              )}
            </dd>
          </div>
        ))}
      </dl>
    </Module>
  );
}
