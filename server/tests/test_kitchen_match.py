import unittest

from app.kitchen_match import Amount, amount, in_cupboard, is_staple, parse_amount, same_food


class KitchenMatchTest(unittest.TestCase):
    def test_same_food(self):
        for a, b in (("Tomatoes", "ripe tomato"), ("Onion", "red onions, sliced"), ("Chicken", "boneless chicken thighs"),
                     ("Green onions", "spring onion"), ("Prawns", "large shrimp"), ("Yoghurt", "Yogurt"), ("Eggs", "egg"),
                     ("Capsicum", "green bell pepper"), ("Red pepper", "capsicum"), ("Potatoes", "Potato"), ("Cilantro", "coriander leaves"),
                     ("Flour", "all-purpose flour"), ("Maida", "plain flour"), ("Atta", "whole wheat flour")):
            self.assertTrue(same_food(a, b), (a, b))

    def test_different_food(self):
        for a, b in (("Milk", "coconut milk"), ("Tomato", "tomato paste"), ("Butter", "peanut butter"), ("Potato", "sweet potato"),
                     ("Chicken", "chicken stock"), ("Black beans", "green beans"), ("Red pepper", "black pepper"), ("Flour", "rice flour"), ("Flour", "whole wheat flour"), ("", "egg")):
            self.assertFalse(same_food(a, b), (a, b))

    def test_staples(self):
        for name in ("Salt", "black pepper", "extra virgin olive oil", "Water", "salt and pepper"):
            self.assertTrue(is_staple(name), name)
        for name in ("sesame oil", "red pepper", "coconut water", "Flour"):
            self.assertFalse(is_staple(name), name)

    def test_spices_are_for_the_cupboard(self):
        for name in ("Turmeric powder", "cumin seeds", "cloves", "Garam masala"):
            self.assertTrue(in_cupboard(name), name)
        for name in ("Garlic cloves", "Coriander", "Rice", "Chicken"):
            self.assertFalse(in_cupboard(name), name)

    def test_amounts(self):
        self.assertEqual(Amount(.4, "count").to_buy().text(), "1")
        self.assertEqual(amount(1.5, "kg"), Amount(1500, "g"))
        self.assertEqual(amount(2, "Pieces"), Amount(2, "count"))
        self.assertEqual(amount(1, "litre"), Amount(1000, "ml"))
        self.assertEqual([parse_amount(t) for t in ("200 g", "12", "1/2 cup", "5 cloves + 20 g", "", "a handful")],
                         [(200, "g"), (12, ""), (.5, "cup"), (5, "cloves"), (1, ""), (1, "")])
        self.assertEqual([Amount(1500, "g").text(), Amount(3, "count").text(), Amount(2, "clove").text()], ["1.5 kg", "3", "2 clove"])


if __name__ == "__main__":
    unittest.main()
