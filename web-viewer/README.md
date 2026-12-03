# DroidLink Web Viewer

Browser-based WebRTC Viewer for controlling an Android device running **DroidLink Host Mode**.

## Quick Start (Local Browser)

Firebase Google Sign-In requires HTTP/HTTPS (`file://` is blocked by browser auth origins):

```bash
cd web-viewer
python3 -m http.server 8080
```

Then open **http://localhost:8080** in Chrome/Edge/Safari:

1. Select **Firebase Cloud** (default) and click **Sign in with Google**.
2. Enter the same **Room ID** and optional **Room PIN** shown in the DroidLink Android Host app.
3. Click **Connect to Room** and interact with the phone screen using mouse clicks/drags or touch gestures.

## Optional: Deploy to Firebase Hosting

If you have Firebase CLI installed and logged into `droidlink-p2p`:

```bash
firebase deploy --only hosting --project droidlink-p2p
```
