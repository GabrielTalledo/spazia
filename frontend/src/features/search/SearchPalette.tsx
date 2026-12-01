// Paleta de búsqueda global (Ctrl+K): diálogo con foco atrapado y patrón combobox/listbox. Importa y mejora la paleta del
// MVP (app/CommandPalette, DLT-029) sin su librería: suma datos descritos en palabras, filtro por rol y paso al asistente.
import { Bot, CalendarDays, Compass, MapPin, Radio, Search, TriangleAlert, type LucideIcon } from "lucide-react";
import { useEffect, useId, useState, type KeyboardEvent } from "react";
import { Dialog, DialogContent, DialogTitle } from "../../components/ui/Dialog";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { GROUP_ORDER, filterResults, type ResultGroup, type SearchResult } from "./model";
import { useSearchData } from "./useSearchData";

const ICON: Record<ResultGroup, LucideIcon> = {
  pages: Compass,
  spaces: MapPin,
  alerts: TriangleAlert,
  nodes: Radio,
  bookings: CalendarDays,
  assistant: Bot,
};

const groupName = (group: ResultGroup) => t(`search.group.${group}`);

interface Props {
  onClose: () => void;
  onSelect: (result: SearchResult) => void;
  /** Devuelve el foco al cerrar (Radix no tiene disparador propio porque la paleta se carga bajo demanda). */
  onCloseAutoFocus: (event: Event) => void;
}

export default function SearchPalette({ onClose, onSelect, onCloseAutoFocus }: Props) {
  const id = useId();
  const [query, setQuery] = useState("");
  const [active, setActive] = useState(0);
  const { results, canAsk, loading, partial } = useSearchData();

  const found = filterResults(results, query, groupName);
  const pregunta = query.trim();
  const options: SearchResult[] =
    found.length || !pregunta || !canAsk
      ? found
      : [
          {
            id: "ask",
            group: "assistant",
            title: t("search.ask"),
            detail: t("search.ask.detail", { query: pregunta }),
            to: "/assistant",
            state: { draft: pregunta },
          },
        ];
  const current = Math.min(active, options.length - 1);
  const optionId = (index: number) => `${id}-option-${index}`;

  useEffect(() => {
    document.getElementById(`${id}-option-${current}`)?.scrollIntoView?.({ block: "nearest" });
  }, [id, current]);

  const keyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (event.nativeEvent.isComposing) return;
    const n = options.length;
    if (event.key === "ArrowDown" || event.key === "ArrowUp") {
      event.preventDefault();
      if (n) setActive((current + (event.key === "ArrowDown" ? 1 : n - 1)) % n);
    } else if (event.key === "Enter") {
      event.preventDefault();
      const elegido = options[current];
      if (elegido) onSelect(elegido);
    }
  };

  return (
    <Dialog open onOpenChange={(open) => !open && onClose()}>
      <DialogContent
        showCloseButton={false}
        aria-describedby={undefined}
        onCloseAutoFocus={onCloseAutoFocus}
        className="top-[10dvh] flex max-h-[80dvh] translate-y-0 flex-col gap-0! overflow-hidden p-0 sm:max-w-xl"
      >
        <DialogTitle className="sr-only">{t("search.title")}</DialogTitle>
        <div className="flex items-center gap-2 border-b border-border px-3 focus-within:border-accent">
          <Search size={16} aria-hidden="true" className="shrink-0 text-fg-3" />
          <input
            role="combobox"
            aria-label={t("search.input")}
            aria-expanded="true"
            aria-controls={`${id}-list`}
            aria-activedescendant={options.length ? optionId(current) : undefined}
            aria-autocomplete="list"
            autoComplete="off"
            spellCheck={false}
            maxLength={200}
            value={query}
            placeholder={t("search.hint")}
            onChange={(event) => {
              setQuery(event.target.value);
              setActive(0);
            }}
            onKeyDown={keyDown}
            className="h-11 min-w-0 flex-1 bg-transparent text-base text-fg outline-none placeholder:text-fg-3"
          />
          <button
            type="button"
            onClick={onClose}
            aria-label={`${t("search.escape")}: ${t("ui.close")}`}
            className="num shrink-0 rounded-control border border-border px-1.5 py-1 text-xs text-fg-2 transition-colors duration-(--dur-fast) hover:bg-hover hover:text-fg"
          >
            {t("search.escape")}
          </button>
        </div>
        {found.length === 0 && pregunta ? <p className="px-3 pt-3 text-sm text-fg-2">{t("search.empty")}</p> : null}
        <div id={`${id}-list`} role="listbox" aria-label={t("search.results")} className="min-h-0 overflow-y-auto p-1">
          {GROUP_ORDER.map((group) => {
            if (!options.some((o) => o.group === group)) return null;
            return (
              <div key={group} role="group" aria-labelledby={`${id}-${group}`}>
                <div id={`${id}-${group}`} role="presentation" className="px-2 pt-2 pb-1 text-xs font-medium text-fg-2">
                  {groupName(group)}
                </div>
                {options.map((option, index) => {
                  if (option.group !== group) return null;
                  const Icon = ICON[group];
                  const selected = index === current;
                  return (
                    <div
                      key={option.id}
                      id={optionId(index)}
                      role="option"
                      aria-selected={selected}
                      onMouseMove={() => setActive(index)}
                      onClick={() => onSelect(option)}
                      className={cn(
                        "flex min-h-(--row-h) cursor-pointer items-center gap-2 rounded-inner px-2 py-1 text-sm text-fg",
                        selected && "bg-accent-soft",
                      )}
                    >
                      <Icon size={16} aria-hidden="true" className="shrink-0 text-fg-2" />
                      <span className="min-w-0 flex-1">
                        <span className="block truncate">{option.title}</span>
                        {group === "pages" || group === "spaces" ? null : (
                          <span className="block truncate text-xs text-fg-2">{option.detail}</span>
                        )}
                      </span>
                    </div>
                  );
                })}
              </div>
            );
          })}
        </div>
        <div className="flex flex-wrap justify-between gap-x-3 border-t border-border px-3 py-1.5 text-xs text-fg-2">
          <p role="status">
            {found.length ? t("search.count", { n: found.length }) : t("search.empty")}
            {loading ? ` · ${t("search.loading")}` : partial ? ` · ${t("search.partial")}` : ""}
          </p>
          <p className="max-sm:sr-only">{t("search.keys")}</p>
        </div>
      </DialogContent>
    </Dialog>
  );
}
