# Development feature status

The web, backend and Android work is in `main`. The iOS source is retained for future work and its release is on hold.

| Request | Status |
| --- | --- |
| iOS app and release | Draft source is included. Work and store release remain on hold. The client has not been compiled on an Apple toolchain. |
| Android cache and recent apps | Android's launcher activity is `singleTask`. Settings now has a user-confirmed cache clear that removes temporary files and in-memory screen data while retaining account and grocery data. Verify on a device. |
| Weekly vulnerability patches and contributor confirmation email | Not implemented. |
| Model update and monthly approval | `gemini-helium` is the default, then `gemini-4-hydrogen` and `gemini-3.5-flash-lite`, unless the deployment overrides them. Monthly model checking and approval are not implemented. |
| Partner collaboration | Done on web and Android: households with invitations, shared groceries, fridge items and meals showing who added or changed them, and recipes members choose to share. |
| Photos of the food | New video imports use a frame of the finished dish instead of the video's cover. Recipes already imported have a "Use a photo of the food" button, and `scripts/food_photos.py` does them in bulk. Cutting frames was tested on a real YouTube video; choosing the moment needs a live Gemini key and is unverified. 44 starter recipes still have no photo. |
| Store publishing and signing | Not done. No signed store artifact or store submission is included. |
| Smart fridge lists and low-stock notifications | Fridge and Grocery sit side by side on web and Android. Items move both ways: fridge items can be added to groceries, and bought groceries put in the fridge. Low-stock items are part of the shopping alert. |
| Cooking and grocery notifications | A shopping alert lists what the meals of the next three days need that is not in the fridge or the cart, on Home, Fridge and Grocery, and once a day as an opt-in notification. Android checks in the background. Browsers get a web push from 9 in the morning, local time, even when the site is closed; a browser without web push is notified while the site is open. |
| Multi-device and multi-account cloud sync | Done on web and Android. Data lives in the account on the server. Open devices check `GET /api/sync` every 10 seconds and reload only what changed, including shared household changes. The Android app keeps a copy of the plan, fridge, recipe list and opened or planned recipes, so it opens offline. Plan, meal log, fridge, grocery, favorite and folder changes made offline are queued and sent in order, also after the app was closed. Editing recipes, imports, making a grocery list from the plan, moving bought groceries to the fridge and household changes need a connection. The website needs a connection. |
| Step-by-step cooking | Web and Android have cooking step views. Web supports keyboard and read-aloud controls. Android has voice controls. Device testing remains. |
| Spoken ingredient entry | Web and Android support speech input for fridge inventory names. Users review and save the recognized name. |
| Automatic server updates | `scripts/update-server.sh` brings a server to the newest GitHub release: build, back up, switch, and go back if it doesn't start. Meant for cron (see SELF_HOSTING.md). Tested with a pretend GitHub and Docker (`scripts/test-update-server.sh`), not yet on a live server. |
| Git release update prompts | Android checks the GitHub releases API and links to release notes. Web and iOS update prompts are not included here. |
| Food age, expiry reminders and recipe prioritization | "What you can cook" ranks recipes by what is in the fridge and what expires soon. It compares amounts in the same unit, or by weight. Logging a planned meal takes its ingredients out of your own fridge items, and undoing the log puts them back. "Make grocery list" subtracts what is in the fridge, after what earlier meals will use. Items whose amounts cannot be compared are left alone and stay on the list. Shared household fridge items have no amounts, so they are not reduced. Making a prep by itself does not reduce the fridge. |

## Checks

- Web production build passes. It reports the existing large JavaScript chunk warning.
- Web lint completes with existing warnings in `MealLog.tsx` and `MobileSignIn.tsx`.
- Server tests pass, including ingredient matching, cooking ideas and shopping alerts.
- Android debug builds and the shrunken (R8) release code pass, with unit tests for the offline queue (`./gradlew testDebugUnitTest`). Version is 0.21.1 (code 28); offline use has not been checked on a device yet. In 0.20.0, fridge, grocery, alerts, notifications and household were checked on an Android 16 emulator. Google sign-in was checked up to the account sheet and the browser page; completing it needs a real account and a registered signing key.
- Live Gemini requests and production deployment are unverified.
