// Alta guiada de un nodo (FE-52, NE-09, RNF-10; solo administrador): datos, solicitud de firma y espacio; luego el avance
// del registro, el certificado, la política y la asignación hasta la primera publicación del nodo (≤ 15 min).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeft, CheckCircle2, CircleDashed, Download, Loader2, TriangleAlert } from "lucide-react";
import { useState } from "react";
import type { SpaceSummary } from "../../api/endpoints";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { cn } from "../../lib/cn";
import { t, type Key } from "../../i18n";
import { WriteError, getOnboarding, startOnboarding, type NodeOnboarding } from "./api";
import { dkeys } from "./hooks";

const STEPS = ["register", "certificate", "policy", "assignment", "first_publish"] as const;
const CAMPO = "h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg";

function Progress({ alta }: { alta: NodeOnboarding }) {
  const actual = alta.step === "done" ? STEPS.length : STEPS.indexOf(alta.step);
  return (
    <ol aria-label={t("devices.onb.progress")} className="flex flex-col gap-1">
      {STEPS.map((paso, i) => {
        const hecho = i < actual;
        const enCurso = i === actual && alta.status === "in_progress";
        const fallo = i === actual && alta.status === "failed";
        const Icono = hecho ? CheckCircle2 : fallo ? TriangleAlert : enCurso ? Loader2 : CircleDashed;
        return (
          <li
            key={paso}
            aria-current={enCurso ? "step" : undefined}
            className={cn(
              "flex min-h-6 items-center gap-2 text-sm",
              hecho ? "text-ok-fg" : fallo ? "text-critical-fg" : enCurso ? "text-fg" : "text-fg-2",
            )}
          >
            <Icono size={14} aria-hidden="true" className={enCurso ? "motion-safe:animate-spin" : undefined} />
            {t(`devices.onb.step.${paso === "first_publish" ? "firstPublish" : paso}` as Key)}
          </li>
        );
      })}
    </ol>
  );
}

function CertificateDownload({ pem }: { pem: string }) {
  const bajar = () => {
    const url = URL.createObjectURL(new Blob([pem], { type: "application/x-pem-file" }));
    const a = document.createElement("a");
    a.href = url;
    a.download = "certificado-del-nodo.pem";
    a.click();
    URL.revokeObjectURL(url);
  };
  return (
    <Button variant="outline" className="self-start" onClick={bajar}>
      <Download size={14} aria-hidden="true" />
      {t("devices.onb.download")}
    </Button>
  );
}

function Tracking({ inicial, onAgain }: { inicial: NodeOnboarding; onAgain: () => void }) {
  const consulta = useQuery({
    queryKey: ["devices", "onboarding", inicial.node_onboarding_id],
    queryFn: ({ signal }) => getOnboarding(inicial.node_onboarding_id, { signal }),
    initialData: inicial,
    staleTime: 0,
    refetchInterval: (q) => (q.state.data?.status === "in_progress" ? 5_000 : false),
  });
  const alta = { ...consulta.data, certificate_pem: consulta.data.certificate_pem ?? inicial.certificate_pem };
  const titulo =
    alta.status === "completed"
      ? "devices.onb.doneTitle"
      : alta.status === "failed"
        ? "devices.onb.failedTitle"
        : "devices.onb.waitTitle";
  return (
    <div className="flex flex-col gap-3 rounded-card border border-border bg-surface p-(--pad-card)">
      <h2 className="text-base font-semibold text-fg">{t(titulo)}</h2>
      <Progress alta={alta} />
      <p role="status" className="text-sm text-fg-2">
        {t(
          alta.status === "completed"
            ? "devices.onb.doneHint"
            : alta.status === "failed"
              ? "devices.onb.failedHint"
              : "devices.onb.waitHint",
        )}
      </p>
      {alta.certificate_pem ? <CertificateDownload pem={alta.certificate_pem} /> : null}
      {alta.status !== "in_progress" ? (
        <Button className="self-start" onClick={onAgain}>
          {t(alta.status === "failed" ? "devices.onb.retry" : "devices.onb.another")}
        </Button>
      ) : null}
    </div>
  );
}

export function OnboardingPanel({ spaces, onClose }: { spaces: SpaceSummary[]; onClose: () => void }) {
  const cliente = useQueryClient();
  const [nombre, setNombre] = useState("");
  const [hardware, setHardware] = useState("");
  const [espacio, setEspacio] = useState("");
  const [solicitud, setSolicitud] = useState("");
  const [intentado, setIntentado] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [alta, setAlta] = useState<NodeOnboarding | null>(null);
  const errNombre = nombre.trim() === "" ? t("devices.onb.errName") : undefined;
  const errSolicitud = solicitud.includes("BEGIN CERTIFICATE REQUEST") ? undefined : t("devices.onb.errCsr");

  const iniciar = useMutation({
    mutationFn: () =>
      startOnboarding({
        name: nombre.trim(),
        hardware_id: hardware.trim() || undefined,
        csr_pem: solicitud.trim(),
        space_id: espacio || undefined,
      }),
    onSuccess: (nueva) => {
      setAlta(nueva);
      void cliente.invalidateQueries({ queryKey: dkeys.nodes });
    },
    onError: (e) =>
      setError(t(e instanceof WriteError && e.status === 409 ? "devices.onb.conflict" : "devices.onb.error")),
  });

  return (
    <section className="flex max-w-2xl flex-col gap-3" aria-labelledby="onb-title">
      <div className="flex items-center gap-2">
        <Button variant="ghost" onClick={onClose}>
          <ArrowLeft size={14} aria-hidden="true" />
          {t("devices.onb.back")}
        </Button>
        <h2 id="onb-title" className="text-lg font-semibold text-fg">
          {t("devices.onb.title")}
        </h2>
      </div>
      <p className="text-sm text-fg-2">{t("devices.onb.intro")}</p>
      {alta ? (
        <Tracking
          inicial={alta}
          onAgain={() => {
            setAlta(null);
            setSolicitud("");
            setIntentado(false);
          }}
        />
      ) : (
        <form
          noValidate
          className="flex flex-col gap-2 rounded-card border border-border bg-surface p-(--pad-card)"
          onSubmit={(e) => {
            e.preventDefault();
            setIntentado(true);
            setError(null);
            if (!errNombre && !errSolicitud) iniciar.mutate();
          }}
        >
          <div className="grid grid-cols-1 gap-2 md:grid-cols-2">
            <Field id="onb-name" label={t("devices.onb.name")} error={intentado ? errNombre : undefined}>
              <input
                id="onb-name"
                value={nombre}
                maxLength={80}
                onChange={(e) => setNombre(e.target.value)}
                aria-invalid={intentado && errNombre ? true : undefined}
                aria-describedby={intentado && errNombre ? "onb-name-err" : undefined}
                className={CAMPO}
              />
            </Field>
            <Field id="onb-space" label={t("devices.onb.space")} hint={t("devices.onb.spaceHint")}>
              <select id="onb-space" value={espacio} onChange={(e) => setEspacio(e.target.value)} className={CAMPO}>
                <option value="">{t("devices.onb.noSpace")}</option>
                {spaces.map((s) => (
                  <option key={s.space_id} value={s.space_id}>
                    {s.name}
                  </option>
                ))}
              </select>
            </Field>
          </div>
          <Field id="onb-hw" label={t("devices.onb.hardware")} hint={t("devices.onb.hardwareHint")}>
            <input id="onb-hw" value={hardware} onChange={(e) => setHardware(e.target.value)} className={CAMPO} />
          </Field>
          <Field
            id="onb-csr"
            label={t("devices.onb.csr")}
            hint={t("devices.onb.csrHint")}
            error={intentado ? errSolicitud : undefined}
          >
            <textarea
              id="onb-csr"
              rows={6}
              spellCheck={false}
              value={solicitud}
              onChange={(e) => setSolicitud(e.target.value)}
              aria-invalid={intentado && errSolicitud ? true : undefined}
              aria-describedby={intentado && errSolicitud ? "onb-csr-hint onb-csr-err" : "onb-csr-hint"}
              className="num rounded-control border border-border-strong bg-surface p-2 text-sm text-fg"
            />
          </Field>
          {error ? (
            <p role="alert" className="text-sm text-critical-fg">
              {error}
            </p>
          ) : null}
          <Button type="submit" className="self-start" disabled={iniciar.isPending}>
            {iniciar.isPending ? t("devices.onb.starting") : t("devices.onb.submit")}
          </Button>
        </form>
      )}
    </section>
  );
}
