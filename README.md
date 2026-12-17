# Pula (1.0 kiamboy)

Dynamic Island overlay for left punch-hole displays (`com.skmri.pula`, tested on Realme 8 4G).
UI supports English by default and automatically switches to Indonesian when the device language is set to Indonesian.

## Build on Arch Linux (without Android Studio)
```fish
sudo pacman -S jdk-openjdk gradle
yay -S android-sdk-cmdline-tools-latest   # or download cmdline-tools manually
set -gx ANDROID_HOME /opt/android-sdk
sdkmanager "platforms;android-34" "build-tools;34.0.0" "platform-tools"
yes | sdkmanager --licenses
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle wrapper
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release-unsigned.apk
```

## Usage
1. Open **Pula** and grant the required permissions (Overlay, Notification Access, Battery Optimization, and Accessibility).
2. Tap **Start** (`Mulai`), play media/notifications, and calibrate **X / Y / Size** so the pill aligns with the camera cutout.
