# Watch Bridge — Samsung → Apple Watch Ultra 2

Forwards your Galaxy S26 Ultra's notifications to your Apple Watch through your iPhone, and lets you reply from the watch.

```
S26 Ultra (Watch Bridge) ──► ntfy.sh ──► iPhone (ntfy app) ──► Apple Watch Ultra 2
        ▲                                                          │
        └──────────── reply / ring / battery buttons ◄─────────────┘
```

## What it does
- Forwards notifications from the apps you pick (WhatsApp, SMS, email, missed calls, etc.)
- Incoming-call alerts on the watch
- Quick-reply buttons on messages (e.g. "OK", "On my way"); the reply goes out from the Samsung
- "Mark read" button when the app offers one
- Low-battery alert for the Samsung
- "Ring my Samsung" and "Battery status" from the watch (Shortcuts)
- Skips repeated and ongoing notifications (music, downloads, etc.)

---

## Build the APK: option A, Android Studio (Windows/Mac)
1. Install **Android Studio** (free) from developer.android.com/studio.
2. Unzip `WatchBridge.zip` → Android Studio → **Open** → select the `WatchBridge` folder.
3. Wait for "Gradle sync" to finish. The first time takes 5–10 minutes because it downloads the SDK.
4. Menu **Build → Build App Bundle(s) / APK(s) → Build APK(s)**.
5. Click **locate** in the popup. The file is `app/build/outputs/apk/debug/app-debug.apk`.

## Build the APK: option B, GitHub (nothing to install)
1. Create a free GitHub account → **New repository** (private is fine) → **uploading an existing file**.
2. Drag in *everything inside* the `WatchBridge` folder, including the `.github` folder, then click **Commit**.
   (If the `.github` folder doesn't upload, create the file `.github/workflows/build.yml` with "Add file → Create new file" and paste its contents.)
3. Open the **Actions** tab. "Build APK" runs automatically and takes about 5 minutes.
4. Open the finished run and download **WatchBridge-apk** under *Artifacts*. Unzip it to get the `.apk`.

---

## Install on the S26 Ultra
1. Copy the APK to the phone and tap it. Allow "Install unknown apps" for your file manager when asked.
2. Open **Watch Bridge**:
   - Tap **1 · Allow notification access** → turn on Watch Bridge.
     - If it's greyed out or says *Restricted setting*: go to Settings → Apps → Watch Bridge → ⋮ (top right) → **Allow restricted settings**, then try again.
   - Tap **2 · Allow running in background** → Allow.
   - Samsung extra (important): Settings → Battery → Background usage limits → **Never sleeping apps** → add Watch Bridge.

## Set up the iPhone (keep the watch paired to it as normal)
1. Install **ntfy** from the App Store and allow notifications.
2. In ntfy tap **+**, enter the topic shown in Watch Bridge, and tap Subscribe.
3. iPhone **Watch** app → Notifications → **ntfy** → Mirror iPhone Alerts.
4. In Watch Bridge tap **Save + send test to watch**. You should feel it on your wrist in a second or two.
5. Tap **📳 Ring phone** on the test notification to check the way back.

## Optional: Apple Watch Shortcuts
Use these if the reply buttons don't show on the watch, or if you just want them handy.
In the iPhone **Shortcuts** app → new shortcut → action **Get Contents of URL** → paste a URL copied from Watch Bridge → in the shortcut's settings turn on **Show on Apple Watch**.
- *Ring my Samsung*: paste the ring URL.
- *Battery*: paste the status URL.
- *Reply to last message*: **Dictate Text** → **URL Encode** → **Get Contents of URL** with the reply URL + the encoded text at the end.

---

## Good to know
- **Privacy:** ntfy.sh is a public relay. Your random topic name works like a password, so don't share it. Messages are not end-to-end encrypted. Untick sensitive apps (banking/OTP) in *Choose apps*, or run your own ntfy server later.
- **Limits:** the free ntfy.sh service has daily message limits. If you hit them, forward fewer apps or use an ntfy account/your own server.
- The iPhone must be switched on with internet. It doesn't have to be next to you, because the Ultra 2 gets mirrored alerts over Wi-Fi/cellular too.
- Replies work for apps that offer "Reply" in their Samsung notification (WhatsApp, Messages, Telegram, Gmail, etc.).
- After rebooting the Samsung, open Watch Bridge once if "Listener running" isn't ✅.

## Code map
| File | What it does |
|---|---|
| `ForwarderService.kt` | Reads notifications, forwards them, receives watch commands, battery alert, ring |
| `Ntfy.kt` | Sends to ntfy + builds the watch buttons |
| `ReplyStore.kt` | Remembers recent notifications so watch buttons can reply to them |
| `Prefs.kt` | Settings |
| `MainActivity.kt` / `AppsActivity.kt` | Settings screen / app picker |
