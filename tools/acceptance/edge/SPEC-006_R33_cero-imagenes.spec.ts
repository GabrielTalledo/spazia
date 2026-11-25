// SPEC-006 R33 · INV-07, RNF-14, RF-02, D-06 · Cero imágenes en disco y en tópicos; el conteo solo envía números.
// Escenario protegido (lo mantiene `qa`). Ejecución: node --experimental-strip-types --test tools/acceptance/edge/SPEC-006_R33_cero-imagenes.spec.ts
// Frontera S/R: S (fuente de conteo simulada). Con cámara real: [NO VERIFICADO] (F3).
import { test } from "node:test";
import { runPython } from "./SPEC-006_edge-harness.spec.ts";

test("SPEC-006 R33 · jornada de conteo simulada: 0 archivos de imagen y 0 cargas binarias en tópicos", () => {
  runPython(String.raw`
MAGIC = (b"\x89PNG", b"\xff\xd8\xff", b"GIF8", b"BM", b"RIFF", b"P5", b"P6")
EXT = {".jpg", ".jpeg", ".png", ".bmp", ".gif", ".webp", ".ppm", ".pgm", ".raw", ".yuv", ".jfif"}
SUS_KEYS = {"image", "frame", "jpeg", "png", "snapshot", "picture", "photo", "thumbnail", "pixels"}

def walk(o, path=""):
    if isinstance(o, dict):
        for k, v in o.items():
            yield from walk(v, path + "/" + str(k))
            yield ("key", str(k).lower(), path)
    elif isinstance(o, (list, tuple)):
        for i, v in enumerate(o):
            yield from walk(v, path + "[]")
    else:
        yield ("val", o, path)

async def main():
    import builtins
    from spazia_node.hal.simulated import SimulatedCountSource
    tmp = Path(tempfile.mkdtemp())
    writes = []
    real_open = builtins.open
    def spy(file, mode="r", *a, **k):
        if any(c in str(mode) for c in "wax+") and Path(str(file)).suffix.lower() in EXT:
            writes.append(str(file))
        return real_open(file, mode, *a, **k)
    builtins.open = spy
    try:
        clock = VirtualClock(); pub = RecPublisher(clock)
        agent, q, _ = new_agent(tmp, clock, pub, ctl_kw={"counter": SimulatedCountSource(5, skipped_at={7, 8})})
        task = start(agent)
        await clock.advance(10 * 3600)
        alive(task)
        # Una orden de captura tampoco puede dejar imágenes ni cargas binarias en esta fase (la vista instantánea es de F3).
        try:
            await agent.handle_command(json.dumps({
                "v": 1, "command_id": "0193a5c1-2f4e-7b10-8a55-0c9d3e7f1a50", "type": "capture_snapshot",
                "issued_at": clock.now().strftime("%Y-%m-%dT%H:%M:%SZ"),
                "expires_at": (clock.now() + timedelta(seconds=60)).strftime("%Y-%m-%dT%H:%M:%SZ"),
                "attempt": 1, "params": {"max_width_px": 320}}).encode())
        except Exception as exc:
            chk("la orden de captura no hace caer al agente", False, repr(exc), "acuse sin excepción")
        await clock.advance(30)
        alive(task)
        await stop(task); q.close()
    finally:
        builtins.open = real_open
    files = [p for p in tmp.rglob("*") if p.is_file()]
    imgs = []
    for p in files:
        if p.suffix.lower() in EXT: imgs.append(str(p)); continue
        if p.name.startswith("queue.sqlite"): continue
        head = p.read_bytes()[:8]
        if head.startswith(MAGIC[:4]) or head.startswith(b"RIFF"): imgs.append(str(p))
    chk("0 archivos de imagen en disco (por extensión o cabecera)", not imgs, imgs[:3], 0)
    chk("0 escrituras a archivos de imagen durante la jornada", not writes, writes[:3], 0)
    bad = []
    for (t, tp, p) in pub.log:
        if "snapshot" in tp: bad.append(("tópico", tp))
        try:
            json.dumps(p)
        except TypeError:
            bad.append(("no serializable (binario)", tp))
            continue
        for kind, v, path in walk(p):
            if kind == "key" and v in SUS_KEYS: bad.append(("clave sospechosa", v))
            if kind == "val" and isinstance(v, (bytes, bytearray)): bad.append(("bytes", path))
            if kind == "val" and isinstance(v, str) and (v.startswith("/9j/") or v.startswith("iVBOR") or len(v) > 400): bad.append(("cadena larga o base64 de imagen", path))
    chk("0 cargas binarias ni imágenes en los tópicos", not bad, bad[:3], 0)
    # Todo mensaje del conteo es numérico o nulo (INV-03/INV-07).
    off = []
    for (_, p) in pub.of("occupancy"):
        for c in p["counts"]:
            for f in ("count", "count_low", "count_high"):
                if c[f] is not None and not isinstance(c[f], int): off.append((f, c[f]))
    chk("el conteo viaja solo como números enteros o nulos", not off, off[:3], 0)
    chk("la jornada produjo conteos", len(pub.of("occupancy")) > 300, len(pub.of("occupancy")), "> 300")
    skipped = [c for (_, p) in pub.of("occupancy") for c in p["counts"] if c["count"] is None]
    chk("las capturas sin dato salen con count nulo (nunca 0)", skipped and all(c["count"] is None and c["skip_reason"] for c in skipped), skipped[:1], "count nulo + skip_reason")
run(main)
`, 600_000);
});
