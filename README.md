# Film Roll · v0.1.0

An offline, portrait-first film camera for Android 10 and later. Take a picture, pick a look in the darkroom, and save the developed JPEG to `Pictures/Film Roll`. The viewfinder stays unfiltered. You can switch looks on the same frame without taking it again, and flip between front and back cameras on devices with both.

| Look | Character |
| --- | --- |
| Warm 400 | Warm highlights, soft contrast, light grain |
| Silver 400 | Deep black and white, coarse grain |
| Faded Slide | Lifted blacks, faded blues |
| Tungsten 800 | Cool shadows, strong colour |

The looks are original interpretations. The grain is added digitally, and each look has its own colour and contrast treatment. The app saves only the developed JPEG when you tap **Save to gallery**. Unsaved frames stay in memory, and the app does not copy the original EXIF metadata. Camera is the only requested permission. No account, internet, or API keys.

## Build

Open this directory in Android Studio, or use JDK 17, Android SDK Platform 35, Android Build Tools 34.0.0, and Gradle 8.7 from the command line:

```sh
gradle assembleDebug
```

The APK is in `build/outputs/apk/debug/`. The first build downloads Android Gradle Plugin dependencies. Debug builds can be installed with `adb install path/to/app.apk` or from a trusted Android file manager after granting it install permission.

## Quick device check

1. Open Film Roll, allow camera access, and check that the viewfinder appears.
2. Capture a scene with colour. Pick Silver 400 in the darkroom and check that the image turns black and white. Select a colour look again and save.
3. Open the gallery and check that the developed photo is in `Pictures/Film Roll`. Take another photo and choose **Retake** without saving. If the device has both cameras, also check **Flip**.
