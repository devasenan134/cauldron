# Cauldron

A cooking app that keeps the whole week in one place: your recipes, a drag-and-drop
meal planner that writes the grocery list, calories per ingredient, dish and portion,
batch cooking, and a fridge that tells you what to cook and what to buy.

There's a website and an Android app, and it's open source: use the hosted one, or run
your own.

<a href="https://buymeacoffee.com/devaa"><img src="https://img.shields.io/badge/Buy%20me%20a%20coffee-%E2%98%95-FFDD00?style=flat-square" alt="Buy me a coffee"></a>

## What it does

- **Recipes**: write your own, or import them from a YouTube video, an Instagram Reel,
  a recipe web page, a PDF or a photo (Gemini reads it and writes the recipe). A video's recipe gets
  a photo of the finished dish from the video, not its cover.
- **Calories and macros** for every ingredient, dish and portion, from USDA FoodData
  Central. Fix any weight or food by hand, or add your own foods.
- **Planner**: drag recipes onto days and meals; the grocery list builds itself, sorted
  by aisle, and works offline on your phone.
- **Batch cooking and prep**: cook once, eat for days. Leftovers go to the fridge and
  count down as you eat them; prepped ingredients (rice, sauces) are tracked by weight.
- **Fridge and grocery**: side by side, and items move both ways. Add what you have by typing
  "Milk 1 L" or saying it, with use-by dates and a level to buy more at. Bought groceries go into
  the fridge in one tap. Logging a meal as eaten takes its ingredients out of the fridge (undo puts them
  back), and the grocery list leaves out what you already have. Save lists you buy often as templates.
- **What you can cook**: recipes ranked by what's in your fridge and what expires soon, with the
  missing ingredients one tap from the grocery list. It checks amounts too, when they can be compared.
- **Shopping alerts**: what the meals of the next three days need that you don't have. Turn on
  notifications in Settings for a daily reminder of what to buy and what to use up. Android checks
  in the background, and the website reaches you even when it's closed.
- **Cooking mode**: one step at a time, hands-free with "next step" and "previous step". The website
  can read steps aloud.
- **Shared household**: invite your partner to share groceries, fridge items, meals and the
  recipes you choose. You see who added or changed what.
- **Cloud sync**: a change on one device shows on your others within about 10 seconds. The Android
  app also opens without a connection: change your plan, fridge, groceries and favorites, and it all
  syncs when you're back online.
- **Meal log**: mark meals eaten or eaten out, and see calories against your daily goal.
- **Starter recipes**: about 130 home recipes to begin with, written for Cauldron: South and
  North Indian, East and Southeast Asian, Italian, Mexican, North American, Middle Eastern and
  Mediterranean, plus breakfasts, snacks, desserts, drinks and prepped basics (cooked rice,
  ginger-garlic paste, pickled onions). Many are batch-cook friendly and high in protein. Everyone
  sees them; "Make my version" gives you your own copy to change.

## Use it

- **Website**: <https://cauldron.craftingtable.cc>. Sign in with Google.
- **Android**: download the APK from the website's Settings page or from
  [Releases](https://github.com/devasenan134/cauldron/releases). Sign in with the Google account
  on your phone, or through the browser. The app tells you when there's a new version.

See the [privacy policy](https://cauldron.craftingtable.cc/privacy) and
[terms of service](https://cauldron.craftingtable.cc/terms). You can download all your data, or
delete your account, from Settings.

The hosted service runs on my own hardware at home, for free. If you find it useful, you
can [buy me a coffee](https://buymeacoffee.com/devaa). ☕

## Host it yourself

One Docker container and a free Google Cloud project. See **[SELF_HOSTING.md](SELF_HOSTING.md)**
for the server, sign-in, recipe imports and building the Android app for your server.

## Development

- `server/`: FastAPI + SQLite (SQLModel), Python 3.12+, managed with [uv](https://docs.astral.sh/uv/).
- `web/`: React + TypeScript (Vite, Tailwind, TanStack Query, dnd-kit).
- `android/`: Kotlin + Jetpack Compose.
- `data/`: the database, photos and downloads (not in git).

```sh
cd server
uv run python scripts/load_usda.py         # nutrition data: downloads USDA FoodData Central once
CAULDRON_OWNER_EMAIL=you@gmail.com CAULDRON_GOOGLE_CLIENT_ID=… \
    uv run uvicorn app.main:app --reload --port 8765

cd ../web
npm install
npm run dev        # http://localhost:5173 (proxies /api to :8765)
```

API docs are at http://localhost:8765/docs. After `npm run build`, the API server also
serves the website at http://localhost:8765. Every setting is listed in
[`.env.example`](.env.example).

### Android

```sh
cd android
./gradlew assembleDebug -PapiUrl=http://10.0.2.2:8765 -PdevToken=<a session token>
```

`-PdevToken` starts a debug build already signed in, which skips Google (handy on the
emulator; `10.0.2.2` is your computer as seen from the emulator). The app sends its
session as `Authorization: Bearer`; the website uses a cookie. For builds that sign in
with Google, see [SELF_HOSTING.md](SELF_HOSTING.md#5-the-android-app-optional).

### Starter recipes

They're in [`server/app/starter/recipes.json`](server/app/starter/recipes.json). The server adds
any that are missing when it starts (owned by the owner, with source `starter`). After editing the
file or the food mapping (`server/app/foodmap.py`), write them all again:

```sh
cd server
uv run python scripts/seed_starter.py --refresh
```

Photos come from Wikimedia Commons, under licences that allow reuse (CC0, public domain, CC BY,
CC BY-SA). `scripts/find_starter_photos.py` finds them and records each photo's author and
licence, which the recipe page shows under the photo; check its contact sheet before keeping the
picks. The server downloads each photo once and serves its own copy.

### Nutrition

Each ingredient links to a food and gets a weight in grams. The weight comes from the
recipe, from "parts" in the same component, from a count times a unit weight (1 clove,
2 slices), or from a typical amount for vague quantities ("a drizzle"). "To taste" and
ingredients with no amount are left out and listed. Any ingredient's food or grams can be
set by hand, and hand edits are never overwritten.

## Contributing

Issues and pull requests are welcome. Contributions are accepted under the same licence
(Apache-2.0, section 5). To report a security problem, see [SECURITY.md](SECURITY.md).

## License

Copyright 2026 Devasenan Murugan. Licensed under the [Apache License 2.0](LICENSE): you can
use, change, host and sell it, as long as you keep the copyright and [NOTICE](NOTICE) and
say what you changed. The starter recipes' text is under the same licence; their photos belong to
their photographers, under the licence credited with each one.
