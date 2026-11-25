// SPEC-006 R30 · D-05, D-06, D-28, ADR-0005, X-09 · Enlace MQTT 5: parámetros, reconexión con jitter, paso al 443 con ALPN.
// Escenario protegido (lo mantiene `qa`). Usa un transporte doble propio; no toca la red.
// Ejecución: node --experimental-strip-types --test tools/acceptance/edge/SPEC-006_R30_reconexion.spec.ts
// Frontera S/R: S. TLS mutuo, ALPN y reconexión contra IoT Core real: [NO VERIFICADO] hasta LOTE-F1-08.
import { test } from "node:test";
import { runPython } from "./SPEC-006_edge-harness.spec.ts";

const FAKE = String.raw`
import random

class FakeTransport:
    """Transporte doble: registra los intentos de conexión y las publicaciones; fallas programables."""
    def __init__(self, clock):
        self.clock = clock
        self.connects = []            # (instante, params)
        self.fail_ports = set()
        self.fail_all = False
        self.connected = False
        self.published = []           # (topic, payload, qos)
        self.subscribed = []
        self.inflight = 0
        self.max_inflight = 0
        self.on_disconnect = None
        self.on_message = None

    async def connect(self, params):
        self.connects.append((self.clock.now(), params))
        if self.fail_all or params.port in self.fail_ports:
            raise ConnectionError("broker no disponible")
        self.connected = True

    async def publish(self, topic, payload, qos=1):
        if not self.connected:
            raise ConnectionError("sin conexión")
        self.inflight += 1
        self.max_inflight = max(self.max_inflight, self.inflight)
        try:
            await self.clock.sleep(0.05)
            self.published.append((topic, payload, qos))
        finally:
            self.inflight -= 1

    async def subscribe(self, topic, qos=1):
        self.subscribed.append((topic, qos))

    async def disconnect(self):
        self.connected = False

    async def server_drop(self):
        self.connected = False
        if self.on_disconnect:
            r = self.on_disconnect("server")
            if asyncio.iscoroutine(r):
                await r

def make_link(clock, ft, seed=7):
    from spazia_node.transport import Link
    return Link(transport=ft, clock=clock, rng=random.Random(seed), host="a1b2c3-ats.iot.us-east-1.amazonaws.com",
                thing_name="spazia-node-01")
`;

test("SPEC-006 R30 · broker caído: reintentos espaciados de 1 a 120 s con jitter", () => {
  runPython(FAKE + String.raw`
async def main():
    clock = VirtualClock(); ft = FakeTransport(clock); ft.fail_all = True
    link = make_link(clock, ft)
    task = asyncio.create_task(link.run())
    await clock.advance(4 * 3600)
    alive(task)
    ts = [t.timestamp() for (t, _) in ft.connects]
    gaps = [b - a for a, b in zip(ts, ts[1:])]
    chk("hay reintentos (el bucle no se detiene)", len(gaps) >= 100, len(gaps), ">= 100")
    chk("ninguna espera menor de 1 s", all(g >= 1.0 - 1e-6 for g in gaps), min(gaps) if gaps else None, ">= 1")
    chk("ninguna espera mayor de 120 s", all(g <= 120.0 + 1e-6 for g in gaps), max(gaps) if gaps else None, "<= 120")
    tail = gaps[20:]
    chk("con jitter: las esperas del tramo estable no son iguales", len({round(g, 3) for g in tail}) >= 20, len({round(g, 3) for g in tail}), ">= 20 valores")
    chk("la espera crece hasta cerca del tope", max(gaps) > 60, max(gaps), "> 60")
    chk("las primeras esperas son menores que las del tramo estable", sum(gaps[:3]) / 3 < sum(tail) / len(tail), (gaps[:3], sum(tail) / len(tail)))
    r = link.stop()
    if asyncio.iscoroutine(r):
        await r
    await stop(task)
run(main)
`);
});

test("SPEC-006 R30 · X-09 · tras cualquier desconexión (del servidor o pedida) el bucle reanuda; stop la termina", () => {
  runPython(FAKE + String.raw`
async def main():
    clock = VirtualClock(); ft = FakeTransport(clock)
    link = make_link(clock, ft)
    task = asyncio.create_task(link.run())
    await clock.advance(30)
    chk("conectó la primera vez", ft.connected and len(ft.connects) == 1, len(ft.connects), 1)
    for i in range(3):
        n = len(ft.connects)
        await ft.server_drop()
        await clock.advance(30)
        chk("reconecta tras la caída %d del servidor" % (i + 1), ft.connected and len(ft.connects) == n + 1, (ft.connected, len(ft.connects)), n + 1)
    n = len(ft.connects)
    r = link.disconnect(); r = await r if asyncio.iscoroutine(r) else r
    await clock.advance(30)
    chk("tras disconnect() pedida el bucle vuelve a conectar", ft.connected and len(ft.connects) == n + 1, (ft.connected, len(ft.connects)), n + 1)
    alive(task)
    r = link.stop(); r = await r if asyncio.iscoroutine(r) else r
    n = len(ft.connects)
    await clock.advance(600)
    chk("tras stop() no hay más intentos", len(ft.connects) == n and task.done(), (len(ft.connects), task.done()), (n, True))
run(main)
`);
});

test("SPEC-006 R30 · D-28 · tres fallas en el 8883 pasan al 443 con ALPN x-amzn-mqtt-ca", () => {
  runPython(FAKE + String.raw`
async def main():
    clock = VirtualClock(); ft = FakeTransport(clock); ft.fail_ports = {8883}
    link = make_link(clock, ft)
    task = asyncio.create_task(link.run())
    await clock.advance(600)
    alive(task)
    ports = [p.port for (_, p) in ft.connects]
    chk("los 3 primeros intentos van al 8883", ports[:3] == [8883, 8883, 8883], ports[:5], [8883] * 3)
    chk("el cuarto intento va al 443", len(ports) >= 4 and ports[3] == 443, ports[:5], 443)
    p4 = ft.connects[3][1] if len(ft.connects) >= 4 else None
    chk("en el 443 usa ALPN x-amzn-mqtt-ca", p4 is not None and p4.alpn == "x-amzn-mqtt-ca", getattr(p4, "alpn", None), "x-amzn-mqtt-ca")
    chk("en el 8883 no usa ALPN", all(getattr(p, "alpn", None) in (None, "") for (_, p) in ft.connects[:3]), None, None)
    chk("queda conectado", ft.connected, ft.connected, True)
    await stop(task)
run(main)
`);
});

test("SPEC-006 R30 · parámetros: clientid = Thing, keep-alive 60 s, sesión 1 h persistente, QoS 1, ≤ 10 en vuelo, publicar sin enlace no lanza", () => {
  runPython(FAKE + String.raw`
async def main():
    clock = VirtualClock(); ft = FakeTransport(clock)
    link = make_link(clock, ft)
    ok = await link.publish("$aws/rules/tesis_spazia_dev_ingest/v1/spazia-node-01/event", {"v": 1})
    chk("sin enlace publish devuelve False sin lanzar", ok is False, ok, False)
    task = asyncio.create_task(link.run())
    await clock.advance(30)
    prm = ft.connects[0][1]
    chk("clientid = nombre del Thing (INV-06)", prm.client_id == "spazia-node-01", prm.client_id, "spazia-node-01")
    chk("keep-alive 60 s", prm.keep_alive_s == 60, prm.keep_alive_s, 60)
    chk("expiración de sesión 3600 s", prm.session_expiry_s == 3600, prm.session_expiry_s, 3600)
    chk("sesión persistente (clean_start falso)", prm.clean_start is False, prm.clean_start, False)
    chk("puerto inicial 8883", prm.port == 8883, prm.port, 8883)
    async def one(i):
        return await link.publish("$aws/rules/tesis_spazia_dev_ingest/v1/spazia-node-01/readings", {"i": i})
    pending = [asyncio.create_task(one(i)) for i in range(40)]
    await clock.advance(30)
    results = [t.result() for t in pending if t.done()]
    chk("las 40 publicaciones concurrentes terminan con acuse", len(results) == 40 and all(results), (len(results), all(results)), 40)
    chk("nunca más de 10 en vuelo", ft.max_inflight <= 10, ft.max_inflight, "<= 10")
    chk("todo va con QoS 1", ft.published and all(q == 1 for (_, _, q) in ft.published), {q for (_, _, q) in ft.published}, {1})
    chk("la carga viaja como JSON en bytes o texto", all(isinstance(p, (bytes, str)) for (_, p, _) in ft.published), None, "bytes|str")
    cmd = [t for (t, q) in ft.subscribed]
    chk("suscrito a su tópico de órdenes con QoS 1", ("tesis-spazia/dev/v1/spazia-node-01/commands" in cmd) or any(t.endswith("/spazia-node-01/commands") for t in cmd), cmd, "…/v1/spazia-node-01/commands")
    await stop(task)
run(main)
`);
});
