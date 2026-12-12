"""Messages Discord envoyés par webhook."""
import json
import re
import time
import urllib.error

from . import config
from .net import post_json

COLORS = {"Epic": 0x2A2A2A, "GOG": 0x86328A, "Steam": 0x1B2838, "Amazon": 0x00A8E1, "Ubisoft": 0x0070FF}
DEFAULT_COLOR = 0x5865F2
MAX_EMBEDS = 10        # cartes par message (limite Discord)
MAX_CONTENT = 2000     # caractères du texte d'un message
MAX_TITLE = 256        # caractères du titre d'une carte
RETRIES = 3

# https://discord.com/api/webhooks/<id>/<jeton> (aussi discordapp.com, ptb. et canary.).
# Paramètres acceptés (?thread_id=… pour poster dans un fil ou un forum).
WEBHOOK_URL = re.compile(
    r"^https://(?:(?:ptb|canary)\.)?discord(?:app)?\.com/api/(?:v\d+/)?webhooks/\d+/[\w-]+(?:\?[^\s#]*)?$")
EXPECTED = "https://discord.com/api/webhooks/…"


class WebhookError(Exception):
    """Webhook mal configuré : le message explique quoi corriger, sans jamais citer l'URL (secrète)."""


def clean_webhook_url(raw: str) -> str:
    """URL nettoyée des espaces, guillemets et chevrons souvent collés avec elle.
    Lève WebhookError si elle n'a pas la forme d'un webhook Discord."""
    url = (raw or "").strip().strip("\"'<>").strip()
    if not url:
        raise WebhookError("la variable DISCORD_WEBHOOK_URL n'est pas définie.")
    if WEBHOOK_URL.match(url):
        return url
    if not url.startswith("http"):
        hint = "elle ne commence pas par https:// (morceau d'URL ou autre texte collé ?)"
    elif "/api/webhooks/" not in url:
        hint = "ce n'est pas une URL de webhook (lien d'invitation ou de salon ?)"
    else:
        hint = "elle semble coupée ou modifiée (identifiant ou jeton incomplet)"
    raise WebhookError(f"DISCORD_WEBHOOK_URL invalide : {hint}. Elle doit avoir la forme {EXPECTED}")


class Webhook:
    def __init__(self, url: str):
        self.url = clean_webhook_url(url)

    def send(self, content: str, games=(), on_sent=lambda chunk: None):
        """Une carte par jeu, par paquets de 10 ; [on_sent] reçoit chaque paquet une fois parti."""
        games = list(games)
        chunks = [games[i:i + MAX_EMBEDS] for i in range(0, len(games), MAX_EMBEDS)] or [[]]
        for index, chunk in enumerate(chunks):
            self._post({
                "username": config.BOT_NAME,
                "content": content[:MAX_CONTENT] if index == 0 else "",
                "embeds": [embed(game) for game in chunk],
            })
            on_sent(chunk)

    def _post(self, payload):
        """Attend et réessaie si Discord demande de ralentir (HTTP 429)."""
        for attempt in range(1, RETRIES + 1):
            try:
                post_json(self.url, payload)
                return
            except urllib.error.HTTPError as error:
                if error.code in (401, 403, 404):
                    raise WebhookError(f"Discord refuse le webhook (HTTP {error.code}) : il a été supprimé ou "
                                       "son URL est incorrecte. Recopiez-la dans le secret DISCORD_WEBHOOK_URL.")
                if error.code != 429 or attempt == RETRIES:
                    raise
                time.sleep(_retry_after(error))


def _retry_after(error) -> float:
    try:
        return min(float(json.loads(error.read()).get("retry_after", 2)), 30)
    except (ValueError, AttributeError):
        return 2


# ---------- Contenu ----------

def format_date(date) -> str:
    return date.astimezone().strftime("%d/%m/%Y à %Hh%M")


def embed(game) -> dict:
    lines = [f"**{game.store_name}**"]
    if game.worth:
        lines.append(f"💰 ~~{game.worth}~~ → gratuit")
    if game.ends_at:
        lines.append(f"⏳ Jusqu'au {format_date(game.ends_at)}")
    if game.claim_url:
        lines.append(f"👉 [Ajouter directement à mon compte]({game.claim_url})")
    card = {
        "title": game.title[:MAX_TITLE],
        "url": game.url,
        "description": "\n".join(lines),
        "color": COLORS.get(game.store, DEFAULT_COLOR),
    }
    if game.image:
        card["image"] = {"url": game.image}
    return card


def headline(new_games, upcoming) -> str:
    n = len(new_games)
    plural = n > 1
    text = (f"🎮 **{n} nouveau{'x' if plural else ''} jeu{'x' if plural else ''} "
            f"gratuit{'s' if plural else ''} à récupérer !**")
    if config.SHOW_UPCOMING and upcoming:
        items = ", ".join(f"**{g.title}** (dès le {g.starts_at.astimezone():%d/%m})"
                          for g in sorted(upcoming, key=lambda g: g.starts_at))
        text += f"\n📅 Bientôt sur Epic : {items}"
    return text
