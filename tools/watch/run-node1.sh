#!/bin/sh
# Starts (or restarts) the DbsdwWatch decider on node1. Run on node1 as root.
# The token lives in /opt/dbsdw-watch/token (mode 600) and is never committed; the same value goes into
# plugins/DbsdwWatch/config.yml (decider.token) on Folia survival.
# Hard limits: node1 has ~1 GB free next to the game servers, so the container is capped at 900 MB with no
# swap, 2 CPUs and the lowest CPU priority: the minimum CPU share, nice 19 and idle disk I/O, so the
# game servers always come first. The decider also waits while node1's CPU is busy (see scheduler.py). If it hits the cap Docker kills only this container.
set -eu
IMAGE=${IMAGE:-dbsdw-watch:0.34}
TOKEN_FILE=/opt/dbsdw-watch/token
[ -s "$TOKEN_FILE" ] || { umask 077; head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n' > "$TOKEN_FILE"; }
# The review bot starts only when /opt/dbsdw-watch/discord-token exists (mode 600) and discord.env sets
# DISCORD_CHANNEL_ID (and optionally DISCORD_STAFF_ROLE_ID, WATCH_BAN_DURATION, WATCH_BAN_REASON).
# Staff who may press the buttons: /opt/dbsdw-watch/data/staff.json {"<discord user id>": "<minecraft name>"}.
BOT=""
if [ -s /opt/dbsdw-watch/discord-token ] && [ -s /opt/dbsdw-watch/discord.env ]; then
  BOT="--env-file /opt/dbsdw-watch/discord.env -e DISCORD_TOKEN_FILE=/run/discord-token -v /opt/dbsdw-watch/discord-token:/run/discord-token:ro"
fi
# DbsdwClaims: the base detector reads CoreProtect (MySQL survival_coreprotect on the host) as the read-only user
# claims_ro (SELECT only); its password lives in /opt/dbsdw-watch/cp-mysql-password (mode 600).
CP=""
if [ -s /opt/dbsdw-watch/cp-mysql-password ]; then
  CP="-e CP_MYSQL_HOST=172.18.0.1:3306 -e CP_MYSQL_USER=claims_ro -e CP_MYSQL_DB=survival_coreprotect -e CP_MYSQL_PASSWORD_FILE=/run/cp-mysql-password -v /opt/dbsdw-watch/cp-mysql-password:/run/cp-mysql-password:ro"
fi
# The saved worlds, read-only, for the 3D map (livemap.py WorldBuilder reads blocks near the camera from them).
VOL=/var/lib/pterodactyl/volumes
SURVIVAL=$VOL/9c30a937-af2e-4640-9e2d-a37bb5c99c7a/world   # server 4, Folia survival
MINIGAMES=$VOL/7512ee6f-f994-417f-8945-47967bd4ca25/world  # server 5, minigames
docker rm -f dbsdw-watch >/dev/null 2>&1 || true
docker run -d --name dbsdw-watch --restart unless-stopped \
  --memory 900m --memory-swap 900m --cpus 2 --cpu-shares 2 --pids-limit 256 \
  --network pterodactyl_nw -p 127.0.0.1:8780:8780 \
  -e WATCH_TOKEN="$(cat "$TOKEN_FILE")" -e WATCH_THREADS=2 -e WATCH_N_CTX=4096 \
  -e WATCH_SITE_URL=https://staff.dbsdw.com -e WATCH_SITE_PORT=8780 \
  -e WATCH_WORLDS=survival=/worlds/survival,minigames=/worlds/minigames \
  -v "$SURVIVAL":/worlds/survival:ro -v "$MINIGAMES":/worlds/minigames:ro \
  -v /opt/dbsdw-watch/model:/model:ro -v /opt/dbsdw-watch/data:/data $BOT $CP \
  "$IMAGE" ionice -c3 nice -n 19 python app.py
echo "decider started; plugin url: http://dbsdw-watch:8765/, site on 127.0.0.1:8780 (nginx: staff.dbsdw.com)"
# Site accounts: /watch site add <name> [viewer|staff|admin] in game, or
#   docker exec dbsdw-watch python siteadmin.py add <name> admin
