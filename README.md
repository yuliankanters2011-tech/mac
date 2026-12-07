# Tent Finder — RadBeacon RBT-008

Een Android-app in Find-stijl om BLE-beacons in de buurt te vinden. Deze bijgewerkte versie voegt meerdere praktische zoek- en beheerfuncties toe.

## Functies
- **Automatische bordjes-herkenning (`Auto-zoek`):** leest echte BLE-advertisements uit (ook als het bordje geen naam uitzendt!) en herkent automatisch:
  - RadBeacon / `RNTENT` / `RBT-008` / `Flybuy`-namen
  - **Radius Networks** fabrikantcode (`0x0118`)
  - **AltBeacon** (`0xBEAC`), **iBeacon** (incl. standaard Radius-UUID) en **Eddystone** (`0xFEAA` — UID, URL, EID en **TLM-telemetrie** met batterijspanning & temperatuur)
  - Voegt multi-slot uitzendingen op hetzelfde Bluetooth-adres samen en blijft het bordje volgen via zijn beacon-ID als het MAC-adres wisselt.
- **Herkenningsscore & badges:** elk apparaat krijgt een duidelijke badge (`ZEKER`, `MOGELIJK`, of een apparaatlabel zoals `Apple (AirPods/Beats)`, `Apple (iPhone/Mac)`, `Samsung`, `Windows / Microsoft`, `Google Fast Pair`). Zekere bordjes worden automatisch gekoppeld (met 1 tik op *Andere kiezen* om te wisselen); mogelijke bordjes verschijnen als 1-tik-voorstel.
- **Koppel dichtbij (houd tegen bordje):** speciale 9-seconden modus die automatisch het sterkste niet-consumentenapparaat vlak tegen je telefoon kiest — werkt ook bij onbekende/eigen BLE-pakketten zonder naam.
- **Slim sorteren & 3 filters:** zet herkende bordjes altijd bovenaan en filtert met 1 tik tussen *Alles (slim)*, *Alleen bordjes* en *Zeker*.
- **BLE-details & debug-info:** tik op *Details* (of houd een apparaat lang ingedrukt) voor herkenningsredenen, protocollen, UUID, Major/Minor, batterij, temperatuur en ruwe hex-data (met kopieerknop).
- Live nabijheidsradar met afgevlakte RSSI-meting, ruwe afstandsschatting (wanneer TxPower wordt meegezonden) en grafiek van de laatste 30 signalen.
- Snelle `LOW_LATENCY`-BLE-scan met instelbare duur: 30 seconden, 1, 2 of 5 minuten. Oude resultaten verdwijnen na 45 sec.
- Optioneel trilalarm bij echt sterk signaal (≥ -68 dBm, maximaal eens per 15 seconden).
- Eigen naam instellen, beacongegevens delen, geselecteerd bordje vergeten.
- Optionele lokale opslag van de telefoonlocatie bij detectie, te openen in een kaart-app of te wissen. Geen account, server of cloudverbinding.

## Installeren
Download de nieuwste `TentFinder-v*-debug.apk` onder **Releases** op GitHub (automatisch gebouwd via GitHub Actions, inclusief `.sha256`-checksum) en installeer die op een Android-telefoon. Als Android daarom vraagt, sta installatie vanuit deze bron toe. Geef Bluetooth-toestemming; locatie is optioneel voor het opslaan van de telefoonpositie. Start de scan, zoek het RadBeacon (vaak met een naam zoals `RNTENT...`) en tik het juiste resultaat aan.

> Let op: de APK bij GitHub Releases is **debug-ondertekend** (`gradle assembleDebug`, zonder privésleutel in de repository) — geschikt voor eigen gebruik en testen.

## Grenzen / privacy
De RBT-008 heeft zelf geen GPS. Deze app ontvangt alleen korte-afstands-Bluetooth-uitzendingen en bepaalt geen exacte afstand; RSSI kan sterk schommelen door muren, lichamen en telefoonmodel. De locatie is die van de telefoon op het moment dat de beacon wordt gezien, niet de locatie van de beacon. Er is geen achtergrondtracking: houd de app open tijdens zoeken. De locatietoestemming kan worden geweigerd; dan blijft BLE-nabijheidsdetectie bruikbaar. De gekozen beacon en laatst opgeslagen coördinaten blijven lokaal op de telefoon staan.

## Project
Android Studio-project (Java, minSdk 23, targetSdk 32, compileSdk 35). Open deze map in Android Studio en bouw met `assembleDebug`.

## Signing & veiligheid
Keystores, privésleutels, signing-wachtwoorden (`keystore.properties`, `signing.properties`, `key.properties`, `secrets.properties`), `local.properties`, de lokale map `manual/` en build-output (`build/`, `*.apk`, `*.aab`) worden via `.gitignore` buiten Git gehouden. Commit nooit een keystore of wachtwoord. Beheer voor een eigen distributieversie altijd een veilige release-keystore buiten deze repository en publiceer APK's eventueel als losse **GitHub Release**.
