// Lecturas y escrituras de boletines y aprobaciones de envío con los tipos de contracts/openapi (FE-31, FE-34).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ProblemError } from "../../api/http";
import type { Key } from "../../i18n";
import { id, send } from "./api";
import type { Newsletter, NewsletterIssue, NewsletterPatch, SendApproval } from "./newsletterModel";
import { usePages } from "./pages";

const base = (spaceId: string) => `/api/v1/spaces/${id(spaceId)}/newsletters`;
const APPROVALS = "/api/v1/send-approvals";

export const useNewsletters = (spaceId: string) => usePages<Newsletter>(["newsletters", spaceId], base(spaceId));
export const useIssues = (spaceId: string, newsletterId: string) =>
  usePages<NewsletterIssue>(
    ["newsletters", spaceId, newsletterId, "issues"],
    `${base(spaceId)}/${id(newsletterId)}/issues`,
  );
export const useApprovals = (status: SendApproval["status"]) =>
  usePages<SendApproval>(["send-approvals"], APPROVALS, { status });

export type NewsletterWrite =
  | { action: "create"; body: Omit<Newsletter, "newsletter_id" | "space_id" | "status" | "next_run_at" | "version"> }
  | { action: "update"; newsletterId: string; body: NewsletterPatch }
  | { action: "cancel"; newsletterId: string };

export function useNewsletterWrite(spaceId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (w: NewsletterWrite) => {
      if (w.action === "create") return send<Newsletter>("POST", base(spaceId), w.body);
      const url = `${base(spaceId)}/${id(w.newsletterId)}`;
      return w.action === "update" ? send<Newsletter>("PATCH", url, w.body) : send<Newsletter>("POST", `${url}/cancel`);
    },
    onSettled: () => void qc.invalidateQueries({ queryKey: ["newsletters", spaceId] }),
  });
}

export function useDecision() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ approvalId, reason }: { approvalId: string; reason?: string }) => {
      const url = `${APPROVALS}/${id(approvalId)}`;
      return reason === undefined
        ? send<SendApproval>("POST", `${url}/approve`)
        : send<SendApproval>("POST", `${url}/reject`, { reason });
    },
    onSettled: () => void qc.invalidateQueries({ queryKey: ["send-approvals"] }),
  });
}

export function newsletterFailure(e: unknown): Key {
  const code = e instanceof ProblemError ? e.problem.code : undefined;
  if (code === "version_conflict") return "news.err.conflict";
  if (code === "newsletter_cancelled") return "news.err.cancelled";
  return e instanceof ProblemError && e.status === 403 ? "comms.err.denied" : "news.err.save";
}

export const decisionFailure = (e: unknown): Key =>
  e instanceof ProblemError && e.problem.code === "approval_not_pending" ? "appr.err.decided" : "appr.err.save";
