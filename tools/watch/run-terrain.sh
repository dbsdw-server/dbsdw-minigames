#!/bin/sh
# Starts (or restarts) the terrain builder for the 3D replay on node1, next to the decider. Run on node1 as root.
# Same image as the decider, its own container so it can never take the decider's memory: 300 MB cap, 1 CPU,
# lowest CPU and disk priority. The game servers' worlds are mounted read-only; it reads the saved region files
# (never the running server) and writes cases/<id>.terrain.json.gz and terrain-cache/ into the decider's data.
# On first start it downloads Mojang's client jar once and bakes data/mc/atlas.* (block textures, staff only).
set -eu
IMAGE=${IMAGE:-dbsdw-watch:0.15}
VOL=/var/lib/pterodactyl/volumes
SURVIVAL=$VOL/9c30a937-af2e-4640-9e2d-a37bb5c99c7a/world   # server 4, Folia survival
MINIGAMES=$VOL/7512ee6f-f994-417f-8945-47967bd4ca25/world  # server 5, minigames
docker rm -f dbsdw-terrain >/dev/null 2>&1 || true
docker run -d --name dbsdw-terrain --restart unless-stopped \
  --memory 300m --memory-swap 300m --cpus 1 --cpu-shares 2 --pids-limit 64 \
  --network bridge \
  -e WATCH_WORLDS=survival=/worlds/survival,minigames=/worlds/minigames -e WATCH_MC_VERSION=26.3 \
  -v "$SURVIVAL":/worlds/survival:ro -v "$MINIGAMES":/worlds/minigames:ro \
  -v /opt/dbsdw-watch/data:/data \
  "$IMAGE" ionice -c3 nice -n 19 python terrain.py
echo "terrain builder started: docker logs -f dbsdw-terrain"
