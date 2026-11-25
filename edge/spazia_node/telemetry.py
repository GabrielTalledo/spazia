"""Telemetría del latido (D-06 L818, 02 §8.3): CPU, memoria, disco, temperatura del SoC y enlace del propio nodo.

`SystemHealth` lee `/proc` y `/sys` (Linux); `StaticHealth` es el controlador simulado. `rss_mb` mide la memoria
residente del proceso para comprobar RNF-15 (150 MB).
"""

from __future__ import annotations

import shutil
import sys
from abc import ABC, abstractmethod
from pathlib import Path


class HealthProbe(ABC):
    @abstractmethod
    def sample(self) -> dict:
        """cpu_pct, mem_pct, disk_pct, soc_temp_c, throttled, link_type y rssi_dbm."""


class StaticHealth(HealthProbe):
    """Valores fijos y plausibles para nodos emulados."""

    def sample(self) -> dict:
        return {
            "cpu_pct": 20.0,
            "mem_pct": 35.0,
            "disk_pct": 12.0,
            "soc_temp_c": 48.0,
            "throttled": False,
            "link_type": "wifi",
            "rssi_dbm": -60,
        }


def _read(path: str) -> str | None:
    try:
        return Path(path).read_text(encoding="utf-8")
    except OSError:
        return None


class SystemHealth(HealthProbe):
    """Lectura de `/proc` y `/sys`; lo que el sistema no ofrece sale como 0.0 o nulo (el esquema exige número)."""

    def __init__(self, data_dir: str = "/") -> None:
        self._data_dir = data_dir
        self._last_cpu: tuple[int, int] | None = None

    def _cpu_pct(self) -> float:
        text = _read("/proc/stat")
        if not text:
            return 0.0
        fields = [int(x) for x in text.splitlines()[0].split()[1:]]
        total, idle = sum(fields), fields[3] + (fields[4] if len(fields) > 4 else 0)
        previous, self._last_cpu = self._last_cpu, (total, idle)
        if previous is None or total == previous[0]:
            return 0.0
        return round(100.0 * (1 - (idle - previous[1]) / (total - previous[0])), 1)

    def _mem_pct(self) -> float:
        text = _read("/proc/meminfo")
        if not text:
            return 0.0
        info = {line.split(":")[0]: int(line.split()[1]) for line in text.splitlines() if ":" in line}
        total, available = info.get("MemTotal", 0), info.get("MemAvailable", 0)
        return round(100.0 * (1 - available / total), 1) if total else 0.0

    def _temp_c(self) -> float:
        raw = _read("/sys/class/thermal/thermal_zone0/temp")
        return round(int(raw) / 1000, 1) if raw and raw.strip().lstrip("-").isdigit() else 0.0

    def _wifi_rssi(self) -> int | None:
        text = _read("/proc/net/wireless")
        lines = text.splitlines()[2:] if text else []
        try:
            return int(float(lines[0].split()[3])) if lines else None
        except (ValueError, IndexError):
            return None

    def sample(self) -> dict:
        usage = shutil.disk_usage(self._data_dir)
        rssi = self._wifi_rssi()
        return {
            "cpu_pct": min(max(self._cpu_pct(), 0.0), 100.0),
            "mem_pct": self._mem_pct(),
            "disk_pct": round(100.0 * usage.used / usage.total, 1),
            "soc_temp_c": self._temp_c(),
            "throttled": False,
            "link_type": "wifi" if rssi is not None else "ethernet",
            "rssi_dbm": rssi,
        }


def rss_mb() -> float:
    """Memoria residente del proceso en MB (Linux por /proc; Windows por la API del sistema)."""
    if sys.platform.startswith("linux"):
        text = _read("/proc/self/statm")
        return int(text.split()[1]) * 4096 / 1e6 if text else 0.0
    if sys.platform == "win32":
        import ctypes
        from ctypes import wintypes

        class Counters(ctypes.Structure):
            _fields_ = [  # noqa: RUF012
                ("cb", wintypes.DWORD),
                ("PageFaultCount", wintypes.DWORD),
                ("PeakWorkingSetSize", ctypes.c_size_t),
                ("WorkingSetSize", ctypes.c_size_t),
                ("QuotaPeakPagedPoolUsage", ctypes.c_size_t),
                ("QuotaPagedPoolUsage", ctypes.c_size_t),
                ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t),
                ("QuotaNonPagedPoolUsage", ctypes.c_size_t),
                ("PagefileUsage", ctypes.c_size_t),
                ("PeakPagefileUsage", ctypes.c_size_t),
            ]

        counters = Counters()
        counters.cb = ctypes.sizeof(Counters)
        kernel32, psapi = ctypes.windll.kernel32, ctypes.windll.psapi
        kernel32.GetCurrentProcess.restype = wintypes.HANDLE  # sin esto el pseudo-handle se trunca en 64 bits
        psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.POINTER(Counters), wintypes.DWORD]
        psapi.GetProcessMemoryInfo(kernel32.GetCurrentProcess(), ctypes.byref(counters), counters.cb)
        return counters.WorkingSetSize / 1e6
    return 0.0
