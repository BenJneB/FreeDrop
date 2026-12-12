import json
import tempfile
import unittest
from datetime import date, datetime, timezone
from pathlib import Path

from jeux_gratuits import discord
from jeux_gratuits.game import Game, dedupe, title_key
from jeux_gratuits.memory import Memory

TODAY = date(2026, 12, 11)
END = datetime(2026, 12, 18, 16, 0, tzinfo=timezone.utc)


class DedupeTest(unittest.TestCase):
    def test_title_key(self):
        self.assertEqual(title_key("DOOM™ : Eternal"), title_key("Doom Eternal"))

    def test_official_source_wins_and_is_completed(self):
        gp = Game("gp:7", "Hades™", "Steam", "https://gp", ends_at=END, worth="24.99 $")
        st = Game("steam:App_1", "Hades", "Steam", "https://steam", worth="24,50€")
        (game,) = dedupe([gp, st])
        self.assertEqual(game.id, "steam:App_1")
        self.assertEqual(game.worth, "24,50€")  # celui de la source prioritaire
        self.assertEqual(game.ends_at, END)  # complété par GamerPower
        self.assertEqual(game.ids, ("steam:App_1", "gp:7"))

    def test_same_title_other_store_kept(self):
        games = dedupe([Game("gp:1", "Jeu", "GOG", "u"), Game("gp:2", "Jeu", "Steam", "u")])
        self.assertEqual(len(games), 2)


class MemoryTest(unittest.TestCase):
    def setUp(self):
        self.path = Path(tempfile.mkdtemp()) / "seen.json"

    def test_round_trip_and_v1_compatibility(self):
        self.path.write_text(json.dumps({"gp:7": "2026-12-01"}))  # seen.json de la v1
        memory = Memory(self.path, TODAY)
        merged = dedupe([Game("steam:App_1", "Hades", "Steam", "u"), Game("gp:7", "Hades", "Steam", "u")])[0]
        self.assertFalse(memory.is_new(merged))  # déjà annoncé par la v1 via GamerPower

        fresh = Game("gp:8", "Celeste", "GOG", "u")
        self.assertTrue(memory.is_new(fresh))
        memory.mark_notified([fresh])
        memory.save()
        self.assertFalse(Memory(self.path, TODAY).is_new(fresh))

    def test_same_title_not_renotified_under_new_id(self):
        memory = Memory(self.path, TODAY)
        memory.mark_notified([Game("gp:1", "Celeste", "GOG", "u")])
        self.assertFalse(memory.is_new(Game("gp:2", "Celeste", "GOG", "u")))
        later = Memory(self.path, date(2027, 2, 1))
        later.entries = memory.entries
        self.assertTrue(later.is_new(Game("gp:2", "Celeste", "GOG", "u")))

    def test_old_entries_forgotten(self):
        memory = Memory(self.path, TODAY)
        memory.entries = {"gp:old": "2026-01-01", "gp:new": "2026-12-01"}
        memory.save()
        self.assertEqual(json.loads(self.path.read_text()), {"gp:new": "2026-12-01"})


class DiscordTest(unittest.TestCase):
    def test_embed(self):
        game = Game("epic:a:b", "Jeu", "Epic", "https://page", image="https://img", worth="19,99 €",
                    ends_at=END, claim_url="https://claim")
        card = discord.embed(game)
        self.assertEqual(card["url"], "https://page")
        self.assertIn("~~19,99 €~~", card["description"])
        self.assertIn("(https://claim)", card["description"])
        self.assertEqual(card["image"], {"url": "https://img"})

    def test_headline(self):
        upcoming = [Game("epic:x:y", "Mystère", "Epic", "u", starts_at=END)]
        self.assertIn("1 nouveau jeu gratuit à", discord.headline([object()], []))
        text = discord.headline([object(), object()], upcoming)
        self.assertIn("2 nouveaux jeux gratuits", text)
        self.assertIn("Bientôt sur Epic : **Mystère**", text)

    def test_send_in_chunks_of_ten(self):
        sent, payloads = [], []
        hook = discord.Webhook("https://discord.com/api/webhooks/1/jeton")
        hook._post = payloads.append
        games = [Game(f"gp:{i}", f"Jeu {i}", "GOG", "u") for i in range(12)]
        hook.send("titre", games, on_sent=sent.append)
        self.assertEqual([len(p["embeds"]) for p in payloads], [10, 2])
        self.assertEqual([p["content"] for p in payloads], ["titre", ""])
        self.assertEqual([len(c) for c in sent], [10, 2])


class WebhookUrlTest(unittest.TestCase):
    URL = "https://discord.com/api/webhooks/123456/abc-DEF_789"

    def test_accepts_and_cleans(self):
        for raw in (self.URL, f'  "{self.URL}"\n', f"<{self.URL}>",
                    "https://discordapp.com/api/webhooks/1/x", "https://canary.discord.com/api/v10/webhooks/1/x",
                    f"{self.URL}?thread_id=42"):
            self.assertTrue(discord.clean_webhook_url(raw).startswith("https://"), raw)

    def test_rejects_with_hint_without_leaking_url(self):
        cases = {
            "": "n'est pas définie",
            "discord.com/api/webhooks/123456/abc": "ne commence pas par https://",
            "https://discord.gg/invitation": "pas une URL de webhook",
            "https://discord.com/api/webhooks/123456/": "coupée",
        }
        for raw, hint in cases.items():
            with self.assertRaises(discord.WebhookError) as caught:
                discord.clean_webhook_url(raw)
            self.assertIn(hint, str(caught.exception))
            if raw:
                self.assertNotIn(raw, str(caught.exception))

    def test_refused_webhook_gives_clear_error(self):
        import io
        import urllib.error
        from unittest import mock
        error = urllib.error.HTTPError(self.URL, 404, "Not Found", {}, io.BytesIO(b"{}"))
        with mock.patch.object(discord, "post_json", side_effect=error):
            with self.assertRaises(discord.WebhookError) as caught:
                discord.Webhook(self.URL).send("test")
        self.assertIn("HTTP 404", str(caught.exception))


if __name__ == "__main__":
    unittest.main()
