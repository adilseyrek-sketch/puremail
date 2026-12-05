# PUREMAIL

E-Mail-App für Android. Mails abrufen, lesen, schreiben – ohne Voreinstellungen, die entscheiden, was wichtig ist.

## Grundsätze

- **Nur IMAP/SMTP**, kein POP3.
- **Keine Sortierung nach „Relevanz“** und **keine Threads** als Standard. Beides lässt sich in den Einstellungen einschalten.
  - „Wichtige Absender zuerst“ nutzt ausschließlich die eigene Liste, die du selbst pflegst (Menü in der Nachricht → „Zu ‚Wichtige Absender‘ hinzufügen“).
- **Posteingänge getrennt oder gemeinsam** – Schalter in den Einstellungen.
- Externe Inhalte (Bilder, Tracking-Pixel) in HTML-Mails sind standardmäßig blockiert, pro Nachricht ladbar.
- Passwörter liegen verschlüsselt im Android Keystore.
- Keine Kalenderfunktion.

## Funktionen (Version 0.1.0)

- Konto hinzufügen mit E-Mail + Kennwort; Servereinstellungen werden automatisch ermittelt:
  1. eingebaute Tabelle (Gmail, Outlook/Hotmail, Yahoo, iCloud, GMX, WEB.DE, T-Online, freenet, Posteo, mailbox.org, IONOS, STRATO, AOL, Zoho, Fastmail, Yandex)
  2. Mozilla-ISP-Datenbank (autoconfig.thunderbird.net)
  3. Autoconfig des Anbieters
  4. Vermutung `imap.<domain>` / `smtp.<domain>`; scheitert der Test, öffnen sich die manuellen Felder
- Mehrere Konten, alle Ordner, ungelesen/gelesen, Stern, Löschen (in den Papierkorb), Suche in der Liste, ältere Nachrichten nachladen
- Lesen: Text und HTML, Anhänge öffnen
- Verfassen: Antworten, Allen antworten, Weiterleiten, Cc/Bcc, Anhänge, Absenderkonto wählbar
- Adressvorschläge aus bereits verwendeten Adressen, Absendern empfangener Mails und (nach Freigabe) den Kontakten des Handys
- Übersetzung mit Google ML Kit auf dem Gerät (kein API-Schlüssel, Mailtext verlässt das Telefon nicht; je Sprache einmalig ca. 30 MB Sprachmodell): Nachricht übersetzen (manuell oder automatisch), eigenen Text vor dem Senden übersetzen
- Hintergrundabruf (15/30/60/120 Min. oder aus) mit Benachrichtigung
- `mailto:`-Links öffnen PUREMAIL

## Bekannte Grenzen von 0.1.0

- Kein Push (IMAP IDLE); Abruf in Intervallen, Minimum 15 Minuten (Android-Vorgabe für WorkManager).
- Keine Entwürfe-Speicherung.
- Kein OAuth: Gmail, Yahoo und iCloud brauchen ein App-Passwort; Microsoft-Konten können die Passwort-Anmeldung ablehnen.
- Anhänge können geöffnet, aber noch nicht gezielt gespeichert werden.
- Debug-Build (mit Debug-Schlüssel signiert).

## APK bauen

**Über GitHub:** Projekt in das Repository hochladen (Branch `main`). Der Workflow `.github/workflows/build.yml` baut bei jedem Push. Danach: *Actions* → letzter Lauf → *Artifacts* → `PUREMAIL-debug-apk`.

**Lokal:** Ordner in Android Studio öffnen → *Build* → *Build APK(s)*.

Installation auf dem Handy: APK öffnen, Installation aus unbekannten Quellen für den Dateimanager/Browser erlauben.

## Technik

Kotlin, Jetpack Compose (Material 3), Room, WorkManager, JavaMail für Android (`com.sun.mail:android-mail`), Google ML Kit Translate, minSdk 26 (Android 8), targetSdk 35.
