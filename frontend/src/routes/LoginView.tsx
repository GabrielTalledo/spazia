// Ruta pública de ingreso (FE-107, D-09, DLT-027): pregunta al núcleo en qué paso está la sesión y muestra solo ese paso.
// El ingreso es con Google por el flujo del núcleo; el rechazo es por defecto y la cuenta en espera ve solo la página de espera.
import { Hourglass, LogIn, ShieldCheck, ShieldX, TriangleAlert } from "lucide-react";
import { useEffect, useState, type ReactNode } from "react";
import { Navigate, useNavigate, useSearchParams } from "react-router";
import { rememberReturn, storedReturn } from "../app/returnTo";
import { safeReturn } from "../app/routes";
import { usePageTitle } from "../app/usePageTitle";
import { markSessionHint, probeSession, type SessionProbe } from "../app/useSession";
import { Button } from "../components/ui/Button";
import { Skeleton } from "../components/ui/Skeleton";
import { loginUrl, logout } from "../features/identity/api";
import { AuthLayout } from "../features/identity/AuthLayout";
import { TotpStep } from "../features/identity/TotpStep";
import { t } from "../i18n";

type Estado = SessionProbe | { step: "loading" };

function GoogleButton({ returnTo, label }: { returnTo: string; label: string }) {
  return (
    <Button asChild className="h-10 w-full">
      <a
        href={loginUrl(returnTo)}
        onClick={() => {
          markSessionHint(true);
          rememberReturn(returnTo);
        }}
      >
        <LogIn size={16} aria-hidden="true" />
        {label}
      </a>
    </Button>
  );
}

function OtherAccount({ alSalir }: { alSalir: () => void }) {
  return (
    <button
      type="button"
      onClick={alSalir}
      className="rounded-control px-1 text-sm font-medium text-accent underline underline-offset-2 hover:text-accent-hover"
    >
      {t("login.otherAccount")}
    </button>
  );
}

export function LoginView() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const [estado, setEstado] = useState<Estado>({ step: "loading" });
  const [intento, setIntento] = useState(0);
  // Tras un ingreso fallido el servidor no devuelve `return_to`: se recupera el destino guardado antes de salir a Google.
  const pedido = params.get("return_to") ?? (params.has("error") ? storedReturn() : null);
  const returnTo = (pedido && safeReturn(pedido)) || "/";
  usePageTitle(t("route.login"));

  useEffect(() => {
    let vigente = true;
    void probeSession().then((paso) => vigente && setEstado(paso));
    return () => {
      vigente = false;
    };
  }, [intento]);

  const recomprobar = () => {
    setEstado({ step: "loading" });
    setIntento((n) => n + 1);
  };
  const salir = async () => {
    await logout().catch(() => undefined);
    navigate("/login", { replace: true });
    recomprobar();
  };

  if (estado.step === "active") return <Navigate to={returnTo} replace />;
  if (estado.step === "loading") return <LoadingLayout />;
  if (estado.step === "totp") {
    const inscrito = estado.me.totp_enabled === true;
    return (
      <AuthLayout
        icon={ShieldCheck}
        title={t(inscrito ? "totp.verifyTitle" : "totp.enrollTitle")}
        description={t(inscrito ? "totp.verifyHint" : "totp.enrollHint")}
        footer={<OtherAccount alSalir={() => void salir()} />}
      >
        <TotpStep enrolled={inscrito} onDone={() => navigate(returnTo, { replace: true })} />
      </AuthLayout>
    );
  }
  if (estado.step === "pending" || (estado.step === "none" && params.get("status") === "pending")) {
    return (
      <AuthLayout icon={Hourglass} tone="warn" title={t("login.pendingTitle")} description={t("login.pendingHint")}>
        <div className="flex flex-wrap gap-2">
          <Button type="button" onClick={recomprobar}>
            {t("login.checkAgain")}
          </Button>
          <Button type="button" variant="outline" onClick={() => void salir()}>
            {t("login.otherAccount")}
          </Button>
        </div>
      </AuthLayout>
    );
  }
  return (
    <SignIn
      estado={estado}
      ended={params.get("ended") === "1"}
      error={params.get("error")}
      returnTo={returnTo}
      alReintentar={recomprobar}
    />
  );
}

function SignIn(props: {
  estado: Estado;
  ended: boolean;
  error: string | null;
  returnTo: string;
  alReintentar: () => void;
}) {
  const { estado, ended, error, returnTo, alReintentar } = props;
  let aviso: ReactNode = null;
  if (estado.step === "error") {
    aviso = (
      <AuthLayout
        icon={TriangleAlert}
        tone="warn"
        title={t("login.checkFailedTitle")}
        description={t("login.checkFailedHint")}
      >
        <Button type="button" onClick={alReintentar}>
          {t("state.retry")}
        </Button>
      </AuthLayout>
    );
  } else if (error === "not_allowed") {
    aviso = (
      <AuthLayout icon={ShieldX} tone="critical" title={t("login.deniedTitle")} description={t("login.deniedHint")}>
        <GoogleButton returnTo={returnTo} label={t("login.withOtherGoogle")} />
      </AuthLayout>
    );
  } else if (error) {
    aviso = (
      <AuthLayout icon={TriangleAlert} tone="warn" title={t("login.failedTitle")} description={t("login.failedHint")}>
        <GoogleButton returnTo={returnTo} label={t("login.tryAgain")} />
      </AuthLayout>
    );
  }
  if (aviso) return aviso;
  return (
    <AuthLayout title={t("login.signInTitle")} description={t("login.hint")}>
      {ended ? (
        <p role="status" className="rounded-control bg-warn-bg px-3 py-2 text-sm text-warn-fg">
          {t("login.ended")}
        </p>
      ) : null}
      <GoogleButton returnTo={returnTo} label={t("login.withGoogle")} />
      <p className="text-xs text-fg-3">{t("login.invitationOnly")}</p>
    </AuthLayout>
  );
}

function LoadingLayout() {
  return (
    <AuthLayout title={t("login.checking")}>
      <div role="status" aria-live="polite" className="grid gap-2">
        <Skeleton className="h-10" />
        <span className="sr-only">{t("state.loading")}</span>
      </div>
    </AuthLayout>
  );
}
