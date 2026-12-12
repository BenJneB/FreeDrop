import json
import unittest
from datetime import datetime, timezone

from jeux_gratuits.sources import epic, gamerpower, steam

NOW = datetime(2026, 12, 11, 12, 0, tzinfo=timezone.utc)


def epic_element(id="abc", title="Jeu", discount=0, start="2026-12-10T16:00:00.000Z",
                 end="2026-12-17T16:00:00.000Z", upcoming=False, **extra):
    offers = [{"promotionalOffers": [{"startDate": start, "endDate": end,
                                      "discountSetting": {"discountPercentage": discount}}]}]
    key = "upcomingPromotionalOffers" if upcoming else "promotionalOffers"
    return {"id": id, "title": title, "namespace": "ns", "productSlug": "jeu/home",
            "promotions": {key: offers}, **extra}


def epic_data(*elements):
    return {"data": {"Catalog": {"searchStore": {"elements": list(elements)}}}}


class EpicTest(unittest.TestCase):
    def test_keeps_only_full_discount_in_progress(self):
        current, upcoming = epic.parse(epic_data(
            epic_element(id="free"),
            epic_element(id="paid", discount=50),
            epic_element(id="over", end="2026-12-01T16:00:00.000Z"),
            epic_element(id="soon", start="2026-12-18T16:00:00.000Z", end="2026-12-25T16:00:00.000Z",
                         upcoming=True),
        ), NOW)
        self.assertEqual([g.id for g in current], ["epic:free:2026-12-10T16:00:00.000Z"])
        self.assertEqual([g.title for g in upcoming], ["Jeu"])

    def test_details(self):
        element = epic_element(price={"totalPrice": {"originalPrice": 1999,
                                                     "fmtPrice": {"originalPrice": "19,99 €"}}})
        (game,), _ = epic.parse(epic_data(element), NOW)
        self.assertEqual(game.url, "https://store.epicgames.com/fr/p/jeu")
        self.assertEqual(game.worth, "19,99 €")
        self.assertEqual(game.claim_url, "https://store.epicgames.com/purchase?offers=1-ns-abc")

    def test_skips_game_without_id(self):
        current, _ = epic.parse(epic_data(epic_element(id=None)), NOW)
        self.assertEqual(current, [])

    def test_mystery_game_has_no_worth(self):
        element = epic_element(price={"totalPrice": {"originalPrice": 0, "fmtPrice": {"originalPrice": "0"}}})
        (game,), _ = epic.parse(epic_data(element), NOW)
        self.assertIsNone(game.worth)


def steam_row(key, title, discount, original=None):
    price = f'<div class="discount_original_price">{original}</div>' if original else ""
    return (f'<a href="https://store.steampowered.com/app/1/X/?snr=1_7_7" data-ds-itemkey="{key}" '
            f'class="search_result_row ds_collapse_flag">'
            f'<div class="search_capsule"><img src="https://img.example/{key}.jpg?a=1&amp;b=2" ></div>'
            f'<span class="title">{title}</span>'
            f'<div class="discount_block" data-discount="{discount}">{price}</div></a>')


class SteamTest(unittest.TestCase):
    def test_parse(self):
        body = json.dumps({"results_html": steam_row("App_1", "Tom &amp; Jerry", "100", "2,99€")
                           + steam_row("App_2", "Payant", "90")})
        (game,) = steam.parse(body)
        self.assertEqual(game.id, "steam:App_1")
        self.assertEqual(game.title, "Tom & Jerry")
        self.assertEqual(game.url, "https://store.steampowered.com/app/1/X/")
        self.assertEqual(game.image, "https://img.example/App_1.jpg?a=1&b=2")
        self.assertEqual(game.worth, "2,99€")

    def test_empty_result(self):
        self.assertEqual(steam.parse(json.dumps({"results_html": "<!-- List Items -->"})), [])


class GamerPowerTest(unittest.TestCase):
    def test_store_words_not_substrings(self):
        self.assertIsNone(gamerpower.store_of("PC, DRM-Free", "Steampunk Tower", "A lunar primeval world"))
        self.assertEqual(gamerpower.store_of("PC, Steam", "Steampunk Tower", ""), "Steam")

    def test_prime_alone_only_counts_in_platforms_or_title(self):
        self.assertEqual(gamerpower.store_of("PC, GOG", "Jeu", "Watch it on Prime Video"), "GOG")
        self.assertEqual(gamerpower.store_of("PC, Prime", "Jeu", ""), "Amazon")
        self.assertEqual(gamerpower.store_of("PC, Epic Games Store", "Jeu", "Free with Prime Gaming"), "Amazon")

    def test_epic_is_left_to_official_api(self):
        self.assertIsNone(gamerpower.store_of("PC, Epic Games Store", "Jeu", ""))

    def test_platforms_win_over_description(self):
        self.assertEqual(gamerpower.store_of("PC, Steam", "Jeu", "Also on GOG"), "Steam")

    def test_clean_title(self):
        self.assertEqual(gamerpower.clean_title("Hades (Steam) Key Giveaway"), "Hades")
        self.assertEqual(gamerpower.clean_title("Giveaway"), "Jeu gratuit")

    def test_parse_worth(self):
        self.assertEqual(gamerpower.parse_worth("$19.99"), "19.99 $")
        self.assertIsNone(gamerpower.parse_worth("N/A"))
        self.assertEqual(gamerpower.parse_worth("€5"), "€5")

    def test_parse_filters(self):
        offers = [
            {"id": 1, "title": "A Giveaway", "platforms": "PC, GOG", "open_giveaway_url": "https://a"},
            {"id": 2, "title": "B", "platforms": "PC, GOG", "status": "Expired", "open_giveaway_url": "https://b"},
            {"id": 3, "title": "C", "platforms": "PC, itch.io", "open_giveaway_url": "https://c"},
            {"title": "D", "platforms": "PC, GOG", "open_giveaway_url": "https://d"},
        ]
        self.assertEqual([(g.id, g.title, g.store) for g in gamerpower.parse(offers)], [("gp:1", "A", "GOG")])


if __name__ == "__main__":
    unittest.main()
