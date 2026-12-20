# HerobrineLegend 0.4.5

This release brings together dev1 through dev26. Fear now rises to 200, and sleeping can draw each player into a private nightmare.

## Encounters

- Added the Doppelgänger with delayed movement, mirrored equipment and white-eyed skin variants. Six Fear milestones trigger private encounters.
- Added Possession at 65–89 Fear and advanced stalking at 90–119.
- Added The Impostor at 120–144. Observer, Wanderer, Follower and Betrayal use a borrowed identity with equipment from live or saved player data.
- Moved aggressive stalking to 145–199 and Hunting to 200. Shared encounters rotate across eligible players and respect excluded worlds.

## Nightmares

- Added Restless Sleep, The Bedside, The Limbo and Sleep Paralysis. Each sleeper has an independent session and a default limit of one nightmare per night.
- The Limbo recreates saved terrain with a Nether sky, ash, sound effects and a sleeping double. The three-minute sequence escalates from stalking to pursuit.
- Sleep Paralysis ends with a head gesture, a Warden roar and smoke before the player wakes.
- Added multiplayer sleep handling, cancellation on disconnect and cleanup of temporary region data.

## Server administration

- Terrain refreshes at startup and after an operator or console save-all. Preloading prepares a private copy from the latest snapshot. Simultaneous sleepers use separate worlds.
- The plugin registers the Limbo sky during login. Reconnect after reloading if the registry is missing.
- Routine per-player diagnostics now use FINE logging. Snapshot updates, standby readiness and warnings remain visible at normal logging levels.
- Back up your configuration before upgrading. Review Fear thresholds, disk space and MineSkin upload settings. Virtual mannequins require matching 26.2 or 26.3 protocols.
