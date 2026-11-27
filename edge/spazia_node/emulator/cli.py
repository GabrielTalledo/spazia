"""Línea de mando del emulador (D-06, SD-05).

Uso: python -m spazia_node.emulator --nodes 3 --minutes 5 --seed 1 --out out/ [--scenario S] [--fault K] [--speed F]
Puntos de extensión: `--ui` carga `spazia_node.emulator.ui.run_ui` (interfaz web, tarea 5 de LOTE-F1-08).
"""

from __future__ import annotations

import argparse
import asyncio
import sys
import uuid
from pathlib import Path

from .faults import parse_fault
from .fleet import MAX_NODES, FleetSettings, run_fleet
from .scenarios import DEFAULT_SCENARIO, SCENARIOS


def _parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="spazia_node.emulator", description="Emulador de nodos de Spazia")
    parser.add_argument("--nodes", type=int, default=3, help=f"de 1 a {MAX_NODES}")
    parser.add_argument("--minutes", type=int, default=5)
    parser.add_argument("--seed", type=int, default=1)
    parser.add_argument("--out", type=Path, default=Path("out"))
    parser.add_argument("--scenario", default=DEFAULT_SCENARIO, help=" | ".join(SCENARIOS))
    parser.add_argument("--fault", action="append", default=[], metavar="KIND[:opción=valor]...")
    parser.add_argument("--speed", type=float, help="reloj de 1 a 60 veces")
    parser.add_argument("--backfill", type=int, metavar="DAYS", help="reenvío histórico, sustituye a --minutes")
    parser.add_argument("--continuous", action="store_true", help="sin fin y en tiempo real, hasta Ctrl+C")
    parser.add_argument("--sink", choices=("file", "local-queue"), default="file")
    parser.add_argument("--queue-url")
    parser.add_argument(
        "--zone-ids", help="UUID de la zona de cada nodo, separados por comas (ocupación aceptada por el núcleo)"
    )
    parser.add_argument("--node-ids", help="identificadores de nodo separados por comas")
    parser.add_argument("--ui", action="store_true", help="interfaz web del emulador")
    parser.add_argument("--port", type=int, default=0)
    parser.add_argument("--bind", default="127.0.0.1")
    return parser


def _settings(args: argparse.Namespace) -> FleetSettings:
    """Valida los argumentos; lanza ValueError con un mensaje en español claro."""
    if not 1 <= args.nodes <= MAX_NODES:
        raise ValueError(
            f"--nodes debe estar entre 1 y {MAX_NODES}; para flotas mayores use el generador de carga sin interfaz"
        )
    if args.scenario not in SCENARIOS:
        raise ValueError(f"escenario desconocido «{args.scenario}»; válidos: {', '.join(SCENARIOS)}")
    if args.speed is not None and not 1 <= args.speed <= 60:
        raise ValueError("--speed debe estar entre 1 y 60")
    if args.continuous and (args.speed not in (None, 1) or args.backfill is not None):
        raise ValueError("--continuous corre en tiempo real: no admite --speed distinto de 1 ni --backfill")
    if args.minutes < 1 or (args.backfill is not None and args.backfill < 1):
        raise ValueError("--minutes y --backfill deben ser positivos")
    if args.sink == "local-queue" and not args.queue_url:
        raise ValueError("--sink local-queue necesita --queue-url")
    ids = [item.strip() for item in args.node_ids.split(",")] if args.node_ids else None
    if ids is not None and (len(ids) != args.nodes or "" in ids or len(set(ids)) != len(ids)):
        raise ValueError("--node-ids debe traer un identificador distinto por cada nodo")
    zones = [item.strip() for item in args.zone_ids.split(",")] if args.zone_ids else None
    if zones is not None:
        try:
            if len(zones) != args.nodes:
                raise ValueError
            zones = [str(uuid.UUID(z)) for z in zones]
        except ValueError:
            raise ValueError("--zone-ids debe traer un UUID de zona por cada nodo") from None
    faults = [parse_fault(text) for text in args.fault]
    if any(f.node is not None and f.node > args.nodes for f in faults):
        raise ValueError("una falla apunta a un nodo fuera de la flota")
    return FleetSettings(
        nodes=args.nodes,
        minutes=args.minutes,
        seed=args.seed,
        out=args.out,
        scenario=args.scenario,
        faults=faults,
        speed=1.0 if args.continuous else args.speed,
        continuous=args.continuous,
        sink=args.sink,
        queue_url=args.queue_url,
        node_ids=ids,
        zone_ids=zones,
        backfill_days=args.backfill,
    )


def main(argv: list[str] | None = None) -> int:
    args = _parser().parse_args(argv)
    try:
        settings = _settings(args)
    except ValueError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 2
    if args.ui:
        try:
            from .ui import run_ui
        except ImportError:
            print("error: la interfaz web del emulador aún no está disponible", file=sys.stderr)
            return 2
        return run_ui(settings, port=args.port, bind=args.bind)
    try:
        asyncio.run(run_fleet(settings))
    except KeyboardInterrupt:  # el modo continuo termina con Ctrl+C
        print("emulación detenida")
    destination = settings.out if settings.sink == "file" else "la cola local"
    print(f"{settings.nodes} nodos emulados; salida en {destination}")
    return 0
