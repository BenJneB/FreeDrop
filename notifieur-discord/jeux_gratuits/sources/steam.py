"""Steam : recherche officielle des promotions dont le prix final est nul (jeux seulement, pas les DLC).

Pas de compte ni de clé. La réponse est du JSON contenant le HTML de la liste ; elle ne donne pas de date
de fin (elle vient de GamerPower quand il propose la même offre, voir `game.dedupe`).
"""
import html
import json
import re

from ..game import Game
from ..net import get_text

URL = ("https://store.steampowered.com/search/results/?maxprice=free&specials=1"
       "&infinite=1&cc=fr&l=french&count=100&category1=998")

ROW = re.compile(r'<a\s+href="([^"]+)"[^>]*class="[^"]*search_result_row[^"]*"[^>]*>(.*?)</a>', re.S)
ITEM_KEY = re.compile(r'data-ds-itemkey="([^"]+)"')
TITLE = re.compile(r'<span class="title">(.*?)</span>', re.S)
IMAGE = re.compile(r'<div class="search_capsule"><img src="([^"]+)"')
DISCOUNT = re.compile(r'data-discount="(\d+)"')
ORIGINAL_PRICE = re.compile(r'discount_original_price">([^<]+)<')


def fetch():
    return parse(get_text(URL))


def parse(body):
    page = json.loads(body).get("results_html") or ""
    return [game for game in map(_parse_row, ROW.finditer(page)) if game]


def _parse_row(row):
    href, inner = row.groups()
    opening_tag = row.group(0).split(">", 1)[0]
    item_key = _find(ITEM_KEY, opening_tag)  # App_123, Sub_456 (paquet) : stable d'un jour à l'autre
    title = _find(TITLE, inner)
    if not item_key or not title or _find(DISCOUNT, inner) != "100":
        return None  # promotion à 100 % seulement (un jeu gratuit pour toujours n'est pas « offert »)
    return Game(
        id=f"steam:{item_key}",
        title=title,
        store="Steam",
        url=html.unescape(href).split("?snr=")[0],
        image=_find(IMAGE, inner),
        worth=_find(ORIGINAL_PRICE, inner),
    )


def _find(regex, text):
    match = regex.search(text)
    return (html.unescape(match.group(1)).strip() or None) if match else None
