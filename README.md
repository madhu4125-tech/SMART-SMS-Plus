# SMART SMS+

A simple, privacy-first personal SMS app for Android inspired by Microsoft SMS Organizer — with Gmail-style navigation, true AMOLED Black dark mode, Dual SIM support, smart OTP handling, permanent auto-cleanup, and a built-in GitHub Releases in-place updater.

## Highlights
- **6 top pills:** `All` · `Personal` · `Transactions` · `OTP` · `Promotions` · `Spam`
- **Local-only SMS:** All message storage, search, and sorting stay strictly on your device (no analytics, telemetry, cloud sync, or Play Services). The only network permission is strictly for the user-initiated **Check for Updates** action against GitHub Releases.
- **AMOLED Black + Light theme:** Subtle category-tinted monogram avatars, optional Material You accent (keeps `#000000` in dark mode).
- **Dual SIM ready:** SIM slot badges and per-conversation sender selector.
- **Clean-room original code:** Written from scratch in Kotlin + Jetpack Compose + Material 3.

## Design Docs
- [v1 Design Spec](docs/design-spec.md)
- [Visual Design System](docs/visual-design.md)

## Milestones
- [x] **Milestone 1:** Project scaffold, AMOLED Black / Light theme, 2-step onboarding checklist, batched `Telephony.Sms` → Room sync, basic send/receive, CI & release signing workflows.
- [ ] **Milestone 2:** Hybrid categorization engine (DLT suffix hints, OTP/Transaction rules, `matchReason`), swipe actions with Undo, multi-select & bulk actions, inline OTP copy chips, partial `Select text` copy, 1-tap manual override.
- [ ] **Milestone 3:** Per-category notification channels (silent Promo/Spam), OTP hero notification actions, WorkManager permanent auto-cleanup (star/pin exempt).
- [ ] **Milestone 4:** FTS4 search, Starred view, Rules & Blocked Keywords editor, SAF JSON rule backup/restore, built-in GitHub Releases in-place updater.

## One-Time Release Signing Setup (Browser Only — Google Cloud Shell)
To support **in-place updates** without uninstalling, generate one permanent keystore and store it in GitHub Actions secrets:

1. Open [Google Cloud Shell](https://shell.cloud.google.com/) in your browser and run:
   ```bash
   keytool -genkeypair -v -keystore smartsmsplus-release.jks \
     -alias smartsmsplus -keyalg RSA -keysize 4096 -validity 10000
   base64 -w 0 smartsmsplus-release.jks
   ```
2. Download `smartsmsplus-release.jks` via Cloud Shell's **⋮ → Download** menu and back it up safely with its passwords in your password manager (Cloud Shell removes inactive home directories after ~120 days).
3. In this repo, open **Settings → Secrets and variables → Actions** and add:
   - `SIGNING_KEYSTORE_BASE64` — the single-line output of `base64 -w 0`
   - `SIGNING_KEYSTORE_PASSWORD` — your keystore password
   - `SIGNING_KEY_ALIAS` — `smartsmsplus`
   - `SIGNING_KEY_PASSWORD` — your key password
4. Push any `v*` tag (e.g. `v0.1.0`) to automatically build and publish a signed `SMART-SMS-Plus.apk` + `.sha256` on **GitHub Releases**.
