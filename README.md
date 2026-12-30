# TrueFrameRate

Automatic refresh rate matching for NVIDIA Shield TV on Android 11. TrueFrameRate notices each video's
real frame rate and switches the TV to match, then switches back when you're done.

TrueFrameRate is a modified version of [ShieldAFR](https://github.com/Johanst21/ShieldAFR) by Johanst21,
licensed under GPLv3. It isn't affiliated with NVIDIA. See [CHANGES.md](CHANGES.md) for what differs.

**Status: 0.1.0, not yet tested on a real Shield.** The switching logic is tested against a
simulated one.

## Install

1. On the Shield, open Settings > Device Preferences > About and click **Build** seven times.
2. In Developer options, turn on **Network debugging**.
3. If ShieldAFR is installed, turn off its AFR and OSD, or uninstall it.
4. Install the TrueFrameRate APK and open it.
5. At "Allow USB debugging?", check **Always allow from this computer** and press **OK**.
6. Wait for **Ready**, then play something.

Keep Network debugging on, and never forward port 5555 on your router.

## Get an APK

Push this project to GitHub, open **Actions**, pick the latest run, and download **TrueFrameRate-apk**.

Without a signing key you get a test build. Each test build has a different signature, so uninstall
the old one first. To make builds that update in place, create a key once on a computer with Java:

```
keytool -genkeypair -keystore trueframerate.jks -alias trueframerate -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 trueframerate.jks     # on a Mac: base64 -i trueframerate.jks
```

Then add two repository secrets under Settings > Secrets and variables > Actions:

- `TRUEFRAMERATE_KEYSTORE_BASE64`: the long text from the second command
- `TRUEFRAMERATE_KEYSTORE_PASSWORD`: the password you chose

Back up `trueframerate.jks` and never publish it.

## Known limits

- A 24 Hz output can't show a faster video's extra frames, so TrueFrameRate watches for dropped frames
  instead. If the Shield doesn't count them for an app, set **Between episodes** to **Always measure**.
- 24.000 and 23.976 fps can't be told apart quickly. Both use 23.976 Hz unless you change it per app.
- A rate that changes in the middle of a video is corrected slowly on purpose, so ads don't cause
  repeated black screens.
- Rates are only recognized reliably when the Shield's normal output is 59.94 or 60 Hz.

## Privacy

There are no accounts, ads, analytics or servers. The only connection is to the Shield itself at
`127.0.0.1:5555`. Remembered videos are stored on the device as hashes, not titles.

## Build and test locally

You need JDK 21, Android SDK 34 and Gradle 9.4.1.

```
gradle testDebugUnitTest
gradle assembleDebug
```
