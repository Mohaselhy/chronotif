plugins {
    id("com.android.application")
}

// Release signing comes from the environment (CI secrets or a local shell).
// Without it, release builds fall back to the debug key so they stay installable.
val releaseKeystore: String? = System.getenv("CHRONOTIF_KEYSTORE")
// Custom release is a separate package; signing is performed locally with its permanent key.
val customRelease = providers.gradleProperty("customRelease").orNull == "true"

// PostHog (EU) project key for Usage data, compiled into Stable and Nightly builds only.
val USAGE_DATA_KEY = "phc_zWiU4QUsQFcsXwSrzyUB9BFvagv2B2YE4tLq5xpjtEEr"

// Reserve the last code in each version's range for stable, above all of its nightlies.
val nightlyBuild = providers.gradleProperty("nightlyBuild").orNull?.toInt()?.also {
    require(it in 1..9998) { "nightlyBuild must be between 1 and 9998" }
}

android {
    namespace = "app.chronotif"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.chronotif"
        manifestPlaceholders["appLabel"] = if (customRelease) "Chronotif Custom" else "@string/app_name"
        manifestPlaceholders["allowReplacementLock"] = (!customRelease).toString()
        minSdk = 30
        targetSdk = 36
        // This is the next stable version. CI adds the nightly suffix and build number to release
        // builds only (see androidComponents below).
        versionName = "0.3.4"
        val baseCode = versionName!!.split('.').map(String::toInt).fold(0) { acc, p -> acc * 100 + p }
        versionCode = baseCode * 10000 + 9999
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("CHRONOTIF_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("CHRONOTIF_KEY_ALIAS")
                keyPassword = System.getenv("CHRONOTIF_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        // Debug installs next to stable/nightly instead of colliding with their signing key.
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            if (customRelease) {
                applicationIdSuffix = ".custom"
                versionNameSuffix = "-custom-stage13x-r26z-top-boundary-long-middle-fold"
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: if (customRelease) null else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        // BuildConfigSource below writes app.chronotif.BuildConfig instead.
        buildConfig = false
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric also fetches instrumented Android jars at test runtime.
        unitTests.all {
            it.systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2/")
        }
    }

    lint {
        // Target 36 on purpose until 37's behaviour changes are tested on real devices.
        disable += setOf("OldTargetApi", "GradleDependency")
    }

    // No Google-encrypted dependency metadata blob in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation("com.qmdeve.liquidglass:core:1.0.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.17")
}

/**
 * Bundles the website's release notes into the APK, so What's new can show them offline after an
 * update. One file, website/src/releases.json, is the source for both.
 */
abstract class ReleaseNotesAsset : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val source: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = output.get().asFile
        out.mkdirs()
        source.get().asFile.copyTo(File(out, "releases.json"), overwrite = true)
    }
}

/**
 * Writes app.chronotif.BuildConfig in place of AGP's, which always holds the version name and
 * code. Those differ for every nightly, so they would change the compiled code and make each
 * publish compile, test and shrink the app again instead of taking it from the main build's
 * cache. AppVersion reads them from the package at runtime.
 */
abstract class BuildConfigSource : DefaultTask() {
    @get:Input
    abstract val debug: Property<Boolean>

    @get:Input
    abstract val applicationId: Property<String>

    @get:Input
    abstract val nightly: Property<Boolean>

    @get:Input
    abstract val custom: Property<Boolean>

    @get:Input
    abstract val usageDataKey: Property<String>

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun write() {
        val dir = output.get().asFile.resolve("app/chronotif")
        dir.mkdirs()
        dir.resolve("BuildConfig.java").writeText(
            """
            |package app.chronotif;
            |
            |public final class BuildConfig {
            |  public static final boolean DEBUG = ${debug.get()};
            |  public static final String APPLICATION_ID = "${applicationId.get()}";
            |  public static final boolean NIGHTLY = ${nightly.get()};
            |  public static final boolean CUSTOM = ${custom.get()};
            |  public static final String USAGE_DATA_KEY = "${usageDataKey.get()}";
            |}
            |""".trimMargin()
        )
    }
}

val releaseNotesAsset = tasks.register<ReleaseNotesAsset>("releaseNotesAsset") {
    source.set(rootProject.layout.projectDirectory.file("website/src/releases.json"))
}

androidComponents {
    // The nightly number only reaches the release build's manifest. No compiled code and no debug
    // build changes with it, so a publish takes the compiled app, tests and lint that the push to
    // main already ran from the Gradle build cache (build.yml).
    onVariants(selector().withBuildType("release")) { variant ->
        if (customRelease && nightlyBuild == null) {
            // Fixed custom release code, shared by all custom stages for in-place rollback.
            // Keep this value unchanged in future custom stages; distinguish builds by versionName.
            variant.outputs.forEach { it.versionCode.set(3050124) }
        }
        if (nightlyBuild != null) {
            val stable = android.defaultConfig
            variant.outputs.forEach {
                it.versionCode.set(stable.versionCode!! - 9999 + nightlyBuild)
                it.versionName.set("${stable.versionName}-nightly.$nightlyBuild")
            }
        }
    }
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(releaseNotesAsset, ReleaseNotesAsset::output)
        val release = variant.buildType == "release"
        val buildConfig = tasks.register<BuildConfigSource>("write${variant.name.replaceFirstChar(Char::uppercase)}BuildConfig") {
            debug.set(!release)
            applicationId.set(variant.applicationId)
            nightly.set(release && nightlyBuild != null)
            custom.set(release && customRelease)
            // PostHog's project key for Usage data (ADR 0016). It can only send events, not read
            // them, so it's public like the rest of the code. The debug build sends no Usage
            // data: test runs on a developer's phone aren't use.
            usageDataKey.set(if (release && !customRelease) USAGE_DATA_KEY else "")
        }
        variant.sources.java?.addGeneratedSourceDirectory(buildConfig, BuildConfigSource::output)
    }
}
