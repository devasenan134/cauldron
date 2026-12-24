# Development feature status

This branch adds a local-first iOS client and Android kitchen reminders to the earlier development increments. It is not ready for production release.

| Request | Status |
| --- | --- |
| iOS app and release | Partial. SwiftUI project with local recipes, planning, fridge, groceries, cooking mode and reminders. Apple toolchain testing and release remain pending. |
| Android cache and recent apps | Partial. MainActivity now uses singleTask to reuse the app task. Cache cleanup remains pending. Device testing is needed. |
| Weekly vulnerability patches and contributor confirmation email | Not implemented. |
| Model update and monthly approval | Partial. Gemini 4 Hydrogen is the default. Monthly update automation and approval remain pending. |
| Partner collaboration | Pending. |
| Store publishing and signing | Pending. |
| Smart fridge lists and low-stock notifications | Partial. Web and Android inventory supports reorder thresholds and adding low items to groceries. Browser reminders work while the website is open. |
| Cooking and grocery notifications | Partial. Android adds opt-in periodic kitchen reminders. iOS schedules local cooking and expiry reminders and shows low-stock and stocking notices on entry. Device testing remains pending. |
| Multi-device and multi-account cloud sync | Partial. Android and web share a server for one account. iOS supports manual JSON backup transfer through Files, including iCloud Drive. Automatic iOS sync and partner sharing remain pending. |
| Step-by-step cooking | Added web and Android step views. Web supports arrow keys and read-aloud. Device testing remains pending. |
| Spoken ingredient entry | Added browser and Android speech entry for the inventory name. Users review and save the item. |
| Git release update prompts | Android checks versioned GitHub releases and offers a link. iOS checks releases tagged ios-v and offers a link. Device testing remains pending. |
| Food age, expiry reminders and recipe prioritization | Partial. Inventory records expiry dates. Web and Android suggest recipes by matching expiring ingredient names. Browser reminders cover expiry. Native background reminders remain pending. |
| Voice cooking controls | Partial. Web supports voice navigation in supported browsers. Android provides a voice command button. Device testing remains pending. |

## Checks

The web production build and lint completed. Inventory API tests passed. Android debug assembly passed. iOS requires an Apple toolchain for compilation and testing. Live Gemini requests and device behavior remain unverified.
