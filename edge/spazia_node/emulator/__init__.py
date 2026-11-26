"""Emulador de nodos (D-06, SD-05, SPEC-006 R35): el mismo agente con controladores simulados, en flotas de 1 a 50."""

from .cli import main
from .fleet import FleetSettings, run_fleet

__all__ = ["FleetSettings", "main", "run_fleet"]
