# Fallout Forecast for Minecraft (Fabric 1.21.1)

A client-side Fabric mod that plays **Fallout Forecast** inside Minecraft. It is a full
**Open Protocol Full-tier client**, so it joins the same lobbies and co-op runs as the native
Godot game, browser players, the 3DS port and every other Open Protocol client. It uses the
game's own maps, models, sounds and retro VHS/PS1 presentation from this repository's shared
[`assets/`](../../assets/README.md) pack.

## Play

1. Install Fabric Loader for **Minecraft 1.21.1** and **Fabric API** in your normal launcher.
2. Put `fallout-forecast-mc-1.0.0.jar` in that profile's `mods/` folder.
3. Click **Fallout Forecast** on the title screen (or the multiplayer screen), then **Join Squad**.
   **Free Roam** walks a district offline (no server) to learn the shelter spots.
   - Default server: `wss://fallout-open.drew.place/`. You can also use `ws://host:7780/` or
     `tcp://host:7781` for a self-hosted dedicated server.
   - Callsign, suit colour and skin are set in the connect panel and lobby.

Controls match the native game (WASD, Space, Shift sprint, Ctrl/C crouch, LMB/RMB, R, E, G, Q/F
pouches, T tarp, Z/MMB ping, H ready, Tab loadout, 1–5 slots, F8 VHS look, Esc menu). Rebind them
under *Options → Controls → Key Binds → Fallout Forecast*. Gamepads use the game's layout. Volume
follows Minecraft's Music / Weather / Hostile / Players sliders.

## Build

Needs **JDK 21** (Gradle 8.14 can't run on newer JDKs), `python3` and `ffmpeg` on `PATH`.

```sh
cd clients/minecraft
./gradlew build            # → build/libs/fallout-forecast-mc-1.0.0.jar
./gradlew runClient        # dev client
./gradlew coreTests        # protocol/physics/model tests (no Minecraft needed)
```

The mod's resources aren't committed. Before each build, `syncGameAssets` (`tools/sync_assets.py`)
generates them into `build/generated/ff-resources/` from this repo's `assets/` and
`docs/open-protocol/` (`game-data.json`, `level-markers.json`, the schema). It copies the GLBs, icons
and fonts and converts the audio to mono Ogg Vorbis. It reruns whenever those inputs change.
If Gradle can't resolve `loader_version` / `fabric_version`, pick current 1.21.1 values from
<https://fabricmc.net/develop>.

## How it is built

| Layer | Package | Notes |
| --- | --- | --- |
| Wire | `core.net` | Godot `encode_var` binary + tagged-JSON Variant codecs, RPC frames, WebSocket (ws/wss) and length-prefixed TCP transports |
| Game | `core.game` | Session/lobby state machine, run lifecycle and catch-up, a handler for every RPC in the protocol-20 catalog, requests (shots, throws, inventory, interactions, vending, pings, draft, tape, pause) |
| Simulation | `core.sim` | Port of `player.gd` movement (capsule vs the map's exported collision, coyote/jump buffer, crouch, sprint rules, enemy pull, Undertow puddle tug), roof-ray / shelter-volume / tarp / puddle exposure |
| Models | `core.gltf` | GLB loader, Godot-style pose overrides, ports of `player_model.gd`, `infected_model.gd`, `boss_cumulus.gd` and `item_pose.gd` animation |
| Minecraft | `client.*` | Vanilla-widget screens (connect, lobby, game menu, kit/draft/tape choices, loadout, chat, results, settings), a HUD built from Minecraft's own sprites (hotbar, hearts = health, armor = hazmat suit, XP bar = storm clock, boss bars, scoreboard sidebar), OpenGL renderer (PS1 vertex snap, fog/sky/lighting from `environments.json`, rain, puddles, effects, viewmodel, `retro_screen.gdshader` VHS pass), HUD/overlays, sounds through Minecraft's engine |

The `core` packages have no Minecraft dependency. Their tests check the codec byte-for-byte against
every frame of the captured Full-tier transcripts, replay both full sessions through the client, and
check roof-ray shelter at every spawn ±0.75 m (the native game's own guarantee). They also load all
142 GLBs in the asset pack.

## Protocol version

Built against **game protocol 20**, up to the 2026-12-01 "doubled reserve caps" entry in
[`docs/open-protocol/CHANGELOG.md`](../../docs/open-protocol/CHANGELOG.md). For newer entries, apply
their *Full* client actions, then run `./gradlew coreTests` and `./gradlew build` (the protocol data is
picked up from `docs/open-protocol/` automatically).

## Credits

Fallout Forecast by Sam & Drew (`kickofline/fallout-forecast`). Assets are exported from the game:
remapped Kenney CC0 models, VT323 / Barlow Condensed fonts (OFL), and the game's synthesized audio.
