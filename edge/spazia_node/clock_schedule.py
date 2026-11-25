"""Rejilla de tiempo del agente (OC-01, X-05): minutos alineados al reloj y horario activo (`schedule.active`).

Todo se calcula a partir de `clock.now()` tras cada despertar, así que la deriva de una espera no se acumula.
"""

from __future__ import annotations

from datetime import UTC, datetime, timedelta, timezone, tzinfo
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

# Respaldo cuando el sistema no trae la base de zonas horarias (p. ej. el emulador en Windows).
_FIXED_OFFSETS_H = {"America/Lima": -5}


def resolve_tz(name: str) -> tzinfo:
    try:
        return ZoneInfo(name)
    except (ZoneInfoNotFoundError, ValueError):
        return timezone(timedelta(hours=_FIXED_OFFSETS_H.get(name, 0)))


def known_tz(name: str) -> bool:
    """La zona existe en la base IANA del sistema o entre los desfases fijos conocidos (sin base IANA)."""
    try:
        ZoneInfo(name)
    except (ZoneInfoNotFoundError, ValueError):
        return name in _FIXED_OFFSETS_H
    return True


def floor_minute(moment: datetime) -> datetime:
    return moment.astimezone(UTC).replace(second=0, microsecond=0)


def seconds_to_next_multiple(moment: datetime, step_s: float) -> float:
    """Segundos hasta el siguiente múltiplo de `step_s` del reloj (estrictamente posterior a `moment`)."""
    epoch = moment.timestamp()
    remainder = epoch % step_s
    return step_s - remainder if remainder > 1e-6 else step_s


def on_grid(moment: datetime, period_s: int) -> bool:
    """True si `moment` cae en la rejilla de `period_s` segundos (con tolerancia de un milisegundo)."""
    remainder = moment.timestamp() % period_s
    return remainder < 1e-3 or period_s - remainder < 1e-3


class ActiveSchedule:
    """Horario `HH:MM-HH:MM` en la zona del nodo; admite el cruce de medianoche y el fin `24:00`."""

    def __init__(self, active: str = "07:00-22:00", tz: str = "America/Lima") -> None:
        start, end = active.split("-")
        self._start = self._minutes(start)
        self._end = self._minutes(end)
        self._tz = resolve_tz(tz)

    @staticmethod
    def _minutes(text: str) -> int:
        hours, minutes = text.split(":")
        return int(hours) * 60 + int(minutes)

    def is_active(self, moment: datetime) -> bool:
        local = moment.astimezone(self._tz)
        now = local.hour * 60 + local.minute
        if self._start <= self._end:
            return self._start <= now < self._end
        return now >= self._start or now < self._end
