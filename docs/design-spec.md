# SMART SMS+ — v1 Design Spec

> **Goal:** A simple, fast, privacy-first personal SMS app for Android with **SMS Organizer-style** inbox organization, Dual SIM support, transparent hybrid categorization, and in-place updates — local-only SMS processing, with no bloat.

---

## 1. Scope & Principles

- **Local-only SMS & privacy-first:** All SMS reading, categorization, search, and storage stay 100% on-device — zero analytics, zero telemetry, zero cloud sync, zero Play Services / Firebase. Pure AOSP APIs. The **only** network call is a user-initiated, on-demand **"Check for Updates"** action to GitHub Releases (never runs in the background and never sends message or device data).
- **Simple over exhaustive:** Focused strictly on personal SMS organization and daily usability.
- **Clean-room implementation:** Original codebase written from scratch.

### Explicit v1 Non-Goals
- No personal finance dashboard, accounts, spend charts, or cash wallet.
- No MMS media send/receive pipeline or image/video compression (`WAP_PUSH_DELIVER` is implemented only as a minimal stub required for the default SMS role).
- No scam/phishing warning banners or link-interception sheets — **Spam** is strictly a category folder.
- No trash / recycle bin — deletions and scheduled cleanups are **permanent** (with a brief snackbar Undo before committing manual swipe-deletes).
- No scheduled/delayed send, app lock, launcher shortcuts, or multi-language community rule store in v1.

---

## 2. Categories & Views

### 5 Core Inbox Tabs
| Tab | Purpose |
| --- | --- |
| **Personal** | Saved contacts and regular phone numbers (plus fallback for unclassified phone numbers) |
| **Transactions** | Bank alerts, UPI transfers, card debits/credits, wallet updates |
| **OTP** | Verification codes and one-time passwords |
| **Promotions** | Offers, discounts, marketing blasts, newsletters (plus fallback for unclassified alphanumeric senders) |
| **Spam** | Blocked senders, keyword-blocked messages, and obvious junk |

### Quick Views & Navigation
- **`All` pill:** Leading pill in the top horizontal strip (`All · Personal · Transactions · OTP · Promotions · Spam`) showing all conversations across categories.
- **Search:** Instant offline full-text search across sender ID, contact name, and message body, with optional category filter chips.
- **Starred:** Flat view of all starred messages across categories.
- **Unread toggle:** One-tap filter chip to view only unread threads inside the active tab.

---

## 3. Hybrid Categorization Engine

Every incoming and imported message is assigned a single `Category` using this strict priority pipeline:

```mermaid
flowchart TD
    A["Incoming / Imported SMS"] --> B{"Manual sender rule?"}
    B -- Yes --> C["Use user's override category"]
    B -- No --> D{"Blocked sender or keyword?"}
    D -- Yes --> E{"Clear OTP or transaction?"}
    E -- No --> F["Spam"]
    E -- Yes --> G["Safety lift: OTP or Transactions"]
    D -- No --> H{"OTP rule match?"}
    H -- Yes --> I["OTP (+ extract code)"]
    H -- No --> J{"Transaction rule match?"}
    J -- Yes --> K["Transactions"]
    J -- No --> L{"Known contact or phone number?"}
    L -- Yes --> M{"Promo/spam cues?"}
    M -- No --> N["Personal"]
    M -- Yes --> O["Promotions"]
    L -- No --> P{"Promo keywords?"}
    P -- Yes --> Q["Promotions"]
    P -- No --> R["Fallback: Promotions (alphanumeric) / Personal (numeric)"]
```

### Design Details
- **Sender key normalization & DLT header hints (for rule matching & display only):** Android `thread_id` stays untouched so replies never break. For matching rules, strip common whitespace, country codes (for numeric normalization), and carrier/DLT prefix/suffix wrappers (e.g., `VK-HDFCBK-S` → `HDFCBK`) so one override matches a brand across different SMS headers. The inbox displays the clean label (`HDFCBK`) while keeping the raw sender ID visible in conversation details.
  - **India DLT suffix hints** act as a lightweight tie-breaker below manual overrides, blocked rules, and OTP/transaction heuristics: `-P` → Promotional, `-T` → Transactional/OTP, `-S` → Service, `-G` → Government/important updates.
- **Built-in heuristics (original rules):**
  - **OTP:** Matches verification keywords (`OTP`, `verification code`, `one-time password`, `passcode`, `login code`, etc.) paired with a 4–8 digit code regex. Negative guards avoid promotional codes/coupons (e.g., `use code`, `promo`, `discount`, `off`).
  - **Transactions:** Matches debit/credit/transfer cues (`debited`, `credited`, `spent`, `paid`, `received`, `UPI`, `NEFT`, `IMPS`, `ATM`, `a/c`) plus currency tokens (`INR`, `Rs.`, `₹`, `$`, etc.) and numeric amounts. Guarded against OTP mentions and pre-approved loan/credit marketing offers.
  - **Promotions:** Alphanumeric sender headers and marketing cues (`% off`, `cashback`, `sale`, `offer`, `limited time`, `shop now`, `unsubscribe`, `T&C`).
  - **Personal:** Matches a contact in `ContactsContract` or a standard mobile number (e.g., 10-digit / E.164) without strong promo/spam cues.
- **One-tap manual override:** Long-press a thread or tap the overflow menu inside a conversation → **Move to…** (Personal / Transactions / OTP / Promotions / Spam). Offers a single checkbox: *"Also move existing messages from this sender."*
- **Safety lift:** Automatic **Blocked keyword** rules will not hide a genuine OTP or debit/credit alert; only an **explicit manual override** to `Spam` keeps a sender in Spam unconditionally.
- **Transparent match reason ("Why did this land here?"):** The categorizer returns a short human-readable reason (e.g., *"Matched: OTP rule"*, *"Matched: Manual rule (HDFCBK → Transactions)"*, *"Matched: DLT suffix (-P)"*), surfaced inside the thread overflow menu and Rules screen for easy tuning.

---

## 4. Key v1 Features

### 4.1 Default SMS App, Onboarding & Telephony Integration
- Required Android default SMS role components:
  - `SmsDeliverReceiver` (`SMS_DELIVER`)
  - `WapPushDeliverReceiver` (`WAP_PUSH_DELIVER` — minimal no-op stub)
  - `HeadlessSmsSendService` (`RESPOND_VIA_MESSAGE`)
  - `MainActivity` handling `sms:` / `smsto:` intents
- Permissions: `READ_SMS`, `RECEIVE_SMS`, `SEND_SMS`, `READ_CONTACTS`, `READ_PHONE_STATE` (Dual SIM metadata), `POST_NOTIFICATIONS` (API 33+), plus `INTERNET` and `REQUEST_INSTALL_PACKAGES` (strictly for the on-demand **Check for Updates** action).
- **First-launch onboarding card:** Compact 2-step checklist for **Default SMS role** and **Notification permission**, plus a one-line tip to exclude the app from aggressive battery optimization so OTP alerts and auto-cleanup run reliably.
- Full send/receive flow with real carrier delivery status (`Sending` → `Sent` → `Delivered` / `Failed` with tap-to-retry).

### 4.2 Dual SIM Support
- Queries active subscriptions via `SubscriptionManager` (gracefully hides picker on single-SIM devices).
- **Thread & message badges:** Compact pill showing `SIM 1` / `SIM 2` (using the carrier display name or custom short label + subtle slot tint).
- **Composer SIM picker:** Remembers the last-used SIM per conversation, defaulting to the system default SMS SIM for new threads; tapping the SIM chip switches slots before sending.

### 4.3 Category Notification Channels & Smart OTP Alerts
- **Separate notification channels per category:**
  - **Personal, OTP & Transactions** → normal alert/sound by default.
  - **Promotions & Spam** → **silent** by default (Android exposes per-channel sound/toggle controls automatically).
- **Smart OTP notification:** High-priority notification displaying the extracted code prominently with actions:
  - **Copy** (copies code to clipboard and dismisses notification)
  - **Mark Read**
  - **Delete** (permanent delete)
- Optional **Auto-copy OTP** toggle in Settings (off by default for privacy, or opt-in on API 33+ noting Android's clipboard toast).
- Optional **OTP Auto-Delete** retention: `Off` (default) / `24 hours` / `3 days` / `7 days`.

### 4.4 Permanent Auto-Cleanup (WorkManager)
- Periodic background worker (runs once every ~6–12 hours, respecting battery constraints).
- Independent retention controls:
  - **OTP:** `Never` / `24h` / `3d` / `7d`
  - **Promotions:** `Never` / `7d` / `30d` / `90d`
  - **Spam:** `Never` / `7d` / `30d`
- **Hard safety rules:**
  - **Starred messages** and messages inside **pinned threads** are **never** auto-deleted.
  - Enabling any auto-delete option displays a one-time confirmation dialog clearly stating deletions are **permanent**.
  - Deletes from both Android's `Telephony.Sms` provider (so other apps won't re-sync them) and the local Room cache.

### 4.5 Inbox Polish, Conversation UX & Bulk Actions
- **Visual theme (see [visual_design.md](visual-design.md)):** True **AMOLED Black** (`#000000`) dark mode, crisp Light mode, and Follow System. Default blue accent with subtle category-tinted monogram avatars; optional **Material You** wallpaper dynamic-color toggle (Android 12+) preserves `#000000` in dark mode.
- **Sender display & avatars:** Resolves saved contact names (cached in memory/DB) and clean DLT-stripped sender IDs; circular monogram avatars softly color-coded by category.
- **Inbox layout & OTP shortcut:** Gmail-style pill search bar (hamburger drawer + unread filter), leading **`All`** pill + 5 category pills, and a compact inline **`Copy <code>`** chip directly on inbox rows for recent OTPs.
- **Swipe actions on thread rows:**
  - **Swipe Right:** Toggle Read / Unread.
  - **Swipe Left:** Permanent delete (shows a brief ~4-second Snackbar with **Undo** before executing the actual `ContentResolver.delete`).
- **Multi-select & tab bulk actions:** Long-press threads to enter multi-select (**Delete**, **Mark read/unread**, **Move to…**). Each tab's overflow menu also offers **Mark all read**, and **Promotions / Spam** include **Clean up now** (skipping starred messages and pinned threads).
- **Conversation details & links:** Standard Android clickable URLs and phone numbers inside message bubbles, an inline **Copy `<code>`** pill on OTP message bubbles, and a one-line *"Why did this land here?"* entry in the thread overflow menu.
- **Pin, Star & Partial Copy:** Pin important threads to the top of their category tab; long-press individual messages inside a conversation to **Select text** (opens a selectable view using native drag handles to copy any part of the message — e.g., tracking ID, UPI ref, or address), **Copy all**, **Star/Unstar**, or **Delete**.

### 4.6 Local Backup & Restore (Rules & Settings Only)
- Uses Android Storage Access Framework (SAF) — no broad storage permissions needed.
- Exports/imports a compact, versioned JSON file containing:
  - `schema_version` & `exported_at`
  - Manual `sender_rules`
  - `blocked_senders` & `blocked_keywords`
  - Cleanup retention, theme, OTP auto-copy, and SIM label preferences
- Message bodies are **not** included in backup files (they already live in Android's SMS store).

### 4.7 In-Place App Updates (Built-in GitHub Releases Updater)
- **Foundations for zero-reinstall updates:**
  - Permanent `applicationId` (`com.smartsmsplus`) signed with the **same release keystore** on every build (stored in GitHub Actions secrets, never committed to Git; `*.jks` gitignored).
  - Strictly incrementing integer `versionCode` and semver `versionName` (`1.0.0`, `1.0.1`, …) on every release.
  - **Safe Room migrations:** Export schemas to `app/schemas/` and write explicit `Migration(n, n+1)` scripts with tests — never destructive resets on release builds — so updates preserve all rules, stars, pins, and default SMS role.
- **On-demand updater (`Settings → About → Check for Updates`):**
  - Strictly **user-initiated** (never polls in the background and never sends SMS, contacts, or device IDs).
  - Uses plain `HttpURLConnection` (no extra HTTP SDK bloat) to fetch `api.github.com/repos/<owner>/<repo>/releases/latest`.
  - Compares the latest `tag_name` against the installed version; if newer, shows release notes and a **Download & Update** button.
  - Downloads the APK to app cache, verifies its `.sha256` checksum (if attached to the release), checks `canRequestPackageInstalls()` (guiding the user to Android's *"Install unknown apps"* toggle if needed), and launches the system package installer via `FileProvider` for a clean **in-place update**.
  - *Repository visibility:* Confirmed **public** (`madhu4125-tech/SMART-SMS-Plus`) — works directly with zero tokens and unlimited GitHub Actions minutes. (No personal data or signing secrets are ever committed.)
- **CI Release Pipeline (`.github/workflows/release.yml`):**
  - Pushing a `v*` tag builds the signed release APK + `.sha256` file and attaches both to a GitHub Release (local dev builds can also update in place via `adb install -r`).

---

## 5. Data Model

### Room Database (`smart_sms.db`, schema v1)

```mermaid
erDiagram
    THREADS {
        long threadId PK
        string rawAddress
        string normalizedSender
        string displayName
        string category
        string snippet
        long lastMessageAt
        int unreadCount
        boolean isPinned
        int preferredSubId
    }
    MESSAGES {
        long smsId PK
        long threadId FK
        string address
        string body
        long timestamp
        int direction
        int status
        boolean isRead
        boolean isStarred
        int subId
        string category
        string otpCode
        string matchReason
    }
    SENDER_RULES {
        string normalizedSender PK
        string category
        long updatedAt
    }
    BLOCKED_KEYWORDS {
        long id PK
        string keyword
        boolean isRegex
        long createdAt
    }

    THREADS ||--o{ MESSAGES : contains
```

- **FTS search table:** `messages_fts` (Room `@Fts4` virtual table indexed on `address`, `body`, and synced `displayName` for instant offline search).
- **Preferences (`DataStore`):**
  - `theme_mode` (`SYSTEM` | `LIGHT` | `DARK`)
  - `otp_auto_copy` (`Boolean`)
  - `otp_retention_hours` (`Int`, `0` = never)
  - `promo_retention_days` (`Int`, `0` = never)
  - `spam_retention_days` (`Int`, `0` = never)
  - `last_sync_timestamp` (`Long`)
  - `sim_label_overrides` (`Map<Int, String>`)

---

## 6. Tech Stack & Package Structure

- **Language & UI:** Kotlin, Jetpack Compose, Material 3, Navigation Compose
- **Architecture:** Single-module MVVM + Repository + `StateFlow`
- **Persistence:** Room (+ FTS4), Jetpack DataStore
- **Background work:** WorkManager
- **Concurrency:** Kotlin Coroutines / Flow
- **SDK targets:** `minSdk = 26` (Android 8.0), `targetSdk = 35` (or latest stable SDK installed)
- **Dependency injection:** Lightweight manual `AppContainer` (no Hilt/Dagger overhead for a simple v1 personal app)

```text
app/src/main/kotlin/com/smartsmsplus/
├── SmartSmsApp.kt                  # AppContainer & WorkManager scheduling
├── MainActivity.kt                 # Single-activity Compose host + sms: intents
├── data/
│   ├── db/                         # Room DB, DAOs, entities, FTS table
│   ├── prefs/                      # DataStore preferences repository
│   ├── telephony/                  # Telephony.Sms sync, ContactResolver, SimManager
│   ├── backup/                     # JSON export/import via SAF
│   └── updater/                    # On-demand GitHub Releases checker & FileProvider installer
├── domain/
│   ├── model/                      # Category, SmsMessage, ThreadSummary, SenderRule
│   ├── categorizer/                # Normalizer, RuleEngine, OtpExtractor
│   └── cleanup/                    # CleanupPolicy evaluator
├── sms/
│   ├── SmsDeliverReceiver.kt       # Default SMS incoming receiver
│   ├── WapPushDeliverReceiver.kt   # Minimal default-role stub
│   ├── HeadlessSmsSendService.kt   # Minimal default-role stub
│   └── SmsSender.kt                # Dual-SIM aware send + status receivers
├── notification/
│   ├── SmsNotifier.kt              # Category-aware + OTP hero notifications
│   └── NotificationActionReceiver.kt # Copy OTP, Mark Read, Delete actions
├── work/
│   └── AutoCleanupWorker.kt        # Periodic permanent cleanup worker
└── ui/
    ├── theme/                      # Material You + category accent colors
    ├── components/                 # Avatars, SIM badge, swipe rows, category chips
    ├── inbox/                      # 5-tab inbox, pinned rows, unread filter
    ├── conversation/               # Thread view, composer + SIM picker, star/move
    ├── search/                     # FTS search + category filter chips
    ├── starred/                    # Starred messages view
    ├── rules/                      # Manual sender overrides & blocked keywords
    └── settings/                   # Retention, OTP, theme, backup/restore
```

---

## 7. Key Edge Cases

1. **Permanent delete permissions:** Android only permits `ContentResolver.delete` on `Telephony.Sms` when SMART SMS+ is the active default SMS app. Show a calm banner prompting default-role selection if revoked, and disable auto-cleanup gracefully when not default.
2. **Initial inbox import:** First launch imports existing SMS from `Telephony.Sms` in batched chunks (e.g., 500 messages/batch on `Dispatchers.IO`) with a lightweight progress indicator so large inboxes stay responsive.
3. **Dual SIM fallback:** Some devices return `-1` or stale `sub_id` values on historical messages; handle gracefully by hiding the badge when unknown and falling back to `SmsManager.getDefaultSmsSubscriptionId()` when sending.
4. **Thread category resolution:** A thread with mixed history (e.g., bank alert + OTP from the same sender) keeps the full conversation intact, is placed by its **latest message's category**, and the **OTP** tab always surfaces recent OTP messages/threads so codes are never buried.
5. **Swipe-delete safety:** Delay `ContentResolver.delete` until the ~4-second Snackbar dismisses without clicking **Undo**; if the app backgrounds before timeout, flush pending deletes safely.

---

## 8. v1 Build Milestones

1. **Scaffold & Telephony Core:** Project setup, Compose/Material 3 theme, 2-step onboarding checklist (default SMS + notifications + battery tip), batched `Telephony.Sms` → Room sync, basic send/receive.
2. **Categorization & 5-Tab Inbox:** Sender normalizer with DLT suffix hints, `RuleEngine` + `OtpExtractor` + `matchReason` (with JUnit tests), 5 category tabs, avatars, swipe actions with Undo, multi-select & tab bulk actions, pin/star, inline OTP copy chip, clickable links/phones, 1-tap manual override.
3. **Dual SIM, Notifications & Cleanup:** `SubscriptionManager` SIM badges & composer picker, per-category notification channels (silent Promo/Spam), OTP hero notification actions, `AutoCleanupWorker` with starred/pinned protection.
4. **Search, Rules, Backup & In-Place Updates:** FTS4 search + filters, Starred screen, Rules/Blocked Keywords editor, SAF JSON export/import, `app/schemas/` export, built-in **Check for Updates** screen (`FileProvider` + `.sha256` verification), signed GitHub Actions release workflow, final polish & APK build.

---

## 9. Planned for v1.1 (Out of Scope for v1)

- **Delayed / Undo send** (3–5 second cancel window before sending).
- **App lock** (`BiometricPrompt` / device screen lock).
- **Encrypted rule backup** (password-protected JSON).
- **Deliveries, Bills & Travel** smart card/category.
- **Faster read-OTP cleanup** (e.g., auto-delete 1 hour after copying or reading).
