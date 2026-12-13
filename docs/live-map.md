# Live world map (staff.dbsdw.com/map)

Staff-only map of survival (server 4) and minigames (server 5): the saved world as tiles, and on top of it, live, the
online players and every block that is placed, broken, burnt or blown up. Two views: top-down (canvas) and 3D (three.js).

## How it fits together

- **DbsdwPulse** (`pulse/.../LiveFeed.java`, `LiveBatch.java`) pushes `POST live/push` to the decider twice a second while
  something happens (and as a heartbeat every 10 s). Folia-safe: events only read; the highest block of a changed column
  is read next tick on the owning region; the HTTP push is async and dropped when it fails. Opted-out players, ignored
  bots and vanished staff are not sent. Config: `live-map.enabled`, `flush-ms`, `max-blocks` in DbsdwPulse's config.yml.
- **Decider** (`tools/watch/decider/livemap.py`): `Hub` keeps the latest state and streams it to browsers on the
  WebSocket `/api/live?server=` (`ws.py`, no dependency; staff role, same-origin check, ping every 20 s, a slow browser is
  dropped). It remembers changed columns ("overrides", `data/live-overrides.json`) so tiles drawn later already show them;
  an override is dropped once the saved world shows the same, or was saved 10 minutes after the change.
- **Tiles** (`Tiles`): `/api/map/<server>/tile/<rx>/<rz>.png?z=1|2|4|8` (top block colour from the atlas, relief from the
  height difference with the north-west neighbour, water darker with depth), read from the terrain cache
  `data/terrain-cache/<server>/minecraft_overworld/`.
- **3D view** (`site/static/js/map3d.js`): draws the world like the 3D replay of a cheat case (`world3d.js` `buildNear` and
  `buildFar`: real block models and textures close by, levels of detail out to 1 km) around the camera. The payload comes from
  `/api/map/<server>/world?x=&z=&n=` (`WorldBuilder` -> `terrain.build_around`), built from the saved world, which the decider
  container mounts read-only (`WATCH_WORLDS` in run-node1.sh). Recent block changes from the hub are laid over the near blocks;
  live changes are patched in with `near.setBlock()` / `near.flush()` (only the touched 32x32 columns are rebuilt). The payload is
  fetched again when the camera drifts 56 blocks from its centre.
- **Terrain builder** (`terrain.py` `MapBuilder`, container `dbsdw-terrain`, 400 MB): keeps that cache up to date for every
  region of the overworld, nearest to spawn first, ~4 s per region; progress in `data/map-progress.json`.
- **nginx** (`tools/watch/nginx/staff.conf`): `location = /api/live` with the Upgrade headers and a 1 h read timeout.

## Using it

Drag to pan, wheel to zoom, click a player to select, **Volg** follows them, **3D** switches view (orbit with the mouse,
click a pin to follow). The right panel lists players (link to their Pulse card) and the build feed (click to jump).
`python dev_site.py ./devdata 8791 --fake-live` runs the site with made-up players for development.

## Open

- Only the overworld; the Nether and End are not drawn (the End is closed on server 4 anyway).
- Blocks changed by pistons, water, fire spread and mobs are not seen until the world is saved and the region is rebuilt.
