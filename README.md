# CleanPipe Extractor

[![CI](https://github.com/TeamNewPipe/CleanPipeExtractor/actions/workflows/ci.yml/badge.svg?branch=dev&event=schedule)](https://github.com/TeamNewPipe/CleanPipeExtractor/actions/workflows/ci.yml) [![JIT Pack Badge](https://jitpack.io/v/teamnewpipe/CleanPipeExtractor.svg)](https://jitpack.io/#teamnewpipe/CleanPipeExtractor) [JDoc](https://teamnewpipe.github.io/CleanPipeExtractor/javadoc/) • [Documentation](https://teamnewpipe.github.io/documentation/)

CleanPipe Extractor is a library for extracting video details, playable stream links, and other data from YouTube. It can be used independently of the CleanPipe app.

## Usage

CleanPipe Extractor is available at JitPack's Maven repo.

If you're using Gradle, you could add CleanPipe Extractor as a dependency with the following steps:

1. Add `maven { url 'https://jitpack.io' }` to the `repositories` in your `build.gradle`.
2. Add `implementation 'com.github.teamnewpipe:CleanPipeExtractor:INSERT_VERSION_HERE'` to the `dependencies` in your `build.gradle`. Replace `INSERT_VERSION_HERE` with the [latest release](https://github.com/TeamNewPipe/CleanPipeExtractor/releases/latest).
3. YouTube streams need their JavaScript challenges solved, which needs a modern JavaScript engine (Rhino can not run the solver). Give it a `YoutubeJavaScriptRuntime` with `YoutubeService.setJavaScriptRuntime`, such as one built on QuickJS. Without one, only the streams which have no challenges can be used.

> [!NOTE]
> To use CleanPipe Extractor in Android projects with a `minSdk` below 33, [core library desugaring](https://developer.android.com/studio/write/java8-support#library-desugaring) with the `desugar_jdk_libs_nio` artifact is required.

### Testing changes

#### Maven Central

CleanPipe Extractor's snapshots are available on Maven Central's snapshot repository. These versions
are based on the commit's short hash (for e.g. `git rev-parse --short HEAD`) and are available for
90 days since the date of publication/commit.

```kotlin
repositories {
    maven(url = "https://central.sonatype.com/repository/maven-snapshots/")
}

dependencies {
    implementation("net.newpipe:extractor:${LAST_COMMIT_SHORT_HASH}-SNAPSHOT")
}
```

#### Local

To test changes quickly you can build the library locally. A good approach would be to add something like the following to your `settings.gradle`:

```groovy
includeBuild('../CleanPipeExtractor') {
    dependencySubstitution {
        substitute module('com.github.teamnewpipe:CleanPipeExtractor') with project(':extractor')
    }
}
```

Another approach would be to use the local Maven repository, here's a gist of how to use it:

1. Add `mavenLocal()` in your project `repositories` list (usually as the first entry to give priority above the others).
2. It's _recommended_ that you change the `version` of this library (e.g. `LOCAL_SNAPSHOT`).
3. Run gradle's `ìnstall` task to deploy this library to your local repository (using the wrapper, present in the root of this project: `./gradlew install`)
4. Change the dependency version used in your project to match the one you chose in step 2 (`implementation 'com.github.teamnewpipe:CleanPipeExtractor:LOCAL_SNAPSHOT'`)


> [!TIP]
> Tip for Android Studio users: After you make changes and run the `install` task, use the menu option `File → "Sync with File System"` to refresh the library in your project.

## Supported site

Only YouTube is supported. Its service ID remains `0`.

Apps switching from the version with multiple services must remove references to the other
services. Their service IDs, names, and URLs are no longer recognized, and saved items from those
services cannot be opened with this library. The Java package names remain
`org.schabi.newpipe.extractor`.

## License

[![GNU GPLv3 Image](https://www.gnu.org/graphics/gplv3-127x51.png)](https://www.gnu.org/licenses/gpl-3.0.en.html)  

CleanPipe Extractor is Free Software: You can use, study share and improve it at your
will. Specifically you can redistribute and/or modify it under the terms of the
[GNU General Public License](https://www.gnu.org/licenses/gpl.html) as
published by the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.  
