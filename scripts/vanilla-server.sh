#!/usr/bin/env bash
# Starts a vanilla Minecraft 1.21.1 dedicated server (no mods) for in-game tests: a fresh flat
# world, offline mode, and the dev client's player "Dev" as operator. Files go in run-vanilla/.
# With --paper, starts Paper 1.21.1 instead (latest stable build), in run-paper/.
#
# Running a Minecraft server requires accepting Mojang's EULA (https://aka.ms/MinecraftEULA).
# Pass --accept-eula to confirm that you accept it.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ "${1:-}" != "--accept-eula" ]]; then
    echo "usage: $0 --accept-eula   (confirms you accept https://aka.ms/MinecraftEULA)" >&2
    exit 1
fi
dir=run-vanilla
if [[ "${2:-}" == "--paper" ]]; then
    dir=run-paper
    mkdir -p "$dir"
    if [[ ! -f "$dir/server.jar" ]]; then
        read -r jar_url jar_sha256 < <(curl -fsSL https://fill.papermc.io/v3/projects/paper/versions/1.21.1/builds \
            | python3 -I -c 'import json,sys; b=[b for b in json.load(sys.stdin) if b["channel"]=="STABLE"][0]["downloads"]["server:default"]; print(b["url"], b["checksums"]["sha256"])')
        curl -fsSL -o "$dir/server.jar" "$jar_url"
        echo "$jar_sha256  $dir/server.jar" | sha256sum -c -
    fi
fi
mkdir -p "$dir"
if [[ ! -f "$dir/server.jar" ]]; then
    version_url=$(curl -fsSL https://piston-meta.mojang.com/mc/game/version_manifest_v2.json \
        | python3 -I -c 'import json,sys; print([v["url"] for v in json.load(sys.stdin)["versions"] if v["id"]=="1.21.1"][0])')
    read -r jar_url jar_sha1 < <(curl -fsSL "$version_url" \
        | python3 -I -c 'import json,sys; d=json.load(sys.stdin)["downloads"]["server"]; print(d["url"], d["sha1"])')
    curl -fsSL -o "$dir/server.jar" "$jar_url"
    echo "$jar_sha1  $dir/server.jar" | sha1sum -c -
fi
rm -rf "$dir/world" "$dir/world_nether" "$dir/world_the_end"
echo "eula=true" > "$dir/eula.txt"
cat > "$dir/server.properties" <<'PROPS'
online-mode=false
enforce-secure-profile=false
level-type=minecraft\:flat
generate-structures=false
spawn-protection=0
difficulty=peaceful
server-port=25565
motd=enchcrack test server
PROPS
# Offline-mode UUID of "Dev", as UUID.nameUUIDFromBytes("OfflinePlayer:Dev") computes it.
uuid=$(python3 -I -c 'import hashlib,uuid; h=bytearray(hashlib.md5(b"OfflinePlayer:Dev").digest()); h[6]=(h[6]&0x0f)|0x30; h[8]=(h[8]&0x3f)|0x80; print(uuid.UUID(bytes=bytes(h)))')
echo "[{\"uuid\":\"$uuid\",\"name\":\"Dev\",\"level\":4,\"bypassesPlayerLimit\":false}]" > "$dir/ops.json"
cd "$dir"
exec java -Xmx1G -jar server.jar nogui
