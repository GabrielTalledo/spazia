// Alta y edición de un activo con validación junto al campo y foco en el primer error (FE-26, SPEC-030 R1).
// Base: `PolicyForm` de `ReservasConfig` del prototipo.
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { describedBy, Field, FIELD, Notice } from "../bookings/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { AssetDraft } from "./model";
import { KIND_KEY, KINDS, nameInvalid, problemKey } from "./model";

interface Props {
  initial: AssetDraft;
  creating?: boolean;
  busy: boolean;
  error: unknown;
  onSubmit: (draft: AssetDraft) => void;
  onCancel: () => void;
}

type Set = (changes: Partial<AssetDraft>) => void;

function Details({ draft, set }: { draft: AssetDraft; set: Set }) {
  return (
    <>
      <Field id="asset-serial" label={t("assets.form.serial")}>
        <input
          id="asset-serial"
          className={FIELD}
          maxLength={80}
          autoComplete="off"
          value={draft.serial}
          onChange={(e) => set({ serial: e.target.value })}
        />
      </Field>
      <Field id="asset-installed" label={t("assets.form.installed")}>
        <input
          id="asset-installed"
          type="date"
          className={FIELD}
          value={draft.installed}
          onChange={(e) => set({ installed: e.target.value })}
        />
      </Field>
      <Field id="asset-location" label={t("assets.form.location")} hint={t("assets.form.locationHint")}>
        <input
          id="asset-location"
          className={FIELD}
          maxLength={200}
          autoComplete="off"
          aria-describedby={describedBy("asset-location", true, false)}
          value={draft.location}
          onChange={(e) => set({ location: e.target.value })}
        />
      </Field>
    </>
  );
}

export function AssetForm({ initial, creating = false, busy, error, onSubmit, onCancel }: Props) {
  const [draft, setDraft] = useState(initial);
  const [checked, setChecked] = useState(false);
  const bad = checked && nameInvalid(draft);
  const set: Set = (changes) => setDraft((d) => ({ ...d, ...changes }));
  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    setChecked(true);
    if (nameInvalid(draft)) e.currentTarget.querySelector<HTMLInputElement>("#asset-name")?.focus();
    else onSubmit(draft);
  };
  return (
    <form noValidate onSubmit={submit} className="flex flex-col gap-3">
      <Field
        id="asset-name"
        label={t("assets.form.name")}
        hint={t("assets.form.nameHint")}
        error={bad ? { key: "assets.form.nameError" } : null}
      >
        <input
          id="asset-name"
          className={FIELD}
          autoComplete="off"
          required
          aria-invalid={bad || undefined}
          aria-describedby={describedBy("asset-name", true, bad)}
          value={draft.name}
          onChange={(e) => set({ name: e.target.value })}
        />
      </Field>
      <Field id="asset-kind" label={t("assets.kind")}>
        <NativeSelect
          id="asset-kind"
          value={draft.kind}
          onChange={(e) => set({ kind: KINDS.find((k) => k === e.target.value) ?? "other" })}
        >
          {KINDS.map((k) => (
            <option key={k} value={k}>
              {t(KIND_KEY[k])}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <Details draft={draft} set={set} />
      {error ? <Notice kind="error" message={{ key: problemKey(error) }} /> : null}
      <div className="flex flex-wrap gap-2">
        <Button type="submit" disabled={busy} aria-busy={busy || undefined}>
          {t(creating ? "assets.form.create" : "assets.form.save")}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t("assets.form.cancel")}
        </Button>
      </div>
    </form>
  );
}
