"""Mémoire des jeux déjà notifiés (seen.json), compatible avec celle de la version 1.

Format : { identifiant ou « title:<titre normalisé>|<boutique> » : date ISO du jour où il a été vu }.
"""
import json
from datetime import date, timedelta
from pathlib import Path

from . import config

TITLE_PREFIX = "title:"


class Memory:
    def __init__(self, path: Path, today: date):
        self.path = path
        self.today = today
        self.entries = self._load()

    def _load(self) -> dict:
        try:
            return json.loads(self.path.read_text())
        except (FileNotFoundError, json.JSONDecodeError):
            return {}

    def is_new(self, game) -> bool:
        """Jamais notifié : aucun de ses identifiants, ni son titre dans la même boutique récemment."""
        if any(i in self.entries for i in game.ids):
            return False
        recent = (self.today - timedelta(days=config.SAME_TITLE_DAYS)).isoformat()
        return self.entries.get(TITLE_PREFIX + game.key, "") < recent

    def mark_notified(self, games):
        stamp = self.today.isoformat()
        for game in games:
            for i in game.ids:
                self.entries[i] = stamp
            self.entries[TITLE_PREFIX + game.key] = stamp

    def mark_seen(self, games):
        """Offres en cours non notifiées (filtrées, déjà vues) : retenues sans changer leur date."""
        for game in games:
            for i in game.ids:
                self.entries.setdefault(i, self.today.isoformat())

    def save(self):
        limit = (self.today - timedelta(days=config.FORGET_AFTER_DAYS)).isoformat()
        kept = {k: v for k, v in self.entries.items() if v >= limit}
        self.path.write_text(json.dumps(kept, indent=1, sort_keys=True) + "\n")
