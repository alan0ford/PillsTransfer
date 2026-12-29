# PillsTransfer

*Italiano più sotto.*

An Android app that sends watch faces (`.bin` files) to the **Xiaomi Smart Band 10 and 11**, without the Mi Fitness catalogue. It does one thing: it connects when you press *Send to the band*, installs the face and lets go.

- One permission: **Nearby devices**. No internet, no location, nothing in the background.
- Imports the band key from the **Mi Fitness log zip** (or takes it typed by hand). If the zip holds several keys (other bands of the account, older pairings), they are all kept and tried in turn: the band tells which one is right.
- Checks the `.bin` before sending it: signature, ID, faces, every table and block inside the file.
- Shows the face preview with the check; sends only after a second tap.
- Stops with a message if the band already has a face with the same ID.
- Shows whether Mi Fitness still holds the band, with a button to its permission page.
- English and Italian.

<p align="center">
  <img src="docs/images/main-screen.png" width="360" alt="The main screen: band and key, watch face with its check and preview, Mi Fitness, send button and log">
</p>
<p align="center"><em>Everything is on one screen (sample band and key).</em></p>

**Download:** the ready-to-install APK is in [Releases](https://github.com/alan0ford/PillsTransfer/releases) (Android 12 or later).

## How it works

The band talks to one app at a time over Bluetooth Classic (serial port). The usual routine:

1. Remove the *Nearby devices* permission from Mi Fitness (it lets go of the band).
2. In PillsTransfer choose the band, load and check the `.bin`, then *Send to the band*.
3. Give the permission back to Mi Fitness.

The first time, the band key is imported once from the log zip Mi Fitness writes when you tap its icon about ten times in the app information page. The zip holds the keys of your band: do not share it.

Mi Fitness shows your own faces without a preview: it takes pictures from the Xiaomi catalogue by ID. PillsTransfer cannot change that.

## Requirements

- Android 12 or later, the band already paired with Mi Fitness.
- To build: Android Studio (Gradle 9.6, Android Gradle Plugin 9.5, SDK 36). No libraries besides the Android framework.

## Build

Android Studio › File › Open › this folder › Build › Generate App Bundles or APKs › Build APK(s). The APK is in `app/build/outputs/apk/debug/`.

`selftest/` runs the protocol code (pure Java, no Android) against a pretend band: see `selftest/README.md`.

## Licence and credits

GNU Affero General Public License v3.0 or later: see `LICENSE`.

The link with the band (authentication, serial protocol v1/v2, data upload, watch face commands) is derived from [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge), © Gadgetbridge contributors, AGPL v3.0 or later. Details in `NOTICE.md`.

**No warranty.** PillsTransfer is not a Xiaomi app and has no ties with Xiaomi. Use it at your own risk: a faulty watch face can hang or restart the band and a reset may be needed.

---

# PillsTransfer (italiano)

App Android che manda i quadranti (file `.bin`) alla **Xiaomi Smart Band 10 e 11** senza il catalogo di Mi Fitness. Fa una cosa sola: si collega quando premi *Invia alla band*, installa il quadrante e si stacca.

- Un solo permesso: **Dispositivi nelle vicinanze**. Niente internet, niente posizione, niente in sottofondo.
- Importa la chiave della band dallo **zip dei log di Mi Fitness** (o la accetta scritta a mano). Se lo zip ha più chiavi (altre band dell'account, associazioni precedenti), le tiene tutte e le prova a turno: è la band a dire quale è giusta.
- Controlla il `.bin` prima di mandarlo: firma, ID, facce, ogni tabella e blocco dentro il file.
- Mostra l'anteprima del quadrante col controllo; invia solo dopo un secondo tocco.
- Si ferma con un messaggio se sulla band c'è già un quadrante con lo stesso ID.
- Mostra se Mi Fitness tiene ancora occupata la band, con un pulsante per la sua pagina dei permessi.
- Italiano e inglese.

**Download:** l'APK pronto da installare è nelle [Releases](https://github.com/alan0ford/PillsTransfer/releases) (Android 12 o successivo).

## Come funziona

La band parla con una sola app alla volta, in Bluetooth classico (porta seriale). Il giro di sempre:

1. Togli a Mi Fitness il permesso *Dispositivi nelle vicinanze* (lascia libera la band).
2. In PillsTransfer scegli la band, carica e controlla il `.bin`, poi *Invia alla band*.
3. Ridai il permesso a Mi Fitness.

La prima volta la chiave della band si importa dallo zip dei log che Mi Fitness crea toccando una decina di volte la sua icona nella pagina delle informazioni sull'app. Lo zip contiene le chiavi della band: non condividerlo.

Mi Fitness mostra i quadranti fatti da te senza anteprima: le immagini le prende dal catalogo Xiaomi in base all'ID. PillsTransfer non può cambiarlo.

## Requisiti

- Android 12 o successivo, band già associata con Mi Fitness.
- Per compilare: Android Studio (Gradle 9.6, Android Gradle Plugin 9.5, SDK 36). Nessuna libreria oltre al framework Android.

## Compilare

Android Studio › File › Open › questa cartella › Build › Generate App Bundles or APKs › Build APK(s). L'APK è in `app/build/outputs/apk/debug/`.

`selftest/` prova il codice del protocollo (Java puro, senza Android) contro una band simulata: vedi `selftest/README.md`.

## Licenza e crediti

GNU Affero General Public License v3.0 o successiva: vedi `LICENSE`.

Il collegamento con la band (autenticazione, protocollo seriale v1/v2, invio dei dati, comandi dei quadranti) è derivato da [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge), © Gadgetbridge contributors, AGPL v3.0 o successiva. Dettagli in `NOTICE.md`.

**Nessuna garanzia.** PillsTransfer non è un'app Xiaomi e non ha legami con Xiaomi. Si usa a proprio rischio: un quadrante difettoso può bloccare o far riavviare la band, e può servire un ripristino.
