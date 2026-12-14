# Hush

Rules for your Android notifications. Every rule reads as a sentence:
“When I get a notification from **[app]** that **[contains …]** **[+ condition]** then **[action]**”.
Hush can mute, cool down, batch, hide, pin or dismiss notifications, read them aloud,
remind you, copy verification codes, give them your own vibration pattern, and clean up
notifications that have been sitting there for hours or days.

Everything Hush reads stays on the phone. It goes online only to check GitHub for a new version and download it (Settings → Updates).

**Status: early version (0.x).** See `CHANGELOG.md` for what each version adds.

## Install
1. On your phone, open the **latest release** on the Releases page and download `Hush-<version>.apk`.
2. Install it (allow installing from your browser when Android asks). From 0.4.0 on, Settings → Updates downloads and installs new versions over the old one.
3. Open Hush and tap **Open settings** to switch on notification access. If the switch is greyed out
   (“Restricted setting”), go to **App info → ⋮ → Allow restricted settings** first. Android does this
   for apps that weren’t installed from the Play Store.

## How muting works
Android plays a notification’s sound before any app gets to see the notification. To mute or change
sounds, Hush uses Android’s “disable notification effects” listener hint: Android stays quiet, and
Hush plays the sound and vibration itself for every notification that should still alert. This only
happens while a rule needs it (Settings → Sound control → Automatic). If Hush stops, Android takes
the sounds back on its own.

## Building
GitHub Actions builds, signs and releases the APK on every push to `main`. Nothing is built locally.
