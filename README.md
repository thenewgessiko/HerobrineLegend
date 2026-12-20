<div align="center">

# 👁️ HerobrineLegend

### He is watching. You are not alone.

**A multiplayer-aware Herobrine horror plugin for Minecraft servers.**

[![Version](https://img.shields.io/badge/version-0.4.5-darkred)](https://github.com/thenewgessiko/HerobrineLegend/releases)
![Minecraft](https://img.shields.io/badge/Minecraft-26.2%20%7C%2026.3-green)
![PacketEvents](https://img.shields.io/badge/dependency-PacketEvents-orange)

</div>

---

## About

**HerobrineLegend** brings a mysterious, player-shaped Herobrine NPC to your world. Summon him through a ritual and experience unsettling sounds, hallucinations, stalking, jumpscares and eventually a full hunt. His behavior changes with each player's **Fear** level.

Herobrine chooses one target at a time for shared encounters. Nightmares run separately for each sleeper. Two players can fall asleep side by side and wake up in different copies of their world.

**0.4.5** · TheNewGessiko · [Release notes](CHANGELOG.md)

## Fear progression

| Fear | Default encounter |
| --- | --- |
| 0–29 | Sounds and hallucinations build tension. |
| 30–64 | Herobrine watches and disappears when spotted. |
| 65–89 | Nearby land mobs freeze and stare. Normal stalking fills in when no mob is eligible. |
| 90–119 | Advanced stalking adds movement and pursuit. |
| 120–144 | The Impostor takes a player's identity and progresses through Observer, Wanderer, Follower and Betrayal. The copied player cannot see it. |
| 145–199 | Looking at Herobrine can trigger a jumpscare. |
| 200 | Hunting begins. Six completed hunting appearances reset that player's Fear by default. |

At exactly **40, 80, 110, 140, 170 or 190** Fear, a private Doppelgänger can take priority. It replays the target's movements with a one-second delay. The plugin checks Fear before awarding points for the encounter.

## Nightmares

By default, each player can have one nightmare per night. Dreams grant no Fear.

| Fear | Dream | Duration |
| --- | --- | --- |
| 65–99 | Restless Sleep | 8 s |
| 100–134 | The Bedside | 15 s |
| 135–169 | The Limbo | 180 s |
| 170–199 | Sleep Paralysis | 20 s |

### The Limbo

The plugin captures saved terrain at startup. After changing the world, run `/save-all` as an operator or `save-all` from the console. Wait for `Limbo terrain updated` and, with preloading enabled, `Limbo standby ready`. Routine autosaves leave the snapshot unchanged.

Each sleeper gets a private copy. Stalking starts at 60 seconds, escalates at 120 and turns into a hunt at 150. Disconnecting cancels the dream. The plugin clears temporary region files after the world unloads and keeps the slot directory for reuse. With `preload: true`, one slot can already contain the next copy.

Allow disk space for the snapshot and each simultaneous copy. Leave the ownership files in `plugins/HerobrineLegend/limbo/` intact. If the sky stays normal after a reload and the console reports `missing login registry`, reconnect with Limbo enabled.

## Requirements

- Use matching Minecraft **26.2** or **26.3** server and client protocols for virtual mannequins (776 or 777). The plugin checks both ends.
- Install **PacketEvents** separately. This project builds against 2.14.0.
- Use the Java runtime required by your server. Maven compiles the plugin for Java 21 against Spigot API 1.21.8. Build with `mvn clean package` using JDK 21.

Back up the plugin folder before upgrading from 0.4.4. Check your Fear thresholds after the first startup. The migration raises the old default maximum from 100 to 200.

## Installation

1. Download the **compiled HerobrineLegend JAR** from [Releases](https://github.com/thenewgessiko/HerobrineLegend/releases).
2. Install a compatible **PacketEvents** plugin in your server's `plugins/` directory.
3. Place the HerobrineLegend JAR in the same `plugins/` directory.
4. Start or restart your server and check the console for successful plugin loading.
5. Edit `plugins/HerobrineLegend/config.yml` as needed, then use `/herobrine reload` for supported configuration changes.
6. Build the ritual to summon Herobrine.

## Summoning ritual

Build a **3 × 3 platform** with eight **Gold Blocks** surrounding one **Mossy Cobblestone** center. Place **Netherrack** directly above the center and **Redstone Torches** on top of the four **corner** gold blocks.

Top-down platform layout (`G` = Gold Block, `M` = Mossy Cobblestone):

```text
G  G  G
G  M  G
G  G  G
```

Above the four corner gold blocks, place redstone torches. Place the netherrack one block above `M`.

- **Summon:** throw **Crying Obsidian** onto the Netherrack.
- **Banish:** extinguish the ritual fire if present, then throw a **Diamond** onto the Netherrack.

The complete structure is required. Ritual actions affect the global Herobrine state.

## Commands

All commands require the **`herobrinelegend.admin`** permission (granted to operators by default).

| Command | Description |
| --- | --- |
| `/herobrine status` | Show whether Herobrine is summoned. |
| `/herobrine reload` | Reload plugin configuration. |
| `/herobrine fear <player>` | Show an online player's Fear level. |
| `/herobrine setfear <player> <amount>` | Set an online player's Fear (0–200). |
| `/herobrine jumpscare <player>` | Force a Herobrine appearance near an online player; requires an active ritual. |
| `/herobrine attack <player>` | Force a short Herobrine attack against an online player; requires an active ritual. |

Tab completion is available for subcommands, player names and Fear values.

## Configuration

Settings are stored in `plugins/HerobrineLegend/config.yml`. The default file includes options for ritual materials, appearance effects, sounds, Fear, stalking, hunting and combat. Some older configuration keys may remain for compatibility; the active behavior is determined by the current implementation.

For custom skins, place `<nickname>.png` under `plugins/HerobrineLegend/skins/` and reload. By default, MineSkin receives the original and white-eyed versions when signatures are missing. Unlisted textures are public to anyone with the link. Set `doppelganger.upload-to-mineskin: false` to use cached signatures only.

## Releases and support

See [GitHub Releases](https://github.com/thenewgessiko/HerobrineLegend/releases) for downloadable builds and version notes. Report reproducible issues through [GitHub Issues](https://github.com/thenewgessiko/HerobrineLegend/issues), including server software/version, PacketEvents version and relevant console logs (remove private information first).

## Credits

**Created by TheNewGessiko.** Uses the **PacketEvents** library/plugin for packet-based NPC behavior. Inspired by the Herobrine legend and earlier community Herobrine plugins; this is an independent project.

---

<div align="center"><i>Some legends are better left undisturbed.</i> 👁️</div>
