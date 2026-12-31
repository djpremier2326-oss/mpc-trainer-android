#!/bin/sh
# Linux, JDK 17+ and C++17. Also builds the JNI library needed for JVM renderer tests.
set -eu
dest="${1:-app/build/host-dsp}"
mkdir -p "$dest"
dest="$(cd "$dest" && pwd)"
cd "$(dirname "$0")"
: "${JAVA_HOME:=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}"
set -- -std=c++17 -O2 -Wall -Wextra -Wpedantic -Werror
"${CXX:-c++}" "$@" -fPIC -shared -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" Jni.cpp Dsp.cpp -o "$dest/libsmoky.so"
"${CXX:-c++}" "$@" -pthread Dsp.cpp DspTest.cpp -o "$dest/verify"
"$dest/verify"
