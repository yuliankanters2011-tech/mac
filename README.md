# Tent Finder — RadBeacon RBT-008

Een Android-app in Find-stijl om BLE-beacons in de buurt te vinden. Deze bijgewerkte versie voegt meerdere praktische zoek- en beheerfuncties toe.

## Functies
- Zoekt naar Bluetooth Low Energy-apparaten en toont naam, Bluetooth-adres, RSSI en hoe vaak ze tijdens deze scan zijn gehoord.
- Sorteert gevonden apparaten op sterkste signaal; tik op een resultaat om het als jouw bordje te kiezen.
- Live nabijheidsradar met afgevlakte RSSI-meting en een grafiek van de laatste 30 signalen.
- Zoekveld voor apparaatnaam/adres en filter voor mogelijke RNTENT/RadBeacon-namen.
- Scanduur instelbaar: 30 seconden, 1, 2 of 5 minuten. Oude resultaten verdwijnen vanzelf.
- Optioneel trilalarm wanneer de gekozen beacon dichtbij komt (maximaal eens per 15 seconden).
- Eigen naam instellen, beacongegevens delen, geselecteerde beacon vergeten.
- Als locatietoestemming is gegeven, bewaart de app optioneel de recente locatie van de telefoon wanneer de gekozen beacon wordt gezien; die locatie kan in een kaart-app worden geopend of gewist.
- Tips/privacy-uitleg in de app. Geen account, server of cloudverbinding.

## Installeren
Download de nieuwste `TentFinder-v*-debug.apk` onder **Releases** op GitHub (automatisch gebouwd via GitHub Actions, inclusief `.sha256`-checksum) en installeer die op een Android-telefoon. Als Android daarom vraagt, sta installatie vanuit deze bron toe. Geef Bluetooth-toestemming; locatie is optioneel voor het opslaan van de telefoonpositie. Start de scan, zoek het RadBeacon (vaak met een naam zoals `RNTENT...`) en tik het juiste resultaat aan.

> Let op: de APK bij GitHub Releases is **debug-ondertekend** (`gradle assembleDebug`, zonder privésleutel in de repository) — geschikt voor eigen gebruik en testen.

## Grenzen / privacy
De RBT-008 heeft zelf geen GPS. Deze app ontvangt alleen korte-afstands-Bluetooth-uitzendingen en bepaalt geen exacte afstand; RSSI kan sterk schommelen door muren, lichamen en telefoonmodel. De locatie is die van de telefoon op het moment dat de beacon wordt gezien, niet de locatie van de beacon. Er is geen achtergrondtracking: houd de app open tijdens zoeken. De locatietoestemming kan worden geweigerd; dan blijft BLE-nabijheidsdetectie bruikbaar. De gekozen beacon en laatst opgeslagen coördinaten blijven lokaal op de telefoon staan.

## Project
Android Studio-project (Java, minSdk 23, targetSdk 32, compileSdk 35). Open deze map in Android Studio en bouw met `assembleDebug`.

## Signing & veiligheid
Keystores, privésleutels, signing-wachtwoorden (`keystore.properties`, `signing.properties`, `key.properties`, `secrets.properties`), `local.properties`, de lokale map `manual/` en build-output (`build/`, `*.apk`, `*.aab`) worden via `.gitignore` buiten Git gehouden. Commit nooit een keystore of wachtwoord. Beheer voor een eigen distributieversie altijd een veilige release-keystore buiten deze repository en publiceer APK's eventueel als losse **GitHub Release**.
