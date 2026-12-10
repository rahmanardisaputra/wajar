#!/usr/bin/env bash
set -e

cd "$(dirname "$0")"

rm -rf build dist
mkdir -p build/classes dist

echo "[1/4] Compiling J2ME source against CLDC 1.1 + MIDP 2.0..."
javac -source 7 -target 7 \
  -encoding UTF-8 \
  -bootclasspath lib/cldcapi11.jar:lib/midpapi20.jar \
  -d build/classes \
  src/*.java

echo "[2/4] Packaging unverified JAR..."
jar cfm build/unverified.jar MANIFEST.MF -C build/classes .

echo "[3/4] Shrinking & preverifying with ProGuard (-microedition -target 1.3)..."
java -jar lib/proguard.jar @proguard.pro

JAR_SIZE=$(stat -c%s dist/NokiaWA.jar)

echo "[4/4] Generating NokiaWA.jad (size: ${JAR_SIZE} bytes)..."
cat > dist/NokiaWA.jad <<EOF
MIDlet-1: NokiaWA, , NokiaWAMidlet
MIDlet-Jar-Size: ${JAR_SIZE}
MIDlet-Jar-URL: NokiaWA.jar
MIDlet-Name: NokiaWA
MIDlet-Permissions-Opt: javax.microedition.io.Connector.http, javax.microedition.io.Connector.https, javax.microedition.io.Connector.socket
MIDlet-Vendor: Custom
MIDlet-Version: 1.0.0
MicroEdition-Configuration: CLDC-1.1
MicroEdition-Profile: MIDP-2.0
EOF

echo "Build selesai!"
ls -lh dist/
