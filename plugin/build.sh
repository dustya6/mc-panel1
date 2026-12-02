#!/usr/bin/env bash
# Compile MC-Panel-Connector -> mc-panel-connector.jar
# A lancer sur le VPS (ou un PC avec un JDK 21+) :  ./build.sh
# (si javac manque sur le VPS : sudo apt install -y openjdk-21-jdk-headless)
set -e
cd "$(dirname "$0")"
PAPER_VERSION="${PAPER_VERSION:-1.21.4-R0.1-SNAPSHOT}"
REPO="https://repo.papermc.io/repository/maven-public/io/papermc/paper/paper-api/$PAPER_VERSION"
echo "Telechargement de paper-api ($PAPER_VERSION)..."
META=$(curl -fsSL "$REPO/maven-metadata.xml" || true)
TS=$(echo "$META" | sed -n 's/.*<timestamp>\([^<]*\).*/\1/p' | head -1)
BN=$(echo "$META" | sed -n 's/.*<buildNumber>\([^<]*\).*/\1/p' | head -1)
if [ -n "$TS" ] && [ -n "$BN" ]; then
  JAR_URL="$REPO/paper-api-$PAPER_VERSION-$TS-$BN.jar"
else
  JAR_URL="$REPO/paper-api-$PAPER_VERSION.jar"
fi
curl -fsSL -o paper-api.jar "$JAR_URL"
echo "Compilation..."
rm -rf build && mkdir -p build/classes
javac -encoding UTF-8 -cp paper-api.jar -d build/classes $(find src/main/java -name '*.java')
cp -r src/main/resources/* build/classes/
(cd build/classes && jar cf ../../mc-panel-connector.jar .)
echo "OK -> $(pwd)/mc-panel-connector.jar"
