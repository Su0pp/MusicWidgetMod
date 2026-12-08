# Music Widget (Fabric, Minecraft 26.3, Linux)

Client-side HUD widget: track title, artist, album art and a progress bar, always on screen.
Works with any MPRIS player (Spotify, mpv, Firefox, SPlayer, ...) through `playerctl`.
If several players are running (e.g. Firefox's own MPRIS and plasma-browser-integration) the widget picks the one that is playing and has the most info (artist, art), unless `player` is set.

## Requirements
- Java 25, Fabric Loader 0.20.1+, Fabric API for 26.3
- `playerctl` installed (`sudo pacman -S playerctl` / `apt install playerctl`)
- Minecraft must be launched from an environment where `playerctl` is on the PATH
  (or set `playerctlPath` in the config to the full path)

## Build
```
gradle wrapper --gradle-version 9.2   # once, if there is no gradlew yet
./gradlew build
```
The jar ends up in `build/libs/music-widget-0.1.0.jar`. Put it in `mods/` with Fabric API.

## Controls
- **F7 / F8 / F9**: previous / play-pause / next, from anywhere in game (rebindable)
- **J**: shows clickable |< > >| buttons right on the widget (and frees the mouse cursor);
  press J again or Escape to hide them

## Lyrics (Kaiku)
On the **large** size, if Kaiku is running, the current lyric line is shown under the artist.
The widget fetches `kaiku --ctl lyrics` once per track (word-synced or line-synced songs) and works out
the current line and word itself, every frame, from the line/word start times and a smoothed song clock,
so quick lines and words are not skipped. `kaiku --ctl watch status` (pushed on every line change) plus a
slow `status` poll (about once a second) keep the clock honest after pause/seek, and Kaiku's own reported
line/word is used whenever the times disagree with it (e.g. a lyrics offset). With word timings the line is
karaoke-style: sung words blue, the current word white, upcoming words dim. It is only shown when Kaiku is
on the same track the widget shows.

The current word fills from white to blue as it is sung (using the word start times from
`kaiku --ctl lyrics`), and the progress bar grows in fractions of a pixel from a smoothed clock, so
both move evenly rather than in steps.

Lines wider than the widget scroll instead of being cut off: word-synced lines follow the word being
sung (easing between words), and lines that only have a start time sweep across over their own time
slot (or scroll at a steady pace if the timing is unknown). Toggle it in the settings screen (`showLyrics`);
set `kaikuPath` if `kaiku` is not on the PATH Minecraft was launched with.

## Settings screen
Press **K** in game (rebindable under Controls > Music Widget), or click the settings button on the
mod's entry in [Mod Menu](https://github.com/TerraformersMC/ModMenu) (optional; the mod works without it).
It opens a screen where you can pick a corner, adjust the gap from the screen edges, choose the size
(small/medium/large), and toggle album art, lyrics or the whole widget. Changes apply and save immediately.

## Config
`config/musicwidget.json` is created on first launch. Position, art and enabled apply live when you
save the file; `player`, `playerctlPath` and `pollMillis` need a restart:

| key | meaning |
|---|---|
| `enabled` | turn the widget off entirely |
| `showArt` | show album art |
| `size` | `small`, `medium` (default) or `large` |
| `anchor` | `top_left`, `top_right`, `bottom_left` or `bottom_right` (default) |
| `offsetX`, `offsetY` | gap in GUI pixels between the widget and the edges named by the anchor |
| `player` | restrict to one player, e.g. `"spotify"`; empty = playerctl's default |
| `playerctlPath` | path to the binary |
| `pollMillis` | how often to poll (minimum 250) |

## Status
The metadata parsing and progress maths (`MediaPoller.parse`, `MediaState`) are tested.
The Minecraft-facing code (`MusicWidgetClient`, `ArtTexture`, build files) was written against
the Fabric 26.2 docs and has not been compiled against the real 26.3 jars. Likely spots to
adjust if the compiler complains:
- `GuiGraphicsExtractor.text(...)` / `.blit(...)` / `.fill(...)` / `.guiWidth()` signatures
- `DynamicTexture` constructor and `TextureManager.register/release`
- Loom plugin id and version in `build.gradle` / `gradle.properties` (see fabricmc.net/develop)
