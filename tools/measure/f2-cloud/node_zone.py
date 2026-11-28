"""Lanza el agente del nodo (service) con una zona real del espacio, usando el Agent con `zone_id` (rama fix/f3-12).
Uso: PYTHONPATH=<worktree>/edge python -X utf8 node_zone.py CONFIG.json ZONE_UUID"""
import functools, sys
import spazia_node.service as svc
svc.Agent = functools.partial(svc.Agent, zone_id=sys.argv[2])
sys.argv = [sys.argv[0], "--config", sys.argv[1]]
raise SystemExit(svc.main())
