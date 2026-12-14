# NewPilot (Local SOCKS5 TUN VPN Client)

## How to Build the APK
1. Extract `AutoPilot.apk` (rename to `AutoPilot.zip`) and copy `lib/arm64-v8a/libhev-socks5-tunnel.so` into `app/src/main/jniLibs/arm64-v8a/`.
2. Either open this folder in **Android Studio** and click **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**, OR push this folder to a **GitHub** repository (`main` branch).
3. If pushed to GitHub, open the **Actions** tab, wait ~2 minutes for **Build NewPilot APK** to complete, and download `app-debug.apk` under **Artifacts**.
