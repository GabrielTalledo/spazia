// Campo «Activo» de una tarea (FE-26, CP-42, SPEC-030 R2 y R4): ofrece solo activos del espacio de la tarea que no estén
// retirados, enlaza a su ficha y explica el rechazo del servidor. Comparte la lectura de activos con el inventario.
import { ExternalLink } from "lucide-react";
import { Link } from "react-router";
import { ProblemError } from "../../api/http";
import { registerMessages, t } from "../../i18n";
import { assetsMessages } from "../../i18n/es/assets";
import type { Asset } from "../assets/api";
import { useAssets } from "../assets/hooks";
import { KIND_KEY } from "../assets/model";
import { describedBy, Field } from "../bookings/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { Message } from "./model";

registerMessages(assetsMessages);

/** Rechazo del activo (422 `asset_invalid`); si también falló el responsable, lo dice junto. */
export function assetProblem(e: unknown): Message | null {
  const code = e instanceof ProblemError ? e.problem.code : undefined;
  if (code !== "asset_invalid") return null;
  const both = e instanceof ProblemError && (e.problem.errors ?? []).some((x) => x.field === "assignee_id");
  return { key: both ? "assetField.invalidBoth" : "assetField.invalid" };
}

const optionText = (a: Asset) =>
  t("assetField.option", { name: a.name, detail: a.location_note || t(KIND_KEY[a.kind]) });

const assetLink = (spaceId: string, assetId?: string) =>
  `/ops/assets?${new URLSearchParams({ at: spaceId, ...(assetId ? { asset: assetId } : {}) }).toString()}`;

interface Props {
  id: string;
  spaceId: string;
  value: string;
  disabled?: boolean;
  error?: Message | null;
  onChange: (assetId: string) => void;
}

export function AssetField({ id, spaceId, value, disabled, error, onChange }: Props) {
  const query = useAssets(spaceId);
  const all = query.data ?? [];
  // El activo ya vinculado se muestra aunque esté retirado, para no perder el dato; los retirados no se ofrecen (R4).
  const options = all.filter((a) => a.status !== "retired" || a.asset_id === value);
  const note = query.isPending
    ? t("assetField.loading")
    : query.isError
      ? t("assetField.error")
      : all.length === 0
        ? t("assetField.empty")
        : undefined;
  return (
    <Field id={id} label={t("assetField.label")} hint={note} error={error}>
      <div className="flex min-w-0 items-center gap-1">
        <NativeSelect
          id={id}
          className="flex-1"
          value={value}
          disabled={disabled || query.isPending}
          aria-invalid={Boolean(error) || undefined}
          aria-describedby={describedBy(id, Boolean(note), Boolean(error))}
          onChange={(e) => onChange(e.target.value)}
        >
          <option value="">{t("assetField.none")}</option>
          {options.map((a) => (
            <option key={a.asset_id} value={a.asset_id}>
              {optionText(a)}
            </option>
          ))}
        </NativeSelect>
        {value ? (
          <Link
            to={assetLink(spaceId, value)}
            aria-label={t("assetField.open")}
            title={t("assetField.open")}
            className="inline-flex size-(--control-h) shrink-0 items-center justify-center rounded-control text-fg-2 transition-colors duration-(--dur-fast) hover:bg-hover hover:text-fg focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none"
          >
            <ExternalLink size={14} aria-hidden="true" />
          </Link>
        ) : null}
      </div>
      {!query.isPending && !query.isError && all.length === 0 ? (
        <Link to={assetLink(spaceId)} className="w-fit text-xs text-accent underline-offset-2 hover:underline">
          {t("assetField.register")}
        </Link>
      ) : null}
    </Field>
  );
}
