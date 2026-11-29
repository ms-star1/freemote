# Freemote

[🇬🇧 English](README.md) · 🇩🇪 **Deutsch**

**[⬇ APK herunterladen (v1.1.0)](https://github.com/ms-star1/freemote/releases/download/v1.1.0/freemote-v1.1.0.apk)** · [alle Versionen](https://github.com/ms-star1/freemote/releases)

TV-Fernbedienung fürs Handy über den eingebauten **Infrarot-Sender (IR-Blaster)**.
Gemacht für Handys mit IR, z. B. Xiaomi, Redmi und POCO. Ohne Internet, ohne Werbung, ohne Konto.
Die App spricht Deutsch und Englisch und folgt der Handysprache.

<p>
  <img src="docs/remote_de.png" width="260" alt="Fernbedienung">
  <img src="docs/wizard_test_de.png" width="260" alt="Geräte-Assistent">
  <img src="docs/wizard_brand_de.png" width="260" alt="Markenwahl">
</p>

## Funktionen
- **8 TV-Marken:** Samsung, LG, Sony, Philips, Panasonic, TCL, Hisense und Grundig, mit 29 Code-Sätzen aus 193 echten Fernbedienungen.
  Samsung: Satz 1 = klassische Belegung (37 Fernbedienungen), Satz 2 = neuere Smart-TVs (11).
- **Geräte-Assistent:** Marke wählen und die Code-Sätze mit Testtasten (Ein/Aus, Lauter, Stumm) durchprobieren.
  Bei der **automatischen Suche** wird alle 3 s „Ein/Aus“ gesendet, bis du auf Stopp tippst.
- **Mehrere Geräte** speichern (z. B. Wohnzimmer, Schlafzimmer), oben umschalten, umbenennen, Code-Satz ändern, löschen.
- **Volle Fernbedienung:** Ein/Aus, Quelle, Home, Menü, Steuerkreuz mit OK, Info, Optionen, Zurück, Beenden,
  Lautstärke, Kanal, Stumm, Guide, Senderliste. Dazu drei Register: Ziffern, Medien (Spulen, Play, Pause, Stopp, Farbtasten, Untertitel, Teletext)
  und Apps (Netflix, YouTube, Prime Video). Tasten, die der Code-Satz nicht kennt, sind abgeblendet.
- **Vibration** bei jedem Tastendruck, **Gedrückthalten** wiederholt Lautstärke, Kanal, Pfeile und Spulen.
- Rote Sende-Lampe oben leuchtet bei jedem gesendeten Signal.

## Technik
- Texte in `res/values/strings.xml` (Englisch, Standard) und `res/values-de/strings.xml` (Deutsch). Ab Android 13 lässt sich die Sprache pro App wählen.
- Kotlin, Jetpack Compose, Material 3, minSdk 26 (Android 8). Berechtigungen: `TRANSMIT_IR`, `VIBRATE`.
- `Ir.kt` erzeugt die Pulsfolgen selbst. Protokolle: Samsung32, NEC, NECext, Kaseikyo (Panasonic), Sony SIRC 12/15/20,
  Philips RC5/RC5X und RC6 (mit Toggle-Bit), RCA. Dazu Rohsignale (vor allem Grundig).
- Unit-Tests prüfen die Encoder gegen bekannte Codes (Samsung `E0E040BF`, LG `20DF10EF`, Panasonic `02 20 80 00 3D BD`, Sony-Rahmen à 45 ms)
  und senden jeden eingebauten Code einmal durch den Encoder.
- Code-Daten: `app/src/main/assets/codes.txt`, erzeugt mit
  `tools/fetch_irdb.sh /tmp/irdb && python3 tools/gen_codes.py /tmp/irdb`.
  Fernbedienungen mit gleichem Ein/Aus-Signal bilden einen Code-Satz. Pro Taste gilt das Signal, das die meisten dieser Fernbedienungen nutzen.

## Grenzen
- Handy-IR-Sender können nur **senden**, nicht empfangen. Eine vorhandene Fernbedienung einlernen geht deshalb nicht.
- Getestet mit Unit-Tests und gerenderter Oberfläche, **nicht auf einem echten Handy mit einem echten TV**.
- Handys ohne IR-Sender (z. B. aktuelle Samsung-Galaxy) zeigen einen Hinweis. Die App läuft dort, sendet aber nichts.

## Quellen und Lizenzen
- Freemote selbst: [MIT-Lizenz](LICENSE).
- IR-Codes: [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB), **CC0 1.0** (gemeinfrei).
- Symbole: Material Icons (Apache 2.0).
- Markennamen gehören ihren Inhabern. Freemote ist mit keinem Hersteller verbunden.

## Bauen
```
./gradlew --no-daemon testDebugUnitTest lintRelease assembleRelease
```
