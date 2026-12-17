# Lumi

Overlay mirip Dynamic Island untuk punch hole di kiri (Realme 8 4G).

## Build di Arch Linux (tanpa Android Studio)
```
sudo pacman -S jdk-openjdk gradle
yay -S android-sdk-cmdline-tools-latest   # atau unduh cmdline-tools manual
export ANDROID_HOME=/opt/android-sdk
sdkmanager "platforms;android-34" "build-tools;34.0.0" "platform-tools"
yes | sdkmanager --licenses
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle wrapper              # pakai Gradle terbaru, cocok dengan AGP 9.5
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
## Pemakaian
Buka app -> beri 3 izin -> Mulai -> putar musik -> kalibrasi X/Y/Ukuran bila pill tidak pas di lubang.
