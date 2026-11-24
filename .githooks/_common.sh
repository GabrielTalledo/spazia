#!/bin/sh
# Funciones comunes de los hooks de Git del producto. Se carga con «.» desde cada hook; no es un hook.
# Los hooks leen las listas de .dev/policy/ y fallan cerrados si esa carpeta falta (DM-13).

find_python() {
  for candidate in python python3; do
    if command -v "$candidate" >/dev/null 2>&1 &&
       "$candidate" -c 'import sys; sys.exit(0 if sys.version_info >= (3, 9) else 1)' >/dev/null 2>&1; then
      echo "$candidate"
      return 0
    fi
  done
  return 1
}

init_hook() {
  ROOT=$(git rev-parse --show-toplevel 2>/dev/null) || {
    echo "hook: no se encontró la raíz del repositorio." >&2
    exit 1
  }
  cd "$ROOT" || exit 1
  if [ ! -d "$ROOT/.dev/policy" ]; then
    echo "hook: falta .dev/policy; no se puede verificar y se rechaza por seguridad (falla cerrado)." >&2
    exit 1
  fi
  PY=$(find_python) || {
    echo "hook: se necesita Python 3.9 o superior en el PATH." >&2
    exit 1
  }
}

run_py() {
  "$PY" -X utf8 "$@"
}
