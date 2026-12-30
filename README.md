# AirDeck HID

**English** · [简体中文](README_ZH.md)

![An S Pen drawing on a Galaxy with the stroke visible on the computer](docs/images/cover-en.jpg)

**Turn a Samsung Galaxy phone or tablet into a Bluetooth keyboard, trackpad and S Pen drawing tablet for your computer.**

Keep your canvas on the monitor and draw on your Galaxy. Use the shortcut rail to undo a stroke, sample a color or resize a brush. When you need to rename a layer, switch to Split mode to bring up a keyboard and trackpad together.

AirDeck sends input directly over Bluetooth HID. Your computer needs no AirDeck companion app, and the devices do not need to share a Wi-Fi network. The canvas stays on the computer. AirDeck does not mirror your display.

[Pair your Galaxy](#pair-your-galaxy) · [Draw with S Pen](#draw-with-s-pen) · [Keyboard and trackpad](#keyboard-and-trackpad) · [Compatibility](#compatibility) · [Troubleshooting](#troubleshooting)

## Pair your Galaxy

1. Download the APK from [GitHub Releases](https://github.com/Watanabe90321/airdeck-hid/releases/tag/v1.0.0-beta.1). The current beta is debug-signed. Review its limitations before installing.
2. Install AirDeck, turn on Bluetooth and allow nearby device access. AirDeck follows the system language by default. In **Settings → App language**, choose Simplified Chinese, Traditional Chinese, English, Japanese or Korean.
3. Tap the connection status in the upper left. Wait for **HID ready**, then tap **Make discoverable** to make the Galaxy discoverable. Keep AirDeck in the foreground.
4. Add a Bluetooth device on your computer. Select your Galaxy by its Bluetooth name and verify that the pairing codes match before confirming.
5. If the connection does not start automatically, tap your computer in the paired device list. Look for a **green dot next to the computer name**. Try moving one finger across the trackpad.

Already paired as a phone? See [Troubleshooting](#troubleshooting) if Windows cannot find a keyboard or mouse.

## Draw with S Pen

![S Pen controls for the active area, drawing tools and display mapping](docs/images/pen-en.jpg)

Select **S Pen**. Match the active area to your monitor with 16:9 or 16:10, or choose Fill to use the available space. The rotation button turns the input mapping in 90° steps.

- **Aim precisely.** A small hollow ring marks the pen tip. Corner marks outline the active area. The fading trail previews motion locally. Your drawing app renders the actual stroke.
- **Use pressure and tilt.** The pen report carries pressure values from 0 to 4095 and optional X/Y tilt. The hardware, host and brush settings determine how your strokes respond.
- **Rest your hand.** Pen-only input is on by default. Assign the pen button to a temporary eraser or a barrel-button action.
- **Keep shortcuts nearby.** Hold Pan for Space or Eyedropper for Alt. The brush buttons send the left and right bracket keys. Adjust the shortcuts in your drawing app if needed.

## Keyboard and trackpad

![Trackpad gestures for one finger, two fingers and right-edge scrolling](docs/images/trackpad-en.jpg)

| Mode | Controls |
| --- | --- |
| Split · 分屏 | Type and point on one screen. Move the trackpad to the left in settings. |
| Trackpad · 触控板 | Tap to click, tap with two fingers to right-click, scroll with two fingers, or double-tap and hold to drag. |
| Keyboard · 键盘 | A 75% layout with function and arrow keys. Sticky and locked modifiers make one-handed shortcuts easier. |

### Split layouts on phones and tablets

The layout adapts to available space. These examples show a landscape phone and a tablet.

![Side-by-side phone layout and stacked tablet layout](docs/images/split-en.jpg)

### Function keys and text entry

![Function row, modifiers and Quick Text on the phone keyboard](docs/images/keyboard-en.jpg)

Choose a Windows / Android, macOS / iPadOS or Linux key preset. Quick Text sends supported ASCII characters as keystrokes to the focused window. Check the destination first, especially when sending line breaks or tabs.

## Compatibility

![Galaxy hardware showing pen mode, split view and a full keyboard](docs/images/desk-en.jpg)

| Device | What to expect |
| --- | --- |
| Android 9 or later | The system must expose the Bluetooth HID Device role. |
| Samsung Galaxy | AirDeck shows pen mode based on the device brand. Hover, pressure and tilt require compatible pen hardware. The tab alone does not indicate S Pen support. |
| Other Android devices | Trackpad, keyboard and split modes remain available. Pen mode is hidden. |
| Tested on Windows | A Galaxy Note20 Ultra (SM-N9860, Android 13) paired, reconnected manually and reconnected on cold launch. Windows recognized keyboard, mouse, consumer control and pen devices. |
| Further testing needed | Additional Galaxy models, physical pen pressure and tilt in drawing apps, and full macOS and Linux compatibility. Key presets alone do not establish compatibility. |

## Troubleshooting

**Paired but unable to connect?** Keep AirDeck open. Check Bluetooth and nearby device permissions, refresh the device list with **Refresh** and select your computer. If registration has not completed, use **Reset HID** and wait for the ready message.

If Windows still lists only phone or audio services, remove the old pairing on both devices. This also disconnects other Bluetooth services between them. Wait for AirDeck to register HID, then [pair again from the computer](#pair-your-galaxy).

**The pointer moves but the brush ignores pressure.** In pen mode, check whether the pressure percentage changes as you draw. If it does, check that the host recognizes a pen and that your brush responds to pressure. Include the Galaxy model, One UI version, host OS, drawing app and brush settings in your report.

**Can I use USB or mirror my screen?** This version sends input over Bluetooth only. It does not stream video or provide wired input.

## Privacy

The app requests no Android INTERNET permission. Bluetooth permissions support paired device access, discoverability and connections. A foreground service and notification show connection status and let you disconnect. Vibration provides optional haptic feedback.

Preferences and the last host address are stored locally. Quick Text reads clipboard text when you tap Paste. Tap Send separately to transmit it. Pair only with trusted hosts.

## Build

Use JDK 17 and Android SDK 36. From the repository root, run

~~~sh
./gradlew testDebugUnitTest lintDebug assembleDebug
~~~

In Windows PowerShell, use `.\gradlew.bat` in place of `./gradlew`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

[HID report reference](docs/HID.md) · [Contributing](CONTRIBUTING.md) · [MIT license](LICENSE)

AirDeck HID is an independent open-source project. It is not affiliated with or endorsed by Samsung Electronics. Samsung, Galaxy and S Pen are trademarks of their respective owners.
