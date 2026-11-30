<h1 align="center">CleanPipe Extractor</h1>
<p align="center"><b>A lightweight, YouTube-only extraction library forked from NewPipeExtractor for <a href="https://github.com/Cellulose-Type-C/CleanPipe">CleanPipe</a>.</b></p>

<p align="center">
  <a href="https://github.com/Cellulose-Type-C/CleanPipeExtractor/actions/workflows/ci.yml"><img src="https://github.com/Cellulose-Type-C/CleanPipeExtractor/actions/workflows/ci.yml/badge.svg?branch=dev" alt="CI"></a>
  <a href="https://www.gnu.org/licenses/gpl-3.0"><img src="https://img.shields.io/badge/License-GPL%20v3-blue.svg" alt="License: GPLv3"></a>
</p>

CleanPipe Extractor is a modernized, YouTube-focused extraction library built for Android (Java 17 bytecode, desugaring-compatible) and JVM desktop targets. It can also be used standalone outside the [CleanPipe](https://github.com/Cellulose-Type-C/CleanPipe) app.

> [!NOTE]
> CleanPipe Extractor is an independent fork of [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) and is not affiliated with NewPipe, Google, or YouTube.

## What Changed vs. Upstream NewPipeExtractor

* **YouTube-only focus:** Removed legacy non-YouTube services (SoundCloud, Bandcamp, media.ccc.de, and PeerTube) to cut dependencies, binary size, and maintenance overhead. YouTube remains `ServiceList.YouTube` (service ID `0`).
* **`org.cleanpipe.*` package namespace:** Internal packages, generated timeago parsers, protobuf packages, and Maven coordinates are migrated to `org.cleanpipe.extractor` / `org.cleanpipe:extractor`.
* **Player client fallback chain:** Tries `VISIONOS` → `IOS` → `ANDROID_VR` → `ANDROID` for anonymous extraction before falling back to signed-in clients.
* **Signed-in playback recovery (`WEB_SAFARI` & `WEB_CREATOR`):** Supports signed-in HLS streams via `WEB_SAFARI` with automatic fallback to YouTube Studio (`WEB_CREATOR`) and session-aligned `PoTokenProvider` support.
* **Country & localization controls:** Supports per-country timezone/language alignment and optional anonymous country search without disturbing English UI parsing.
* **Bundled QuickJS/EJS challenge solver:** Uses the bundled [yt-dlp/ejs](https://github.com/yt-dlp/ejs) AST solver via `YoutubeService.setJavaScriptRuntime(YoutubeJavaScriptRuntime)`.

## Usage

### With a Sibling Checkout (Recommended for CleanPipe)

Clone `CleanPipeExtractor` next to your [CleanPipe](https://github.com/Cellulose-Type-C/CleanPipe) checkout:

```bash
git clone https://github.com/Cellulose-Type-C/CleanPipe.git CleanPipe
git clone https://github.com/Cellulose-Type-C/CleanPipeExtractor.git CleanPipeExtractor
```

CleanPipe's `settings.gradle.kts` automatically picks up `../CleanPipeExtractor` via Gradle composite builds (`includeBuild`). You can also map it manually in another Gradle project:

```kotlin
includeBuild("../CleanPipeExtractor") {
    dependencySubstitution {
        substitute(module("org.cleanpipe:extractor")).using(project(":extractor"))
    }
}
```

### Via JitPack or Local Maven

Add JitPack to your repositories and depend on a commit or tag from `Cellulose-Type-C/CleanPipeExtractor`:

```kotlin
repositories {
    maven(url = "https://jitpack.io")
}

dependencies {
    implementation("com.github.Cellulose-Type-C:CleanPipeExtractor:<tag-or-commit>")
}
```

Or publish to your local Maven repository (`~/.m2` or `extractor/build/maven`):

```bash
./gradlew :extractor:publishReleasePublicationToMavenLocal
# or build local repo artifacts at extractor/build/maven:
./gradlew :extractor:publishReleasePublicationToLocalRepository
```

### JavaScript Runtime & Android Desugaring

* Pass a modern JavaScript runtime (such as QuickJS; Rhino is not supported) via `YoutubeService.setJavaScriptRuntime(...)` so stream `n`/signature challenges can be solved.
* For Android apps with `minSdk < 33`, enable core library desugaring with `desugar_jdk_libs_nio`.

## Building & Testing

**Prerequisites:** JDK 21 (compiles Java 17 bytecode).

```bash
# Run Checkstyle and the offline mock test suite
./gradlew check -Ddownloader=MOCK

# Run live YouTube smoke tests (requires network access)
./gradlew :extractor:test -Ddownloader=REAL -Djunit.tags=smoke
```

## License

[![GNU GPLv3](https://www.gnu.org/graphics/gplv3-127x51.png)](https://www.gnu.org/licenses/gpl-3.0.en.html)

CleanPipe Extractor is Free Software distributed under the [GNU General Public License v3 or later](LICENSE). Built on [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) and [yt-dlp/ejs](https://github.com/yt-dlp/ejs).
