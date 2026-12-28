#!/bin/bash
# run.sh PAPER_DIR TRAILFANG_JAR GUARDLAB_JAR LOG_FILE [PROBE]    PAPER_DIR is a local Paper folder that has already run once. PROBE can select RaidProbe, StandProbe, EntryProbe or HouseProbe. JAVA_OPTS can hold -Drounds=1:3:fight -Dtimes=5 -Drate=200 -Dtrace=true.
set -e
paper=$(realpath "$1"); jar=$(realpath "$2"); lab=$(realpath "$3"); log=$(realpath "$4"); probe=${5:-RaidProbe}
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes" "$work/server/plugins/GuardLab"
server=$paper/server.jar; [ -f "$server" ] || server=$paper/paper.jar
cp=$(find "$paper/versions" "$paper/libraries" -name '*.jar' | tr '\n' ':')
javac -nowarn --release 25 -proc:none -encoding UTF-8 -d "$work/classes" -cp "$cp" "$here"/probe/*.java
sed "s/RaidProbe/$probe/" "$here/paper-plugin.yml" > "$work/classes/paper-plugin.yml"
cp "$server" "$work/server/paper.jar"; cp "$paper/eula.txt" "$work/server/"; cp "$jar" "$lab" "$work/server/plugins/"
jar cf "$work/server/plugins/Probe.jar" -C "$work/classes" .
touch "$work/server/plugins/GuardLab/arena.new"
[ "$probe" != HouseProbe ] || touch "$work/server/plugins/GuardLab/wild.enabled"
for d in libraries versions cache; do ln -s "$paper/$d" "$work/server/$d"; done
# The same guards as the duel server: this computer only, one player, its own flat world.
printf 'server-ip=127.0.0.1\nserver-port=%s\nonline-mode=false\nmax-players=1\nlevel-name=practice\nlevel-type=minecraft:flat\ngenerator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}]}\ngenerate-structures=false\nspawn-protection=0\nview-distance=5\n' $((25700 + RANDOM % 200)) > "$work/server/server.properties"
[ -z "$OVERLAY" ] || cp -r "$OVERLAY/." "$work/server/"
(cd "$work/server" && java -Xmx2G -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 $JAVA_OPTS -jar paper.jar --nogui < /dev/null > "$log" 2>&1) || true
[ -z "$KEEP" ] || cp -r "$work/server/plugins/GuardLab" "$KEEP"
grep -ohE 'PROBE (ok|FAIL|done|result).*' "$log" | cut -c1-420
grep -q 'PROBE done' "$log" && ! grep -qE 'PROBE FAIL' "$log"
