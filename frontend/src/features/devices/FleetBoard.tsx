// Vista «Flota» (/admin/fleet, solo administrador): salud agregada, certificados y modos en pestañas con dirección propia
// (`?vista=`). Complementa «Nodos y flota», donde se dan de alta, mueven, dan de baja y actualizan los nodos (FE-53 a FE-60).
import { ArrowRight } from "lucide-react";
import { Link, useSearchParams } from "react-router";
import { PageHeader } from "../../components/ui/PageHeader";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "../../components/ui/Tabs";
import { registerMessages, t } from "../../i18n";
import { devicesMessages } from "../../i18n/devices";
import { fleetMessages as fleetOpsMessages } from "../../i18n/es/fleet";
import { CertificatesPanel } from "./CertificatesPanel";
import { FleetHealthPanel } from "./FleetHealthPanel";
import { FleetOverview } from "./FleetOverview";
import { ModesBoard } from "./ModesBoard";

registerMessages(devicesMessages);
registerMessages(fleetOpsMessages);

const TABS = ["health", "certificates", "modes"] as const;

export default function FleetBoard() {
  const [params, setParams] = useSearchParams();
  const pedido = params.get("vista") ?? "";
  const tab = (TABS as readonly string[]).includes(pedido) ? pedido : "health";
  return (
    <section className="flex flex-col pb-(--gap)">
      <PageHeader
        title={t("fleetOps.title")}
        description={t("fleetOps.hint")}
        actions={
          <Link
            to="/admin/nodes"
            className="inline-flex min-h-6 items-center gap-1 text-sm font-medium text-accent underline-offset-2 hover:underline"
          >
            {t("fleetOps.nodesLink")}
            <ArrowRight size={14} aria-hidden="true" />
          </Link>
        }
      />
      <Tabs
        value={tab}
        onValueChange={(v) =>
          setParams((p) => new URLSearchParams({ ...Object.fromEntries(p), vista: v }), { replace: true })
        }
      >
        <TabsList variant="line" aria-label={t("fleetOps.tabs.label")}>
          {TABS.map((id) => (
            // El anillo de foco va por dentro: la lista se desplaza en horizontal y recortaría uno exterior.
            <TabsTrigger key={id} value={id} className="focus-visible:-outline-offset-2">
              {t(`fleetOps.tab.${id}`)}
            </TabsTrigger>
          ))}
        </TabsList>
        <TabsContent value="health" className="grid min-w-0 gap-(--gap)">
          <FleetHealthPanel />
          <FleetOverview />
        </TabsContent>
        <TabsContent value="certificates">
          <CertificatesPanel />
        </TabsContent>
        <TabsContent value="modes">
          <ModesBoard admin />
        </TabsContent>
      </Tabs>
    </section>
  );
}
