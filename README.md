# Dynamic Island Overlay

![Platform](https://img.shields.io/badge/platform-Android-3DDC84?style=for-the-badge)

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

## Download

Get the build on the [Releases](https://github.com/Sukimori/MyISLAND/releases) page.

## Setup

1. Grant **Display over other apps**, **Notification access**, **Ignore battery optimization**, and **Accessibility** (optional).
2. Start the overlay service and tune **Offset X**, **Offset Y**, and **Size** until aligned with your camera hole.
