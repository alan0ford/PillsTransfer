# Self test

Runs the protocol code of the app (`app/src/main/java/.../core`, plain Java) against
`FakeBand`, a pretend band written from the same protocol, plus checks of the helpers:
AES-CCM against vectors made with the Python `cryptography` library, the protocol 2
checksum (CRC-16/ARC), protobuf, the `.bin` check, the key import from a log zip.

It proves that the code is consistent and handles lost frames, NACKs and errors; it does
not prove that a real band answers the same way.

Java 17 or later (Android Studio's own Java will do). From the project folder:

```
javac -d build/selftest app/src/main/java/io/github/alan0ford/transferface/core/*.java selftest/src/*.java
java -cp build/selftest SelfTest selftest [file.bin]
```

With a `.bin` (for example one made with Pills Maker) the check of the file is tested
too and that file is the one sent to the pretend band. One test waits on purpose for
lost frames: the whole run takes about a minute.
