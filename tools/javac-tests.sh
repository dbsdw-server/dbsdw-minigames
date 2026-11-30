#!/usr/bin/env bash
# Compiles and runs the pure-Java tests of a module in a JDK container, for hosts where Gradle gets
# OOM-killed. Usage: tools/javac-tests.sh <module> [extra classpath jars...]
# Needs: docker, internet for the one-time jar download into ~/.cache/dbsdw-javac.
set -euo pipefail
module="${1:?module name}"; shift || true
root="$(cd "$(dirname "$0")/.." && pwd)"
cache="$HOME/.cache/dbsdw-javac"; mkdir -p "$cache"
fetch() { [ -f "$cache/$2" ] || curl -fsSL "https://repo1.maven.org/maven2/$1" -o "$cache/$2"; }
fetch org/junit/platform/junit-platform-console-standalone/1.12.2/junit-platform-console-standalone-1.12.2.jar console.jar
fetch com/maxmind/db/maxmind-db/4.0.0/maxmind-db-4.0.0.jar maxmind-db.jar
fetch com/fasterxml/jackson/core/jackson-core/2.18.2/jackson-core-2.18.2.jar jackson-core.jar
fetch com/fasterxml/jackson/core/jackson-databind/2.18.2/jackson-databind-2.18.2.jar jackson-databind.jar
fetch com/fasterxml/jackson/core/jackson-annotations/2.18.2/jackson-annotations-2.18.2.jar jackson-annotations.jar
docker run --rm -v "$root:/src:ro" -v "$cache:/libs:ro" -w /tmp eclipse-temurin:25-jdk bash -c '
  set -e
  mkdir -p out
  cp="/libs/console.jar:/libs/maxmind-db.jar:/libs/jackson-core.jar:/libs/jackson-databind.jar:/libs/jackson-annotations.jar"
  for extra in '"$*"'; do cp="$cp:$extra"; done
  find /src/'"$module"'/src/main/java -name "*.java" ! -name "*Plugin.java" ! -name "*Command.java" ! -name "*Listener.java" ! -name "PapiExpansion.java" > main.txt || true
  [ -s main.txt ] && javac -encoding UTF-8 --release 25 -Xlint:all -Werror -cp "$cp" -d out @main.txt
  find /src/'"$module"'/src/test/java -name "*.java" > test.txt
  javac -encoding UTF-8 --release 25 -Xlint:all -Werror -cp "out:$cp" -d out @test.txt
  java -jar /libs/console.jar execute -cp "out:$cp" --scan-classpath out --details=summary --disable-banner
'
