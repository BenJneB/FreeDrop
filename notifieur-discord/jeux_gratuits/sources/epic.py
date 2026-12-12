"""Epic Games Store : API officielle `freeGamesPromotions`. Seules les promotions à 100 % sont gardées."""
from datetime import datetime, timezone

from ..game import Game
from ..net import get_json
from .dates import parse_date

URL = ("https://store-site-backend-static-ipv4.ak.epicgames.com/"
       "freeGamesPromotions?locale=fr&country=FR&allowCountries=FR")
IMAGE_TYPES = ("OfferImageWide", "DieselStoreFrontWide", "Thumbnail")


def fetch(now=None):
    """Renvoie (jeux en cours, jeux à venir)."""
    return parse(get_json(URL), now or datetime.now(timezone.utc))


def parse(data, now):
    current, upcoming = [], []
    for element in data["data"]["Catalog"]["searchStore"]["elements"]:
        promotions = element.get("promotions") or {}
        for offer in _free_offers(promotions.get("promotionalOffers")):
            start, end = parse_date(offer.get("startDate")), parse_date(offer.get("endDate"))
            if (start and start > now) or (end and end < now):
                continue
            _append(current, element, offer, start, end)
        for offer in _free_offers(promotions.get("upcomingPromotionalOffers")):
            start = parse_date(offer.get("startDate"))
            if start and start > now:
                _append(upcoming, element, offer, start, parse_date(offer.get("endDate")))
    return current, upcoming


def _free_offers(blocks):
    for block in blocks or []:
        for offer in block.get("promotionalOffers") or []:
            if (offer.get("discountSetting") or {}).get("discountPercentage") == 0:
                yield offer


def _append(games, element, offer, start, end):
    epic_id = (element.get("id") or "").strip()
    if not epic_id:
        return  # sans id, deux jeux auraient le même identifiant et le second serait perdu
    stamp = offer.get("startDate") or offer.get("endDate") or "sans-date"
    games.append(Game(
        id=f"epic:{epic_id}:{stamp}",
        title=(element.get("title") or "").strip() or "Jeu Epic",
        store="Epic",
        url=_store_url(element),
        image=_image(element),
        worth=_worth(element),
        starts_at=start,
        ends_at=end,
        claim_url=_claim_url(element, epic_id),
    ))


def _store_url(element):
    mappings = ((element.get("catalogNs") or {}).get("mappings") or []) + (element.get("offerMappings") or [])
    slug = next((m["pageSlug"].strip() for m in mappings if (m.get("pageSlug") or "").strip()), None)
    slug = slug or (element.get("productSlug") or "").split("/")[0].strip()
    return f"https://store.epicgames.com/fr/p/{slug}" if slug else "https://store.epicgames.com/fr/free-games"


def _image(element):
    images = {i.get("type"): i["url"] for i in element.get("keyImages") or [] if i.get("url")}
    return next((images[t] for t in IMAGE_TYPES if t in images), next(iter(images.values()), None))


def _worth(element):
    """Prix habituel (« 19,99 € ») ; rien pour un prix nul (offres « mystère »)."""
    price = (element.get("price") or {}).get("totalPrice") or {}
    if not (price.get("originalPrice") or 0) > 0:
        return None
    text = ((price.get("fmtPrice") or {}).get("originalPrice") or "").strip()
    return text if text and text != "0" else None


def _claim_url(element, epic_id):
    """Page de commande : un toucher sur « Passer la commande » ajoute le jeu (connecté à Epic)."""
    namespace = (element.get("namespace") or "").strip()
    return f"https://store.epicgames.com/purchase?offers=1-{namespace}-{epic_id}" if namespace else None
