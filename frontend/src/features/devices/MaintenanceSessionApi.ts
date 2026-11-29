// Sesión de mantenimiento remoto del nodo con los tipos generados de contracts/openapi (FE-62, ADR-0025, SPEC-030 R8-R12):
// abrir con motivo, enviar órdenes de la lista cerrada, leer sus resultados y cerrar. Solo administración.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { components } from "../../api/schema";
import { getJson, sendJson, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type MaintenanceSession = Schemas["MaintenanceSession"];
export type MaintenanceCommand = Schemas["MaintenanceCommand"];
export type MaintenanceCommandRequest = Schemas["MaintenanceCommandRequest"];
export type DiagnosticType = MaintenanceCommand["type"];
export type CommandState = MaintenanceCommand["state"];

const enc = encodeURIComponent;
const nodeSessions = (nodeId: string) => `/api/v1/nodes/${enc(nodeId)}/maintenance-sessions`;
const sessionUrl = (sessionId: string) => `/api/v1/maintenance-sessions/${enc(sessionId)}`;

export const listSessions = (nodeId: string, o?: GetOptions) =>
  getJson<Schemas["MaintenanceSessionPage"]>(nodeSessions(nodeId), o);
export const openSession = (nodeId: string, reason: string) =>
  sendJson<MaintenanceSession>("POST", nodeSessions(nodeId), { reason } satisfies Schemas["MaintenanceSessionCreate"]);
export const closeSession = (sessionId: string) =>
  sendJson<MaintenanceSession>("POST", `${sessionUrl(sessionId)}/close`);
export const listSessionCommands = (sessionId: string, o?: GetOptions) =>
  getJson<MaintenanceCommand[]>(`${sessionUrl(sessionId)}/commands`, o);
export const runCommand = (sessionId: string, body: MaintenanceCommandRequest) =>
  sendJson<MaintenanceCommand>("POST", `${sessionUrl(sessionId)}/commands`, body);

const TERMINAL: ReadonlySet<CommandState> = new Set(["succeeded", "failed", "expired"]);
export const isTerminal = (c: Pick<MaintenanceCommand, "state">) => TERMINAL.has(c.state);

export const sessionKeys = {
  node: (nodeId: string) => ["maintenance", nodeId] as const,
  commands: (sessionId: string) => ["maintenance", "commands", sessionId] as const,
};

/** Sesiones del nodo, de la más reciente a la más antigua; se refresca para notar el vencimiento del servidor. */
export const useSessions = (nodeId: string) =>
  useQuery({
    queryKey: sessionKeys.node(nodeId),
    queryFn: ({ signal }) => listSessions(nodeId, { signal }),
    staleTime: 0,
    refetchInterval: 20_000,
  });

/** Órdenes de una sesión; mientras alguna espera al nodo se consulta cada 2 s para mostrar el resultado en cuanto llega. */
export const useSessionCommands = (sessionId: string | undefined) =>
  useQuery({
    queryKey: sessionKeys.commands(sessionId ?? ""),
    queryFn: ({ signal }) => listSessionCommands(sessionId as string, { signal }),
    enabled: Boolean(sessionId),
    staleTime: 0,
    refetchInterval: (q) => ((q.state.data ?? []).some((c) => !isTerminal(c)) ? 2_000 : false),
  });

export function useOpenSession(nodeId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (reason: string) => openSession(nodeId, reason),
    onSettled: () => client.invalidateQueries({ queryKey: sessionKeys.node(nodeId) }),
  });
}

export function useCloseSession(nodeId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: closeSession,
    onSettled: () => client.invalidateQueries({ queryKey: sessionKeys.node(nodeId) }),
  });
}

export function useRunCommand(nodeId: string, sessionId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: MaintenanceCommandRequest) => runCommand(sessionId, body),
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: sessionKeys.commands(sessionId) }),
        client.invalidateQueries({ queryKey: sessionKeys.node(nodeId) }),
      ]),
  });
}
