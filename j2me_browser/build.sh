#!/usr/bin/env bash
set -e

cd "$(dirname "$0")"

rm -rf build dist
mkdir -p build/classes dist

echo "[1/4] Compiling MiniBrowser against CLDC 1.1 + MIDP 2.0..."
javac -source 7 -target 7 \
  -encoding UTF-8 \
  -bootclasspath ../j2me/lib/cldcapi11.jar:../j2me/lib/midpapi20.jar \
  -d build/classes \
  src/MiniBrowserMidlet.java

echo "[2/4] Packaging unverified JAR..."
jar cfm build/unverified.jar MANIFEST.MF -C build/classes .

echo "[3/4] Shrinking & preverifying with ProGuard..."
java -jar ../j2me/lib/proguard.jar @proguard.pro

JAR_SIZE=$(stat -c%s dist/MiniBrowser.jar)

echo "[4/4] Generating MiniBrowser.jad (size: ${JAR_SIZE} bytes)..."
cat > dist/MiniBrowser.jad <<EOF
MIDlet-1: MiniBrowser, , MiniBrowserMidlet
MIDlet-Jar-Size: ${JAR_SIZE}
MIDlet-Jar-URL: MiniBrowser.jar
MIDlet-Name: MiniBrowser
MIDlet-Vendor: Custom
MIDlet-Version: 1.0.0
MicroEdition-Configuration: CLDC-1.1
MicroEdition-Profile: MIDP-2.0
EOF

echo "Build MiniBrowser selesai!"
ls -lh dist/
