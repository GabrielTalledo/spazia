// Incidencias reportadas por las personas, con los tipos generados de contracts/openapi; solo JSON, sin adjuntos (FE-20).
import type { components } from "../../api/schema";
import { getJson, sendJson, type GetOptions } from "../../api/http";
import { id, spaceUrl, type FromSource, type WorkItem } from "../board/api";

type Schemas = components["schemas"];
export type Incident = Schemas["Incident"];
export type IncidentStatus = Incident["status"];
export type Category = Incident["category"];
export type IncidentCreate = Schemas["IncidentCreate"];
export type IncidentPatch = Schemas["IncidentPatch"];

export const incidentsUrl = (spaceId: string) => `${spaceUrl(spaceId)}/incidents`;
const one = (spaceId: string, incidentId: string) => `${incidentsUrl(spaceId)}/${id(incidentId)}`;

export const createIncident = (spaceId: string, body: IncidentCreate) =>
  sendJson<Incident>("POST", incidentsUrl(spaceId), body);
export const getIncident = (spaceId: string, incidentId: string, o?: GetOptions) =>
  getJson<Incident>(one(spaceId, incidentId), o);
export const updateIncident = (spaceId: string, incidentId: string, body: IncidentPatch) =>
  sendJson<Incident>("PATCH", one(spaceId, incidentId), body);
export const createFromIncident = (spaceId: string, incidentId: string, body: FromSource) =>
  sendJson<WorkItem>("POST", `${one(spaceId, incidentId)}/work-items`, body);
