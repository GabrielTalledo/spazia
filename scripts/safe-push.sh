#!/bin/sh
# Único camino para subir una rama: corre los nueve pasos de tools/verify/safe_push.py y se detiene en el primer
# fallo. Uso: scripts/safe-push.sh [--remote NOMBRE] [--check-only]
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
for candidate in python python3; do
  if command -v "$candidate" >/dev/null 2>&1 &&
     "$candidate" -c 'import sys; sys.exit(0 if sys.version_info >= (3, 9) else 1)' >/dev/null 2>&1; then
    exec "$candidate" -X utf8 "$root/tools/verify/safe_push.py" "$@"
  fi
done
echo "safe-push: se necesita Python 3.9 o superior en el PATH." >&2
exit 1
