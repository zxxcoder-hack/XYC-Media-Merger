#!/bin/sh
# Needs JDK 8-17. Output: merger.jar (also copied into the Android app)
set -e
cd "$(dirname "$0")"
rm -rf out && mkdir out
if javac -version 2>&1 | grep -q ' 1\.8'; then FLAGS="-source 7 -target 7"; else FLAGS="--release 7"; fi
javac -g:none $FLAGS -d out src/com/xyc/merger/*.java
jar cfe merger.jar com.xyc.merger.XYCMedia -C out .
cp merger.jar android/app/libs/
