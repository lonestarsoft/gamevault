#!/usr/bin/env sh
# Creates a small fake games folder for local testing: tiny files of random bytes
# with made-up titles. No real game data.
# Usage: scripts/make-test-games.sh [target-dir]   (default: ./test-games, which is gitignored)
set -eu
root="${1:-./test-games}"

mk() { mkdir -p "$(dirname "$root/$1")" && head -c "$2" /dev/urandom > "$root/$1"; }

# PS1 / PS2: one .chd file per game
for g in "Sample Platformer" "Sample Racer" "Sample RPG" "Sample Stealth"; do mk "ps1/$g.chd" 4096; done
for g in "Sample Adventure" "Sample Fighter" "Sample Puzzle" "Sample Rhythm" "Sample Shooter"; do mk "ps2/$g.chd" 8192; done

# GameCube / Wii: one folder per game holding a randomly named .rvz and .bca
for g in "Sample Explorer" "Sample Garden" "Sample Kart" "Sample Sailing"; do
  id=$(head -c 4 /dev/urandom | od -An -tx1 | tr -d ' \n'); mk "gamecube/$g/$id.rvz" 8192; mk "gamecube/$g/$id.bca" 64
done
for g in "Sample Galaxy" "Sample Party" "Sample Sports"; do
  id=$(head -c 4 /dev/urandom | od -An -tx1 | tr -d ' \n'); mk "wii/$g/$id.rvz" 8192; mk "wii/$g/$id.bca" 64
done

# 3DS: games grouped one level deeper, by region (use GAME_DEPTHS=3ds=2)
for g in "Sample Dungeon" "Sample Jumper" "Sample Tactics"; do mk "3ds/USA/$g.3ds" 4096; done
mk "3ds/Europe/Sample Monsters/game.cia" 4096
mk "3ds/Europe/Sample Monsters/update.cia" 512
mk "3ds/Europe/Sample Archer.cia" 4096

echo "Created test games in $root"
