"""Alarma local y avisos en la pantalla del nodo (02 §8.3, FE-100, FE-117, DLT-016).

Prioridad de la pantalla: alarma local, luego aviso vigente y por último la página normal.
"""

from __future__ import annotations

from datetime import datetime, timedelta


class LocalAlertsMixin:
    """Estado de alarma y avisos; los atributos los fija el constructor de `Agent`."""

    def _raise_alarm(self, crossing: dict) -> None:
        """Alarma local por regla, también sin enlace (02 §8.3): página de alertas y zumbador según la configuración."""
        if self.config.local_display:
            self._alarm_lines = ["ALERTA", f"{crossing['variable']} {crossing['value']:g}"]
            self._refresh_display()
        if self.config.local_sound:
            self.ctl.buzzer.beep(3)

    def _refresh_display(self) -> None:
        """Prioridad de la pantalla: alarma local, luego aviso vigente y por último la página normal."""
        self.ctl.display.show(self._alarm_lines or (self._notice[0] if self._notice else self._normal_lines))

    def show_notice(self, lines: list[str], ttl_s: int) -> None:
        """Muestra un aviso del operador durante `ttl_s` segundos; después vuelve solo a la página normal (DLT-016)."""
        self._notice = (lines, self.ctl.clock.now() + timedelta(seconds=ttl_s))
        self._refresh_display()

    def clear_notice(self) -> None:
        """Orden `clear_display`: retira el aviso y la alarma mostrada; la regla vuelve a sonar solo si se rearma."""
        self._notice = self._alarm_lines = None
        self._refresh_display()

    def _expire_notice(self, now: datetime) -> None:
        if self._notice is not None and now >= self._notice[1]:
            self._notice = None
            self._refresh_display()
