#!/usr/bin/env bash
# Compile MC-Panel-Connector -> mc-panel-connector.jar
# A lancer sur le VPS (ou un PC avec un JDK 21+) :  ./build.sh
# Ordre de priorité pour la bibliothèque Paper :
#   1. ./paper-api.jar (déjà téléchargé)
#   2. le jar du serveur sur le VPS (~/paper.jar, ~/minecraft/paper*.jar...) <- aucun téléchargement
#   3. téléchargement via curl OU wget
set -e
cd "$(dirname "$0")"

CP_JAR=""
if [ -f paper-api.jar ]; then
  CP_JAR="paper-api.jar"
elif [ -n "$SERVER_JAR" ] && [ -f "$SERVER_JAR" ]; then
  CP_JAR="$SERVER_JAR"
else
  FOUND=$(ls ~/paper.jar ~/minecraft/paper*.jar ~/minecraft/server*.jar ~/minecraft/*.jar 2>/dev/null | head -1 || true)
  if [ -n "$FOUND" ]; then
    CP_JAR="$FOUND"
    echo "Utilisation du jar du serveur : $CP_JAR"
  fi
fi

if [ -z "$CP_JAR" ]; then
  PAPER_VERSION="${PAPER_VERSION:-1.21.4-R0.1-SNAPSHOT}"
  REPO="https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/$PAPER_VERSION"
  if command -v curl >/dev/null 2>&1; then
    fetch_out() { curl -fsSL "$1"; }
    fetch_file() { curl -fsSL -o "$2" "$1"; }
  elif command -v wget >/dev/null 2>&1; then
    fetch_out() { wget -qO- "$1"; }
    fetch_file() { wget -q -O "$2" "$1"; }
  else
    echo "ERREUR: ni curl ni wget, et aucun jar Paper trouvé dans ~/minecraft."
    echo "Installe l'un des deux : sudo apt install -y curl   (ou wget)"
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

echo "Compilation (classpath: $CP_JAR)..."
rm -rf build && mkdir -p build/classes
javac --release 17 -encoding UTF-8 -cp "$CP_JAR" -d build/classes $(find src/main/java -name '*.java')
cp -r src/main/resources/* build/classes/
(cd build/classes && jar cf ../../mc-panel-connector.jar .)
echo "OK -> $(pwd)/mc-panel-connector.jar"
