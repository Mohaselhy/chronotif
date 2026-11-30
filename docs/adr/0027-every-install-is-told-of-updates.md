# Every install is told of updates, on any network

Supersedes ADR 0025 in part: the download waiting for Wi-Fi, and Update available showing once per build.

Friends asked about new features hadn't tried them: their installs were behind. A sideloaded app's own updater is the only way a fix reaches a phone, so every install now hears about every update until it's installed.

The daily check downloads a new build of the channel on any network. ADR 0025 kept the download to Wi-Fi on an estimate of about 300 MB a month on Nightly, but the APK is under 1 MB (0.92 MB for nightly 0.3.3-435), so a build every day costs under 30 MB a month, and a phone only on mobile data was never updated at all.

*Install updates by themselves* (Auto-update) stays, on unless turned off, and someone who turned it off keeps it off. Its meaning is now how an update installs, not whether you hear about it:

- **On**, with "Install unknown apps" allowed on Android 12+: the update installs with no tap, once the battery isn't low, since installing restarts the listener and the Panel.
- **Off**, or Android won't install without asking: the update is downloaded first and Android's question is posted as **Update available**, so one tap installs it. With the switch off, Android asks even where it could install silently.

Update available can be swiped away. On Stable it comes back with each daily check until the build is installed. On Nightly a new build arrives most days with its own notice, so a build already asked about isn't asked again.

## Considered Options

- **Remove the switch, always install silently where allowed**: fastest for fixes, but it takes away the one choice people have over what runs on their phone.
- **Remove the switch, never install silently**: every install is a choice, but it depends on the tap people already skip.
- **Keep downloads to Wi-Fi**: saves a few megabytes, and leaves phones only on mobile data behind for good.
- **Remind daily on Nightly too**: doubles the notices on a channel that already gets one most days.

## Consequences

- The `available` outcome in Usage data now means a Nightly build was already asked about; `waiting` means the install waits for the battery.
- An install that waited for Wi-Fi under an older version drops that wait and asks at the next daily check.
- The README, the website, `docs/guide.md`, `CONTRIBUTING.md` and the release notes no longer say updates wait for Wi-Fi.
