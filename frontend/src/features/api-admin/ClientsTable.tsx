// Tabla densa de claves (FE-87): nombre, inicio de la clave, alcance, permisos, cuota, último uso y estado; la fila abre su uso.
// Base: VersionsTable de modelos (misma tabla, selección con botón accesible y región desplazable en pantallas angostas).
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import type { ApiClient } from "./api";
import { countSpaces, formatInt, formatWhen } from "./format";
import { SCOPES } from "./model";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg whitespace-nowrap";
const COLUMNS = ["name", "key", "spaces", "scopes", "quota", "used", "status"] as const;
/** En tarjetas angostas (1366 px con el detalle al lado) el inicio de la clave pasa bajo el nombre para que «Último uso» se lea. */
const KEY_COL = "hidden @3xl:table-cell";

/** El prefijo guardado es `spz_` más 8 caracteres; se muestra solo la parte que distingue a la clave. */
const keyStart = (prefix: string | undefined) => (prefix ? `${prefix.replace(/^spz_/, "")}…` : t("apiadm.unknown"));

export function ClientsTable({
  clients,
  selected,
  onSelect,
}: {
  clients: ApiClient[];
  selected: string | null;
  onSelect: (id: string) => void;
}) {
  return (
    <div className="@container overflow-x-auto" tabIndex={0} role="region" aria-label={t("apiadm.keys.title")}>
      <table className="w-full border-collapse">
        <caption className="sr-only">{t("apiadm.keys.title")}</caption>
        <thead className="border-b border-border bg-sunken">
          <tr>
            {COLUMNS.map((c) => (
              <th key={c} scope="col" className={cn(TH, c === "key" && KEY_COL)}>
                {t(`apiadm.col.${c}`)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-border">
          {clients.map((c) => {
            const id = c.api_client_id ?? "";
            const activa = selected === id;
            const revocada = c.status === "revoked";
            return (
              <tr
                key={id}
                onClick={() => onSelect(id)}
                className={cn(
                  "h-9 cursor-pointer transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none",
                  activa && "bg-accent-soft",
                  revocada && !activa && "text-fg-3",
                )}
              >
                <th scope="row" className={cn(TD, "text-left")}>
                  <button
                    type="button"
                    aria-pressed={activa}
                    aria-label={t("apiadm.select", { name: c.name })}
                    className="inline-flex min-h-7 max-w-56 items-center truncate rounded-control font-medium underline-offset-2 hover:underline"
                  >
                    {c.name}
                  </button>
                  <span className="block font-mono text-xs font-normal text-fg-2 @3xl:hidden">
                    {keyStart(c.key_prefix)}
                  </span>
                </th>
                <td className={cn(TD, KEY_COL, "font-mono text-fg-2")}>{keyStart(c.key_prefix)}</td>
                <td className={cn(TD, "num")}>{countSpaces(c.space_ids?.length ?? 0)}</td>
                <td className={cn(TD, "text-fg-2")}>
                  {SCOPES.filter((s) => c.scopes.includes(s.scope))
                    .map((s) => t(s.short))
                    .join(" · ")}
                </td>
                <td className={cn(TD, "num")}>{t("apiadm.perMinute", { n: formatInt(c.quota_per_minute) })}</td>
                <td className={cn(TD, "num text-fg-2")}>{formatWhen(c.last_used_at)}</td>
                <td className={TD}>
                  <Badge tone={revocada ? "nodata" : "ok"}>
                    {t(revocada ? "apiadm.key.revoked" : "apiadm.key.active")}
                  </Badge>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
