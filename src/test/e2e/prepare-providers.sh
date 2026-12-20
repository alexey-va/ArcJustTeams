#!/usr/bin/env bash
set -euo pipefail
mkdir -p build/paper-e2e
cd build/paper-e2e

fetch() {
  local jar=$1 checksum=$2 url=$3
  if [[ ! -f "$jar" ]] || ! echo "$checksum  $jar" | shasum -a 256 -c -; then
    curl -fsSL --retry 3 --connect-timeout 20 --max-time 150 \
      -A 'RusCrafting-CI/1.0 (https://github.com/alexey-va/arc-core)' -o "$jar.part" "$url"
    echo "$checksum  $jar.part" | shasum -a 256 -c -
    mv "$jar.part" "$jar"
  fi
}

# Keep justTeams' bundled single-server defaults. Each clean run gets its own H2 database.
fetch JustTeams.jar f0efb901dcb2ccd9558ff470d8ca2b66c5c4c60b56b1a37f12d303c45084815b \
  https://cdn.modrinth.com/data/DjgMtRwZ/versions/UIAMYqba/JustTeams-2.8.5.jar
fetch PlaceholderAPI.jar fde03259f5af6938f3c33eeb4d814000a1adabf1d2304ce14970be81f609a437 \
  https://github.com/PlaceholderAPI/PlaceholderAPI/releases/download/2.12.3/PlaceholderAPI-2.12.3.jar
# JustTeamsGateway resolves public justTeams methods whose signatures include Vault's Economy.
fetch Vault.jar a6b5ed97f43a5cf5bbaf00a7c8cd23c5afc9bd003f849875af8b36e6cf77d01d \
  https://github.com/MilkBowl/Vault/releases/download/1.7.3/Vault.jar

# Download Mojang's server and apply the verified Paperclip patches before
# Plugwright starts its 120-second startup timer. No world or plugin starts here.
mkdir -p ../plugwright
cd ../plugwright
java -Dpaperclip.patchonly=true -jar ../paper-e2e/paper.jar
