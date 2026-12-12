"""Point d'entrée.

  python -m jeux_gratuits            vérifie et notifie les nouveaux jeux
  python -m jeux_gratuits --test     envoie juste un message de test
  python -m jeux_gratuits --dry-run  affiche les jeux sans rien envoyer ni enregistrer
"""
import argparse
import os
import sys
from datetime import date

from . import config
from .discord import Webhook, WebhookError, headline
from .memory import Memory
from .sources import fetch_all


def main(argv=None) -> int:
    args = _parse_args(argv)
    try:
        return _run(args)
    except WebhookError as error:
        print(f"Erreur : {error}", file=sys.stderr)
        return 2


def _run(args) -> int:
    # Vérifiée avant d'interroger les sources : une URL fausse est signalée tout de suite.
    webhook = None if args.dry_run else Webhook(os.environ.get("DISCORD_WEBHOOK_URL", ""))

    if args.test:
        webhook.send("✅ Le notifieur de jeux gratuits est bien branché !")
        print("Message de test envoyé.")
        return 0

    result = fetch_all()
    memory = Memory(config.SEEN_FILE, date.today())
    new_games = [game for game in result.games if memory.is_new(game)]
    _print_summary(new_games, result.upcoming)

    if args.dry_run:
        print(f"{len(new_games)} nouveau(x) jeu(x) : rien envoyé (--dry-run).")
        return 0

    if new_games:
        def on_sent(chunk):  # chaque paquet parti est noté aussitôt : pas de doublon si un suivant échoue
            memory.mark_notified(chunk)
            memory.save()
        webhook.send(headline(new_games, result.upcoming), new_games, on_sent)

    memory.mark_seen(result.games)
    memory.save()
    print(f"{len(new_games)} nouveau(x) jeu(x) notifié(s).")
    return 1 if result.all_failed else 0  # tout en panne : GitHub prévient par e-mail


def _parse_args(argv):
    parser = argparse.ArgumentParser(prog="jeux_gratuits", description="Notifie les jeux PC gratuits sur Discord.")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--test", action="store_true", help="envoie seulement un message de test")
    mode.add_argument("--dry-run", action="store_true", help="affiche les jeux sans rien envoyer ni enregistrer")
    return parser.parse_args(argv)


def _print_summary(new_games, upcoming):
    for game in new_games:
        worth = f", {game.worth}" if game.worth else ""
        print(f"- {game.title} ({game.store_name}{worth}) -> {game.claim_url or game.url}")
    for game in upcoming:
        print(f"  à venir : {game.title} (dès le {game.starts_at.astimezone():%d/%m})")


if __name__ == "__main__":
    sys.exit(main())
