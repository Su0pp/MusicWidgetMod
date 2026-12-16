# Music Widget

[![Build](https://github.com/Su0pp/music-widget-mod/actions/workflows/build.yml/badge.svg)](https://github.com/Su0pp/music-widget-mod/actions/workflows/build.yml)

A client-side [Fabric](https://fabricmc.net/) mod for Minecraft Java **26.3** on **Linux** that keeps a
small "now playing" widget on your HUD: title, artist, album art and a progress bar, with optional
playback controls and karaoke-style lyrics from [Kaiku](#lyrics-kaiku).

It works with any MPRIS media player (Spotify, mpv, Firefox/Chromium, SPlayer, ...) through `playerctl`.

![The large widget with Kaiku lyrics](docs/screenshot.png)

## Features
- Always-on widget with bold title, artist, crisp album art, time and a smooth progress bar
- Three sizes (small, medium, large), any corner, adjustable gap from the screen edges
- Playback controls drawn right on the widget (press **J**), plus global keybinds
- In-game settings screen (**K**), also reachable from [Mod Menu](https://modrinth.com/mod/modmenu)
- Kaiku lyrics on the large size: word-by-word highlighting, smooth fill, scrolling for long lines
- Handles several players at once (e.g. Firefox's own MPRIS and plasma-browser-integration) by
  picking the one that is playing and has the most info

## Requirements
- Minecraft Java 26.3, Fabric Loader 0.20.1+, [Fabric API](https://modrinth.com/mod/fabric-api)
- Linux with `playerctl` installed (`sudo pacman -S playerctl`, `sudo apt install playerctl`, ...)
- Optional: [Mod Menu](https://modrinth.com/mod/modmenu) for a settings button in the mod list
- Optional: Kaiku, for lyrics

Minecraft must be started from an environment where `playerctl` (and `kaiku`, if used) are on the
`PATH`, or set `playerctlPath` / `kaikuPath` in the config to the full paths.

## Installation
Download the jar from the [Releases](https://github.com/Su0pp/music-widget-mod/releases) page and put it
in your `.minecraft/mods/` folder together with Fabric API.

Development builds of every commit are available from the
[Actions](https://github.com/Su0pp/music-widget-mod/actions/workflows/build.yml) tab: open a run and
download the `music-widget` artifact (you need to be signed in to GitHub).

## Building
Requires JDK 25.
```
./gradlew build
```
The jar ends up in `build/libs/`.

GitHub Actions builds every push and pull request. Every push to the main branch that builds
successfully is published as a release (tagged like `v0.1.0-build.12`, from `mod_version` in
`gradle.properties` and the run number). Pushing your own tag starting with `v` (for example
`git tag v0.2.0 && git push origin v0.2.0`) publishes a release under that tag instead.

## Controls
| Key | Action |
|---|---|
| **K** | Open the settings screen |
| **J** | Show/hide the \|< > >\| buttons on the widget (frees the mouse cursor); J or Escape hides them |
| **F7 / F8 / F9** | Previous / play-pause / next, from anywhere in game |

All keys can be rebound under Options > Controls > Music Widget.

## Settings screen
Pick a corner, adjust the gap from the screen edges, choose the size and toggle album art, lyrics or
the whole widget. Changes apply and save immediately.

## Lyrics (Kaiku)
On the **large** size, if Kaiku is running and playing the same track, the current lyric line is shown
under the artist.

The widget fetches `kaiku --ctl lyrics` once per track and works out the current line and word itself
every frame from the line and word start times and a smoothed song clock, so quick lines and words are
never skipped. `kaiku --ctl watch status` (pushed on every line change) and a `status` poll about once
a second keep the clock in sync after pausing or seeking. If the times disagree with what Kaiku itself
reports (for example because of a lyrics offset), Kaiku's line and word are used instead.

- **Word-synced lyrics** are karaoke-style: sung words in the accent colour, the current word filling
  from white to the accent colour as it is sung, upcoming words dimmed.
- **Long lines** scroll instead of being cut off: word-synced lines follow the word being sung, lines
  with only a start time sweep across during their own time slot, and untimed lines scroll at a steady pace.

## Config
`config/musicwidget.json` is created on first launch. Most options are easier to change in the
settings screen; edits to the file apply live, except `player`, `playerctlPath`, `kaikuPath` and
`pollMillis`, which need a restart.

| Key | Meaning |
|---|---|
| `enabled` | Turn the widget off entirely |
| `showArt` | Show album art |
| `size` | `small`, `medium` (default) or `large` |
| `anchor` | `top_left`, `top_right`, `bottom_left` or `bottom_right` (default) |
| `offsetX`, `offsetY` | Gap in GUI pixels between the widget and the edges named by the anchor |
| `showLyrics` | Show Kaiku lyrics on the large size |
| `player` | Restrict to one player, e.g. `"spotify"`; empty = pick automatically |
| `playerctlPath` | Path to the `playerctl` binary |
| `kaikuPath` | Path to the `kaiku` binary |
| `pollMillis` | How often to poll `playerctl` in ms (minimum 250) |

## Troubleshooting
- **Nothing shows:** check that `playerctl metadata` works in a terminal, and that Minecraft was launched
  from an environment where `playerctl` is on the `PATH`.
- **Wrong player, or missing artist/art:** run `playerctl -l` to see which players are running, then
  `playerctl -p <name> metadata` to see what each one reports. Set `player` in the config to force one.
- **No lyrics:** lyrics only appear on the large size, with `showLyrics` on and Kaiku playing the same
  track. `kaiku --ctl status` should work from the terminal.

## License
Licensed under the [GNU General Public License v3.0 or later](LICENSE).
