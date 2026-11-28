// Alta de una clave de la API pública (SPEC-022 R1, R2, R19): nombre, espacios del alcance, permisos y cuota por minuto.
// Pide el segundo factor si hace falta y entrega la clave completa al diálogo que la muestra una sola vez.
import { useQueryClient } from "@tanstack/react-query";
import { KeyRound } from "lucide-react";
import { useState } from "react";
import type { SpaceSummary } from "../../api/endpoints";
import { Button } from "../../components/ui/Button";
import { t, type Key } from "../../i18n";
import { Campo } from "../audit/parts";
import { Dialog } from "../identity/Dialog";
import { TotpCancelled } from "../identity/TotpDialog";
import { CAMPO } from "../models/fields";
import { createClient } from "./api";
import { ikeys } from "./hooks";
import {
  DEFAULT_QUOTA,
  SCOPES,
  actionError,
  clientBody,
  clientServerError,
  validateClient,
  type ClientDraft,
  type ClientErrors,
} from "./model";
import { CheckGroup } from "./parts";

const EMPTY: ClientDraft = { name: "", spaces: [], scopes: ["space:read"], quota: String(DEFAULT_QUOTA) };

interface Props {
  open: boolean;
  spaces: SpaceSummary[];
  run: <T>(accion: () => Promise<T>) => Promise<T>;
  onClose: () => void;
  onCreated: (apiKey: string, id: string) => void;
}

export function ClientDialog({ open, spaces, run, onClose, onCreated }: Props) {
  const cliente = useQueryClient();
  const [draft, setDraft] = useState<ClientDraft>(EMPTY);
  const [intentado, setIntentado] = useState(false);
  const [servidor, setServidor] = useState<ClientErrors>({});
  const [fallo, setFallo] = useState<Key | null>(null);
  const [enviando, setEnviando] = useState(false);
  const errores = { ...validateClient(draft), ...servidor };

  const cambiar = (parcial: Partial<ClientDraft>) => {
    setDraft((d) => ({ ...d, ...parcial }));
    setServidor({});
  };
  const cerrar = () => {
    if (enviando) return;
    setDraft(EMPTY);
    setIntentado(false);
    setServidor({});
    setFallo(null);
    onClose();
  };

  const enviar = async () => {
    setIntentado(true);
    setFallo(null);
    if (Object.keys(validateClient(draft)).length > 0) return;
    setEnviando(true);
    try {
      const creado = await run(() => createClient(clientBody(draft)));
      await cliente.invalidateQueries({ queryKey: ikeys.clients });
      setEnviando(false);
      setDraft(EMPTY);
      setIntentado(false);
      onCreated(creado.api_key, creado.api_client_id ?? "");
    } catch (e) {
      setEnviando(false);
      if (e instanceof TotpCancelled) return;
      const campo = clientServerError(e);
      if (typeof campo === "string") setFallo(campo);
      else if (campo) setServidor(campo);
      else setFallo(actionError(e));
    }
  };

  const error = (k: keyof ClientErrors) => (intentado && errores[k] ? t(errores[k]) : undefined);
  return (
    <Dialog
      open={open}
      size="md"
      title={t("apiadm.new.title")}
      description={t("apiadm.new.hint")}
      onClose={cerrar}
      onSubmit={() => void enviar()}
      footer={
        <>
          <Button type="button" variant="outline" disabled={enviando} onClick={cerrar}>
            {t("apiadm.cancel")}
          </Button>
          <Button type="submit" disabled={enviando}>
            <KeyRound size={14} aria-hidden="true" />
            {t(enviando ? "apiadm.new.sending" : "apiadm.new.submit")}
          </Button>
        </>
      }
    >
      <div className="grid max-h-[62dvh] gap-3 overflow-y-auto p-0.5">
        <div className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_10rem]">
          <Campo id="cli-name" label={t("apiadm.new.name")} hint={t("apiadm.new.nameHint")} error={error("name")}>
            <input
              id="cli-name"
              value={draft.name}
              maxLength={80}
              autoComplete="off"
              onChange={(e) => cambiar({ name: e.target.value })}
              aria-invalid={Boolean(error("name"))}
              aria-describedby={error("name") ? "cli-name-err" : "cli-name-hint"}
              className={CAMPO}
            />
          </Campo>
          <Campo id="cli-quota" label={t("apiadm.new.quota")} error={error("quota")}>
            <input
              id="cli-quota"
              value={draft.quota}
              inputMode="numeric"
              autoComplete="off"
              onChange={(e) => cambiar({ quota: e.target.value })}
              aria-invalid={Boolean(error("quota"))}
              aria-describedby={error("quota") ? "cli-quota-err" : "cli-quota-help"}
              className={`${CAMPO} num`}
            />
          </Campo>
        </div>
        <p id="cli-quota-help" className="-mt-2 text-xs text-fg-3">
          {t("apiadm.new.quotaHint")}
        </p>
        <CheckGroup
          legend={t("apiadm.new.spaces")}
          columns
          options={spaces.map((s) => ({ value: s.space_id, label: s.name }))}
          value={draft.spaces}
          onChange={(v) => cambiar({ spaces: v })}
          error={error("spaces")}
        />
        <CheckGroup
          legend={t("apiadm.new.scopes")}
          options={SCOPES.map((s) => ({ value: s.scope, label: t(s.label), hint: t(s.hint) }))}
          value={draft.scopes}
          onChange={(v) => cambiar({ scopes: v })}
          error={error("scopes")}
        />
      </div>
      {fallo ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t(fallo)}
        </p>
      ) : null}
    </Dialog>
  );
}
