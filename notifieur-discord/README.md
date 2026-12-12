# 🎮 Notifieur de jeux gratuits (Discord) — version 2

Chaque jour, ce programme regarde les jeux PC gratuits à garder à vie
(Epic Games Store, Steam, GOG, Amazon Prime / Luna, Ubisoft) et poste les **nouveaux** dans un salon Discord.
Discord envoie alors une notification sur le téléphone, Android comme iPhone.
Tout tourne gratuitement sur GitHub : pas de PC allumé, pas de serveur, rien à installer.

## Nouveautés par rapport à la version 1
- **Steam en direct** (recherche officielle), en plus de GamerPower.
- **Prix habituel** affiché (« ~~19,99 €~~ → gratuit »).
- **Lien Epic direct** : un toucher ouvre la commande, il reste à valider (il faut être connecté à Epic).
- **Jeux Epic à venir** annoncés sous le message.
- **Moins d'erreurs** : boutiques reconnues en mots entiers (« Steampunk » n'est plus pris pour Steam),
  titres nettoyés (« … (Steam) Key Giveaway »), doublons détectés malgré ™, ponctuation ou changement de source.
- **Plus robuste** : si Discord échoue en cours d'envoi, les jeux déjà partis ne sont pas renvoyés le lendemain.

## Contenu
```
notifieur-discord/
  jeux_gratuits/
    config.py        réglages modifiables
    __main__.py      point d'entrée (python -m jeux_gratuits)
    game.py          modèle d'une offre, fusion des doublons
    memory.py        mémoire des jeux déjà notifiés
    discord.py       messages Discord
    net.py           accès réseau
    sources/         une source par fichier : epic.py, steam.py, gamerpower.py
  tests/             tests hors ligne
  seen.json          créé et enregistré automatiquement par le workflow
.github/workflows/notifieur-discord.yml   (à la racine du dépôt)
```

Le workflow tourne dans ce dépôt, à côté de l'appli Android, sans interférer avec elle : `android.yml` ne réagit qu'aux
changements de `android/`.

## Mise en route

### 1. Créer le webhook Discord
1. Créez un serveur Discord rien que pour vous (bouton **+** dans Discord), avec un salon `#freedrop` (Discord écrit les noms de salon en minuscules).
2. Ouvrez les **Paramètres du salon**, puis **Intégrations**, **Webhooks** et **Nouveau webhook**.
3. Appuyez sur **Copier l'URL du webhook** et gardez-la de côté. Elle est secrète : ne la partagez pas.

### 2. Enregistrer le webhook comme secret du dépôt
**Settings**, puis **Secrets and variables**, **Actions** et **New repository secret** :
- Name : `DISCORD_WEBHOOK_URL`
- Secret : l'URL copiée à l'étape 1

### 3. Fusionner sur la branche par défaut
GitHub ne lance la planification quotidienne que depuis la branche par défaut du dépôt.
Sur une pull request, seuls les tests tournent.

### 4. Tester
Onglet **Actions**, **Notifieur Discord**, puis **Run workflow** en cochant *Envoyer seulement un message de test*.
Un message ✅ doit arriver sur Discord. Relancez sans cocher la case pour recevoir les jeux en cours.

Ensuite, tout tourne seul chaque jour vers 17h20 (heure de Paris). Chaque jour avec du nouveau, le robot GitHub
enregistre `notifieur-discord/seen.json` par un petit commit sur la branche par défaut.

## Venir de la version 1
Si la v1 tourne déjà dans un autre dépôt, **désactivez-la** (onglet **Actions**, **Jeux gratuits**, **⋯**,
**Disable workflow**), sinon chaque jeu arrivera deux fois. Pour ne pas renvoyer les jeux qu'elle a déjà annoncés,
copiez son `seen.json` dans `notifieur-discord/` : la version 2 le relit.

## Partager avec quelqu'un (iPhone compris)
Pas besoin d'un second dépôt : invitez la personne sur votre serveur Discord.
1. Salon `#freedrop` : **Permissions**, `@everyone`, **Envoyer des messages** ❌ (le webhook poste quand même).
2. Nom du serveur, **Inviter des membres**, lien qui n'expire **jamais**.
3. De son côté : installer Discord, rejoindre le serveur, puis appui long sur `#freedrop`,
   **Paramètres de notification** et **Tous les messages** (par défaut, seules les @mentions notifient).

## Personnaliser
Tout est dans `jeux_gratuits/config.py` :
- `GAMERPOWER_STORES` : boutiques reçues via GamerPower ;
- `SHOW_UPCOMING` : annoncer ou non les jeux Epic à venir ;
- `SAME_TITLE_DAYS` : délai avant de pouvoir renotifier un même jeu.

**Heure** : ligne `cron` de `.github/workflows/notifieur-discord.yml`, en UTC (Paris = UTC+1 en hiver, UTC+2 en été).

## En local (depuis `notifieur-discord/`)
```
python -m jeux_gratuits --dry-run   # affiche les jeux, n'envoie et n'enregistre rien
python -m unittest                  # tests hors ligne
```
Python 3.9 ou plus, bibliothèque standard seulement.

## Bon à savoir
- Epic et Steam viennent de leurs sources officielles ; GOG, Amazon et Ubisoft de GamerPower, un site gratuit qui
  recense les offres. Quand deux sources donnent le même jeu, la source officielle gagne.
- `seen.json` (créé automatiquement) retient les jeux déjà envoyés, pendant 180 jours.
- Si toutes les sources tombent en panne, GitHub vous prévient par e-mail.
