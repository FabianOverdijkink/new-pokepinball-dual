# New Poké Pinball on two screens (Anbernic RG DDS)

An unofficial modification of [New Poké Pinball Ruby and Sapphire](https://github.com/ZallaxDev/new-pokepinball)
by Zallax and contributors. It is not made or supported by them: please don't report problems with it there.

- The table runs over both screens; menus, videos, the pause and the options are whole on the upper one.
- A bonus table is whole on the lower screen (set once; after that, Height in the options moves it).
- The game's own update button works: the app puts this modification in the new official version by itself.
- The game's own code is not changed. There is no ROM in here: you add your own in the game.
- Leave the world ranking off: it does not allow modified versions.

## Building

There is no ready-made APK. You need Windows, Python 3, Git, a JDK, and the Android SDK with build-tools 36.0.0,
platform 36 and NDK 27.2.12479018.

    python build.py             # downloads the newest official version and checks it
    python build.py --install   # and puts it on the DDS that adb sees
    python build.py --all       # for the emulator (x86_64) too

The first build makes a signing key of your own in `key/`. **Keep that folder.** With another key Android refuses the new
version over the old one, and removing the app loses your save. **Don't share `key/` or the APK you built:** the APK
holds the key too, because the app signs its own updates.

The official app has to be removed first, as it is signed with another key. That removes its save as well.

## What is where

| Folder | What |
|---|---|
| `src/` | `PinballDualview` (the two screens) and `Patcher` (makes a two-screen APK from an official one) |
| `native/` | `dual.c`: decides for each frame what goes on which screen |
| `sdl/` | the Java classes of SDL 2.32.10 (zlib licence), only to compile against |
| `tools/` | `MakeKey`: writes your key the way `Patcher` reads it |

## Licence

[CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/), the same as the port this is based on
(copyright 2026 Zallax and contributors; see its
[LICENSE-PORT.md](https://github.com/ZallaxDev/new-pokepinball/blob/v1.0.0/LICENSE-PORT.md) for what that covers).
`sdl/` keeps its own zlib licence. Pokémon and Pokémon Pinball belong to their owners.
