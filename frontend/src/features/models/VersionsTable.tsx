// Tabla densa de versiones (FE-64): estado, archivo, firma, métricas principales y nodos que la usan; la fila abre la ficha.
// Base: patrón de TaskTable (tabla densa con región desplazable en pantallas angostas).
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import type { ModelVersion } from "./api";
import { countNodes, formatRatio } from "./format";
import { STATUS_TONE, versionName } from "./model";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg whitespace-nowrap";
const COLUMNS = ["version", "status", "file", "signature", "metrics", "nodes"] as const;

export function VersionsTable({
  versions,
  selected,
  onSelect,
}: {
  versions: ModelVersion[];
  selected: string | null;
  onSelect: (id: string) => void;
}) {
  return (
    <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t("models.versions.title")}>
      <table className="w-full border-collapse">
        <caption className="sr-only">{t("models.versions.title")}</caption>
        <thead className="border-b border-border bg-sunken">
          <tr>
            {COLUMNS.map((c) => (
              <th key={c} scope="col" className={TH}>
                {t(`models.col.${c}`)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-border">
          {versions.map((v) => {
            const id = v.model_version_id ?? "";
            const activa = selected === id;
            const archivo = v.artifact_status ?? "awaiting_upload";
            const firma = v.signature_status ?? "missing";
            return (
              <tr
                key={id}
                onClick={() => onSelect(id)}
                className={cn(
                  "h-9 cursor-pointer transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none",
                  activa && "bg-accent-soft",
                )}
              >
                <th scope="row" className={cn(TD, "text-left")}>
                  <button
                    type="button"
                    aria-pressed={activa}
                    aria-label={t("models.select", { name: versionName(v) })}
                    className="inline-flex min-h-7 items-center gap-1.5 rounded-control font-medium underline-offset-2 hover:underline"
                  >
                    {v.name}
                    <span className="num font-normal text-fg-2">{v.version}</span>
                  </button>
                </th>
                <td className={TD}>
                  <Badge tone={STATUS_TONE[v.status]}>{t(`models.status.${v.status}`)}</Badge>
                </td>
                <td className={cn(TD, archivo === "mismatch" ? "text-critical-fg" : "text-fg-2")}>
                  {t(`models.file.${archivo}`)}
                </td>
                <td className={cn(TD, "text-fg-2")}>{t(`models.sign.${firma}`)}</td>
                <td className={cn(TD, "num text-fg-2")}>
                  {v.metrics
                    ? `${formatRatio(v.metrics.precision)} · ${formatRatio(v.metrics.recall)}`
                    : t("models.metrics.missing")}
                </td>
                <td className={cn(TD, "num")}>{countNodes(v.active_nodes ?? 0)}</td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
