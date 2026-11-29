// Plantillas de espacio con los tipos generados de contracts/openapi (FE-81, RF-27, NE-11, SPEC-030 R5-R7): listar por
// estado, crear, editar (sube de versión), archivar y reactivar. Solo administración.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { components } from "../../api/schema";
import { getJson, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type SpaceTemplate = Schemas["SpaceTemplate"];
export type SpaceTemplatePatch = Schemas["SpaceTemplatePatch"];
export type TemplateProfile = Schemas["SpaceTemplateProfile"];
export type TemplateKind = SpaceTemplate["template_kind"];
export type TemplateStatus = SpaceTemplate["status"];
export type AlertRule = TemplateProfile["alert_rules"][number];

const BASE = "/api/v1/space-templates";
const one = (id: string) => `${BASE}/${encodeURIComponent(id)}`;

export const listTemplates = (status: TemplateStatus, o?: GetOptions) =>
  getJson<SpaceTemplate[]>(withQuery(BASE, { status }), o);
export const createTemplate = (body: SpaceTemplate) => sendJson<SpaceTemplate>("POST", BASE, body);
export const patchTemplate = (id: string, body: SpaceTemplatePatch) => sendJson<SpaceTemplate>("PATCH", one(id), body);

export const templateKeys = {
  all: ["space-templates"] as const,
  list: (status: TemplateStatus) => ["space-templates", status] as const,
};

export const useTemplates = (status: TemplateStatus, enabled = true) =>
  useQuery({
    queryKey: templateKeys.list(status),
    queryFn: ({ signal }) => listTemplates(status, { signal }),
    staleTime: 30_000,
    enabled,
  });

export function useSaveTemplate() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id?: string; body: SpaceTemplate }) =>
      id
        ? patchTemplate(id, { name: body.name, description: body.description, profile: body.profile })
        : createTemplate(body),
    onSettled: () => client.invalidateQueries({ queryKey: templateKeys.all }),
  });
}

export function useTemplateStatus() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ id, status }: { id: string; status: TemplateStatus }) => patchTemplate(id, { status }),
    onSettled: () => client.invalidateQueries({ queryKey: templateKeys.all }),
  });
}
