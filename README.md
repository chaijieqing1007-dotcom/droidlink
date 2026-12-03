# DroidLink (Android)

DroidLink is a Kotlin and Jetpack Compose Android application for peer-to-peer screen sharing and remote device control over WebRTC.

## Features

- **Host Mode (`ScreenShareService` & `RemoteControlAccessibilityService`)**:
  - Captures and streams the device screen via `MediaProjection` and WebRTC (`stream-webrtc-android`).
  - Connects to a WebSocket signaling room with optional PIN authentication.
  - Receives remote `tap`, `swipe`, `global` (`back`, `home`, `recents`, `notifications`), and `text` commands over the WebRTC `control` DataChannel and dispatches them via Android `AccessibilityService`.
- **Viewer Mode (`ViewerSessionManager` & `ViewerScreen`)**:
  - Joins a signaling room as a viewer to receive the host's live WebRTC video stream.
  - Translates touch taps and swipe gestures on the video viewport into normalized DataChannel control events.
  - Provides remote navigation controls (`Back`, `Home`, `Recents`, `Alerts`) and remote text input.

## Requirements & Notes

- Requires connecting both Host and Viewer devices to a compatible WebSocket signaling server (defaults to the configured signaling endpoint; customizable in-app).
- Host mode requires enabling the DroidLink Accessibility Service and granting screen capture permission (`MediaProjection`).
