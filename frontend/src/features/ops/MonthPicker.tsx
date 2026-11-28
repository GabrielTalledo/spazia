// Selector de mes de «Costos» (FE-93): muestra el mes en español sin depender del idioma del navegador; acepta escribir
// «septiembre de 2026» o «2026-09», elegir de la lista sugerida o pasar al mes anterior o siguiente con los botones.
import { ChevronLeft, ChevronRight } from "lucide-react";
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { MONTH_FORMAT, monthLabel, monthsBack, parseMonth, shiftMonth } from "./costsModel";

interface Props {
  value: string;
  max: string;
  onChange: (month: string) => void;
}

export function MonthPicker({ value, max, onChange }: Props) {
  const id = useId();
  const [draft, setDraft] = useState<string | null>(null);
  const sugeridos = monthsBack(max, 24);
  const escribir = (texto: string) => {
    setDraft(texto);
    const mes = parseMonth(texto, sugeridos);
    if (mes && mes <= max && mes !== value) onChange(mes);
  };
  const anterior = shiftMonth(value, -1);
  const siguiente = shiftMonth(value, 1);
  return (
    <div className="ml-auto flex items-center gap-1 text-sm text-fg-2">
      <label htmlFor={id}>{t("costs.month")}</label>
      <Button variant="ghost" size="icon" aria-label={t("costs.month.prev")} onClick={() => onChange(anterior)}>
        <ChevronLeft size={16} aria-hidden="true" />
      </Button>
      <input
        id={id}
        list={`${id}-meses`}
        autoComplete="off"
        value={draft ?? monthLabel(value)}
        onFocus={(e) => e.currentTarget.select()}
        onChange={(e) => escribir(e.target.value)}
        onBlur={() => setDraft(null)}
        className="h-(--control-h) w-48 rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
      />
      <datalist id={`${id}-meses`}>
        {sugeridos.map((m) => (
          <option key={m} value={monthLabel(m)} />
        ))}
      </datalist>
      <Button
        variant="ghost"
        size="icon"
        aria-label={t("costs.month.next")}
        disabled={!MONTH_FORMAT.test(siguiente) || siguiente > max}
        onClick={() => onChange(siguiente)}
      >
        <ChevronRight size={16} aria-hidden="true" />
      </Button>
    </div>
  );
}
