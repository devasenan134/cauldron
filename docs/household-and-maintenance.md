# Households and maintenance

## Shared households

Open Settings → Shared household on the website or Android. Create a household and invite your partner using their Google account email. Your partner signs in and accepts the invitation. An invitation also permits sign-in on an invite-only server, unless the email is blocked.

Members can edit shared groceries, fridge items and meals. Changes show on open devices within about 10 seconds. The owner can revoke invitations, remove members or delete the household. Members can leave. Changes use revision checks to prevent overwriting someone else's edits.

Use **Copy my personal lists** to share a snapshot of your own groceries, fridge inventory and upcoming meals. Copies are visible and editable by all members. They remain independent of the original personal lists. Repeating the copy skips items already copied. Deleting a shared copy allows it to be copied again. Personal recipes and account data are never copied.

To share one of your own recipes, open it and choose **Share with household**. Members can cook, plan and copy it, but only you can change it. Changes you make reach them within seconds. Stop sharing at any time; leaving or deleting the household also stops it. Copies members made, and meals they already planned with it, stay with them. A shared recipe shows the names of any prepped ingredients it uses.

Kitchen notifications are opt-in under Settings, on the website and on Android. Once a day they say what to buy for the meals planned in the next three days and what to use before it expires. They also cover today's cooking and changes to shared groceries and fridge items (Android). Android checks about every six hours in the background and can be delayed by the phone's power settings. The website sends them from 9 in the morning, even when it's closed, as long as you stay signed in there. On an iPhone or iPad, add Cauldron to the Home Screen first and turn them on there.

## Approval workflows

The weekly workflow audits Python and web dependencies and proposes eligible lockfile fixes in a pull request. Python fixes are limited to the installed minor version, with calendar-versioned Certifi updates allowed within the same year. Unfixed or larger-version advisories are printed for manual review. Gradle updates are proposed weekly by Dependabot. Enable GitHub Dependabot security updates for advisory-driven Gradle fixes. A weekly reminder workflow checks open Dependabot pull requests and emails the designated reviewer when SMTP is configured.

The monthly workflow queries the Gemini model list using the configured API key. It proposes a higher numbered Neon model only when it supports `generateContent`. New model families require manual evaluation. Review pricing, quality, availability and any deployment environment overrides before merging.

Configure GitHub Actions with these values

* Repository variable `CAULDRON_MAINTAINER` for the reviewing GitHub login. The default is `devasenan134`.
* Repository secrets `MAINTENANCE_EMAIL_TO`, `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD` and `SMTP_FROM` for approval emails. Port 465 uses implicit TLS, and other ports use STARTTLS.
* Repository secret `GEMINI_API_KEY` for model discovery. Use an API-restricted key.

Allow GitHub Actions to create pull requests in repository settings. When SMTP is absent, the workflows still request a GitHub review and log that email was not sent. GitHub email notifications depend on the reviewer's notification settings.

The CODEOWNERS file requests review from the main contributor. To enforce approval, configure a branch ruleset for `main` requiring pull requests and code-owner approval, and restrict bypass rights. Repository administrator access is needed to configure these settings. The workflows never merge their own pull requests.

## Production rollout

Back up the SQLite database before deploying. The new household tables are created on startup. Build and restart the production container using the existing deployment procedure in SELF_HOSTING.md. Check `/api/health`, sign in and verify an invitation from a second account before announcing the release.

The optional production workflow runs on pushes to main once an administrator sets repository variable `CAULDRON_PRODUCTION_DEPLOY=enabled` and `PRODUCTION_DEPLOY_DIR` to the absolute checkout path. Configure the production environment secrets `PRODUCTION_SSH_HOST`, `PRODUCTION_SSH_USER`, `PRODUCTION_SSH_KEY` and `PRODUCTION_SSH_KNOWN_HOSTS`. The last value must contain the verified SSH host key. The server needs a clean main checkout, Git access, Docker Compose, curl and permission to run them. The workflow backs up the running SQLite database, builds the container and checks the local health endpoint. Configure production environment protection as appropriate.

The default Gemini model is `gemini-helium`, then `gemini-4-hydrogen` and `gemini-3.5-flash-lite`. A configured `CAULDRON_GEMINI_MODEL` environment variable overrides it. Check model access and pricing with the production API key before changing that setting.
