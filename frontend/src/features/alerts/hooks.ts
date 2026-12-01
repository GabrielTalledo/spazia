// Ganchos de las alertas: lecturas por espacio, reglas, el evento `alert` del flujo (sin sondeo en reposo, D-08) y las acciones
// reconocer, silenciar y cerrar; cada acción escribe la alerta devuelta en la caché para verla al instante.
import { useMutation, useQuery, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { useCallback } from "react";
import { catalogClass } from "../../api/queries";
import { t } from "../../i18n";
import { useLiveEvent } from "../../live/LiveProvider";
import { variableName } from "../../routes/panel/lib/format";
import { useVariables } from "../../routes/panel/hooks/usePanelData";
import {
  acknowledgeAlert,
  closeAlert,
  createAlertRule,
  getAlert,
  listAlertRules,
  listAlerts,
  silenceAlert,
  simulateAlertRule,
  updateAlertRule,
  type Alert,
  type AlertRule,
  type AlertRuleBody,
  type AlertSilence,
} from "./api";
import { asAlert, matchesState, upsertAlert, type StateFilterId, type VariableInfo } from "./model";

export const akeys = {
  all: (spaceId: string) => ["alerts", spaceId] as const,
  list: (spaceId: string, filtro: StateFilterId) => ["alerts", spaceId, "list", filtro] as const,
  detail: (spaceId: string, alertId: string) => ["alerts", spaceId, "detail", alertId] as const,
  rules: (spaceId: string) => ["alerts", spaceId, "rules"] as const,
};

/** Las listas no caducan solas: las mantiene al día el flujo (evento `alert`) y las acciones propias. */
const liveClass = { staleTime: Infinity, gcTime: 10 * 60_000 };

export const useAlertList = (spaceId: string, filtro: StateFilterId, enabled = true) =>
  useQuery({
    queryKey: akeys.list(spaceId, filtro),
    queryFn: ({ signal }) => listAlerts(spaceId, filtro, { signal }),
    enabled: enabled && Boolean(spaceId),
    ...liveClass,
  });

export const useAlertDetail = (spaceId: string, alertId: string | null) =>
  useQuery({
    queryKey: akeys.detail(spaceId, alertId ?? ""),
    queryFn: ({ signal }) => getAlert(spaceId, alertId ?? "", { signal }),
    enabled: Boolean(spaceId && alertId),
    ...liveClass,
  });

export const useAlertRules = (spaceId: string, enabled = true) =>
  useQuery({
    queryKey: akeys.rules(spaceId),
    queryFn: ({ signal }) => listAlertRules(spaceId, { signal }),
    enabled: enabled && Boolean(spaceId),
    ...catalogClass,
  });

/** Escribe una alerta nueva o cambiada en todas las listas y el detalle del espacio. */
export function writeAlert(qc: QueryClient, alerta: Alert) {
  for (const [clave] of qc.getQueriesData<Alert[]>({ queryKey: akeys.all(alerta.space_id) })) {
    if (clave[2] === "list") {
      const filtro = clave[3] as StateFilterId;
      qc.setQueryData<Alert[]>(clave, (lista) => lista && upsertAlert(lista, alerta, (a) => matchesState(a, filtro)));
    }
  }
  qc.setQueryData(akeys.detail(alerta.space_id, alerta.alert_id), alerta);
}

/** Aplica el evento `alert` del flujo a la caché; el panel y la vista se redibujan sin pedir nada al servidor. */
export function useAlertStream(onAlert?: (a: Alert) => void) {
  const qc = useQueryClient();
  useLiveEvent(
    "alert",
    useCallback(
      (datos: unknown) => {
        const alerta = asAlert(datos);
        if (!alerta) return;
        writeAlert(qc, alerta);
        onAlert?.(alerta);
      },
      [qc, onAlert],
    ),
  );
}

/** Nombre, unidad y decimales de cada variable del espacio, para escribir la causa como la leería una persona. */
export function useVariableInfo(spaceId: string) {
  const variables = useVariables(spaceId);
  return useCallback(
    (codigo: string | null | undefined): VariableInfo | undefined => {
      if (!codigo) return undefined;
      if (codigo === "occupancy") return { name: t("alerts.variable.occupancy"), unit: "", digits: 0 };
      const v = variables.data?.find((x) => x.code === codigo);
      return { name: variableName(codigo), unit: v?.unit ?? "", digits: v?.precision ?? 1 };
    },
    [variables.data],
  );
}

export const ruleFor = (reglas: AlertRule[] | undefined, a: Alert) =>
  reglas?.find((r) => r.alert_rule_id === a.alert_rule_id);

export type AlertAction = { kind: "ack" } | { kind: "silence"; body: AlertSilence } | { kind: "close" };

export function useAlertAction(spaceId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ alertId, action }: { alertId: string; action: AlertAction }) =>
      action.kind === "ack"
        ? acknowledgeAlert(spaceId, alertId)
        : action.kind === "silence"
          ? silenceAlert(spaceId, alertId, action.body)
          : closeAlert(spaceId, alertId),
    onSuccess: (alerta) => writeAlert(qc, alerta),
    // Ante un conflicto el estado cambió en el servidor: se relee para mostrar el actual.
    onError: (_e, { alertId }) => {
      void qc.invalidateQueries({ queryKey: akeys.detail(spaceId, alertId) });
      void qc.invalidateQueries({ queryKey: akeys.all(spaceId), refetchType: "active" });
    },
  });
}

/** Prueba una regla con el historial (CAMBIO-019); no cambia nada, así que no toca la caché. */
export const useSimulateRule = (spaceId: string) =>
  useMutation({ mutationFn: (body: AlertRule) => simulateAlertRule(spaceId, body) });

/** Crea o cambia una regla (FE-43) y la escribe en la lista del espacio para verla al instante. */
export function useSaveAlertRule(spaceId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ ruleId, body }: { ruleId: string | null; body: AlertRuleBody }) =>
      ruleId ? updateAlertRule(spaceId, ruleId, body) : createAlertRule(spaceId, body),
    onSuccess: (regla) =>
      qc.setQueryData<AlertRule[]>(akeys.rules(spaceId), (lista) => {
        if (!lista) return [regla];
        const resto = lista.filter((r) => r.alert_rule_id !== regla.alert_rule_id);
        return resto.length === lista.length
          ? [...lista, regla]
          : lista.map((r) => (r.alert_rule_id === regla.alert_rule_id ? regla : r));
      }),
  });
}
