"""Cola local del nodo (D-06): SQLite en WAL, un único escritor; un mensaje se da por enviado solo tras el acuse.

Tabla `outbox(id, topic, payload, created_at, acked)`; se purga lo confirmado y lo de más de 7 días.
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
            "created_at TEXT NOT NULL, acked INTEGER NOT NULL DEFAULT 0)"
        )
        self._db.execute("CREATE INDEX IF NOT EXISTS ix_outbox_pending ON outbox(id) WHERE acked = 0")

    def enqueue(self, topic: str, payload: dict, now: datetime) -> None:
        self._db.execute(
            "INSERT INTO outbox(topic, payload, created_at) VALUES (?, ?, ?)",
            (topic, json.dumps(payload, ensure_ascii=False), now.isoformat()),
        )

    def pending(self, limit: int = 100) -> list[tuple[int, str, dict]]:
        """Mensajes sin acuse, del más antiguo al más reciente."""
        rows = self._db.execute(
            "SELECT id, topic, payload FROM outbox WHERE acked = 0 ORDER BY id LIMIT ?", (limit,)
        ).fetchall()
        return [(row[0], row[1], json.loads(row[2])) for row in rows]

    def ack(self, message_id: int) -> None:
        self._db.execute("UPDATE outbox SET acked = 1 WHERE id = ?", (message_id,))

    def depth(self) -> int:
        return int(self._db.execute("SELECT COUNT(*) FROM outbox WHERE acked = 0").fetchone()[0])

    def purge(self, now: datetime) -> int:
        """Borra lo confirmado y lo de más de 7 días (incluso sin acuse, para acotar el disco)."""
        limit = (now - RETENTION).isoformat()
        cursor = self._db.execute("DELETE FROM outbox WHERE acked = 1 OR created_at < ?", (limit,))
        return cursor.rowcount

    def close(self) -> None:
        self._db.close()
