# Development feature status

The web, backend and Android work is in `main`. The iOS source is retained for future work and its release is on hold.

| Request | Status |
| --- | --- |
| iOS app and release | Draft source is included. Work and store release remain on hold. The client has not been compiled on an Apple toolchain. |
| Android cache and recent apps | Android's launcher activity is `singleTask`. Settings now has a user-confirmed cache clear that removes temporary files and in-memory screen data while retaining account and grocery data. Verify on a device. |
| Weekly vulnerability patches and contributor confirmation email | Not implemented. |
| Model update and monthly approval | Gemini Helium is the default unless overridden by the deployment. Monthly model checking and approval are not implemented. |
| Partner collaboration | Done on web and Android: households with invitations, shared groceries, fridge items and meals showing who added or changed them, and recipes members choose to share. |
| Store publishing and signing | Not done. No signed store artifact or store submission is included. |
| Smart fridge lists and low-stock notifications | Web and Android inventory stores amount, unit, reorder threshold and dates. Low-stock items can be added to groceries. Android and browser reminders are opt-in. |
| Cooking and grocery notifications | Android WorkManager reminders check the cooking plan and fridge when online. Browser reminders run only while the site is open. Notifications require user opt-in and OS permission. Device behavior remains unverified. |
| Multi-device and multi-account cloud sync | Done on web and Android. Data lives in the account on the server. Open devices check `GET /api/sync` every 10 seconds and reload only what changed, including shared household changes. Changes made offline are queued for the Android grocery list only; everything else needs a connection to save. |
| Step-by-step cooking | Web and Android have cooking step views. Web supports keyboard and read-aloud controls. Android has voice controls. Device testing remains. |
| Spoken ingredient entry | Web and Android support speech input for fridge inventory names. Users review and save the recognized name. |
| Git release update prompts | Android checks the GitHub releases API and links to release notes. Web and iOS update prompts are not included here. |
| Food age, expiry reminders and recipe prioritization | Inventory stores expiry dates and web/Android suggest recipes by matching expiring ingredient names. Android reminders include expiry dates. Matching is name-based and needs real-data validation. |

## Checks

- Web production build passes. It reports the existing large JavaScript chunk warning.
- Web lint completes with existing warnings in `MealLog.tsx` and `Recipes.tsx`.
- Inventory API lifecycle and expiry validation tests pass.
- Android debug build passes after the cache-clear change. Version is 0.19.0 (code 25). Sync and household sharing were checked on an Android 16 emulator; store signing has not been validated.
- Live Gemini requests and production deployment are unverified.
