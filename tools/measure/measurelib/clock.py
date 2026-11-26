"""Desfase del reloj del equipo de medición respecto de NTP (04 §4.1): SNTP mínimo sin dependencias."""
from __future__ import annotations

import os
import socket
import struct
import time

NTP_EPOCH = 2208988800
SERVERS = [s for s in os.environ.get("SPAZIA_NTP_SERVER", "time.cloudflare.com,pool.ntp.org").split(",") if s]


def _once(server: str, timeout: float) -> tuple[float, float]:
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
        s.settimeout(timeout)
        t0 = time.time()
        s.sendto(b"\x23" + 47 * b"\0", (server, 123))
        data, _ = s.recvfrom(512)
        t3 = time.time()
    u = struct.unpack("!12I", data[:48])
    t1 = u[8] - NTP_EPOCH + u[9] / 2**32
    t2 = u[10] - NTP_EPOCH + u[11] / 2**32
    return ((t1 - t0) + (t2 - t3)) / 2 * 1000, ((t3 - t0) - (t2 - t1)) * 1000


def offset(timeout: float = 2.0, tries: int = 4) -> dict:
    """Desfase (ms; positivo = el reloj local va atrasado) con la menor ida y vuelta de varios intentos."""
    best = None
    for server in SERVERS:
        for _ in range(tries):
            try:
                off, rtt = _once(server, timeout)
            except OSError:
                continue
            if best is None or rtt < best["rtt_ms"]:
                best = {"server": server, "offset_ms": round(off, 1), "rtt_ms": round(rtt, 1)}
        if best:
            break
    return best or {"server": None, "offset_ms": None, "rtt_ms": None}
