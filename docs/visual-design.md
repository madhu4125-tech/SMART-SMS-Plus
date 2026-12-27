# SMART SMS+ — Visual Design System

> **Direction:** SMS Organizer clarity + Gmail-style navigation + subtle category-tinted monogram avatars + true **AMOLED Black** dark mode (with a matching clean Light mode).

---

## 1. UI Mockups

> *Note:* Inbox mockups show mixed rows so you can preview all category avatar tints together. In the real app, no account/profile icon appears (offline-only), and the composer stays minimal (SIM chip + text input + send).

````carousel
![AMOLED Black Inbox — Gmail-style search bar, scrollable category pills, tinted monograms, Dual SIM badges, and inline OTP copy chip](mockups/inbox-amoled.jpg)
<!-- slide -->
![AMOLED Black Conversation — Clean header with raw DLT sender ID, inline OTP Copy pill, clickable link, delivery ticks, and Dual SIM composer selector](mockups/conversation-amoled.jpg)
<!-- slide -->
![Light Mode Inbox — Crisp white background, tonal surfaces, and pastel category monogram avatars](mockups/inbox-light.jpg)
````

---

## 2. Color Tokens

### Surfaces & Core Accents
| Token | AMOLED Dark | Light Mode | Usage |
| --- | --- | --- | --- |
| `background` | `#000000` (pure black) | `#FFFFFF` | Main inbox & conversation canvas |
| `surfaceContainer` | `#121417` | `#F1F4F8` | Top search bar, composer bar, bottom sheets |
| `surfaceBubbleIn` | `#16181C` | `#F1F4F8` | Incoming SMS bubble |
| `surfaceBubbleOut` | `#133A63` | `#D7E7FF` | Outgoing SMS bubble |
| `outlineSubtle` | `#1F2329` | `#E3E7EE` | Hairline dividers & inactive pill borders |
| `textPrimary` | `#F1F3F5` | `#14171A` | Sender names, unread previews, body text |
| `textSecondary` | `#9AA0A6` | `#5F6368` | Read previews, timestamps, metadata |
| `primaryAccent` | `#4C9AFF` | `#1A73E8` | Active tab tint, unread dot, FAB, links |

*Optional toggle in Settings:* Follow **Material You** wallpaper dynamic colors (Android 12+) instead of the default blue accent, while keeping `#000000` AMOLED background in dark mode.

### Category Monogram Avatar Tints
| Category | Dark Fill / Glyph | Light Fill / Glyph | Visual Intent |
| --- | --- | --- | --- |
| **Personal** | `#162E47` / `#7CB9FF` | `#DCEBFF` / `#1456A8` | Friendly & familiar |
| **Transactions** | `#123326` / `#66D9A3` | `#D8F3E5` / `#0D6E43` | Calm money clarity |
| **OTP** | `#3B2908` / `#FFC04D` | `#FFEDC2` / `#9A5B00` | Quick visual pop for codes |
| **Promotions** | `#2B1B3D` / `#C999FF` | `#EFE3FF` / `#6A2C91` | Distinct from personal/bank |
| **Spam** | `#22252A` / `#9AA0A6` | `#E9ECEF` / `#5F6368` | Quiet & receding |

---

## 3. Navigation & Layout Anatomy

- **Top bar (Gmail-style):**
  - Rounded pill search bar (`Search messages`)
  - Left: **Hamburger menu** → Navigation drawer with **Starred**, **Rules & Blocked**, **Backup & Restore**, and **Settings**
  - Right: **Unread filter** toggle icon (no profile avatar — offline-only)
- **Category pill strip (scrollable horizontal):**
  - `All` · `Personal` · `Transactions` · `OTP` · `Promotions` · `Spam` *(with tiny unread count badges when > 0)*
- **Thread row:**
  - `44dp` circular monogram avatar (subtle category tint + first letter of clean sender name; small pin badge when pinned)
  - Row 1: Bold clean sender name (`HDFCBK`, `Ananya Sharma`) + compact `SIM 1` / `SIM 2` pill + right-aligned timestamp
  - Row 2: Single-line message preview + bright unread dot on right
  - OTP threads with a recent extracted code show a compact inline **`Copy <code>`** pill below the preview (also shown on OTP bubbles inside conversations and notifications)
- **Swipe affordances:**
  - **Swipe Right:** Mark read / unread (soft blue background + envelope icon)
  - **Swipe Left:** Permanent delete (muted crimson `#7A1F24` / `#D93025` + trash icon, followed by ~4s Snackbar **Undo**)
- **Floating Action Button:** Rounded-square Material 3 compose button (bottom-right)
- **Message partial copy (`Select text`):** Long-pressing a bubble offers **Select text** alongside Copy all / Star / Delete, opening a clean `surfaceContainer` dialog with selectable text and native drag handles so you can copy any snippet (order ID, UPI ref, address) without conflicting with bubble gestures.

---

## 4. Typography & Spacing

- **Font:** System sans-serif (`Roboto` / Android default variable font) — crisp, zero APK size bloat, respects user font scaling.
- **Scale:** Sender title `16sp` SemiBold (unread) / Medium (read) · Preview `14sp` · Metadata/SIM pill/timestamps `11–12sp` · Message body `15sp` (comfortable line height `21sp`) · OTP code `16sp` tabular numerals (`tnum`) so digits align cleanly.
- **Corner radii:** Search pill `28dp` · Category pills `20dp` · Message bubbles `18dp` (tighter `4dp` corner on the sender side for grouping) · FAB `16dp`.
