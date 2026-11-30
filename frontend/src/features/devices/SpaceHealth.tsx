// Salud por espacio en la consola de dispositivos (SPEC-009 R1, FE-60; H6 de la crítica de F6): conexión, nodos sin señal y
// mensajes por enviar de cada espacio, derivados de la lista de nodos que la vista ya carga (misma tabla que la flota del admin).
import { Activity, TriangleAlert } from "lucide-react";
import type { SpaceSummary } from "../../api/endpoints";
import { Progress } from "../../components/ui/Progress";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../notifications/parts";
import type { DeviceNode } from "./api";
import { linkState } from "./model";

interface Fila {
  id: string;
  name: string;
  total: number;
  online: number;
  offline: number;
  queue: number;
}

function filas(nodes: DeviceNode[], spaces: SpaceSummary[]): Fila[] {
  const porEspacio = new Map<string, Fila>();
  for (const n of nodes) {
    const estado = linkState(n);
    if (estado.key === "fleetOps.state.retired") continue;
    const id = n.space_id ?? "";
    const fila = porEspacio.get(id) ?? {
      id,
      name: spaces.find((s) => s.space_id === id)?.name ?? t("fleetOps.health.unassigned"),
      total: 0,
      online: 0,
      offline: 0,
      queue: 0,
    };
    fila.total += 1;
    if (estado.attention) fila.offline += 1;
    else fila.online += 1;
    fila.queue += typeof n.queue_depth === "number" ? n.queue_depth : 0;
    porEspacio.set(id, fila);
  }
  // Los espacios con nodos sin señal van primero; «Sin espacio asignado» al final.
  return [...porEspacio.values()].sort(
    (a, b) => Number(a.id === "") - Number(b.id === "") || b.offline - a.offline || a.name.localeCompare(b.name, "es"),
  );
}

export function SpaceHealth({ nodes, spaces }: { nodes: DeviceNode[]; spaces: SpaceSummary[] }) {
  const rows = filas(nodes, spaces);
  return (
    <Module title={t("fleetOps.health.bySpace")} hint={t("devices.health.hint")} icon={Activity}>
      <Table
        containerProps={{ role: "region", "aria-label": t("fleetOps.health.bySpace"), tabIndex: 0 }}
        aria-label={t("fleetOps.health.bySpace")}
      >
        <TableHeader>
          <TableRow>
            <TableHead>{t("fleetOps.health.space")}</TableHead>
            <TableHead>{t("fleetOps.health.link")}</TableHead>
            <TableHead className="text-right">{t("fleetOps.health.offline")}</TableHead>
            <TableHead className="text-right">{t("devices.summary.queue")}</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {rows.map((r) => {
            const texto = t("fleetOps.health.linkValue", { online: r.online, total: r.total });
            return (
              <TableRow key={r.id || "unassigned"}>
                <TableCell className="font-medium whitespace-normal">{r.name}</TableCell>
                <TableCell>
                  <span className="flex items-center gap-2">
                    <Progress
                      value={r.online}
                      max={Math.max(1, r.total)}
                      tone={r.online === r.total ? "ok" : "warn"}
                      aria-label={texto}
                      className="w-12 shrink-0"
                    />
                    <span className="text-xs whitespace-nowrap text-fg-2">{texto}</span>
                  </span>
                </TableCell>
                <TableCell className={cn("num text-right", r.offline > 0 ? "font-semibold text-warn-fg" : "text-fg-2")}>
                  <span className="inline-flex items-center gap-1">
                    {r.offline > 0 ? <TriangleAlert size={12} aria-hidden="true" /> : null}
                    {r.offline}
                  </span>
                </TableCell>
                <TableCell className="num text-right text-fg-2">{r.queue}</TableCell>
              </TableRow>
            );
          })}
        </TableBody>
      </Table>
    </Module>
  );
}
