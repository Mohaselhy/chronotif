# The nightly number stays out of compiled code

Publishing a nightly took three to four minutes, most of it compiling, testing and linting a commit the push to main had already built and checked. The nightly number is the only thing that differs, and it reached every build: it changed the version name and code, which AGP writes into `BuildConfig`, so the debug build, the unit tests, lint and the release build all ran again for every number.

The number now reaches only the release build's manifest. Debug builds ignore `-PnightlyBuild`. AGP's `BuildConfig` is turned off and `app/build.gradle.kts` writes `app.chronotif.BuildConfig` itself, with `DEBUG`, `APPLICATION_ID`, `NIGHTLY` and `USAGE_DATA_KEY` but no version. Code reads the version through `AppVersion`, which asks the package manager once, the first time it's needed. A publish restores the Gradle cache the last push to main saved and takes everything but R8 and packaging from it. R8 still runs, because it reads the linked resources, which hold the manifest's version. The website job starts with the build, gets ready while the APK builds, and deploys as soon as the release is published.

`build.yml` skips `lintVitalRelease`, because `lintDebug` runs every check on the same sources in the same command.

## Considered Options

- **Keep AGP's `BuildConfig`.** Rejected: its version fields are compile-time constants, so any nightly number recompiles and re-shrinks the app.
- **Let each push to main build and sign the nightly, and have a publish only upload it.** Faster still, but nightly numbers would come from the push's run instead of the publish, and every main build would need the signing key.
- **Turn off resource shrinking so R8 no longer reads the manifest.** Tried. R8 still ran, and the APK hardly changed.
