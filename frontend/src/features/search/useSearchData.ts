// Datos de la búsqueda global: solo lecturas GET que el rol puede hacer y solo mientras la paleta está abierta. Cada
// resultado se describe en palabras con las mismas reglas de presentación de las vistas de origen.
import { useQueries, useQuery } from "@tanstack/react-query";
import { listVariables, type SpaceSummary } from "../../api/endpoints";
import { ROUTES, menuFor } from "../../app/routes";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { useMe } from "../../app/useSession";
import { registerMessages, t } from "../../i18n";
import { devicesMessages } from "../../i18n/devices";
import { formatDateTime } from "../../lib/datetime";
import { variableName } from "../../routes/panel/lib/format";
import { listAlerts, listAlertRules } from "../alerts/api";
import { alertsMessages } from "../alerts/messages";
import { SEVERITY, STATE, causeOf, sortAlerts, type VariableInfo } from "../alerts/model";
import { listMine, type ReservationStatus } from "../bookings/api";
import { bookingsMessages } from "../bookings/messages";
import { listNodes } from "../devices/api";
import { linkState, nodeNames } from "../devices/model";
import { searchMessages } from "./messages";
import { onlyAllowed, sourcesFor, type SearchResult } from "./model";

registerMessages(searchMessages);
registerMessages(alertsMessages);
registerMessages(bookingsMessages);
registerMessages(devicesMessages);

/** Tope de espacios cuyas alertas se consultan, para no disparar decenas de lecturas al abrir. */
const MAX_SPACES = 12;
const FRESH = 30_000;

const BOOKING_STATUS = {
  confirmed: "bookings.status.confirmed",
  cancelled: "bookings.status.cancelled",
  no_show: "bookings.status.noShow",
  released: "bookings.status.released",
  completed: "bookings.status.completed",
} as const satisfies Record<ReservationStatus, string>;

const withSpace = (path: string, slug: string, extra: Record<string, string> = {}) =>
  `${path}?${new URLSearchParams({ [SPACE_PARAM]: slug, ...extra })}`;

async function alertResults(space: SpaceSummary, signal: AbortSignal): Promise<SearchResult[]> {
  const alertas = await listAlerts(space.space_id, "active", { signal });
  if (!alertas.length) return [];
  // Sin reglas o variables la causa se describe de forma general; no se pierde la alerta.
  const [reglas, variables] = await Promise.all([
    listAlertRules(space.space_id, { signal }).catch(() => []),
    listVariables(space.space_id, { signal }).catch(() => []),
  ]);
  const info = (codigo: string | null | undefined): VariableInfo | undefined => {
    if (!codigo) return undefined;
    if (codigo === "occupancy") return { name: t("alerts.variable.occupancy"), unit: "", digits: 0 };
    const v = variables.find((x) => x.code === codigo);
    return { name: variableName(codigo), unit: v?.unit ?? "", digits: v?.precision ?? 1 };
  };
  return sortAlerts(alertas).map((a) => {
    const causa = causeOf(
      a,
      reglas.find((r) => r.alert_rule_id === a.alert_rule_id),
      info,
    );
    return {
      id: `alert-${a.alert_id}`,
      group: "alerts",
      title: t(causa.key, causa.params),
      detail: t("search.detail.alert", {
        severity: t(SEVERITY[a.severity].key).toLowerCase(),
        space: space.name,
        state: t(STATE[a.state].key),
        when: formatDateTime(a.opened_at),
      }),
      to: withSpace("/ops/alerts", space.slug, { alert: a.alert_id }),
    };
  });
}

export function useSearchData() {
  const { role } = useMe();
  const fuentes = sourcesFor(role, ROUTES);
  const { espacios, todos, status } = useSpaces();

  const alertas = useQueries({
    queries: (fuentes.alerts ? espacios.slice(0, MAX_SPACES) : []).map((space) => ({
      queryKey: ["search", "alerts", space.space_id],
      queryFn: ({ signal }: { signal: AbortSignal }) => alertResults(space, signal),
      staleTime: FRESH,
    })),
  });
  const nodos = useQuery({
    queryKey: ["search", "nodes"],
    queryFn: ({ signal }) => listNodes({ signal }),
    enabled: fuentes.nodes,
    staleTime: FRESH,
  });
  const reservas = useQuery({
    queryKey: ["search", "bookings"],
    queryFn: ({ signal }) => listMine(new Date(new Date().setHours(0, 0, 0, 0)).toISOString(), { signal }),
    enabled: fuentes.bookings,
    staleTime: FRESH,
  });

  const nombres = nodeNames(nodos.data ?? [], todos);
  const results: SearchResult[] = [
    ...menuFor(role).map((r): SearchResult => ({
      id: `page-${r.path}`,
      group: "pages",
      title: t(r.label),
      detail: t("search.kind.page"),
      to: r.path,
    })),
    ...espacios.map((e): SearchResult => ({
      id: `space-${e.space_id}`,
      group: "spaces",
      title: e.name,
      detail: t("search.kind.space"),
      to: withSpace("/panel", e.slug),
    })),
    ...alertas.flatMap((q) => q.data ?? []),
    ...(nodos.data ?? []).map((n): SearchResult => ({
      id: `node-${n.node_id}`,
      group: "nodes",
      title: nombres.get(n.node_id) ?? "",
      detail: t("search.detail.node", {
        space: todos.find((e) => e.space_id === n.space_id)?.name ?? t("search.node.noSpace"),
        state: t(linkState(n).key),
      }),
      to: `/ops/devices/${encodeURIComponent(n.node_id)}`,
    })),
    ...(reservas.data ?? []).map((r): SearchResult => {
      const space = todos.find((e) => e.space_id === r.space_id);
      return {
        id: `booking-${r.reservation_id}`,
        group: "bookings",
        title: t("search.booking.title", {
          space: space?.name ?? r.space_name ?? t("search.booking.unknownSpace"),
        }),
        detail: t("search.detail.booking", {
          when: formatDateTime(r.starts_at),
          state: t(BOOKING_STATUS[r.status]),
        }),
        to: space ? withSpace("/bookings", space.slug, { tab: "mine" }) : "/bookings?tab=mine",
      };
    }),
  ];

  const consultas = [...alertas, nodos, reservas];
  return {
    results: onlyAllowed(results, fuentes),
    canAsk: fuentes.assistant,
    loading: status === "pending" || consultas.some((q) => q.isFetching),
    partial: status === "error" || consultas.some((q) => q.isError),
  };
}
