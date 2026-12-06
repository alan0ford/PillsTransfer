# Notices

PillsTransfer is free software: you can redistribute it and/or modify it under the terms of the GNU Affero General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version. It is distributed WITHOUT ANY WARRANTY; see `LICENSE`.

## Gadgetbridge

Parts of PillsTransfer are derived from Gadgetbridge, https://codeberg.org/Freeyourgadget/Gadgetbridge
Copyright (C) Gadgetbridge contributors — GNU Affero General Public License v3.0 or later.

| PillsTransfer | Derived from (Gadgetbridge, Xiaomi support) |
|---|---|
| `core/Auth.java` | `XiaomiAuthService` (handshake, key derivation, encryption) |
| `core/SppV1.java` | `XiaomiSppPacketV1`, `XiaomiSppProtocolV1` |
| `core/SppV2.java` | `XiaomiSppPacketV2`, `XiaomiSppProtocolV2` (frames, checksum, session) |
| `core/Upload.java` | `XiaomiDataUploadService` |
| `core/Messages.java` | the protobuf definitions `xiaomi.proto`, `wear_account.proto`, `wear_watch_face.proto`, `wear_mass.proto` (field numbers) |
| `core/Session.java` | the sequence of `XiaomiSppSupport`, `XiaomiWatchfaceService` and the services above |

The code was rewritten without the Gadgetbridge framework and without libraries (a small protobuf coder and AES-CCM on plain AES replace protobuf-javalite and BouncyCastle). The reference read was a copy of the Gadgetbridge sources of December 2026.

## Pills Maker

The `.bin` container layout checked by `core/BinCheck.java` follows Pills Maker (`pills/container.py`, `docs/bin-format.md`), GNU General Public License v3.0 or later. The pill of the app icon comes from the Pills Maker icon.

## Gradle wrapper

`gradlew`, `gradlew.bat` and `gradle/wrapper/gradle-wrapper.jar` are part of Gradle, Apache License 2.0.

## Trademarks

Xiaomi, Mi Fitness and Smart Band are trademarks of their owners. PillsTransfer is not affiliated with Xiaomi.
