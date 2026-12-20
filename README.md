# Freemote

🇬🇧 **English** · [🇩🇪 Deutsch](README.de.md)

**[⬇ Download APK (v1.2.0)](https://github.com/ms-star1/freemote/releases/download/v1.2.0/freemote-v1.2.0.apk)** · [all releases](https://github.com/ms-star1/freemote/releases)

A TV remote for Android phones: via the built-in **infrared emitter (IR blaster)** (Xiaomi, Redmi, POCO) or, new in 1.2, over **Wi-Fi** (no IR emitter needed).
Nothing leaves your home network, no ads, no account. The app is available in English and German and follows your phone's language.

<p>
  <img src="docs/remote.png" width="260" alt="Remote">
  <img src="docs/wizard_test.png" width="260" alt="Setup wizard">
  <img src="docs/wizard_brand.png" width="260" alt="Brand selection">
</p>

## Features
- **8 TV brands:** Samsung, LG, Sony, Philips, Panasonic, TCL, Hisense and Grundig, with 29 code sets built from 193 real remotes.
  Samsung: set 1 is the classic layout (37 remotes), set 2 covers newer smart TVs (11).
- **Setup wizard:** pick the brand and try the code sets with test buttons (Power, Louder, Mute).
  The **automatic search** sends “Power” every 3 seconds until you tap Stop.
- **Multiple devices** (e.g. living room, bedroom): switch at the top, rename, change the code set, delete.
- **Full remote:** power, source, home, menu, D-pad with OK, info, options, back, exit, volume, channel, mute, guide, channel list.
  Three tabs below: numbers, media (rewind, play, pause, stop, fast forward, colour keys, subtitles, teletext)
  and apps (Netflix, YouTube, Prime Video). Buttons the code set does not know are dimmed.
- **Vibration** on every press. **Holding** a button repeats volume, channel, arrows and seeking.
- A red indicator at the top lights up whenever a signal is sent.

## How it works
- Kotlin, Jetpack Compose, Material 3, minSdk 26 (Android 8). Permissions: `TRANSMIT_IR`, `VIBRATE`.
- `Ir.kt` builds the pulse patterns itself. Protocols: Samsung32, NEC, NECext, Kaseikyo (Panasonic), Sony SIRC 12/15/20,
  Philips RC5/RC5X and RC6 (with toggle bit), RCA, plus raw signals (mostly Grundig).
- Unit tests check the encoders against known codes (Samsung `E0E040BF`, LG `20DF10EF`, Panasonic `02 20 80 00 3D BD`, Sony frames of 45 ms)
  and run every built-in code through the encoder.
- Strings live in `res/values/strings.xml` (English, default) and `res/values-de/strings.xml` (German). On Android 13+ the language can be chosen per app.
- Code data: `app/src/main/assets/codes.txt`, generated with
  `tools/fetch_irdb.sh /tmp/irdb && python3 tools/gen_codes.py /tmp/irdb`.
  Remotes that share the same power signal form one code set. For each button, the signal used by most of those remotes wins.

## Wi-Fi control (new in 1.2)
Choose "Wi-Fi" in the setup wizard: Freemote scans your home network (/24) for TVs, detects the protocol and pairs.
- **Samsung** (Tizen, 2016+): tested on a real TV. Allow the connection on the TV the first time.
- **LG webOS, Sony Bravia, Philips (JointSpace), Panasonic Viera, Roku TV, Android TV / Google TV** (Sony, Philips, TCL, Hisense, Grundig ...): implemented from the protocol descriptions, **not tested on real TVs yet**. Sony needs a Pre-Shared Key set on the TV, Android TV shows a 6-character code.
- Power-on from standby uses Wake-on-LAN where the MAC address is known. Newer Philips/Panasonic models with encrypted control and Hisense VIDAA are not supported.
- Permissions: `INTERNET` (only used for connections to the TV in your LAN) and, on Android 17, `ACCESS_LOCAL_NETWORK`.

## Limitations
- Phone IR emitters can only **send**, not receive, so learning codes from an existing remote is not possible.
- Tested with unit tests and rendered screens, **not yet on a real phone with a real TV**.
- Phones without an IR emitter (e.g. current Samsung Galaxy models) show a notice. The app runs there but sends nothing.

## Credits and licences
- Freemote: [MIT License](LICENSE).
- IR codes: [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB), **CC0 1.0** (public domain).
- Icons: Material Icons (Apache 2.0).
- Brand names belong to their owners. Freemote is not affiliated with any manufacturer.

## Building
```
./gradlew --no-daemon testDebugUnitTest lintRelease assembleRelease
```
