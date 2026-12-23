# Development feature status

This branch adds fridge inventory and voice input to the first development increment. It is not ready for production release.

| Request | Status |
| --- | --- |
| iOS app and release | Pending. No iOS client or release artifact yet. |
| Android cache and recent apps | Partial. MainActivity now uses singleTask to reuse the app task. Cache cleanup remains pending. Device testing is needed. |
| Weekly vulnerability patches and contributor confirmation email | Not implemented. |
| Model update and monthly approval | Partial. Gemini 4 Hydrogen is the default. Monthly update automation and approval remain pending. |
| Partner collaboration | Pending. |
| Store publishing and signing | Pending. |
| Smart fridge lists and low-stock notifications | Partial. Web and Android inventory supports reorder thresholds and adding low items to groceries. Browser reminders work while the website is open. |
| Cooking and grocery notifications | Partial. Opt-in browser reminders cover planned cooking, low stock, expiry and new stocking while the website is open. Native background notifications remain pending. |
| Multi-device and multi-account cloud sync | Existing clients share a server for a single account. Partner sharing and broader synchronization remain pending. |
| Step-by-step cooking | Added web and Android step views. Web supports arrow keys and read-aloud. Device testing remains pending. |
| Spoken ingredient entry | Added browser and Android speech entry for the inventory name. Users review and save the item. |
| Git release update prompts | Android already checks server releases. Direct GitHub release checks and iOS support remain pending. |
| Food age, expiry reminders and recipe prioritization | Partial. Inventory records expiry dates. Web and Android suggest recipes by matching expiring ingredient names. Browser reminders cover expiry. Native background reminders remain pending. |
| Voice cooking controls | Partial. Web supports voice navigation in supported browsers. Android provides a voice command button. Device testing remains pending. |

## Checks

The web production build and lint completed. The inventory API lifecycle and expiry validation tests passed. Android compilation could not complete because the Android SDK was not configured. Live Gemini requests and device behavior remain unverified.
