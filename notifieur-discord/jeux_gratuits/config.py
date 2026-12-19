"""Réglages modifiables. Le reste du code n'a pas besoin d'être touché."""
from pathlib import Path

# Annonce les jeux Epic à venir sous le message des nouveaux jeux.
SHOW_UPCOMING = True

# Un même jeu (même titre, même boutique) n'est pas renotifié pendant ce nombre de jours,
# même s'il réapparaît sous un autre identifiant (autre source, nouvelle offre).
SAME_TITLE_DAYS = 30

# Les jeux notifiés sont oubliés au bout de ce nombre de jours (taille de seen.json).
FORGET_AFTER_DAYS = 180

# Nom affiché par le webhook dans Discord.
BOT_NAME = "Jeux gratuits"

# Mémoire des jeux déjà notifiés, à la racine du dépôt (enregistrée par le workflow GitHub).
SEEN_FILE = Path(__file__).resolve().parent.parent / "seen.json"
