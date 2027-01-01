# Hueco

An Android client for [Hue](https://github.com/Merkoba/Hue), the chat server where a room shares its images, TV and radio.

*Hueco* is Spanish for "hole", and it has "Hue" in it.

## Features

- **Chat** with replies, edits, likes, link previews and mentions
- **Image** and **TV** above the chat. Drag the bar between them to resize, or hide the media
- **YouTube, Twitch, video and audio** on TV, with full screen. You can jump to where someone else is in the video
- **Image viewer** for everything the room has shown lately
- **Uploads** of pictures, videos and music, or change the image and TV with a link or a search
- **Whispers**, the user list and room switching in the side drawer
- **Radio** that keeps playing after you leave the app

| Gesture | Action |
|---|---|
| Hold a message | Reply, like, copy, whisper, edit or delete |
| Tap the image | Open the viewer |
| Swipe sideways in the viewer | Older or newer image |
| Swipe down in the viewer | Close |
| Swipe up or hold in the viewer | Save |
| Double-tap a side of a video | Skip 5 seconds back or forward |
| Hold a video | Play at 2× speed |

The input also takes `/me`, `/image` and `/tv`.

## Good to know

- Hueco signs in like a Hue bot does, so it needs no changes on the server. That method sends the password on every connection, so the app has to keep it. It is encrypted with a key held by Android and left out of backups.
- After a wrong password, Hue blocks your address for two minutes.
- The app leaves the room a minute after you leave the app, and catches up when you return. There are no notifications.
- You can sync your video to people on the website, but they can't sync to you. Hue only asks website users.
- The radio stations are copied from Hue's default configuration, because the server only sends them to the website.
- Creating an account, changing room settings, moderation, drawing and the message board are only on the website.

## Requirements

Android 10 or newer, and a Hue server with HTTPS.

## Build

You need JDK 17 or newer, Gradle 8.14 and the Android SDK with platform 36.

1. Create `local.properties` in the project root with the path to your SDK:

   ```properties
   sdk.dir=/path/to/android-sdk
   ```

2. Build and install a debug version on a connected phone. Debug versions also accept servers without HTTPS:

   ```sh
   gradle :app:installDebug
   ```

### Tests

```sh
gradle :app:testDebugUnitTest
```

Tests that need a Hue server are skipped unless you point them to one. Use a throwaway server, because they post in its main room. It needs two users, `ack` (as superuser) and `bob`, both with the password `pass1234`. Raise `anti_spam_max_limit` and `anti_spam_chat_limit` on it, because the tests send more than a person would.

```sh
HUE_SERVER=http://localhost:3210 gradle :app:testDebugUnitTest
```

`ScreensTest` leaves pictures of the app in `app/build/screens`. It expects the room to already have an image with the comment "a comment on the picture", and a video. `LockoutTest` gets its address blocked on purpose, so it uses `HUE_LOCKOUT_SERVER` instead. Run it on its own.

### Release builds

```sh
gradle :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/`. It is unsigned unless these two files are in the project root:

- `hueco.jks`: a keystore containing a key with the alias `hueco`
- `keystore.properties`: one line, `password=...`, used for both the keystore and the key

Git ignores both. Back them up, because Android only installs an update signed with the same key as the installed app.

### Emulator

Don't test on an Android emulator or virtual machine. It isn't necessary and it is too slow, especially in cloud sessions, so skip it: build the APK and try it on a real phone instead. The tests above don't need an emulator, so still run them.

## How it's made

Hueco is written in Kotlin with Jetpack Compose. It uses Socket.IO for the connection, Media3 for video and radio, and Coil and Telephoto for pictures.

| File | What it does |
|---|---|
| `Connection.kt` | The socket, signing in, reconnecting and uploads |
| `Protocol.kt` | Hue's data as Kotlin types |
| `Room.kt` | Applies each server event to the state of the room |
| `Format.kt` | Turns message text into styled text and links |
| `Players.kt`, `Radio.kt` | Video, YouTube, Twitch and the radio |
| `Store.kt` | Settings and the encrypted password |
| `RoomScreen.kt`, `Chat.kt`, `Drawer.kt`, `Viewer.kt`, `LoginScreen.kt` | The screens |

## License

Hueco is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License, version 3, as published by the Free Software Foundation. It comes with no warranty. See [LICENSE](LICENSE) for the full text.
