# DracoKiosk

Native Android-App für Tablets ab Android 9 (API 28). Das Fire HD 10 der 11. Generation mit Fire OS 7 ist das erste Testgerät.

## Bauen

Das Projekt in Android Studio öffnen. Der Build verwendet Android SDK 36 und den mitgelieferten Gradle Wrapper. In PowerShell mit konfiguriertem JDK und Android SDK:

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug
```

Die Test-APK liegt unter `app/build/outputs/apk/debug/app-debug.apk`.

## Bedienen

1. Beim ersten Start auf **Einrichten** tippen, die Startadresse eingeben und eine eigene vierstellige PIN zweimal eingeben.
2. Zum Öffnen des Admin-Menüs am linken Rand ansetzen und nach rechts wischen. Nach der PIN-Eingabe bietet die Seitenleiste **Einstellungen** und **Beenden**.
3. In den Einstellungen lässt sich die Startadresse jederzeit ändern. Für einen PIN-Wechsel die neue PIN zweimal eingeben. Leere PIN-Felder behalten die bisherige PIN bei.

**Display abdunkeln nach** steht beim ersten Start auf **Aus**. Du kannst in den Einstellungen eine Wartezeit von 30 Sekunden bis 30 Minuten auswählen. Die erste Berührung stellt die vorherige Helligkeit wieder her. Während das Admin-Menü oder ein Konfigurationsdialog geöffnet ist, wartet die App mit der Abdunklung.

Adressen ohne Schema werden als HTTPS geöffnet. Für lokale Seiten mit unverschlüsseltem HTTP kann die Adresse ausdrücklich mit `http://` beginnen. Die PIN wird als gesalzener Hash gespeichert. Nach fünf falschen PIN-Eingaben sperrt die App die Eingabe für 30 Sekunden.

## Bildschirm bei App-Nutzung fixieren

Unter **Einstellungen → Bildschirm bei App-Nutzung fixieren** kannst du Androids Bildschirmfixierung anfordern. Tippe auf **Speichern** und bestätige den Systemdialog, sofern das Gerät ihn anbietet. Die App speichert die Auswahl und fordert beim nächsten Öffnen sowie nach dem Entsperren erneut die Fixierung an. Android kann dafür eine Bestätigung verlangen. Über das PIN-Menü kannst du die Fixierung durch Ausschalten und Speichern oder über **Beenden** lösen. Android stellt außerdem eine eigene Geste zum Lösen bereit.

## Systemnavigation sperren

Unter **Einstellungen → Systemnavigation sperren (Lock Task Mode)** lässt sich der verwaltete Kioskmodus aktivieren. Der Schalter wird verfügbar, sobald DracoKiosk Geräteinhaber ist oder eine bestehende Geräteverwaltung das Paket `de.kioskbrowser.tablet` für Lock Task freigegeben hat. Bei einer externen Geräteverwaltung bestimmt deren Lock-Task-Richtlinie, welche Systemfunktionen sichtbar bleiben.

Für einen ADB-Test auf einem dafür vorgesehenen Android-Gerät oder Emulator die APK installieren und DracoKiosk als Geräteinhaber einrichten:

```powershell
adb -s "GERAETESERIENNUMMER" shell dpm set-device-owner de.kioskbrowser.tablet/.KioskDeviceAdmin
```

Das Gerät muss die Android-Voraussetzungen für die Einrichtung erfüllen. Je nach Android-Version ist die Bereitstellung bereits während der Ersteinrichtung erforderlich. Vorhandene Konten, zusätzliche Nutzerprofile oder ein eingetragener Profilinhaber können sie verhindern. Das Entfernen eines per ADB eingerichteten Geräteinhabers kann bei einem echten Gerät ein Zurücksetzen erfordern. Auf dem getesteten Fire HD 10 belegt Amazons Kindersicherung bereits die Rolle des Profilinhabers im Hauptprofil.

Nach der Freigabe den Schalter in der App einschalten und speichern. Die Sperre startet dann beim Öffnen von DracoKiosk. Über die Wischgeste und die PIN gelangst du weiterhin zu **Einstellungen** und **Beenden**. **Beenden** beendet die aktuelle Kiosksitzung. Schalte den Modus in den Einstellungen aus, wenn er beim nächsten Öffnen aus bleiben soll.

## Download

Die signierte APK ist im jeweils aktuellen [GitHub-Release](https://github.com/xDraconix/DracoKiosk/releases/latest) verfügbar. Auf der [Projektwebsite](https://kiosk.draconix.org/) verlinkt der Download direkt auf dieses Release. Veröffentlichte APKs behalten den Dateinamen `DracoKiosk.apk`.

Die öffentliche Release-APK verwendet einen eigenen Signaturschlüssel. Android akzeptiert sie als Update für eine zuvor installierte Release-APK mit derselben Signatur. Eine installierte Debug-APK verwendet eine andere Signatur. Beim Wechsel muss die Debug-App vorher deinstalliert werden, wodurch ihre lokalen Einstellungen gelöscht werden.

## Lizenz

DracoKiosk steht unter der [PolyForm Noncommercial License 1.0.0](LICENSE). Für die Nutzung gelten die Bedingungen im Lizenztext. Mitgelieferte Drittanbieterkomponenten unterliegen ihren jeweiligen Lizenzen.
