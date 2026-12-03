#!/usr/bin/env bash
# Compile MC-Panel-Connector -> mc-panel-connector.jar
# A lancer sur le VPS (ou un PC avec un JDK 17+) :  ./build.sh
# Classpath, par ordre de priorité :
#   1. ./paper-api.jar (déjà téléchargé)
#   2. $SERVER_JAR (variable d'env)
#   3. TOUS les jars du serveur Paper "paperclip" : ~/paper.jar + ~/minecraft/*.jar + ~/versions/*.jar + ~/libraries/**/*.jar
#      (le gros jar dans ~/versions contient org.bukkit, ~/libraries contient gson)  <- aucun téléchargement
#   4. sinon téléchargement de paper-api avec curl OU wget
set -e
cd "$(dirname "$0")"

CP_JAR=""
if [ -f paper-api.jar ] && [ -s paper-api.jar ]; then
  CP_JAR="paper-api.jar"
elif [ -n "$SERVER_JAR" ] && [ -f "$SERVER_JAR" ]; then
  CP_JAR="$SERVER_JAR"
else
  JARS=""
  for j in ~/paper.jar ~/minecraft/*.jar ~/versions/*.jar; do
    [ -f "$j" ] && [ -s "$j" ] && JARS="$JARS:$j"   # -s = ignore les jars vides (ex: paper.jar à 0 octet)
  done
  LIBS=$(find ~/libraries -name '*.jar' -size +0c 2>/dev/null | tr '\n' ':')
  CP_JAR="${JARS#:}${LIBS%:}"
  if [ -n "$CP_JAR" ]; then
    echo "Classpath = jars du serveur ($(echo "$CP_JAR" | tr ':' '\n' | wc -l) jars)"
  fi
fi

if [ -z "$CP_JAR" ]; then
  PAPER_VERSION="${PAPER_VERSION:-1.20.6-R0.1-SNAPSHOT}"
  REPO="https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/$PAPER_VERSION"
  if command -v curl >/dev/null 2>&1; then
    fetch_out() { curl -fsSL "$1"; }
    fetch_file() { curl -fsSL -o "$2" "$1"; }
  elif command -v wget >/dev/null 2>&1; then
    fetch_out() { wget -qO- "$1"; }
    fetch_file() { wget -q -O "$2" "$1"; }
  else
    echo "ERREUR: aucun jar trouvé (~/paper.jar, ~/minecraft, ~/versions, ~/libraries) et ni curl ni wget."
    echo "Installe curl ou wget : sudo apt install -y curl"
    exit 1
  fi
  echo "Telechargement de paper-api ($PAPER_VERSION)..."
  META=$(fetch_out "$REPO/maven-metadata.xml" || true)
  TS=$(echo "$META" | sed -n 's/.*<timestamp>\([^<]*\).*/\1/p' | head -1)
  BN=$(echo "$META" | sed -n 's/.*<buildNumber>\([^<]*\).*/\1/p' | head -1)
  if [ -n "$TS" ] && [ -n "$BN" ]; then
    JAR_URL="$REPO/paper-api-$PAPER_VERSION-$TS-$BN.jar"
  else
    JAR_URL="$REPO/paper-api-$PAPER_VERSION.jar"
  fi
  fetch_file "$JAR_URL" paper-api.jar
  CP_JAR="paper-api.jar"
fi

echo "Compilation (classpath: ${#CP_JAR} caracteres)..."
rm -rf build && mkdir -p build/classes
javac --release 17 -encoding UTF-8 -cp "$CP_JAR" -d build/classes $(find src/main/java -name '*.java')
cp -r src/main/resources/* build/classes/
(cd build/classes && jar cf ../../mc-panel-connector.jar .)
echo "OK -> $(pwd)/mc-panel-connector.jar"
