// Vista `/ops/incidents`: la persona reporta y sigue sus reportes; el equipo tiene además la bandeja del espacio
// (FE-20). Base: marco por espacio y lista con detalle de las vistas de comunicación.
import { MessageSquareWarning } from "lucide-react";
import { useSearchParams } from "react-router";
import { useMe } from "../../app/useSession";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { Skeleton } from "../../components/ui/Skeleton";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "../../components/ui/Tabs";
import { registerMessages, t } from "../../i18n";
import { boardMessages } from "../../i18n/es/board";
import { NativeSelect } from "../spaces/NativeSelect";
import { MyIncidents } from "./MyIncidents";
import { ReportForm } from "./ReportForm";
import { Triage } from "./Triage";

registerMessages(boardMessages);

export default function IncidentsView() {
  const { role } = useMe();
  const team = role !== "user";
  const { espacios, todos, status } = useSpaces();
  const [params, setParams] = useSearchParams();
  const space = espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ?? espacios[0];
  const tab = params.get("tab") === "report" ? "report" : "inbox";
  const set = (key: string, value: string | null) =>
    setParams(
      (p) => {
        const next = new URLSearchParams(p);
        if (value) next.set(key, value);
        else next.delete(key);
        next.delete("incident");
        return next;
      },
      { replace: true },
    );

  const report = space ? (
    <div className="grid items-start gap-(--gap) lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
      <ReportForm key={space.space_id} spaces={espacios} initial={space.space_id} />
      <MyIncidents spaceName={(id) => todos.find((e) => e.space_id === id)?.name} />
    </div>
  ) : null;

  return (
    <section className="flex min-w-0 flex-col gap-(--gap) pb-(--gap) lg:min-h-full">
      <PageHeader
        title={t("incident.title")}
        description={t(team ? "incident.hintTeam" : "incident.hintUser")}
        className="mb-0"
        actions={
          team && tab === "inbox" && espacios.length > 1 ? (
            <label className="flex items-center gap-2 text-sm text-fg-2">
              {t("incident.form.space")}
              <NativeSelect className="w-56" value={space?.slug} onChange={(e) => set(SPACE_PARAM, e.target.value)}>
                {espacios.map((e) => (
                  <option key={e.space_id} value={e.slug}>
                    {e.name}
                  </option>
                ))}
              </NativeSelect>
            </label>
          ) : null
        }
      />
      {status === "pending" ? (
        <Skeleton className="h-48" />
      ) : !space ? (
        <EmptyState icon={MessageSquareWarning} title={t("incident.noSpaces")} hint={t("incident.noSpacesHint")} />
      ) : team ? (
        <Tabs value={tab} onValueChange={(v) => set("tab", v === "report" ? v : null)} className="flex-1">
          <TabsList variant="line" aria-label={t("incident.tabs.label")}>
            <TabsTrigger value="inbox">{t("incident.tabs.inbox")}</TabsTrigger>
            <TabsTrigger value="report">{t("incident.tabs.report")}</TabsTrigger>
          </TabsList>
          <TabsContent value="inbox" className="flex flex-col">
            <Triage key={space.space_id} spaceId={space.space_id} spaceSlug={space.slug} />
          </TabsContent>
          <TabsContent value="report">{report}</TabsContent>
        </Tabs>
      ) : (
        report
      )}
    </section>
  );
}
