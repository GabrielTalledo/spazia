// Perfil de 24 horas de todas las variables a la vez, con el mismo eje de horas y el cursor sincronizado; cada gráfico
// se puede ampliar.
import { ChartSpline, Maximize2 } from "lucide-react";
import { useState } from "react";
import { Button } from "../../../components/ui/Button";
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogTrigger } from "../../../components/ui/Dialog";
import { t } from "../../../i18n";
import { NativeSelect } from "../../spaces/NativeSelect";
import { Segmented } from "../../stats/parts";
import { Block, Note } from "./Block";
import * as f from "./format";
import { ProfileCard, type Split } from "./ProfileCard";
import type { SpaceAnalysis } from "./types";

export function Profile({ a, previous }: { a: SpaceAnalysis; previous?: SpaceAnalysis }) {
  const [split, setSplit] = useState<Split>("all");
  const [overlay, setOverlay] = useState("");
  const [active, setActive] = useState<number | null>(null);
  const codes = a.variables.map((v) => v.code);
  const view: Split = split === "previous" && !previous ? "all" : split;
  const shown = view === "all" && codes.includes(overlay) ? overlay : undefined;
  const common = { a, previous, split: view, overlay: shown, active, onActive: setActive };
  return (
    <Block
      id="profile"
      icon={ChartSpline}
      title={t("insights.profile.title")}
      hint={t("insights.profile.hint")}
      a={a}
      uses={["uv", "temperature", "heat_index", "humidity"]}
    >
      {codes.length ? (
        <>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <Segmented
              label={t("insights.profile.split")}
              value={view}
              onChange={setSplit}
              options={(["all", "week", ...(previous ? ["previous" as const] : [])] as Split[]).map((s) => ({
                value: s,
                label: t(`insights.profile.${s}`),
              }))}
            />
            {view === "all" && codes.length > 1 ? (
              <label className="flex items-center gap-2 text-sm text-fg-2">
                {t("insights.profile.overlay")}
                <NativeSelect className="w-48" value={shown ?? ""} onChange={(e) => setOverlay(e.target.value)}>
                  <option value="">{t("insights.profile.noOverlay")}</option>
                  {codes.map((c) => (
                    <option key={c} value={c}>
                      {f.variable(c)}
                    </option>
                  ))}
                </NativeSelect>
              </label>
            ) : null}
          </div>
          <div className="grid items-start gap-4 md:grid-cols-2">
            {codes.map((code) => (
              <div key={code} className="relative min-w-0">
                <ProfileCard {...common} code={code} />
                <Dialog>
                  <DialogTrigger asChild>
                    <Button
                      variant="ghost"
                      size="icon"
                      className="absolute top-0 right-0"
                      aria-label={t("insights.profile.enlarge", { variable: f.variable(code) })}
                    >
                      <Maximize2 size={14} aria-hidden="true" />
                    </Button>
                  </DialogTrigger>
                  <DialogContent className="sm:max-w-3xl" aria-describedby={undefined}>
                    <DialogHeader>
                      <DialogTitle>{t("insights.profile.enlarge", { variable: f.variable(code) })}</DialogTitle>
                    </DialogHeader>
                    <ProfileCard {...common} code={code} height={280} />
                  </DialogContent>
                </Dialog>
              </div>
            ))}
          </div>
        </>
      ) : (
        <Note>{t("insights.noneSelected")}</Note>
      )}
    </Block>
  );
}
