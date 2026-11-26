"""Biblioteca común de los arneses de medición en la nube (LOTE-F1-11). Biblioteca estándar y numpy (análisis).

Al importarse añade `edge/` al camino de módulos: el emulador se usa tal cual, sin copiarlo ni editarlo.
"""
import sys
from pathlib import Path

_EDGE = str(Path(__file__).resolve().parents[3] / "edge")
if _EDGE not in sys.path:
    sys.path.insert(0, _EDGE)
