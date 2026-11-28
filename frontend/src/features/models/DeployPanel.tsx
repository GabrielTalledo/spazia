// Despliegue por etapas y reversión de un paso (FE-65, SPEC-023 R6, R11): se eligen nodos y canario; la reversión solo
// ofrece la versión inmediatamente anterior de cada nodo. Ambas son sensibles y piden el segundo factor (D-09).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Rocket, Undo2 } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { Campo } from "../audit/parts";
import type { DeviceNode } from "../devices/api";
import { TotpCancelled } from "../identity/TotpDialog";
import { Module, Toast } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { createDeployment, type DeploymentCreate, type ModelDeployment, type ModelVersion } from "./api";
import { ConfirmDialog } from "./ConfirmDialog";
import { countNodes, errorText } from "./format";
import { mkeys } from "./hooks";
import { activeByNode, rollbackTargets, versionName } from "./model";
import type { Guard } from "./VersionSummary";

interface Props {
  version: ModelVersion;
  versions: ModelVersion[];
  history: ModelDeployment[];
  nodes: DeviceNode[];
  nodeName: (id: string) => string;
  run: Guard;
  onStarted: (rolloutId: string) => void;
}

function useDeploy(run: Guard, onStarted: (rolloutId: string) => void) {
  const cliente = useQueryClient();
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const crear = useMutation({
    mutationFn: (body: DeploymentCreate) => run(() => createDeployment(body)),
    onSuccess: (creados, body) => {
      void cliente.invalidateQueries({ queryKey: mkeys.all });
      setAviso({
        text: t(body.operation === "rollback_model" ? "models.rollback.started" : "models.deploy.started"),
      });
      const rollout = creados[0]?.rollout_id;
      if (rollout) onStarted(rollout);
    },
    onError: (e) => {
      if (!(e instanceof TotpCancelled)) setAviso({ text: errorText(e, "models.deploy.conflict"), error: true });
    },
  });
  return { crear, aviso };
}

function NewRollout({ version, versions, history, nodes, nodeName, run, onStarted }: Props) {
  const [elegidos, setElegidos] = useState<string[]>([]);
  const [canario, setCanario] = useState("");
  const [intentado, setIntentado] = useState(false);
  const { crear, aviso } = useDeploy(run, onStarted);
  const vigentes = activeByNode(history);
  const disponibles = nodes.filter((n) => n.status === "active" && !n.quarantine_state);
  const primero = elegidos.includes(canario) ? canario : (elegidos[0] ?? "");
  const alternar = (id: string) => setElegidos((l) => (l.includes(id) ? l.filter((x) => x !== id) : [...l, id]));
  const actual = (id: string) => {
    const v = versions.find((x) => x.model_version_id === vigentes.get(id)?.model_version_id);
    return v ? t("models.deploy.current", { name: versionName(v) }) : t("models.deploy.currentNone");
  };

  if (disponibles.length === 0) return <p className="text-sm text-fg-2">{t("models.deploy.noNodes")}</p>;
  return (
    <form
      noValidate
      className="grid gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        setIntentado(true);
        if (elegidos.length === 0) return;
        crear.mutate({
          model_version_id: version.model_version_id ?? "",
          node_ids: elegidos,
          canary_node_id: primero,
          operation: "deploy_model",
        });
      }}
    >
      <fieldset className="grid gap-1">
        <legend className="text-xs font-medium text-fg-2">{t("models.deploy.nodes")}</legend>
        <ul className="grid max-h-44 divide-y divide-border overflow-y-auto">
          {disponibles.map((n) => (
            <li key={n.node_id}>
              <label className="flex min-h-7 cursor-pointer items-center gap-2 px-1 text-sm text-fg hover:bg-hover">
                <input
                  type="checkbox"
                  checked={elegidos.includes(n.node_id)}
                  onChange={() => alternar(n.node_id)}
                  className="size-4 shrink-0 accent-(--accent)"
                />
                <span className="min-w-0 flex-1 truncate">{nodeName(n.node_id)}</span>
                <span className="shrink-0 text-xs text-fg-3">{actual(n.node_id)}</span>
              </label>
            </li>
          ))}
        </ul>
        {intentado && elegidos.length === 0 ? (
          <p role="alert" className="text-xs text-critical-fg">
            {t("models.deploy.pickError")}
          </p>
        ) : null}
      </fieldset>
      {elegidos.length > 0 ? (
        <Campo id="canary" label={t("models.deploy.canary")}>
          <NativeSelect id="canary" value={primero} onChange={(e) => setCanario(e.target.value)}>
            {elegidos.map((id) => (
              <option key={id} value={id}>
                {nodeName(id)}
              </option>
            ))}
          </NativeSelect>
        </Campo>
      ) : null}
      <Button type="submit" className="justify-self-start" disabled={crear.isPending}>
        <Rocket size={14} aria-hidden="true" />
        {t(crear.isPending ? "models.deploy.starting" : "models.deploy.start")}
      </Button>
      <Toast text={aviso?.text ?? null} error={aviso?.error} />
    </form>
  );
}

function Rollback({ version, versions, history, run, onStarted }: Props) {
  const { crear, aviso } = useDeploy(run, onStarted);
  const [pedido, setPedido] = useState<{ target: ModelVersion; nodes: string[] } | null>(null);
  const destinos = [...rollbackTargets(history, version.model_version_id ?? "")].flatMap(([id, nodes]) => {
    const target = versions.find((v) => v.model_version_id === id);
    return target ? [{ target, nodes }] : [];
  });
  return (
    <div className="grid gap-2 border-t border-border pt-2">
      <h3 className="text-sm font-semibold text-fg">{t("models.rollback.title")}</h3>
      <p className="text-xs text-fg-2">{t(destinos.length ? "models.rollback.hint" : "models.rollback.none")}</p>
      <div className="flex flex-wrap gap-2">
        {destinos.map((d) => (
          <Button
            key={d.target.model_version_id}
            variant="outline"
            disabled={crear.isPending}
            onClick={() => setPedido(d)}
          >
            <Undo2 size={14} aria-hidden="true" />
            {t("models.rollback.action", { nodes: countNodes(d.nodes.length), name: versionName(d.target) })}
          </Button>
        ))}
      </div>
      <Toast text={aviso?.text ?? null} error={aviso?.error} />
      <ConfirmDialog
        open={pedido !== null}
        title={pedido ? t("models.rollback.confirmTitle", { name: versionName(pedido.target) }) : ""}
        hint={pedido ? t("models.rollback.confirmHint", { nodes: countNodes(pedido.nodes.length) }) : ""}
        confirm={t("models.rollback.confirm")}
        onClose={() => setPedido(null)}
        onConfirm={() => {
          if (!pedido) return;
          crear.mutate({
            model_version_id: pedido.target.model_version_id ?? "",
            node_ids: pedido.nodes,
            canary_node_id: pedido.nodes[0],
            operation: "rollback_model",
          });
        }}
      />
    </div>
  );
}

export function DeployPanel(props: Props) {
  const { version } = props;
  return (
    <Module title={t("models.deploy.title")} hint={t("models.deploy.hint")} icon={Rocket}>
      {version.status === "approved" ? (
        <NewRollout key={version.model_version_id} {...props} />
      ) : (
        <p className="text-sm text-fg-2">{t("models.deploy.needApproval")}</p>
      )}
      {(version.active_nodes ?? 0) > 0 ? <Rollback {...props} /> : null}
    </Module>
  );
}
