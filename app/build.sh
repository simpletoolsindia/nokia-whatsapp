#!/bin/sh
# Builds dist/NokiaWA.jar + .jad for the Nokia 5800 (CLDC 1.1 / MIDP 2.0) on macOS.
# Needs ../tools/jdk8 (Zulu 8) and ../tools/lib (CLDC/MIDP/MMAPI stubs + ProGuard), fetched once by setup.
set -eu
cd "$(dirname "$0")"
ROOT=$(cd .. && pwd)
JDK="$ROOT/tools/jdk8/Contents/Home"
LIB="$ROOT/tools/lib"
VERSION=0.6.2
NAME=NokiaWA

BOOT="$LIB/cldcapi11-2.0.4.jar:$LIB/midpapi20-2.0.4.jar:$LIB/microemu-jsr-135-2.0.4.jar:$LIB/nokia-softnotification-stub.jar:$LIB/microemu-jsr-120-2.0.4.jar:$LIB/microemu-jsr-75-2.0.4.jar"
rm -rf build dist && mkdir -p build/classes build/pkg dist

echo "· compiling (Java 1.3 bytecode for the phone's VM)"
"$JDK/bin/javac" -nowarn -source 1.3 -target 1.3 -encoding UTF-8 -bootclasspath "$BOOT" -d build/classes src/wa/*.java 2>&1 | grep -v "bootstrap classpath\|obsolete\|To suppress\|^4 warnings\|^1 warning\|^3 warnings\|^2 warnings" || true
ls build/classes/wa/WaMidlet.class >/dev/null

echo "· shrinking + preverifying (ProGuard -microedition)"
"$JDK/bin/java" -jar "$LIB/proguard.jar" \
  -injars build/classes -outjars build/pre.jar \
  -libraryjars "$LIB/cldcapi11-2.0.4.jar" -libraryjars "$LIB/midpapi20-2.0.4.jar" -libraryjars "$LIB/microemu-jsr-135-2.0.4.jar" -libraryjars "$LIB/nokia-softnotification-stub.jar" -libraryjars "$LIB/microemu-jsr-120-2.0.4.jar" -libraryjars "$LIB/microemu-jsr-75-2.0.4.jar" \
  -microedition -dontusemixedcaseclassnames -dontnote -dontwarn -optimizationpasses 2 \
  -keep 'public class * extends javax.microedition.midlet.MIDlet' -keep 'class wa.SoftNote { *; }' -repackageclasses '' -allowaccessmodification >build/proguard.log 2>&1 \
  || { cat build/proguard.log; exit 1; }

cat > build/MANIFEST.MF <<EOF
Manifest-Version: 1.0
MIDlet-Name: $NAME
MIDlet-Vendor: homelab
MIDlet-Version: $VERSION
MIDlet-Description: WhatsApp client via nokia-bridge (5800 touch + E72 keypad)
MIDlet-Icon: /icon.png
MIDlet-1: $NAME, /icon.png, wa.WaMidlet
MicroEdition-Configuration: CLDC-1.1
MicroEdition-Profile: MIDP-2.0
MIDlet-Permissions-Opt: javax.microedition.io.Connector.http, javax.microedition.io.PushRegistry, javax.microedition.media.control.RecordControl, javax.microedition.media.control.VideoControl.getSnapshot, javax.microedition.io.Connector.sms, javax.wireless.messaging.sms.receive, javax.microedition.io.Connector.file.read, javax.microedition.io.Connector.file.write
Nokia-MIDlet-No-Exit: true
Nokia-MIDlet-On-Screen-Keypad: no
Nokia-MIDlet-Category: Application
EOF

(cd build/pkg && unzip -q ../pre.jar && rm -rf META-INF && cp ../../res/*.png ../../res/*.wav .)
(cd build/pkg && "$JDK/bin/jar" cfm "../../dist/$NAME.jar" ../MANIFEST.MF .)

SIZE=$(wc -c < "dist/$NAME.jar" | tr -d ' ')
{ grep -v '^Manifest-Version' build/MANIFEST.MF; echo "MIDlet-Jar-URL: $NAME.jar"; echo "MIDlet-Jar-Size: $SIZE"; } > "dist/$NAME.jad"

echo "· done: dist/$NAME.jar ($SIZE bytes) + dist/$NAME.jad"
"$JDK/bin/javap" -v -cp "dist/$NAME.jar" wa.WaMidlet 2>/dev/null | grep -E "major version|StackMap" | sort -u | head -3
