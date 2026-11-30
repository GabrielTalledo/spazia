"""Corre el agente real (`spazia_node.service`) del nodo emulado con traza mínima del enlace y parada por archivo.

Uso: python -X utf8 tools/measure/f4-cloud/node_agent.py DIR_TEMPORAL SEGUNDOS
Escribe `DIR/agent.log` (conexiones, cortes y publicaciones sin cuerpo) y termina al vencer el plazo o si existe `DIR/stop`.
No altera el agente: solo observa el enlace y el transporte.
"""
import asyncio, os, sys, threading, time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[3] / "edge"))
# Tras un despliegue, el nodo corre el código de su ranura activa (como la unidad real con `PYTHONPATH`).
_CURRENT = Path(sys.argv[1]) / "state/artifacts/agent/current"
if _CURRENT.exists():
    sys.path.insert(0, str(_CURRENT.parent / _CURRENT.read_text().strip() if _CURRENT.is_file() else _CURRENT.resolve()))
from spazia_node import service  # noqa: E402
from spazia_node.transport import aws_iot, link as link_mod  # noqa: E402

W, SECONDS = Path(sys.argv[1]), float(sys.argv[2])
T0 = time.time()


def log(text):
    thing = W.joinpath("meta.json").read_text().split('"node_id": "')[1][:36]
    with open(W / "agent.log", "a", encoding="utf8") as f:
        f.write(f"{time.strftime('%H:%M:%S')} {text.replace(thing, 'T')[:300]}\n")


_publish, _disc, _once = aws_iot.AwsIotTransport.publish, aws_iot.AwsIotTransport._on_disconnection, link_mod.Link._connect_once


async def publish(self, topic, payload, qos=1):
    try:
        await _publish(self, topic, payload, qos)
        log(f"pub ok {topic} {len(payload)}B")
    except BaseException as e:
        log(f"pub FALLA {topic} {type(e).__name__} {e}")
        raise


def on_disc(self, gen):
    log("corte del enlace")
    _disc(self, gen)


async def once(self):
    try:
        await self.transport.connect(self._params())
        for topic in (link_mod.commands_topic(self.env, self.thing_name), *self.extra_topics):
            await self.transport.subscribe(topic, 1)
    except Exception as e:
        log(f"conexion FALLA puerto {self.port} {type(e).__name__} {e}")
        self._register_failure()
        return False
    log(f"conectado puerto {self.port}")
    self.attempts = self.failures_on_port = 0
    self.connected = True
    self._lost.clear()
    return True


aws_iot.AwsIotTransport.publish, aws_iot.AwsIotTransport._on_disconnection, link_mod.Link._connect_once = publish, on_disc, once


if os.environ.get("SPAZIA_QA_SIN_ZONAS") == "1":
    # Rodeo declarado del arnés mientras la política IoT desplegada no concede el Shadow `zones`: sin él, el rechazo de
    # esa publicación detiene toda la telemetría (defecto registrado en EV-086). No cubre nada que dependa de zonas.
    from spazia_node.vision.zones_shadow import ZonesShadow

    async def no_zones(self):
        self.due.clear()
        return True

    ZonesShadow.pump = no_zones
    log("rodeo: Shadow zones desactivado")


def watchdog():
    while time.time() - T0 < SECONDS and not (W / "stop").exists():
        time.sleep(2)
    log("fin")
    os._exit(0)


threading.Thread(target=watchdog, daemon=True).start()
raise SystemExit(service.main(["--config", str(W / "node.json")]))
