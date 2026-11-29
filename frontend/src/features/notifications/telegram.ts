// Lecturas y escrituras del vínculo de Telegram con los tipos de contracts/openapi (FE-37).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getJson, ProblemError, sendJson } from "../../api/http";
import type { components } from "../../api/schema";
import type { Key } from "../../i18n";

type TelegramLink = components["schemas"]["TelegramLink"];
export type TelegramLinkCode = components["schemas"]["TelegramLinkCode"];

const URL = "/api/v1/me/telegram-link";
const KEY = ["telegram-link"];

/** Mientras hay un código vigente se consulta cada 5 s para mostrar el vínculo en cuanto el bot lo confirme. */
export const useTelegram = (waiting: boolean) =>
  useQuery({
    queryKey: KEY,
    queryFn: ({ signal }) => getJson<TelegramLink>(URL, { signal }),
    refetchInterval: (query) => (waiting && !query.state.data?.linked ? 5000 : false),
  });

export function useTelegramActions() {
  const qc = useQueryClient();
  const onSettled = () => void qc.invalidateQueries({ queryKey: KEY });
  return {
    generate: useMutation({ mutationFn: () => sendJson<TelegramLinkCode>("POST", `${URL}/code`) }),
    unlink: useMutation({ mutationFn: () => sendJson<void>("DELETE", URL), onSettled }),
  };
}

export function telegramFailure(e: unknown): Key {
  if (e instanceof ProblemError && e.status === 429) return "notif.telegram.tooMany";
  if (e instanceof ProblemError && e.problem.code === "telegram_unavailable") return "notif.telegram.off";
  return "notif.error.action";
}
