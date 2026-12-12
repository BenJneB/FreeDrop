"""Interroge toutes les sources ; une source en panne n'empêche jamais les autres de répondre."""
import sys
from dataclasses import dataclass, field

from ..game import dedupe
from . import epic, gamerpower, steam

# Par ordre de priorité (voir game.SOURCE_PRIORITY).
SOURCES = {"Epic": epic, "Steam": steam, "GamerPower": gamerpower}


@dataclass
class FetchResult:
    games: list = field(default_factory=list)      # offres en cours, sans doublon
    upcoming: list = field(default_factory=list)   # jeux Epic à venir
    failed: list = field(default_factory=list)     # noms des sources en panne

    @property
    def all_failed(self) -> bool:
        return len(self.failed) == len(SOURCES)


def fetch_all() -> FetchResult:
    result, games = FetchResult(), []
    for name, source in SOURCES.items():
        try:
            found = source.fetch()
        except Exception as error:  # réseau, HTTP, format changé…
            result.failed.append(name)
            print(f"[!] {name} : {error!r}", file=sys.stderr)
            continue
        if source is epic:
            found, result.upcoming = found
        games += found
    result.games = dedupe(games)
    return result
