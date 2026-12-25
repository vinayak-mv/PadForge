# PadForge

A local Wi-Fi controller for Windows x64 and Android 8+. This is an early hardware-test build. The racing preset maps phone rotation to a gamepad stick. The same editor works with mixed desktop and controller bindings.

## Try the editor

Open **studio/index.html** directly in a modern browser. Keep the adjacent files together. Choose a saved keymap on the left, drag controls in Edit, and set each binding, size, accent and icon in the inspector. Test mode shows local outputs. Export a keymap as JSON and import it from the Android library. Desktop connection instructions refer to the separate receiver console. The editor does not monitor its live status.

On Android the library stays in portrait. A keymap opens in landscape by default. Its settings button lets you save a different orientation, including in exported JSON. Back returns to the library. Choose Light mint, Dark teal or OLED Black from Appearance beside the PadForge logo. The theme is local to each device. OLED Black overrides custom background colors. Export a backup before clearing app data or changing APK signatures.

## Run on Wi-Fi

1. Push to GitHub and open the PadForge workflow under Actions. Download the Windows and Android artifacts, extract them and install the debug APK on your own phone. CI uses a temporary debug signing key, so an older APK may need to be uninstalled first.
2. For keyboard and mouse, run **target/release/padforge.exe** directly. For Xbox output, first install the signed [ViGEmBus](https://github.com/nefarius/ViGEmBus/releases) driver if needed. ViGEmBus is archived. The Windows workflow builds [ViGEmClient.dll](https://github.com/nefarius/ViGEmClient) from the upstream master branch. Extract the whole archive and keep that x64 DLL beside the EXE. Local Cargo builds need the same DLL for Xbox support. If the console says Xbox unavailable, only keyboard and mouse will work.
3. Use a trusted private LAN and permit inbound UDP 47982 on the private Windows firewall profile only. If the console shows a VPN address, use the PC's Wi-Fi IPv4 address from ipconfig. Avoid exposing this port to the internet.
4. On Android, tap Enter IP and supply the address and fresh session key. Check connection sends only neutral frames until the receiver replies or the check times out. Verified indicates a successful check. The key stays in memory and the address is saved locally. Open a keymap to test it, then tap Play to send live inputs. Keep the key private. Anyone with it can send keyboard and mouse inputs until the receiver exits.
5. Verify the Xbox controller in **joy.cpl**. Use Center gyro at your neutral position. Adjust full lock and inversion in Settings. In a racing game select a gamepad and map LX to steering, LT to braking, RT to acceleration and LB/RB to shifts. Drag up on each pedal for more input. Touching the wheel temporarily overrides motion.
6. Tap Stop before switching apps or closing the console. **Hold F12** to exit the receiver and release controls. An abrupt process kill bypasses cleanup. If the link goes quiet the receiver attempts to release all mapped inputs after 250 ms.

OLED mode dims during a held touch and draws black after five seconds by default. Touch stays active. Release all contacts to wake, or set blackout delay to zero to disable dimming. This keeps the display awake. It does not power down the panel.

## Architecture and limits

- The standalone Rust console uses Windows CNG and SendInput. One optional ViGEm target supplies gamepad output and rumble. Up to eight simultaneous keyboard keys are encoded. Some games reject simulated desktop input or switch input modes when devices are mixed.
- The Android app packages the same dependency-free HTML/CSS/JS editor in a local WebView. Kotlin handles Android sensors, file access, vibration and UDP. No analytics or account services are included. The UI refresh rate affects input frequency. Hardware latency, motion direction, vibration and battery usage still need measurement.
- One phone per receiver. Each receiver start generates a random AES-128 key. AES-GCM datagrams carry a 12-byte nonce (big-endian increasing 63-bit counter with a direction bit, plus 4-byte random connection suffix), ciphertext and 16-byte tag. The receiver ignores old sequence numbers. Restart it after a backward phone clock change. Frames are complete snapshots. Very short taps may be lost under packet loss.
- The 23-byte input payload is a little-endian XUSB report (12 bytes), signed relative mouse X/Y, mouse button bits and eight virtual-key bytes. The two-byte acknowledgement carries the strongest rumble motor and gamepad availability.
- Current layout transfer uses JSON files. Planned work includes automatic sync, additional controls, custom images, game telemetry plugins, a modern alternative Xbox backend, and opt-in microphone tap experiments. This build does not request microphone access.

## Development

Windows requires stable Rust with the MSVC toolchain, Visual Studio C++ build tools and the Windows SDK. Run `cargo test --locked` and `cargo build --release --locked`.

Android uses JDK 17, Gradle 8.14.3 and Android SDK 35. Run `gradle :android:assembleDebug`.

Run `node tests/engine.cjs` for input tests. The Actions workflow installs Playwright and runs `node tests/studio.cjs` for browser interactions and captures screenshots. Hardware testing is still required before relying on live input.
