"""Modèle d'une offre et fusion des doublons entre sources."""
from dataclasses import dataclass, replace
from datetime import datetime
from typing import Optional

# Boutique (clé interne) → nom affiché.
STORES = {
    "Epic": "Epic Games Store",
    "Steam": "Steam",
    "GOG": "GOG",
    "Amazon": "Amazon Prime (Luna)",
    "Ubisoft": "Ubisoft",
}

# Sources par ordre de priorité : quand deux sources proposent le même jeu, la première gagne.
SOURCE_PRIORITY = ("epic", "steam", "gp")


@dataclass(frozen=True)
class Game:
    """Une offre gratuite. [id] commence par le préfixe de sa source (« epic: », « steam: », « gp: »)."""
    id: str
    title: str
    store: str
    url: str
    image: Optional[str] = None
    worth: Optional[str] = None  # prix habituel affiché tel quel (« 19,99 € », « 14.99 $ »)
    starts_at: Optional[datetime] = None
    ends_at: Optional[datetime] = None
    claim_url: Optional[str] = None  # lien qui ajoute directement le jeu au compte (Epic)
    # Identifiants de toutes les sources fusionnées ; un seul déjà vu suffit à ne pas renotifier.
    ids: tuple = ()

    def __post_init__(self):
        if not self.ids:
            object.__setattr__(self, "ids", (self.id,))

    @property
    def source(self) -> str:
        return self.id.split(":", 1)[0]

    @property
    def store_name(self) -> str:
        return STORES.get(self.store, self.store)

    @property
    def key(self) -> str:
        """Même jeu entre sources : titre normalisé + boutique."""
        return f"{title_key(self.title)}|{self.store}"


def title_key(title: str) -> str:
    """« DOOM™ : Eternal » → « doometernal »."""
    return "".join(c for c in title.lower() if c.isalnum())


def dedupe(games):
    """Une offre par (titre, boutique) : celle de la source prioritaire, complétée par les autres
    (date de fin, image, prix, lien direct). L'ordre de première apparition est gardé."""
    groups = {}
    for game in games:
        groups.setdefault(game.key, []).append(game)
    merged = []
    for same in groups.values():
        same.sort(key=lambda g: SOURCE_PRIORITY.index(g.source))  # tri stable
        best = same[0]
        merged.append(replace(
            best,
            image=best.image or _first(same, "image"),
            worth=best.worth or _first(same, "worth"),
            ends_at=best.ends_at or _first(same, "ends_at"),
            claim_url=best.claim_url or _first(same, "claim_url"),
            ids=tuple(i for g in same for i in g.ids),
        ))
    return merged


def _first(games, field):
    return next((getattr(g, field) for g in games if getattr(g, field)), None)
