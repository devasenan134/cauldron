"""Is this ingredient in the fridge? Matching what people type ("Tomatoes, ripe") with what recipes say.

Names match when they're the same thing once cuts, colours and freshness are set aside: "onion" is
"red onions", "chicken" is "chicken thighs". Anything else that differs is a different food: "milk"
isn't "coconut milk", and "tomato" isn't "tomato paste".
"""
import math
import re
from dataclasses import dataclass
from functools import lru_cache

# Words that describe a food without making it another one.
VARIETY = frozenset("""
fresh ripe raw organic large medium small extra big baby whole half halved chopped diced sliced minced crushed grated shredded
peeled boneless skinless skin bone lean fat free low reduced unsalted salted plain cooked uncooked frozen
thawed cold warm hot softened melted red white yellow green brown purple black orange cherry plum roma vine
breast thigh leg wing drumstick fillet filet loin tenderloin steak mince minced ground piece cut
clove leaf stalk stem sprig bunch head bulb ear floret wedge slice cube strip
of and or the a in with for to about long thin thick short virgin range
""".split())
COLOURS = frozenset("red white yellow green brown purple black orange".split())
# ...except with these, where the colour is what it is: black beans aren't green beans.
COLOUR_MATTERS = frozenset("bean wine lentil tea curry paste sauce olive gram vinegar miso".split())
# Everyday things a recipe lists that nobody keeps an inventory of.
STAPLES = frozenset({"salt", "sea salt", "kosher salt", "table salt", "pepper", "black pepper", "salt pepper", "water",
                     "ice", "ice water", "ice cube", "pasta water", "oil", "olive oil", "vegetable oil", "cooking oil",
                     "neutral oil", "cooking spray", "sugar"})
# Dry spices and the like: a jar lasts for months, so they're worth a look in the cupboard, not an alert.
CUPBOARD = frozenset("""
seed pod peppercorn powder cinnamon turmeric cumin cardamom asafetida paprika oregano masala flake nutmeg bay saffron
cayenne allspice anise fenugreek dried spice seasoning vanilla baking
""".split())
# Two names for one food.
SAME = {"scallion": "spring onion", "green onion": "spring onion", "cilantro": "coriander", "coriander leaf": "coriander",
        "garbanzo bean": "chickpea", "aubergine": "eggplant", "courgette": "zucchini", "capsicum": "bell pepper",
        "(?:red|green|yellow|orange) (?:bell )?pepper(?! flake)": "bell pepper",
        "curd": "yogurt", "yoghurt": "yogurt", "prawn": "shrimp", "chili": "chilli", "chile": "chilli",
        "(?:all purpose|ap) flour": "flour", "maida": "flour", "atta(?: flour)?": "wheat flour", "corn flour": "cornstarch", "cornflour": "cornstarch", "ladyfinger": "okra", "beef mince": "ground beef"}
IRREGULAR = {"leaves": "leaf", "halves": "half", "loaves": "loaf", "potatoes": "potato", "tomatoes": "tomato",
             "chillies": "chilli", "chilies": "chilli", "chiles": "chilli", "radishes": "radish", "anchovies": "anchovy",
             "hummus": "hummus", "couscous": "couscous", "asparagus": "asparagus", "molasses": "molasses", "swiss": "swiss"}


_SAME = [(re.compile(rf"\b{other}\b"), usual) for other, usual in SAME.items()]


def _single(word: str) -> str:
    if word in IRREGULAR:
        return IRREGULAR[word]
    if len(word) > 4 and word.endswith("ies"):
        return word[:-3] + "y"
    if len(word) > 4 and word.endswith(("ches", "shes", "sses", "xes")):
        return word[:-2]
    return word[:-1] if len(word) > 3 and word.endswith("s") and not word.endswith(("ss", "us")) else word


@lru_cache(maxsize=8192)
def words(name: str) -> frozenset[str]:
    name = re.sub(r"\([^)]*\)", " ", name.casefold())
    text = " ".join(_single(w) for w in re.findall(r"[^\W\d_]+", name))
    for other, usual in _SAME:
        text = other.sub(usual, text)
    return frozenset(text.split())


@lru_cache(maxsize=8192)
def core(name: str) -> frozenset[str]:
    """What the food is, without cuts and colours; all of it when that's all there is ("mince")."""
    found = words(name)
    return (found - (VARIETY - COLOURS if found & COLOUR_MATTERS else VARIETY)) or found


def same_food(a: str, b: str) -> bool:
    wa, wb = core(a), core(b)
    return bool(wa) and wa == wb


def is_staple(name: str) -> bool:
    # By its words without the descriptions, but "black pepper" is itself one.
    return any(frozenset(s.split()) in (words(name), core(name)) for s in STAPLES)


def in_cupboard(name: str) -> bool:
    return bool(words(name) & CUPBOARD) or core(name) == {"clove"}


# --- amounts

_MASS = {"g": 1, "gram": 1, "gm": 1, "kg": 1000, "kilo": 1000, "kilogram": 1000, "oz": 28.35, "ounce": 28.35, "lb": 453.6, "pound": 453.6}
_VOLUME = {"ml": 1, "milliliter": 1, "millilitre": 1, "l": 1000, "liter": 1000, "litre": 1000}
_COUNT = {"", "piece", "pc", "pcs", "whole", "item", "unit", "nos", "no"}


@dataclass(frozen=True)
class Amount:
    value: float
    kind: str  # g | ml | count | the unit itself ("clove", "can")

    def text(self) -> str:
        n = self.value
        if self.kind in ("g", "ml") and n >= 1000:
            return f"{n / 1000:.2f}".rstrip("0").rstrip(".") + (" kg" if self.kind == "g" else " L")
        number = str(round(n)) if self.kind in ("g", "ml") else f"{n:.1f}".rstrip("0").rstrip(".")
        return number if self.kind == "count" else f"{number} {self.kind}"

    def to_buy(self) -> "Amount":
        """You buy whole onions and cans."""
        return self if self.kind in ("g", "ml") else Amount(math.ceil(self.value - 1e-9), self.kind)


def amount(value: float, unit: str) -> Amount:
    unit = unit.strip().casefold().rstrip(".")
    unit = unit if unit in ("pcs", "nos") else _single(unit)
    if unit in _MASS:
        return Amount(value * _MASS[unit], "g")
    if unit in _VOLUME:
        return Amount(value * _VOLUME[unit], "ml")
    return Amount(value, "count" if unit in _COUNT else unit)


def parse_amount(text: str) -> tuple[float, str]:
    """A grocery line's amount as a quantity and unit: "200 g" -> (200, "g"). The first one, when it adds up several."""
    m = re.match(r"\s*(\d+(?:[.,]\d+)?)(?:\s*/\s*(\d+))?\s*([^\W\d_]*)", text or "")
    if not m:
        return 1, ""
    value = float(m[1].replace(",", "."))
    if m[2] and float(m[2]):
        value /= float(m[2])
    return value, m[3]
