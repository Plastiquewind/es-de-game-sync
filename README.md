# ES-DE Game Sync

Android app that keeps the Android Games list in [ES-DE](https://es-de.org/) up to date. Install a game and it appears in ES-DE; uninstall it and its entry goes away.

This is an unofficial companion app, not part of ES-DE.

## What it does

- Listens for installs and uninstalls in a foreground service that starts at boot. It also compares the full list when it starts and when an SD card is mounted.
- Adds an entry for each launchable app that is marked as a game, comes from the Epic Games Store, or opens with the standard start screen of Unreal, Unity, Godot or Cocos. Known emulators and apps already listed in another ES-DE system are skipped.
- Asks about a newly installed app that it does not recognise as a game, since many ports lack the mark. Press `Add` on the notification to put it in the list.
- Removes entries only for apps that are no longer installed. Entries it cannot read are left alone.
- Matches entries by package name, so custom names are kept. A reinstalled game gets its previous name back.
- Does not bring back an entry you deleted in ES-DE. In the app, select a game or app to show or hide it.
- Saves the app icon for entries that have no picture. Existing pictures are never replaced.
- Restarts ES-DE to show changes. After an install or uninstall, it waits until ES-DE has been on screen for about two seconds. After you show or hide a game, it closes ES-DE in the background, so the new list is there when you go back. If a game may still be running, it waits instead.
- Does nothing while the ROMs folder is unavailable.
- Updates itself. When you open the app it asks GitHub for a newer version, at most once a day, and shows it above the games if there is one. You can also check in `Settings > Version`. Android asks before anything is installed.

## Setup

1. Install the APK and open the app.
2. Go through the setup list and allow each permission.
3. In ES-DE, turn on `Main menu > Other settings > Enable custom event scripts`, then restart ES-DE once after sync has started.
4. Choose `Start sync` and check what the first sync will add and remove.

Requires Android 11 or later. The app is always shown in landscape.

| Permission | Why |
|---|---|
| All files access | Write entries, icons and the restart script |
| Notifications | Show that the service is running and ask about new apps |
| Unrestricted battery | Keep the service alive |
| Usage access | Know when ES-DE is on screen |
| Display over other apps | Reopen ES-DE after restarting it |
| Install unknown apps | Install updates; asked for with the first update |

## How the restart works

An ordinary app may not be able to close another app: Android 14 forbids it, and a Retroid Pocket 5 on Android 13 ignored the request too. So the app installs `ES-DE/scripts/startup/esde-game-sync.sh`, which ES-DE runs when it starts. The script waits for the file `esde-game-sync.reload` and then ends the ES-DE process it belongs to. `RestartActivity` covers the screen meanwhile, shows which games were added or removed, and opens ES-DE again.

## Code

| File | Role |
|---|---|
| `Planner` | Decides what to add and remove; no Android classes, covered by unit tests |
| `Library` | Reads installed apps and entries, applies the plan |
| `Artwork` | Saves missing icons |
| `Esde` | ES-DE's folders and settings, what is on screen |
| `SyncService` | Reacts to events, syncs, decides when to restart ES-DE |
| `RestartActivity` | Restarts ES-DE behind a cover screen |
| `MainActivity` | Games, settings and setup screens, for gamepad and touch |
| `Release` | Reads a GitHub release and compares versions; covered by unit tests |
| `Updater` | Checks for a new version, downloads it and passes it to Android's installer |
| `Ui` | Shared look: tiles, rows, buttons, button hints |

`app/src/main/res/raw/emulators.txt` comes from the package names in ES-DE's `es_find_rules.xml`, minus two real games whose names some emulator forks reuse.

## Build

Needs JDK 17 and the Android SDK (platform 34).

```
./gradlew testReleaseUnitTest assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. Without a release key it is signed with the local Android debug key.

## Release

Android only installs an update that is signed with the same key as the installed app. Create the key once, keep it outside the repository and back it up: without it, no update can be installed over earlier versions.

```
keytool -genkeypair -keystore es-de-game-sync.jks -alias release -keyalg RSA -keysize 4096 -validity 10000
```

Put its location and password in `~/.gradle/gradle.properties`, with forward slashes in the path:

```
esdeGameSyncKeystore=C:/path/to/es-de-game-sync.jks
esdeGameSyncKeystorePassword=...
```

For each release:

1. Raise both `versionCode` and `versionName` in `app/build.gradle`.
2. Build, and check that Gradle does not warn about a missing release key.
3. Publish a GitHub release with the tag `v` + `versionName`, for example `v0.2.0`, and attach the APK. Its description is shown in the app before updating. Drafts and pre-releases are not offered.

The app reads releases without signing in, so the repository has to be public.

## Tested

Retroid Pocket 5, Android 13, ES-DE 3.5.0 as the home app, ROMs on an SD card. Sync also starts by itself after a reboot. Not tested yet: removing and reinserting the SD card, and ES-DE when it is not the home app.
