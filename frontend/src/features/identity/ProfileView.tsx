// Vista «Perfil y preferencias» (/profile, FE-95, FE-107, DLT-021): cuenta y sesión, preajustes y preferencias con vista previa.
// Incluye el canal de avisos y el permiso de correo (FE-30). Cada cambio se aplica al instante, se guarda en este equipo y se sube al perfil (preferencesSync) para seguir a la persona.
import { RotateCcw, Sparkles } from "lucide-react";
import { useState } from "react";
import { useMe } from "../../app/useSession";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { setPreset } from "../../theme/store";
import { usePrefs } from "../../theme/usePrefs";
import { ChannelCard } from "../notifications/ChannelCard";
import { AccountCard } from "./AccountCard";
import { OptionGroup } from "./OptionGroup";
import { AppearanceModule, LayoutModule, TypographyModule } from "./PreferencesPanel";
import { NameCard } from "./privacy/NameCard";
import { PrivacyPanel } from "./privacy/PrivacyPanel";
import { useTotpGuard } from "./TotpDialog";
import "./registerMessages";

export default function ProfileView() {
  const me = useMe();
  const prefs = usePrefs();
  const { confirm, dialog } = useTotpGuard();
  const [verificado, setVerificado] = useState(false);
  const oscuro = document.documentElement.dataset.mode === "dark";
  const confirmar = () =>
    void confirm()
      .then(() => setVerificado(true))
      .catch(() => undefined);
  return (
    <div className="grid gap-(--gap) pb-(--gap)">
      <header className="grid gap-1">
        <h1 className="text-title font-semibold text-fg">{t("route.profile")}</h1>
        <p className="text-sm text-fg-2">{t("profile.hint")}</p>
      </header>
      <div className="grid items-start gap-(--gap) lg:grid-cols-2">
        <div className="grid gap-(--gap)">
          <AccountCard me={me} onConfirmIdentity={confirmar} verifiedRecently={verificado} />
          <NameCard />
        </div>
        <section
          aria-labelledby="preset-title"
          className="grid gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card"
        >
          <div className="flex items-start gap-2">
            <span className="inline-flex size-8 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
              <Sparkles size={16} aria-hidden="true" />
            </span>
            <div className="min-w-0 flex-1">
              <h2 id="preset-title" className="text-base font-semibold text-fg">
                {t("profile.presets")}
              </h2>
              <p className="text-xs text-fg-3">{t("profile.presetsHint")}</p>
            </div>
            <Button variant="ghost" onClick={() => setPreset("spazia")} disabled={prefs.preset === "spazia"}>
              <RotateCcw size={14} aria-hidden="true" />
              {t("profile.reset")}
            </Button>
          </div>
          <OptionGroup
            label={t("profile.presetLabel")}
            value={prefs.preset === "custom" ? ("custom" as const) : prefs.preset}
            onChange={(v) => v !== "custom" && setPreset(v)}
            columns={2}
            options={[
              { value: "spazia", label: t("profile.preset.spazia"), hint: t("profile.preset.spaziaHint") },
              { value: "classic", label: t("profile.preset.classic"), hint: t("profile.preset.classicHint") },
            ]}
          />
          <p className="text-xs text-fg-3" aria-live="polite">
            {prefs.preset === "custom" ? t("profile.customActive") : t("profile.synced")}
          </p>
        </section>
      </div>
      <div className="grid items-start gap-(--gap) lg:grid-cols-2 2xl:grid-cols-3">
        <AppearanceModule prefs={prefs} dark={oscuro} />
        <LayoutModule prefs={prefs} />
        <TypographyModule prefs={prefs} />
        <ChannelCard />
      </div>
      <PrivacyPanel />
      {dialog}
    </div>
  );
}
