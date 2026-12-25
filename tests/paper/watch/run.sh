#!/bin/bash
# run.sh PAPER_DIR JAR LOG_FILE [PROBE]    PAPER_DIR is a local Paper folder that has already run once. PROBE is WatchProbe or EdgeProbe.
set -e
paper=$(realpath "$1"); jar=$(realpath "$2"); log=$(realpath "$3"); probe=${4:-WatchProbe}
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes" "$work/server/plugins"
server=$paper/server.jar; [ -f "$server" ] || server=$paper/paper.jar
cp=$(find "$paper/versions" "$paper/libraries" -name '*.jar' | tr '\n' ':')
javac -nowarn --release 25 -proc:none -encoding UTF-8 -d "$work/classes" -cp "$cp" "$here"/probe/*.java
sed "s/WatchProbe/$probe/" "$here/paper-plugin.yml" > "$work/classes/paper-plugin.yml"
cp "$server" "$work/server/paper.jar"; cp "$paper/eula.txt" "$work/server/"; cp "$jar" "$work/server/plugins/"
jar cf "$work/server/plugins/Probe.jar" -C "$work/classes" .
for d in libraries versions cache; do ln -s "$paper/$d" "$work/server/$d"; done
printf 'server-ip=127.0.0.1\nserver-port=%s\nonline-mode=false\nwhite-list=true\nlevel-type=minecraft:flat\n' $((25700 + RANDOM % 200)) > "$work/server/server.properties"
(cd "$work/server" && java -Xmx2G -jar paper.jar --nogui < /dev/null > "$log" 2>&1)
grep -ohE 'PROBE (ok|FAIL|done).*' "$log" | cut -c1-260
grep -q 'PROBE done' "$log" && ! grep -qE 'PROBE FAIL' "$log"
