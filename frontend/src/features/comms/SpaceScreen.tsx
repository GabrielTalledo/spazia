// Marco de las vistas por espacio (boletines y encuestas): título, selector de espacio en la URL y estado sin espacios
// (FE-31, FE-38, INV-05). Base: la cabecera de Comunicaciones sobre el `PageHeader` importado del MVP.
import type { LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { useSearchParams } from "react-router";
import type { SpaceSummary } from "../../api/endpoints";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { Skeleton } from "../../components/ui/Skeleton";
import { t, type Key } from "../../i18n";
import { NativeSelect } from "../spaces/NativeSelect";

export function SpaceScreen({
  icon,
  titleKey,
  hintKey,
  children,
}: {
  icon: LucideIcon;
  titleKey: Key;
  hintKey: Key;
  children: (space: SpaceSummary) => ReactNode;
}) {
  const [params, setParams] = useSearchParams();
  const { espacios, status } = useSpaces();
  const space = espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ?? espacios[0];
  const choose = (slug: string) =>
    setParams(
      (p) => {
        const next = new URLSearchParams(p);
        next.set(SPACE_PARAM, slug);
        return next;
      },
      { replace: true },
    );

  return (
    <section className="flex min-w-0 flex-col pb-(--gap) lg:min-h-full">
      <PageHeader
        title={t(titleKey)}
        description={t(hintKey)}
        actions={
          espacios.length > 1 ? (
            <label className="flex items-center gap-2 text-sm text-fg-2">
              {t("news.space")}
              <NativeSelect className="w-56" value={space?.slug} onChange={(e) => choose(e.target.value)}>
                {espacios.map((e) => (
                  <option key={e.space_id} value={e.slug}>
                    {e.name}
                  </option>
                ))}
              </NativeSelect>
            </label>
          ) : space ? (
            <p className="text-sm font-medium text-fg-2">{space.name}</p>
          ) : null
        }
      />
      {space ? (
        <div
          key={space.space_id}
          className="motion-fade flex flex-1 flex-col starting:translate-y-1 starting:opacity-0"
        >
          {children(space)}
        </div>
      ) : status === "pending" ? (
        <Skeleton className="h-40" />
      ) : (
        <EmptyState icon={icon} title={t("news.noSpaces")} hint={t("news.noSpacesHint")} />
      )}
    </section>
  );
}
