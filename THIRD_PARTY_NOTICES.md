# Third-party notices

Bugeye bundles the third-party components below. Each keeps its own licence.
Bugeye's own code is under Apache-2.0 (see `LICENSE`).

## Onest (font)

- Used for: text in the debug UI on Android and iOS.
- Files: `android/bugeye/src/main/res/font/bugeye_onest.ttf` and `ios/Sources/Bugeye/Fonts/Onest.ttf`, both the variable font `Onest[wght].ttf` from the Google Fonts repository (https://github.com/google/fonts/tree/main/ofl/onest)
- Copyright: 2021 The Onest Project Authors (https://github.com/googlefonts/onest)
- Licence: SIL Open Font License 1.1, no Reserved Font Name
- Licence text: `android/bugeye/src/main/resources/ONEST_OFL.txt` (ships inside the Android artifact) and `ios/Sources/Bugeye/Fonts/OFL.txt` (ships in the Swift package bundle). If the font files move, the licence text moves with them.

The font is bundled unmodified and is not sold on its own.

## JetBrains Mono (font)

- Used for: JSON in the debug UI on both platforms.
- Files: `ios/Sources/Bugeye/Fonts/JetBrainsMono-Regular.ttf` and `android/bugeye/src/main/res/font/bugeye_jetbrains_mono.ttf`, both the static font `fonts/ttf/JetBrainsMono-Regular.ttf` from the JetBrains Mono repository (https://github.com/JetBrains/JetBrainsMono)
- Copyright: 2020 The JetBrains Mono Project Authors (https://github.com/JetBrains/JetBrainsMono)
- Licence: SIL Open Font License 1.1, no Reserved Font Name
- Licence text: `ios/Sources/Bugeye/Fonts/JetBrainsMono-OFL.txt` (ships in the Swift package bundle) and `android/bugeye/src/main/resources/JETBRAINS_MONO_OFL.txt` (ships inside the Android artifact). If a font file moves, its licence text moves with it.

The font is bundled unmodified and is not sold on its own.

## Material Symbols Rounded (icon paths)

- Used for: the icons in the Android debug UI, copied as vector path data.
- Files: `android/bugeye/src/main/kotlin/dev/bugeye/runtime/theme/Symbols.kt`, from the `@material-symbols/svg-400` rounded set (https://github.com/marella/material-symbols)
- Copyright: Google LLC
- Licence: Apache-2.0
- Licence text: `LICENSE`, the same licence as Bugeye's own code

## Adding an entry

Add a section for every bundled third-party file or source copy (fonts, images, copied code). Do not list normal build or runtime dependencies; Gradle and SwiftPM declare those.

```
## <Name> (<kind: font, code, image, ...>)

- Used for: <what it does in Bugeye>
- Files: <paths in this repo>
- Copyright: <holder and year, as in the upstream licence>
- Licence: <SPDX name and version>
- Licence text: <path to the licence file shipped with the files>
```

Check that the licence allows redistribution inside an Apache-2.0 project, and ship its text next to the files.
