# FlexDuo

iPhone Duo-style flex mode for the Galaxy Z Fold 8, which shipped without Samsung's Flex Mode.

Half-fold the phone and stand it on a table like a small laptop. A control panel slides over the bottom half, from the hinge down, while the app you're using keeps the top half (video apps keep the video up there). Open the phone flat again and the panel goes away.

## Download

Latest APK: https://github.com/gpguba/FlexDuo/releases/latest/download/FlexDuo.apk

Every push to `main` builds a new APK with GitHub Actions and publishes it as a release.

## The bottom-half panel

- **Touchpad**: slide to move a pointer over the top app, tap to click, two-finger swipe to scroll, hold to long-press, hold then slide to drag. Page up and page down buttons sit on its right edge.
- **Media**: track, artwork, play/pause, previous/next, 10-second jumps and a seek bar for whatever is playing.
- **Quick controls**: volume and brightness sliders, plus Back, Home, Recents and Screenshot.
- **Clock and notifications**: big clock with battery and next alarm, and a notification list (tap to open, X to dismiss).

- **Keyboard panel (every app except media apps)**: a two-thumb split keyboard with the touchpad in the middle. Media apps (YouTube, Netflix, Spotify and other known video/music apps, apps that call themselves audio or video, or the app that is playing) get the media panel instead. The top two rows are always shown: ! @ # $ % ^ & * ( ), then the numbers with a forward Del key. Backspace sits after the dot, and a single space bar runs under the touchpad. #+= switches the letter rows to more symbols. Tap a text box in the top half and type; Enter does Go / Search / Send. The phone's own keyboard stays hidden while it's up. Settings has three defaults: keyboard for everything except media apps (default), keyboard for browsers only, or media controls everywhere. Per app, the chip in Apps (Auto / Keyboard / Media) or the keyboard button at the top of the panel overrides it. Needs Android 13 or later.

On a wide panel the left side shows the touchpad, notifications or clock (tabs at the top), and media and quick controls sit on the right. On a narrow panel every section gets its own tab.

## Setup on the phone

1. Install the APK.
2. Open FlexDuo and tap **Open** next to Accessibility, then turn FlexDuo on. If it's greyed out, open **App info**, tap the ⋮ menu and choose **Allow restricted settings** (Android does this for apps installed from a file).
3. Optional: allow **Notification access** (media info and notifications) and **Change system settings** (brightness slider).
4. Optional: add the **Flex panel** tile to Quick Settings to open or close the panel without folding.

The settings screen shows the live hinge angle, whether the hinge reads as level (laptop) or upright (book), and what happened the last time the panel tried to open.

## Power helper (built-in, like Shizuku)

**Optional.** FlexDuo works without Developer options: apps move into the top half through Android's public `ActivityManager.moveTaskToFront` with pop-up launch bounds (Samsung phones support pop-up windows), and two-finger scrolling flicks the page when you lift your fingers. The helper only adds live scrolling.

FlexDuo can give itself ADB-level access through the phone's own Wireless debugging, with no PC and no extra app. This makes two-finger scrolling live (sent as mouse-wheel events while your fingers move) and lets apps move into a pop-up covering the top half.

1. Turn on Developer options, then Wireless debugging (it needs Wi-Fi).
2. In FlexDuo tap **Pair**, then in Wireless debugging tap **Pair device with pairing code** and type the 6-digit code into FlexDuo's notification. This is needed once.
3. Tap **Start**. The helper keeps running until the phone restarts, even with Wireless debugging off. After the first start FlexDuo grants itself permission to switch Wireless debugging on for a moment, so it can start the helper again by itself after a restart (on Wi-Fi).

How: FlexDuo pairs and connects with [libadb-android](https://github.com/MuntashirAkon/libadb-android), then runs `Helper` from its own APK with `app_process` as the shell user. The helper listens on 127.0.0.1 and only accepts FlexDuo's random token. It injects mouse-scroll events and moves tasks into pop-up mode with the same call the launcher uses.

## How it works

- **Seated pose**: the hinge angle sensor gives how far the phone is open (default 55° to 150° counts as half-folded). Gravity along the hinge tells a level hinge (laptop) from an upright one (book), whichever half holds the accelerometer. The panel opens after the pose holds for about 0.6 s and closes about 0.9 s after it ends.
- **Turning the screen**: the split has to run along the hinge, so the screen must turn with the fold. If auto-rotate doesn't turn it within about a second, FlexDuo turns it itself (an invisible overlay that asks for that orientation) and works out which way is up from gravity. If it ends up upside down, the panel's **Flip** button turns it round and FlexDuo remembers.
- **Floating panel (default)**: on the Fold 8, One UI's split-screen puts apps side by side even in laptop pose, so it can't give app-above-panel. By default the panel is an overlay on the bottom half instead, and your app keeps running underneath.
- **Top-half pop-up**: the panel covers the bottom half, so FlexDuo moves every app into Samsung's pop-up (freeform) mode over exactly the top half, then checks where the window went, fits it to the hinge and logs it under Live status. The whole app stays visible, with nothing hidden under the panel. Unfolding puts it back to full screen. Switch it off in settings.
- **Split-screen (optional)**: Android doesn't let one app resize another, so FlexDuo asks One UI's split-screen to pair your app with the panel. One UI puts the window that starts split-screen on top, so *Swap in* opens a placeholder, opens the panel beside it (panel below), then reopens your app in the placeholder's half. *Auto* tries Swap in, then Beside, Join and the split-screen shortcut, and remembers the first one that leaves the panel at the bottom. If none work, or One UI splits side by side, it switches to the floating panel.
- **Which app**: only real app screens count as "the app you're using", so edge handles and pop-ups (One Hand Operation+, chat heads) don't get paired by mistake.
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
