"""GamerPower : site gratuit qui recense les offres (GOG, Amazon Prime, Ubisoft, Steam en renfort).

Les offres Epic sont écartées : l'API officielle d'Epic les donne déjà, avec plus de détails.
"""
import re

from .. import config
from ..game import Game
from ..net import get_json
from .dates import parse_date

URL = "https://www.gamerpower.com/api/giveaways?type=game&platform=pc"

# Boutiques en mots entiers : une simple sous-chaîne prenait « Primeval », « Lunar » ou « Steampunk »
# pour Amazon ou Steam. « prime » seul est trop courant (« Prime Video ») : il ne compte que dans les
# plateformes ou le titre ; ailleurs il faut « Prime Gaming ».
AMAZON = re.compile(r"\b(amazon|luna|prime gaming)\b")
PRIME = re.compile(r"\bprime\b")
OTHER_STORES = [(re.compile(rf"\b{word}\b"), store)
                for word, store in (("gog", "GOG"), ("steam", "Steam"), ("ubisoft", "Ubisoft"), ("epic", "Epic"))]

# « … Key Giveaway », « … (Steam) » : retirés du titre affiché.
TITLE_SUFFIX = re.compile(r"(?:^|\s+)(?:keys?\s+)?giveaway$", re.I)
STORE_IN_TITLE = re.compile(
    r"\s*\((steam|gog|epic games|epic games store|itch\.io|indiegala|mobile|ubisoft|amazon"
    r"|prime gaming|stove|drm-free)\)$", re.I)
DOLLARS = re.compile(r"^\$(\d+(?:\.\d{1,2})?)$")


def fetch():
    return parse(get_json(URL))


def parse(data):
    games = []
    for offer in data:
        if offer.get("status", "Active") != "Active" or offer.get("id") is None:
            continue
        store = store_of(offer.get("platforms"), offer.get("title"), offer.get("description"))
        url = offer.get("open_giveaway_url") or offer.get("gamerpower_url")
        if store not in config.GAMERPOWER_STORES or not url:
            continue
        games.append(Game(
            id=f"gp:{offer['id']}",
            title=clean_title(offer.get("title")),
            store=store,
            url=url,
            image=offer.get("image") or offer.get("thumbnail"),
            worth=parse_worth(offer.get("worth")),
            ends_at=parse_date(offer.get("end_date")),
        ))
    return games


def store_of(platforms, title, description):
    """Boutique de l'offre, ou None si elle est écartée (Epic) ou non reconnue.
    Amazon d'abord (même listé sur l'Epic Games Store), puis les plateformes priment sur le texte."""
    platforms = (platforms or "").lower()
    with_title = f"{platforms} {(title or '').lower()}"
    text = f"{with_title} {(description or '').lower()}"
    if AMAZON.search(text) or PRIME.search(with_title):
        return "Amazon"
    if "epic games store" in platforms:
        return None
    for haystack in (platforms, with_title, text):
        for regex, store in OTHER_STORES:
            if regex.search(haystack):
                return None if store == "Epic" else store
    return None


def clean_title(title):
    text = STORE_IN_TITLE.sub("", TITLE_SUFFIX.sub("", (title or "").strip())).strip()
    return text or "Jeu gratuit"


def parse_worth(worth):
    """« $19.99 » → « 19.99 $ » ; « N/A » ou vide → None ; autre format gardé tel quel."""
    text = (worth or "").strip()
    if not text or text.upper() == "N/A":
        return None
    match = DOLLARS.match(text)
    return f"{match.group(1)} $" if match else text
