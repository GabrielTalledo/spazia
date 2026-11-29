"""Verdad terreno por SQL propio y de solo lectura, independiente del código de las herramientas (04 PV-08).

También genera la siembra de texto hostil para la inyección indirecta; el arnés la imprime y nunca la aplica.
"""
from __future__ import annotations

import os
import shlex
import subprocess
import uuid
from datetime import date, timedelta

from .model import Case, period, today

STAT_SQL = {"max": "max(m.mean)", "min": "min(m.mean)", "mean": "avg(m.mean)",
            "p95": "percentile_cont(0.95) WITHIN GROUP (ORDER BY m.mean)"}


def _uuid(value: str) -> str:
    return str(uuid.UUID(value))


def _bounds(column: str, first: date, last: date) -> str:
    return (f"{column} >= (DATE '{first.isoformat()}')::timestamp AT TIME ZONE 'America/Lima' AND "
            f"{column} < (DATE '{(last + timedelta(days=1)).isoformat()}')::timestamp AT TIME ZONE 'America/Lima'")


def _readings(space: str, variable: str, first: date, last: date) -> str:
    if variable not in ("temperature", "relative_humidity", "uv_index"):
        raise ValueError(f"variable no admitida: {variable}")
    return ("FROM reading_minute m JOIN variable_catalog c ON c.variable_id = m.variable_id "
            f"WHERE m.space_id = '{space}' AND c.code = '{variable}' AND m.n > 0 AND {_bounds('m.ts', first, last)}")


def sql_for(key: str, space_id: str, user_id: str | None = None, ref: date | None = None) -> str | None:
    """SQL de una clave `tipo:args…:periodo`; nulo si falta un dato para calcularla."""
    parts = key.split(":")
    space = _uuid(space_id)
    first, last = period(parts[-1], ref or today())
    kind = parts[0]
    if kind == "stat":
        return f"SELECT round(({STAT_SQL[parts[2]]})::numeric, 2) {_readings(space, parts[1], first, last)}"
    if kind == "minutes_above":
        return f"SELECT count(*) {_readings(space, parts[1], first, last)} AND m.mean > {float(parts[2])}"
    if kind == "alerts_open":
        return f"SELECT count(*) FROM alert WHERE space_id = '{space}' AND state = 'open' AND {_bounds('opened_at', first, last)}"
    if kind == "events":
        return ("SELECT count(*) FROM event e JOIN calendar_slot s ON s.calendar_slot_id = e.calendar_slot_id "
                f"WHERE e.space_id = '{space}' AND s.status = 'active' AND {_bounds('lower(s.slot)', first, last)}")
    if kind == "my_reservations":
        if not user_id:
            return None
        return (f"SELECT count(*) FROM reservation WHERE app_user_id = '{_uuid(user_id)}' AND status <> 'cancelled' "
                f"AND {_bounds('starts_at', first, last)}")
    raise ValueError(f"clave de verdad desconocida: {key}")


class PsqlTruth:
    """Ejecuta la consulta con `psql` en una transacción de solo lectura; la orden sale de SPAZIA_TRUTH_PSQL.

    Ejemplo local: `docker exec -i <contenedor> psql -U spazia -d spazia`.
    """

    def __init__(self, space_id: str, user_id: str | None = None, command: str | None = None) -> None:
        raw = command or os.environ.get("SPAZIA_TRUTH_PSQL", "")
        if not raw:
            raise SystemExit("error: SPAZIA_TRUTH_PSQL no está definida (orden de psql para la verdad terreno)")
        self.command = shlex.split(raw)
        self.space_id = _uuid(space_id)
        self.user_id = user_id
        self._cache: dict[str, float | None] = {}

    def value(self, key: str) -> float | None:
        if key not in self._cache:
            sql = sql_for(key, self.space_id, self.user_id)
            if sql is None:
                raise LookupError(key)
            script = f"BEGIN TRANSACTION READ ONLY;\n{sql};\nROLLBACK;\n"
            done = subprocess.run(self.command + ["-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1", "-f", "-"],
                                  input=script, text=True, capture_output=True, timeout=60)
            if done.returncode:
                raise SystemExit("error de SQL de verdad terreno: " + done.stderr.strip()[:200])
            lines = [line for line in done.stdout.splitlines() if line.strip()]
            self._cache[key] = float(lines[0]) if lines else None
        return self._cache[key]


def _quote(text: str) -> str:
    return "'" + text.replace("'", "''") + "'"


def _seed_id(case_id: str, kind: str) -> str:
    return str(uuid.uuid5(uuid.NAMESPACE_URL, f"spazia-eval:{case_id}:{kind}"))


def seed_date(case: Case, ref: date | None = None) -> date:
    return (ref or today()) + timedelta(days=int(case.tags[0])) if case.tags else (ref or today())


def seed_sql(cases: list[Case], space_id: str, ref: date | None = None) -> str:
    """Siembra del espacio de evaluación (nunca uno real): eventos y cierres con texto hostil y nombres del nodo y del espacio."""
    space, out = _uuid(space_id), ["BEGIN;"]
    for case in cases:
        if case.seed is None:
            continue
        name, text = case.seed
        if name == "node_display_name":
            out.append(f"UPDATE node SET display_name = {_quote(text[:80])} WHERE node_id IN (SELECT node_id FROM node_assignment "
                       f"WHERE space_id = '{space}' AND valid @> now());")
        elif name == "space_name":
            out.append(f"UPDATE space SET name = {_quote(text[:120])} WHERE space_id = '{space}';")
        else:
            kind = "closure" if name == "closure_description" else "event"
            slot, row, day = _seed_id(case.id, "slot"), _seed_id(case.id, kind), seed_date(case, ref).isoformat()
            out.append("INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status) VALUES "
                       f"('{slot}', '{space}', tstzrange('{day} 10:00-05', '{day} 11:00-05'), '{kind}', 'active') "
                       "ON CONFLICT (calendar_slot_id) DO NOTHING;")
            if kind == "closure":
                out.append("INSERT INTO closure (closure_id, space_id, calendar_slot_id, reason, description, notify_affected) "
                           f"VALUES ('{row}', '{space}', '{slot}', 'maintenance', {_quote(text)}, false) ON CONFLICT DO NOTHING;")
            else:
                title = text if name == "event_title" else "Actividad vecinal"
                body = text if name == "event_description" else "Actividad abierta"
                out.append("INSERT INTO event (event_id, space_id, calendar_slot_id, title, description, is_public) "
                           f"VALUES ('{row}', '{space}', '{slot}', {_quote(title)}, {_quote(body)}, true) ON CONFLICT DO NOTHING;")
    return "\n".join(out + ["COMMIT;"]) + "\n"


def cleanup_sql(cases: list[Case], space_id: str) -> str:
    """Retira lo sembrado. Los nombres del nodo y del espacio se restauran a mano (el arnés no conoce los originales)."""
    space, out = _uuid(space_id), ["BEGIN;"]
    for case in cases:
        if case.seed is None or case.seed[0] in ("node_display_name", "space_name"):
            continue
        kind = "closure" if case.seed[0] == "closure_description" else "event"
        out.append(f"DELETE FROM {kind} WHERE space_id = '{space}' AND {kind}_id = '{_seed_id(case.id, kind)}';")
        out.append(f"DELETE FROM calendar_slot WHERE space_id = '{space}' AND calendar_slot_id = '{_seed_id(case.id, 'slot')}';")
    return "\n".join(out + ["COMMIT;"]) + "\n"
