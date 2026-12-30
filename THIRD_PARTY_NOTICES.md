# Third-party materials — preliminary inventory

This draft is not a completed software bill of materials or a licensing opinion.

- `shared/.../font/song.ttf` identifies itself as Noto Serif SC ExtraLight, 2.003-H1, copyright (c) 2017–2024 Adobe, SIL Open Font License 1.1. The embedded license statement and upstream [Noto CJK Serif](https://github.com/notofonts/noto-cjk/blob/main/Serif/LICENSE) agree. Preserve the bundled OFL text and attribution in LICENSES. Confirm the exact binary's origin before public distribution.
- Gradle wrapper scripts and jar: Apache-2.0. Retain original license headers and bundled license. [Gradle license](https://github.com/gradle/gradle/blob/master/LICENSE).
- Weather implementation uses Open-Meteo and credits GeoNames/CC BY 4.0. Verify the service's current [terms](https://open-meteo.com/en/terms) for the intended deployment; data licensing and API commercial usage are distinct.
- Direct dependency declarations are in root build.gradle.kts, shared/build.gradle.kts and androidApp/build.gradle.kts (Kotlin, Compose, AndroidX, Room, SQLite, Kotlinx, Ktor, Okio, KSP). Resolve transitive dependencies and retain their license notices before release.
- Project visuals: ink_moon.jpg, ink_wash.jpg, moon_lake.png, Journal.png and journal0–3.jpg. The project owner confirmed on 2026-12-30 that these assets were generated with Muse AI. No external photo source was identified in the embedded metadata. Downstream redistributors should respect any applicable third-party rights and service terms.
- Project source contributors must be identified and their authority to license collective code confirmed. A root project license does not automatically relicense external fonts or visual assets.
