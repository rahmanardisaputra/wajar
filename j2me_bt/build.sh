#!/usr/bin/env bash
set -e

cd "$(dirname "$0")"

rm -rf build dist
mkdir -p build/jsr82_classes build/classes dist

echo "[1/5] Compiling JSR-82 compile-time stubs..."
javac -source 7 -target 7 \
  -encoding UTF-8 \
  -bootclasspath ../j2me/lib/cldcapi11.jar \
  -d build/jsr82_classes \
  jsr82_src/javax/bluetooth/*.java
jar cf build/jsr82.jar -C build/jsr82_classes .

echo "[2/5] Compiling NokiaWABTMidlet against CLDC 1.1 + MIDP 2.0 + JSR-82..."
javac -source 7 -target 7 \
  -encoding UTF-8 \
  -bootclasspath ../j2me/lib/cldcapi11.jar:../j2me/lib/midpapi20.jar:build/jsr82.jar \
  -d build/classes \
  src/NokiaWABTMidlet.java

echo "[3/5] Packaging unverified JAR..."
jar cfm build/unverified.jar MANIFEST.MF -C build/classes .

echo "[4/5] Shrinking & preverifying with ProGuard..."
java -jar ../j2me/lib/proguard.jar @proguard.pro

JAR_SIZE=$(stat -c%s dist/NokiaWABT.jar)

echo "[5/5] Generating NokiaWABT.jad (size: ${JAR_SIZE} bytes)..."
cat > dist/NokiaWABT.jad <<EOF
MIDlet-1: NokiaWABT, , NokiaWABTMidlet
MIDlet-Jar-Size: ${JAR_SIZE}
MIDlet-Jar-URL: NokiaWABT.jar
MIDlet-Name: NokiaWABT
MIDlet-Vendor: Custom
MIDlet-Version: 1.0.0
MicroEdition-Configuration: CLDC-1.1
MicroEdition-Profile: MIDP-2.0
EOF

echo "Build NokiaWABT selesai!"
ls -lh dist/
