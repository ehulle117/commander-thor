#!/usr/bin/env bash
# Builds the pinned Forge engine and the card-data bundle the app ships.
#   1. clones Forge at $FORGE_TAG into .forge/ (once)
#   2. `mvn install`s forge-core/game/ai/gui into ~/.m2 (Gradle reads them via mavenLocal)
#   3. writes .forge/forge-res-$FORGE_TAG.zip: the res/ folders a Commander game needs,
#      with card scripts packed as res/cardsfolder/cardsfolder.zip (Forge reads that zip
#      directly, so the ~34k card files are never unpacked on the device).
# Needs git, JDK 17+ (JAVA_HOME), mvn, zip.
set -euo pipefail

FORGE_TAG="${FORGE_TAG:-forge-2.0.16}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/.forge/$FORGE_TAG"
OUT="$ROOT/.forge/forge-res-$FORGE_TAG.zip"
VERSION="${FORGE_TAG#forge-}"

# Cloned only when something below must be built, so a cached CI run skips it.
need_src() {
  [ -d "$SRC/.git" ] || git clone -q --depth 1 --branch "$FORGE_TAG" https://github.com/Card-Forge/forge.git "$SRC"
}

if [ ! -f "$HOME/.m2/repository/forge/forge-gui/$VERSION/forge-gui-$VERSION.jar" ]; then
  need_src
  (cd "$SRC" && mvn -q -B -pl forge-gui -am install -DskipTests -Dcheckstyle.skip)
fi

if [ ! -f "$OUT" ]; then
  need_src
  STAGE="$(mktemp -d)"
  trap 'rm -rf "$STAGE"' EXIT
  # Not needed for an AI Commander game: other game modes, GUI media, translated card names.
  # Checked in Phase 1: the same seeded 4-AI game plays out identically without them.
  # deckgendecks (random-deck data) is skipped too; the app turns FPref.DECKGEN_CARDBASED off.
  rsync -a "$SRC/forge-gui/res/" "$STAGE/res/" \
    --exclude=/adventure --exclude=/music --exclude=/sound --exclude=/skins --exclude=/fonts \
    --exclude=/conquest --exclude=/puzzle --exclude=/cube --exclude=/draft --exclude=/sealed \
    --exclude=/deckgendecks --exclude=/geneticaidecks --exclude=/cardsfolder \
    --exclude='/languages/cardnames-*' \
    --include=/quest/ --include=/quest/commanderprecons/ --include='/quest/commanderprecons/**' \
    --exclude='/quest/**'
  mkdir -p "$STAGE/res/cardsfolder"
  (cd "$SRC/forge-gui/res/cardsfolder" && zip -q -r -1 -X "$STAGE/res/cardsfolder/cardsfolder.zip" . -x '.*' -x '*/.*')
  echo "$FORGE_TAG" > "$STAGE/res/forge-tag.txt"
  # COPYFILE_DISABLE / -X: no macOS ._* metadata files, which break Forge's parsers.
  (cd "$STAGE" && COPYFILE_DISABLE=1 zip -q -r -X "$OUT.tmp" res -x '*/.DS_Store' -x '*/._*')
  mv "$OUT.tmp" "$OUT"
fi

ls -l "$OUT"
