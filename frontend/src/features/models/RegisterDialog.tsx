// Alta de una versión (SPEC-023 R1, R2): calcula la huella en el navegador, registra, sube con el permiso temporal y verifica.
// Si la subida falla, el permiso queda en memoria para reintentar desde la ficha mientras dure.
import { useQueryClient } from "@tanstack/react-query";
import { Upload } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { Campo } from "../audit/parts";
import { Dialog } from "../identity/Dialog";
import { problemStatus } from "../identity/http";
import { registerVersion, sha256Hex, uploadArtifact, verifyArtifact, type ArtifactUpload } from "./api";
import { CAMPO } from "./fields";
import { errorText } from "./format";
import { mkeys } from "./hooks";
import { HASH_FORMAT, MAX_BYTES, NAME_FORMAT, SEMVER_FORMAT } from "./model";

export interface PendingUpload {
  upload: ArtifactUpload;
  file: Blob;
}

type Step = "idle" | "hashing" | "sending" | "uploading" | "verifying";
const STEP_TEXT: Record<Exclude<Step, "idle">, Key> = {
  hashing: "models.reg.hashing",
  sending: "models.reg.sending",
  uploading: "models.upload.uploading",
  verifying: "models.upload.verifying",
};

const EMPTY = { name: "", version: "", agent: "", source: "", input: "" };
type Draft = typeof EMPTY;
type Errors = Partial<Record<keyof Draft | "file", Key>>;

function validate(d: Draft, file: File | null): Errors {
  const e: Errors = {};
  if (!NAME_FORMAT.test(d.name.trim())) e.name = "models.reg.nameError";
  if (!SEMVER_FORMAT.test(d.version.trim())) e.version = "models.reg.versionError";
  if (!SEMVER_FORMAT.test(d.agent.trim())) e.agent = "models.reg.versionError";
  if (!HASH_FORMAT.test(d.source.trim().toLowerCase())) e.source = "models.reg.sourceError";
  if (d.input.trim() && !/^[1-9][0-9]*$/.test(d.input.trim())) e.input = "models.reg.inputError";
  if (!file || file.size === 0 || file.size > MAX_BYTES) e.file = "models.reg.fileError";
  return e;
}

const FIELDS: { key: keyof Draft; label: Key; hint?: Key }[] = [
  { key: "name", label: "models.reg.name", hint: "models.reg.nameHint" },
  { key: "version", label: "models.reg.version", hint: "models.reg.versionHint" },
  { key: "agent", label: "models.reg.agent", hint: "models.reg.versionHint" },
  { key: "input", label: "models.reg.input" },
  { key: "source", label: "models.reg.source", hint: "models.reg.sourceHint" },
];

interface Props {
  open: boolean;
  onClose: () => void;
  /** Versión creada: con permiso pendiente si la subida no terminó. */
  onRegistered: (id: string, pending: PendingUpload | null, ok: boolean) => void;
}

export function RegisterDialog({ open, onClose, onRegistered }: Props) {
  const cliente = useQueryClient();
  const [draft, setDraft] = useState<Draft>(EMPTY);
  const [file, setFile] = useState<File | null>(null);
  const [step, setStep] = useState<Step>("idle");
  const [intentado, setIntentado] = useState(false);
  const [fallo, setFallo] = useState<string | null>(null);
  const errores = validate(draft, file);
  const ocupado = step !== "idle";

  const reiniciar = () => {
    setDraft(EMPTY);
    setFile(null);
    setStep("idle");
    setIntentado(false);
    setFallo(null);
  };
  const cerrar = () => {
    if (ocupado) return;
    reiniciar();
    onClose();
  };

  const enviar = async () => {
    setIntentado(true);
    setFallo(null);
    if (!file || Object.keys(errores).length > 0) return;
    let creada: { id: string; upload: ArtifactUpload };
    try {
      setStep("hashing");
      const sha256 = await sha256Hex(file);
      setStep("sending");
      const respuesta = await registerVersion({
        name: draft.name.trim(),
        version: draft.version.trim(),
        sha256,
        status: "candidate",
        format: "ncnn",
        size_bytes: file.size,
        min_agent_version: draft.agent.trim(),
        source_weights_sha256: draft.source.trim().toLowerCase(),
        ...(draft.input.trim() ? { input_size: Number(draft.input) } : {}),
      });
      creada = { id: respuesta.model_version_id ?? "", upload: respuesta.upload };
    } catch (e) {
      setStep("idle");
      setFallo(problemStatus(e) === 409 ? t("models.reg.duplicate") : errorText(e));
      return;
    }
    let pendiente: PendingUpload | null = { upload: creada.upload, file };
    let ok = false;
    try {
      setStep("uploading");
      await uploadArtifact(creada.upload, file);
      pendiente = null;
      setStep("verifying");
      await verifyArtifact(creada.id);
      ok = true;
    } catch {
      // La versión ya existe: se completa desde su ficha.
    }
    await cliente.invalidateQueries({ queryKey: mkeys.versions });
    reiniciar();
    onRegistered(creada.id, pendiente, ok);
  };

  const error = (k: keyof Errors) => (intentado && errores[k] ? t(errores[k]) : undefined);
  return (
    <Dialog
      open={open}
      size="md"
      title={t("models.reg.title")}
      description={t("models.reg.hint")}
      onClose={cerrar}
      onSubmit={() => void enviar()}
      footer={
        <>
          <Button type="button" variant="outline" disabled={ocupado} onClick={cerrar}>
            {t("models.cancel")}
          </Button>
          <Button type="submit" disabled={ocupado}>
            <Upload size={14} aria-hidden="true" />
            {t("models.reg.submit")}
          </Button>
        </>
      }
    >
      <div className="grid max-h-[60dvh] gap-2 overflow-y-auto p-0.5 sm:grid-cols-2">
        <div className="sm:col-span-2">
          <Campo id="reg-file" label={t("models.reg.file")} hint={t("models.reg.fileHint")} error={error("file")}>
            <input
              id="reg-file"
              type="file"
              onChange={(e) => setFile(e.target.files?.[0] ?? null)}
              aria-invalid={Boolean(error("file"))}
              aria-describedby={error("file") ? "reg-file-err" : "reg-file-hint"}
              className="w-full min-w-0 text-sm text-fg-2 file:mr-2 file:h-(--control-h) file:rounded-control file:border file:border-border-strong file:bg-surface file:px-2 file:text-fg hover:file:bg-hover"
            />
          </Campo>
        </div>
        {FIELDS.map((f) => {
          const id = `reg-${f.key}`;
          const e = error(f.key);
          return (
            <div key={f.key} className={f.key === "source" ? "sm:col-span-2" : undefined}>
              <Campo id={id} label={t(f.label)} hint={f.hint ? t(f.hint) : undefined} error={e}>
                <input
                  id={id}
                  value={draft[f.key]}
                  spellCheck={false}
                  autoComplete="off"
                  inputMode={f.key === "input" ? "numeric" : undefined}
                  onChange={(ev) => setDraft((d) => ({ ...d, [f.key]: ev.target.value }))}
                  aria-invalid={Boolean(e)}
                  aria-describedby={e ? `${id}-err` : f.hint ? `${id}-hint` : undefined}
                  className={CAMPO}
                />
              </Campo>
            </div>
          );
        })}
      </div>
      <p role="status" className="min-h-4 text-xs text-fg-2">
        {step === "idle" ? "" : t(STEP_TEXT[step])}
      </p>
      {fallo ? (
        <p role="alert" className="text-sm text-critical-fg">
          {fallo}
        </p>
      ) : null}
    </Dialog>
  );
}
