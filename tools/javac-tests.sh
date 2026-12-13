#!/usr/bin/env bash
# Compiles and runs the pure-Java tests of a module in a JDK container, for hosts where Gradle gets
# OOM-killed. Usage: tools/javac-tests.sh <module> [extra classpath jars...]
# Paper API and PlaceholderAPI jars go in ~/.cache/dbsdw-javac/paper (mvn dependency:copy-dependencies).
# Optional: put MaxMind's GeoIP2-Country-Test.mmdb (MaxMind-DB repo, test-data) in the cache dir to run the real lookup test.
# EXTRA_MODULES="travel lang" also compiles those modules' main sources with it (modules that depend on them).
# Needs: docker, internet for the one-time jar download into ~/.cache/dbsdw-javac.
set -euo pipefail
module="${1:?module name}"; shift || true
root="$(cd "$(dirname "$0")/.." && pwd)"
cache="$HOME/.cache/dbsdw-javac"; mkdir -p "$cache"
fetch() { [ -f "$cache/$2" ] || curl -fsSL "https://repo1.maven.org/maven2/$1" -o "$cache/$2"; }
fetch org/junit/platform/junit-platform-console-standalone/1.12.2/junit-platform-console-standalone-1.12.2.jar console.jar
fetch com/maxmind/db/maxmind-db/4.0.0/maxmind-db-4.0.0.jar maxmind-db.jar
fetch org/yaml/snakeyaml/2.3/snakeyaml-2.3.jar snakeyaml.jar
fetch org/xerial/sqlite-jdbc/3.50.3.0/sqlite-jdbc-3.50.3.0.jar sqlite-jdbc.jar
[ -f "$cache/voicechat-api.jar" ] || curl -fsSL "https://maven.maxhenkel.de/repository/public/de/maxhenkel/voicechat/voicechat-api/2.6.25/voicechat-api-2.6.25.jar" -o "$cache/voicechat-api.jar" || true
extra="${EXTRA_MODULES:-}"
docker run --rm -e EXTRA_MODULES="$extra" -v "$root:/src:ro" -v "$cache:/libs:ro" -w /tmp eclipse-temurin:25-jdk bash -c '
  set -e
  mkdir -p out
  cp="/libs/console.jar:/libs/maxmind-db.jar:/libs/snakeyaml.jar:/libs/sqlite-jdbc.jar:/libs/paper/*:/libs/voicechat-api.jar"
  for extra in '"$*"'; do cp="$cp:$extra"; done
  for m in '"$module"' $EXTRA_MODULES; do find /src/$m/src/main/java -name "*.java"; done > main.txt || true
  [ -s main.txt ] && javac -encoding UTF-8 --release 25 -Xlint:all,-classfile -Werror -Xmaxerrs 3000 -cp "$cp" -d out @main.txt
  find /src/'"$module"'/src/test/java -name "*.java" > test.txt
  javac -encoding UTF-8 --release 25 -Xlint:all,-classfile -Werror -Xmaxerrs 3000 -cp "out:$cp" -d out @test.txt
  rcp="$(echo "$cp" | sed "s#/libs/paper/\*#$(ls /libs/paper/*.jar | tr "\n" ":" | sed "s/:\$//")#")"
  java -Dgeo.mmdb=/libs/GeoIP2-Country-Test.mmdb -jar /libs/console.jar execute -cp "out:$rcp:/src/'"$module"'/src/main/resources$(for m in $EXTRA_MODULES; do printf ":/src/$m/src/main/resources"; done)" --scan-classpath out --details=summary --disable-banner
'
