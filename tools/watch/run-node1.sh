#!/bin/sh
# Starts (or restarts) the DbsdwWatch decider on node1. Run on node1 as root.
# The token lives in /opt/dbsdw-watch/token (mode 600) and is never committed; the same value goes into
# plugins/DbsdwWatch/config.yml (decider.token) on Folia survival.
# Hard limits: node1 has ~1 GB free next to the game servers, so the container is capped at 900 MB with no
# swap, 2 CPUs and low CPU priority. If it hits the cap Docker kills only this container.
set -eu
IMAGE=${IMAGE:-dbsdw-watch:0.1}
TOKEN_FILE=/opt/dbsdw-watch/token
[ -s "$TOKEN_FILE" ] || { umask 077; head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n' > "$TOKEN_FILE"; }
docker rm -f dbsdw-watch >/dev/null 2>&1 || true
docker run -d --name dbsdw-watch --restart unless-stopped \
  --memory 900m --memory-swap 900m --cpus 2 --cpu-shares 256 --pids-limit 128 \
  --network pterodactyl_nw \
  -e WATCH_TOKEN="$(cat "$TOKEN_FILE")" -e WATCH_THREADS=2 \
  -v /opt/dbsdw-watch/model:/model:ro -v /opt/dbsdw-watch/data:/data \
  "$IMAGE"
echo "decider started; plugin url: http://dbsdw-watch:8765/"
