# Fire Remote

A standalone Android remote for an Amazon Fire TV Stick. It sends key presses over your home Wi‑Fi using ADB (port 5555), so it needs no Amazon account and no IR blaster.

## One-time setup on the Fire TV
1. **Settings → My Fire TV → About** → click the device name 7 times to unlock Developer options.
2. **Settings → My Fire TV → Developer options** → turn on **ADB debugging**.
3. Note the IP in **Settings → My Fire TV → About → Network**. (Reserving it in your router keeps it from changing.)

## Using the app
- Enter the IP, tap **Connect**, and on the TV tick **Always allow from this computer** → OK.
- D-pad, OK, Back, Home, Menu, play/pause, rewind, fast-forward, volume, mute.
- **Sleep** puts the TV to sleep; long-press it to wake.
- **Type** sends text into the selected search box.
- Hold arrows or volume to repeat.

## Build
GitHub Actions builds `FireRemote.apk` on every push (see `.github/workflows/firetv-remote.yml`) and attaches it to a release. Locally: open this folder in Android Studio and run, or `gradle assembleDebug`.
