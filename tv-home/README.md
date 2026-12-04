# TV Home

An Apple TV style home screen for the Fire TV Stick 2nd Gen (Android 5.1, SDK 22).
It is a separate app, so your old launcher stays installed and untouched.

## Build it (no Android Studio needed)

1. Make a new, empty repository on GitHub.
2. Upload everything from this folder, including the hidden `.github` folder.
   On GitHub: Add file > Upload files, and drag the whole folder contents in.
3. Open the Actions tab. The "Build APK" run starts by itself after the upload.
   If it doesn't, click "Build APK" on the left, then "Run workflow".
4. When the run turns green, open it and download `tv-home-apk` at the bottom.
   Unzip it to get `app-debug.apk`.

If the run turns red, open it, copy the red error text and send it to me.

## Install on the Fire TV Stick (Windows)

On the stick: Settings > My Fire TV > Developer options > turn on ADB debugging.

In Command Prompt, in the folder with `app-debug.apk`:

    adb connect 192.168.1.16:5555
    adb install -r app-debug.apk
    adb shell am start -n com.tvhome.appletv/.MainActivity

Accept the "Allow USB debugging?" prompt on the TV the first time.
After that you can open it from Settings > Applications > Manage Installed Applications > TV Home,
or from your apps list.

## The Home button

Fire OS 5 always sends the Home button to Amazon's own screen. No app can change that without
rooting, and this app does not try. Open TV Home from your apps list, or use a button-remapping
app to start it from a remote button.

## Change the dock apps

Edit `app/src/main/res/values/config.xml`:

- `dock_apps` lists the dock apps in order, by the name shown on the TV.
- `dock_columns` sets how many apps sit in the dock and in each grid row.

Commit the change on GitHub and download the new APK from the Actions tab.

## Undo

    adb uninstall com.tvhome.appletv

## Notes

- Colour of the glow comes from the focused app's banner.
- The clock font is the system's thin font. Outfit is not bundled because it could not be
  downloaded while writing this.
- No Inputs pill, because a Fire TV Stick has no HDMI inputs.
