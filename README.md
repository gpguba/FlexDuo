# FlexDuo

iPhone Duo-style flex mode for the Galaxy Z Fold 8, which shipped without Samsung's Flex Mode.

Half-fold the phone and stand it on a table like a small laptop. The app you're using moves to the top half, and a control panel fills the bottom half. Open the phone flat again and the app goes back to full screen.

## Download

Latest APK: https://github.com/gpguba/FlexDuo/releases/latest/download/FlexDuo.apk

Every push to `main` builds a new APK with GitHub Actions and publishes it as a release.

## The bottom-half panel

- **Touchpad**: slide to move a pointer over the top app, tap to click, two-finger swipe to scroll, hold to long-press, hold then slide to drag. Page up and page down buttons sit on its right edge.
- **Media**: track, artwork, play/pause, previous/next, 10-second jumps and a seek bar for whatever is playing.
- **Quick controls**: volume and brightness sliders, plus Back, Home, Recents and Screenshot.
- **Clock and notifications**: big clock with battery and next alarm, and a notification list (tap to open, X to dismiss).

On a wide panel the left side shows the touchpad, notifications or clock (tabs at the top), and media and quick controls sit on the right. On a narrow panel every section gets its own tab.

## Setup on the phone

1. Install the APK.
2. Open FlexDuo and tap **Open** next to Accessibility, then turn FlexDuo on. If it's greyed out, open **App info**, tap the ⋮ menu and choose **Allow restricted settings** (Android does this for apps installed from a file).
3. Optional: allow **Notification access** (media info and notifications) and **Change system settings** (brightness slider).
4. Optional: add the **Flex panel** tile to Quick Settings to open or close the panel without folding.

The settings screen shows the live hinge angle, whether the hinge reads as level (laptop) or upright (book), and what happened the last time the panel tried to open.

## How it works

- **Seated pose**: the hinge angle sensor gives how far the phone is open (default 55° to 150° counts as half-folded). Gravity along the hinge tells a level hinge (laptop) from an upright one (book), whichever half holds the accelerometer. The panel opens after the pose holds for about 0.6 s and closes about 0.9 s after it ends.
- **Split-screen**: Android doesn't let one app resize another, so FlexDuo asks One UI's split-screen to pair your app with the panel. *Auto* tries three ways (launch the panel next to the current app, have the panel reopen your app next to it, or the split-screen shortcut), checks which one worked and remembers it. If none work, the panel floats over the bottom half instead.
- **Touchpad**: an accessibility service draws the pointer and sends taps and swipes to the top app. Android cancels a touch in progress when a service injects one, so each gesture is sent when you lift your finger.
- **Per-app list**: switch flex mode off for apps where you don't want it.

Nothing leaves the phone. The accessibility service only listens for which app is in front; it doesn't read screen content.

## Layout

- `app/src/main/java/com/gerf/flexduo/`
  - `FlexService.java`: accessibility service. Posture, foreground app, split-screen attempts, pointer and gestures
  - `Posture.java`: hinge angle + gravity to Closed / Seated / Book / Flat
  - `PanelActivity.java`, `PanelView.java`: the bottom-half panel (split-screen window or floating overlay)
  - `TouchpadView.java`, `CursorView.java`, `MediaCard.java`, `ControlsView.java`, `NotifsView.java`, `ClockView.java`: panel parts
  - `NotifListener.java`: notification listener (also unlocks media sessions)
  - `MainActivity.java`, `AppsActivity.java`, `FlexTile.java`: settings, per-app list, Quick Settings tile
- `app/flexduo.keystore`: signing key kept in the repo so each build installs over the previous one (not a secret; don't reuse it)
