# DroidLink Web Viewer

Browser-based WebRTC Viewer for controlling an Android device running **DroidLink Host Mode**.

## GitHub Pages Deployment

1. Push this repository to GitHub (the workflow at `.github/workflows/deploy-pages.yml` automatically deploys `web-viewer/`).
2. In your GitHub repository, open **Settings -> Pages** and set **Source** to **GitHub Actions**.
3. Open **Firebase Console (`droidlink-p2p`) -> Authentication -> Settings -> Authorized domains** and add your GitHub Pages domain (for example `chaijieqing1007-dotcom.github.io`) so Google Sign-In works on GitHub Pages.
4. Open your published URL (`https://<username>.github.io/<repo>/`), sign in with Google, enter the same Room ID & PIN as your Android Host, and tap **Connect to Room**.

## Quick Start (Local Browser)

Firebase Google Sign-In requires HTTP/HTTPS (`file://` is blocked by browser auth origins):

```bash
cd web-viewer
python3 -m http.server 8080
```

Then open **http://localhost:8080**.

## Optional: Deploy to Firebase Hosting

```bash
firebase deploy --only hosting --project droidlink-p2p
```
