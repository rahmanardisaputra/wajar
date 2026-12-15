#!/usr/bin/env bash
# Opsional: Konversi dist/BBWA.jar menjadi BlackBerry native .cod + .alx
# Membutuhkan BlackBerry Java Plug-in / Component Pack 7.1 (rapc.jar & net_rim_api.jar)
# Cara pakai:
#   BB_SDK=/path/to/BB_JDE_7.1 ./build_cod.sh
set -e
cd "$(dirname "$0")"

if [ -z "${BB_SDK:-}" ]; then
  echo "Set variabel BB_SDK menunjuk ke folder BlackBerry JDE 7.1 (berisi bin/rapc.jar & lib/net_rim_api.jar)."
  exit 1
fi

if [ ! -f dist/BBWA.jar ]; then
  ./build.sh
fi

mkdir -p dist/cod
java -jar "$BB_SDK/bin/rapc.jar" \
  import="$BB_SDK/lib/net_rim_api.jar" \
  codename=dist/cod/WokaBBWA \
  -midlet \
  jad=dist/BBWA.jad \
  dist/BBWA.jar

cat > dist/cod/WokaBBWA.alx <<'EOF'
<loader version="1.0">
  <application id="WokaBBWA">
    <name>WokaBBWA</name>
    <description>WhatsApp Bridge Client for BlackBerry Bold 9900 (BBOS 7)</description>
    <version>1.0.0</version>
    <vendor>WokaProject</vendor>
    <fileset Java="1.45">
      <files>WokaBBWA.cod</files>
    </fileset>
  </application>
</loader>
EOF

echo "Konversi .cod selesai di dist/cod/!"
ls -lh dist/cod/
