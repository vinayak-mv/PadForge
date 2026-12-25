# PadForge

A local Wi-Fi controller for Windows x64 and Android 8+. This is an early hardware-test build. The racing preset maps phone rotation to a gamepad stick. The same editor works with mixed desktop and controller bindings.

## Try the editor

On Windows, launch **target/release/padforge.exe** to open the editor and Wi-Fi receiver in one window. It uses Microsoft Edge WebView2. You can also open **studio/index.html** for an offline editor preview. Choose a saved keymap on the left, drag controls in Edit, and set each binding, size, accent and icon in the inspector. Test mode shows local outputs. Use **Connection** to pair and unpair your phone, **Keymaps** to edit, and **Simulation** to watch the gamepad axes, buttons, mouse movement and keyboard keys the receiver gets. **Settings** contains themes, recent device addresses and Android microphone setup. Pause output lets you test the connection without sending controls to other apps. JSON export and import also work offline.

On Android the library stays in portrait. A keymap opens in landscape by default. Its settings button lets you save a different orientation, including in exported JSON. Back returns to the library. Choose Light mint, Dark teal or OLED Black from Appearance beside the PadForge logo. The theme is local to each device. OLED Black overrides custom background colors. Export a backup before clearing app data or changing APK signatures.

## Run on Wi-Fi

1. Push to GitHub and open the PadForge workflow under Actions. Download the Windows and Android artifacts, extract them and install the debug APK on your own phone. CI uses a temporary debug signing key, so an older APK may need to be uninstalled first.
2. Extract the entire Windows artifact and launch **padforge.exe**. Xbox output requires the signed [ViGEmBus](https://github.com/nefarius/ViGEmBus/releases) driver and the bundled **ViGEmClient.dll** next to the EXE. The connection panel also supports keyboard and mouse.
3. On your private Wi-Fi network, permit inbound UDP 47982 on the private Windows firewall profile. If the detected address belongs to a VPN, enter the PC's Wi-Fi IPv4 address in the pairing dialog.
4. Open **Pair phone** on Windows and **Scan QR** on Android, or enter the address and session key manually. Keep the key private. Select **Unpair** on Windows to replace the key and release any held inputs. While the phone is paired and its keymap library is open, select a keymap on Windows and click **Send keymap to phone**. Open a phone keymap to test it, then tap **Play** to send live input.
5. Verify the Xbox controller in **joy.cpl**. Use Center gyro at your neutral position. Adjust full lock, inversion, deadzone, response curve and smoothing in Settings. In a racing game select a gamepad and map LX to steering, LT to braking, RT to acceleration and LB/RB to shifts. Drag up on each pedal for more input. Touching the wheel temporarily overrides motion.
6. Tap Stop on Android or Pause output on Windows to release controls. **F12** also pauses output. Close the Windows app to stop the receiver. An abrupt process kill bypasses cleanup. If the link goes quiet the receiver attempts to release all mapped inputs after 250 ms.

OLED mode dims during a held touch and draws black after five seconds by default. Touch stays active. Release all contacts to wake, or set blackout delay to zero to disable dimming. This keeps the display awake. It does not power down the panel.

## Acoustic paddles

On Android, open **Settings → Microphones** and start with **System default → Stereo**. Start the meters and assign a different channel to **Left frame** and **Right frame**. If you only see one active channel, try another input or recording mode. Run **Grip and taps** again after upgrading from a volume-based calibration. PadForge keeps your input and gain settings for retraining.

Choose **Grip and taps** with your usual case fitted. Shift your grip without tapping when prompted, then tap the indicated edge about half a second apart. Follow the prompts to change your grip and vary tap strength. The app requests more practice on the side it finds harder to recognize. Use **Test taps** to check both sides and ordinary grip changes before enabling paddles in a keymap's **Feedback** settings.

PadForge estimates the arrival delay between microphones by matching the same transient across both channels. Sound can travel through the phone itself, so PadForge learns the timing patterns for each side with your case and grip. The accelerometer and gyroscope help reject grip changes by measuring brief changes in movement around the tap. When a sensor or timestamp is unavailable, PadForge uses the available cues. **Test taps** shows which mapped mic heard the impact first, the estimated delay in microseconds and the motion sensors that supplied data.

**Recent checks passed** shows how many practice taps the detector recognized before learning from them. Both sides must show consistent, distinct timing. If a grip change triggers a paddle during the final check, training resumes. Stop at any time to keep your last successful calibration. Retrain after changing cases or hand position.

Timing requires two channels in one recording so that the samples share a clock. Separate recordings can still be used to check levels. **Try one stream** switches to system-default stereo and keeps the current recording mode. Indexed channel formats are available under **Channels**.

Audio samples are processed locally and discarded. Some phones duplicate a mixed signal across multiple channels, so two meters still need to pass calibration. A phone case, heavy game rumble or a change in grip can also affect detection. On-screen paddles are available as a fallback.

If one microphone is quieter, adjust **Gain** under its live meter. Gains range from −12 to +12 dB and affect the meters immediately. Run **Grip and taps** after changing a gain so the new levels and detector are saved together for **Test taps** and gameplay.

New and duplicated controls start unassigned. Assigning an output already in use offers to replace the old assignment. Replacement clears only the conflicting output, leaving the previous control and any other outputs in place. Existing keymaps retain their saved bindings until you edit them.

## Architecture and limits

- The Rust receiver uses Windows CNG and SendInput. One optional ViGEm target supplies gamepad output and rumble. Up to eight simultaneous keyboard keys are encoded. Some games reject simulated desktop input or switch input modes when devices are mixed.
- The Android app packages the same dependency-free HTML/CSS/JS editor in a local WebView. Kotlin handles Android sensors, file access, vibration and UDP. No analytics or account services are included. The UI refresh rate affects input frequency. Hardware latency, motion direction, vibration and battery usage still need measurement.
- One phone per receiver. Each receiver start generates a random AES-128 key. AES-GCM datagrams carry a 12-byte nonce (big-endian increasing 63-bit counter with a direction bit, plus 4-byte random connection suffix), ciphertext and 16-byte tag. The receiver ignores old sequence numbers. Restart it after a backward phone clock change. Frames are complete snapshots. Very short taps may be lost under packet loss.
- The 23-byte input payload is a little-endian XUSB report (12 bytes), signed relative mouse X/Y, mouse button bits and eight virtual-key bytes. The two-byte acknowledgement carries the strongest rumble motor and gamepad availability.
- Keymap transfer sends chunked JSON over the same authenticated link while the Android library is open. The phone validates the keymap before adding it and confirms delivery to the desktop.

## Development

Windows requires stable Rust with the MSVC toolchain, Visual Studio C++ build tools and the Windows SDK. Run `cargo test --locked` and `cargo build --release --locked`. The Windows Actions artifact supplies the x64 ViGEm client and the offline QR generator. Local development builds can pair using the address and session key.

Android uses JDK 17, Gradle 8.14.3 and Android SDK 35. Run `gradle :android:assembleDebug`.

Run `node tests/engine.cjs` for input tests. The Actions workflow installs Playwright and runs `node tests/studio.cjs` for browser interactions and captures screenshots. Hardware testing is still required before relying on live input.
