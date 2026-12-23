# Development feature status

This branch is an initial development increment. It is not ready for production release.

| Request | Status |
| --- | --- |
| iOS app and release | Pending. No iOS client or release artifact yet. |
| Android cache and recent apps | Partial. MainActivity now uses singleTask to reuse the app task. Cache cleanup remains pending. Device testing is needed. |
| Weekly vulnerability patches and contributor confirmation email | Not implemented. |
| Model update and monthly approval | Partial. Gemini 4 Hydrogen is the default. Monthly update automation and approval remain pending. |
| Partner collaboration | Pending. |
| Store publishing and signing | Pending. |
| Smart fridge lists and low-stock notifications | Partial. Web suggestions use preparation age and projected remaining weight. Users can add low-stock preparations to groceries. Notifications and Android support remain pending. |
| Cooking and grocery notifications | Pending. |
| Multi-device and multi-account cloud sync | Existing clients share a server for a single account. Partner sharing and broader synchronization remain pending. |
| Step-by-step cooking | Added web and Android step views. Web supports arrow keys and read-aloud. Device testing remains pending. |
| Spoken ingredient entry | Pending. |
| Git release update prompts | Android already checks server releases. Direct GitHub release checks and iOS support remain pending. |
| Food age, expiry reminders and recipe prioritization | Partial. Web highlights older batches and preparations. Item-specific expiry, notifications and recipe ranking remain pending. |

## Checks

The web production build and lint completed. Lint reported existing warnings. Python importer compilation and a mocked model fallback check passed. Android compilation could not be completed in this environment. Live Gemini requests and device behavior remain unverified.
