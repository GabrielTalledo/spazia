// Ganchos de Comunicaciones: avisos, alcance previsto, plantillas y parte diario del espacio elegido (FE-28, FE-29, FE-113).
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { catalogClass } from "../../api/queries";
import {
  createNotice,
  createTemplate,
  deleteTemplate,
  getDailyReport,
  listDailyReports,
  listNotices,
  listTemplates,
  previewAudience,
  renderTemplate,
  updateNotice,
  updateTemplate,
  type NoticeWrite,
  type NoticeAudience,
  type TemplateWrite,
} from "./api";

const ckeys = {
  notices: (s: string) => ["comms", "notices", s] as const,
  templates: (s: string) => ["comms", "templates", s] as const,
  daily: (s: string) => ["comms", "daily", s] as const,
};

export const useNotices = (spaceId: string) =>
  useQuery({
    queryKey: ckeys.notices(spaceId),
    queryFn: ({ signal }) => listNotices(spaceId, { signal }),
    staleTime: 30_000,
  });

export function useSaveNotice(spaceId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ noticeId, body }: { noticeId?: string; body: NoticeWrite }) =>
      noticeId ? updateNotice(spaceId, noticeId, body) : createNotice(spaceId, body),
    onSettled: () => void qc.invalidateQueries({ queryKey: ckeys.notices(spaceId) }),
  });
}

export const useAudiencePreview = (spaceId: string, audience: NoticeAudience | null) =>
  useQuery({
    queryKey: ["comms", "preview", spaceId, audience],
    queryFn: () => previewAudience(spaceId, audience!),
    enabled: Boolean(audience),
    placeholderData: keepPreviousData,
    staleTime: 30_000,
    retry: false,
  });

export const useRendered = (spaceId: string, templateId: string, variables: Record<string, string>, ready: boolean) =>
  useQuery({
    queryKey: ["comms", "render", spaceId, templateId, variables],
    queryFn: () => renderTemplate(spaceId, templateId, variables),
    enabled: ready && Boolean(templateId),
    retry: false,
  });

export const useTemplates = (spaceId: string) =>
  useQuery({
    queryKey: ckeys.templates(spaceId),
    queryFn: ({ signal }) => listTemplates(spaceId, { signal }),
    ...catalogClass,
  });

export function useTemplateActions(spaceId: string) {
  const qc = useQueryClient();
  const onSettled = () => void qc.invalidateQueries({ queryKey: ckeys.templates(spaceId) });
  const save = useMutation({
    mutationFn: ({ templateId, body }: { templateId?: string; body: TemplateWrite }) =>
      templateId ? updateTemplate(spaceId, templateId, body) : createTemplate(spaceId, body),
    onSettled,
  });
  const remove = useMutation({ mutationFn: (templateId: string) => deleteTemplate(spaceId, templateId), onSettled });
  return { save, remove };
}

export const useDailyReports = (spaceId: string, from: string, to: string) =>
  useQuery({
    queryKey: [...ckeys.daily(spaceId), from, to],
    queryFn: ({ signal }) => listDailyReports(spaceId, from, to, { signal }),
    ...catalogClass,
  });

export const useDailyReport = (spaceId: string, date: string) =>
  useQuery({
    queryKey: [...ckeys.daily(spaceId), "detail", date],
    queryFn: ({ signal }) => getDailyReport(spaceId, date, { signal }),
    enabled: Boolean(date),
    ...catalogClass,
  });
