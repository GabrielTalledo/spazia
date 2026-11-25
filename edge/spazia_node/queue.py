"""Cola local del nodo (D-06, INV-01): SQLite en WAL, un único escritor; se envía solo tras el PUBACK.

Tabla `outbox(id, topic, payload, created_at, acked, attempts)`; se purga lo confirmado y lo de más de 7 días,
y lo purgado sin confirmar se cuenta (en `meta`, sobrevive al reinicio) para el latido y el evento `queue_high`.
"""

from __future__ import annotations

import json
import sqlite3
from datetime import datetime, timedelta

RETENTION = timedelta(days=7)


class OutboxQueue:
    def __init__(self, path: str) -> None:
        self._db = sqlite3.connect(path, isolation_level=None)
        self._db.execute("PRAGMA journal_mode=WAL")
        self._db.execute("PRAGMA synchronous=NORMAL")
        self._db.execute(
            "CREATE TABLE IF NOT EXISTS outbox ("
            "id INTEGER PRIMARY KEY AUTOINCREMENT, topic TEXT NOT NULL, payload TEXT NOT NULL, "
            "created_at TEXT NOT NULL, acked INTEGER NOT NULL DEFAULT 0, attempts INTEGER NOT NULL DEFAULT 0)"
        )
        columns = {row[1] for row in self._db.execute("PRAGMA table_info(outbox)")}
        if "attempts" not in columns:
            self._db.execute("ALTER TABLE outbox ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0")
        self._db.execute("CREATE INDEX IF NOT EXISTS ix_outbox_pending ON outbox(id) WHERE acked = 0")
        self._db.execute("CREATE TABLE IF NOT EXISTS closed_minute (ts TEXT PRIMARY KEY, values_json TEXT NOT NULL)")
        self._db.execute("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value INTEGER NOT NULL)")

    def enqueue(self, topic: str, payload: dict, now: datetime) -> int:
        return self._db.execute(
            "INSERT INTO outbox(topic, payload, created_at) VALUES (?, ?, ?)",
            (topic, json.dumps(payload, ensure_ascii=False), now.isoformat()),
        ).lastrowid

    def pending(self, limit: int = 100) -> list[tuple[int, str, dict]]:
        """Mensajes sin acuse, del más antiguo al más reciente."""
        return [(row[0], row[1], row[2]) for row in self.pending_rows(limit)]

    def pending_rows(self, limit: int = 100) -> list[tuple[int, str, dict, datetime, int]]:
        """Como `pending`, con la hora de encolado y los intentos fallidos (para marcar el reenvío como backfill)."""
        rows = self._db.execute(
            "SELECT id, topic, payload, created_at, attempts FROM outbox WHERE acked = 0 ORDER BY id LIMIT ?",
            (limit,),
        ).fetchall()
        return [(r[0], r[1], json.loads(r[2]), datetime.fromisoformat(r[3]), r[4]) for r in rows]

    def ack(self, message_id: int) -> None:
        self._db.execute("UPDATE outbox SET acked = 1 WHERE id = ?", (message_id,))

    def mark_failed(self, message_id: int) -> None:
        self._db.execute("UPDATE outbox SET attempts = attempts + 1 WHERE id = ?", (message_id,))

    def depth(self) -> int:
        return int(self._db.execute("SELECT COUNT(*) FROM outbox WHERE acked = 0").fetchone()[0])

    def purged_unacked_total(self) -> int:
        """Mensajes descartados sin confirmar por superar los 7 días, acumulados entre reinicios."""
        row = self._db.execute("SELECT value FROM meta WHERE key = 'purged_unacked'").fetchone()
        return int(row[0]) if row else 0

    def purge(self, now: datetime) -> int:
        """Borra lo confirmado y lo de más de 7 días (incluso sin acuse, para acotar el disco); cuenta lo segundo."""
        limit = (now - RETENTION).isoformat()
        stale = int(
            self._db.execute("SELECT COUNT(*) FROM outbox WHERE acked = 0 AND created_at < ?", (limit,)).fetchone()[0]
        )
        cursor = self._db.execute("DELETE FROM outbox WHERE acked = 1 OR created_at < ?", (limit,))
        if stale:
            self._db.execute(
                "INSERT INTO meta(key, value) VALUES ('purged_unacked', ?) "
                "ON CONFLICT(key) DO UPDATE SET value = value + excluded.value",
                (stale,),
            )
        return cursor.rowcount

    def save_minute(self, ts: str, values: dict) -> None:
        """Guarda un minuto cerrado que aún espera su grupo de publicación (sobrevive al reinicio)."""
        self._db.execute(
            "INSERT OR REPLACE INTO closed_minute(ts, values_json) VALUES (?, ?)", (ts, json.dumps(values))
        )

    def saved_minutes(self, limit: int = 1440) -> list[dict]:
        rows = self._db.execute("SELECT ts, values_json FROM closed_minute ORDER BY ts LIMIT ?", (limit,)).fetchall()
        return [{"ts": r[0], "values": json.loads(r[1])} for r in rows]

    def drop_minutes(self, stamps: list[str]) -> None:
        self._db.executemany("DELETE FROM closed_minute WHERE ts = ?", [(s,) for s in stamps])

    def close(self) -> None:
        self._db.close()
