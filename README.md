# WatcherLauncher

An Android TV launcher and media browser, built for the remote. Use it as an app first. Making it your default Home launcher is optional.

**Status: Alpha development preview.** No public APK is available yet. The source in this repository is the original Plex prototype; it does not build the newer Shield integration used for the current device tests.

## What is being tested

- **Plex and live TV:** Browse movies and shows, resume playback, and use a compatible guide source.
- **YouTube and audio:** Browse and play videos, or listen to a Plex music library.
- **Movie Night:** A TV-hosted session for people on the same network. Guests browse posters on their phones and send a trailer to the TV. The host chooses the full film.
- **Phone setup and games:** Configure supported connections by QR. Live RomM pairing and full Moonlight integration are not ready.

These describe the newer, separately staged integration. They are not a feature list for the original source prototype.

## Known alpha issues

- Movie Night’s featured shelves may favor the start of the alphabet, and the phone page does not yet make the full Plex catalog reachable.
- RomM setup can show an expired QR on the first scan. Live account pairing still needs verification.
- Movie posters can flicker when switching tabs. Inline trailer playback and the full selection flow still need an end-to-end device test.

[Project site](https://jpluker.github.io/WatcherLauncher-Alpha/)

## Build the original prototype

Use JDK 17, Android SDK platform 36, Build Tools 35.0.0, and Gradle 8.13. Open the repo in Android Studio or run `gradle :app:assembleDebug`. This builds the older Plex prototype, not the current Shield candidate.

## Privacy and credits

Use setup and Movie Night only on a trusted local network. Never post an account token, your TV’s address, your QR code or a guest invite link. Use cropped screenshots in bug reports.

Plex, YouTube, SmartTube, RomM, Tunarr and Moonlight are separate projects or services; WatcherLauncher is not affiliated with them. No open-source license is granted for WatcherLauncher until one is published.

[Public testing guidelines](CONTRIBUTING.md)
