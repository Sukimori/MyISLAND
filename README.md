# Dynamic Island Overlay

[![Release](https://img.shields.io/badge/release-1.0--kiamboy-orange?style=for-the-badge)](https://github.com/Sukimori/MyISLAND/releases/tag/v1.0-kiamboy)
![Platform](https://img.shields.io/badge/platform-Android-3DDC84?style=for-the-badge)
![Language](https://img.shields.io/badge/UI-EN%20%7C%20ID-blue?style=for-the-badge)

---

## Purpose & Why This Exists

I built this project because I wanted to enjoy a Dynamic Island-like experience on an Android phone with a **left punch-hole camera** (tested on **Realme 8 4G**), without relying on heavy bloatware or rigid layouts.

Instead of treating the camera cutout as dead space, the goal is to turn the top area around the punch-hole into a responsive, smooth status pill and expandable card—giving quick visual feedback for music playback, incoming notifications, and active apps while keeping animations clean and free from window-edge clipping.

## What It Does

| Function | What It Does |
| :--- | :--- |
| **Pill & Card Transitions** | Smoothly expands and collapses cards toward the camera or notification dot without harsh box clipping |
| **Dot Pulse Feedback** | Subtle press and bounce response on dots when triggered |
| **Media & Notifications** | Displays ongoing playback state and notification alerts in a compact island view |
| **Active App Detection** | Optionally shows the currently active app via Android Accessibility Service |
| **Cutout Calibration** | Lets you adjust **Offset X**, **Offset Y**, and **Size (dp)** to match your exact screen cutout |
| **Language Support** | Defaults to **English**, and automatically adapts to **Indonesian** when set on the device |

## Download

Get the `1.0-kiamboy` build on the [Releases](https://github.com/Sukimori/MyISLAND/releases/tag/v1.0-kiamboy) page.

## Build on Arch Linux (CLI)

```fish
sudo pacman -S jdk-openjdk gradle
yay -S android-sdk-cmdline-tools-latest

set -gx ANDROID_HOME /opt/android-sdk
sdkmanager "platforms;android-34" "build-tools;34.0.0" "platform-tools"
yes | sdkmanager --licenses

cd ~/Projects/MyISLAND
echo "sdk.dir=$ANDROID_HOME" > local.properties
gradle wrapper
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Setup

1. Grant **Display over other apps**, **Notification access**, **Ignore battery optimization**, and **Accessibility** (optional).
2. Start the overlay service and tune **Offset X**, **Offset Y**, and **Size** until aligned with your camera hole.
