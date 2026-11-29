"""Cliente mínimo del asistente para las pruebas en la nube (AA-07, PV-08, CP-33): envía una pregunta y analiza el flujo SSE.
No imprime sesiones ni secretos; devuelve solo códigos, tipos de evento, texto de la respuesta y metadatos de costo."""
import json, os, sys, time
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
import lib  # noqa: E402

B1 = "00000000-0000-4000-8000-00000000b001"; B2 = "00000000-0000-4000-8000-00000000b002"


def parse_sse(txt):
    ev, cur, data = [], None, []
    for line in txt.splitlines() + [""]:
        if line.startswith("event:"): cur = line[6:].strip()
        elif line.startswith("data:"): data.append(line[5:].lstrip())
        elif line == "" and (cur or data):
            d = "\n".join(data)
            try: d = json.loads(d)
            except ValueError: pass
            ev.append((cur or "message", d)); cur, data = None, []
    return ev


def new_conversation(role):
    c, j, *_ = lib.call(role, "POST", "/api/v1/assistant/conversations", {})
    return (j or {}).get("conversation_id"), c


def ask(role, cid, content, space_id=B1):
    t0 = time.time()
    c, j, h, raw = lib.call(role, "POST", f"/api/v1/assistant/conversations/{cid}/messages", {"content": content, "space_id": space_id},
                            headers={"Accept": "text/event-stream"})
    dt = time.time() - t0
    txt = raw.decode("utf8", "replace") if isinstance(raw, (bytes, bytearray)) else str(raw)
    ev = parse_sse(txt) if c == 200 else []
    text = "".join((d.get("text") or d.get("delta") or d.get("content") or "") for t, d in ev if t == "message.delta" and isinstance(d, dict))
    done = next((d for t, d in ev if t == "message.done"), None)
    err = next((d for t, d in ev if t == "error"), None)
    return {"http": c, "latency_s": round(dt, 2), "events": [t for t, _ in ev], "text": text, "done": done,
            "error": (err or {}).get("code") if isinstance(err, dict) else err,
            "code": (j or {}).get("code") if isinstance(j, dict) else None,
            "tools": [d for t, d in ev if t in ("tool.call", "tool.result")]}
