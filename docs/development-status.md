# Development feature status

This pull request proposes the web, backend and Android work below for review into `main`. iOS work is on hold at the user's request. The PR is not a production release.

| Request | Status |
| --- | --- |
| iOS app and release | On hold. The existing draft client is outside this PR and has not been prepared for store release. |
| Android cache and recent apps | Android's launcher activity is `singleTask`. Settings now has a user-confirmed cache clear that removes temporary files and in-memory screen data while retaining account and grocery data. Verify on a device. |
| Weekly vulnerability patches and contributor confirmation email | Not implemented. |
| Model update and monthly approval | Gemini 4 Hydrogen is the default in the earlier merged model PR. Monthly model checking and approval are not implemented. |
| Partner collaboration | Not implemented. |
| Store publishing and signing | Not done. No signed store artifact or store submission is included. |
| Smart fridge lists and low-stock notifications | Web and Android inventory stores amount, unit, reorder threshold and dates. Low-stock items can be added to groceries. Android and browser reminders are opt-in. |
| Cooking and grocery notifications | Android WorkManager reminders check the cooking plan and fridge when online. Browser reminders run only while the site is open. Notifications require user opt-in and OS permission. Device behavior remains unverified. |
| Multi-device and multi-account cloud sync | Existing signed-in clients use the shared backend for one account. Partner sharing and broader multi-account sync are not implemented. |
| Step-by-step cooking | Web and Android have cooking step views. Web supports keyboard and read-aloud controls. Android has voice controls. Device testing remains. |
| Spoken ingredient entry | Web and Android support speech input for fridge inventory names. Users review and save the recognized name. |
| Git release update prompts | Android checks the GitHub releases API and links to release notes. Web and iOS update prompts are not included here. |
| Food age, expiry reminders and recipe prioritization | Inventory stores expiry dates and web/Android suggest recipes by matching expiring ingredient names. Android reminders include expiry dates. Matching is name-based and needs real-data validation. |

## Checks

- Web production build passes. It reports the existing large JavaScript chunk warning.
- Web lint completes with existing warnings in `MealLog.tsx` and `Recipes.tsx`.
- Inventory API lifecycle and expiry validation tests pass.
- Android debug build passes after the cache-clear change. Version is 0.16.0 (code 22). No device or store-signing validation has been performed.
- Live Gemini requests and production deployment are unverified.
