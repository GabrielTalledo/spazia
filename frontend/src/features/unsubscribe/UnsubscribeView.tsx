// Página pública de baja (FE-202): confirmación expresa, resultado, enlace ya usado y errores con salida.
// Base: marco público del ingreso (identity/AuthLayout); no abre sesión ni consulta datos de la cuenta.
import { CircleCheck, Clock, Loader, MailX, TriangleAlert } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { Link, useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { registerMessages, t, type Key } from "../../i18n";
import { unsubscribeMessages } from "../../i18n/es/unsubscribe";
import { AuthLayout } from "../identity/AuthLayout";
import { confirmLink, LinkError, readLink, type Failure, type LinkInfo } from "./api";

registerMessages(unsubscribeMessages);

type State =
  | { step: "loading" }
  | { step: "confirm" | "sending" | "done" | "already"; info: LinkInfo }
  | { step: "failed"; failure: Failure };

const FAILURE_ICON = { invalid: MailX, expired: Clock, forbidden: TriangleAlert, busy: Clock, error: TriangleAlert };

const failed = (e: unknown): State => ({ step: "failed", failure: e instanceof LinkError ? e.failure : "error" });

function useUnsubscribe(token: string) {
  const [state, setState] = useState<State>({ step: "loading" });
  const [intento, setIntento] = useState(0);
  useEffect(() => {
    if (!token) return;
    const control = new AbortController();
    readLink(token, control.signal)
      .then((info) => setState({ step: info.already_applied ? "already" : "confirm", info }))
      .catch((e: unknown) => {
        if (!control.signal.aborted) setState(failed(e));
      });
    return () => control.abort();
  }, [token, intento]);

  const confirmar = useCallback(
    (info: LinkInfo) => {
      setState({ step: "sending", info });
      confirmLink(token)
        .then(() => setState({ step: "done", info }))
        .catch((e: unknown) => setState(failed(e)));
    },
    [token],
  );
  const reintentar = useCallback(() => {
    setState({ step: "loading" });
    setIntento((n) => n + 1);
  }, []);
  const actual: State = token ? state : { step: "failed", failure: "invalid" };
  return { state: actual, confirmar, reintentar };
}

const Preferences = () => (
  <Link to="/profile" className="font-medium text-accent underline underline-offset-4">
    {t("unsub.preferences")}
  </Link>
);

const camel = (s: string) => s.replace(/_([a-z])/g, (_, c: string) => c.toUpperCase());
export default function UnsubscribeView() {
  const [params] = useSearchParams();
  const { state, confirmar, reintentar } = useUnsubscribe(params.get("token") ?? "");

  if (state.step === "loading")
    return (
      <AuthLayout title={t("unsub.title.loading")} icon={Loader}>
        <p role="status" className="sr-only">
          {t("unsub.title.loading")}
        </p>
      </AuthLayout>
    );
  if (state.step === "failed") {
    const { failure } = state;
    return (
      <AuthLayout
        title={t(`unsub.title.${failure}`)}
        icon={FAILURE_ICON[failure]}
        tone={failure === "error" || failure === "invalid" ? "critical" : "warn"}
        description={<p role="alert">{t(`unsub.${failure}`)}</p>}
        footer={<Preferences />}
      >
        {failure === "error" || failure === "busy" ? <Button onClick={reintentar}>{t("unsub.retry")}</Button> : null}
      </AuthLayout>
    );
  }

  const kind = t(`unsub.kind.${camel(state.info.kind)}` as Key);
  const terminado = state.step === "done" || state.step === "already";
  return (
    <AuthLayout
      title={t(`unsub.title.${state.step === "sending" ? "confirm" : state.step}`)}
      icon={terminado ? CircleCheck : MailX}
      description={
        <p role={terminado ? "status" : undefined}>
          {t(state.step === "done" ? "unsub.done" : state.step === "already" ? "unsub.already" : "unsub.confirm", {
            kind,
          })}
        </p>
      }
      footer={<Preferences />}
    >
      {terminado ? null : (
        <>
          <p className="text-xs text-fg-2">{t("unsub.confirmNote")}</p>
          <Button disabled={state.step === "sending"} onClick={() => confirmar(state.info)}>
            {t(state.step === "sending" ? "unsub.sending" : "unsub.action")}
          </Button>
        </>
      )}
    </AuthLayout>
  );
}
