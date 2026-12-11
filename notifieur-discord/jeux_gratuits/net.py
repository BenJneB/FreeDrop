"""Accès réseau (bibliothèque standard seulement : rien à installer)."""
import json
import urllib.request

USER_AGENT = "Mozilla/5.0 (compatible; free-games-notifier/2.0)"
TIMEOUT = 30


def get_text(url: str, accept: str = "application/json") -> str:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": accept})
    with urllib.request.urlopen(request, timeout=TIMEOUT) as response:
        return response.read().decode("utf-8")


def get_json(url: str):
    return json.loads(get_text(url))


def post_json(url: str, payload) -> None:
    request = urllib.request.Request(
        url, data=json.dumps(payload).encode(), method="POST",
        headers={"Content-Type": "application/json", "User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=TIMEOUT) as response:
        response.read()
