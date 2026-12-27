#!/bin/sh
# Builds runadmin.exe into the app's assets. Needs x86_64-w64-mingw32-gcc and windres.
set -e
cd "$(dirname "$0")"
out=../../app/src/main/assets/runadmin.exe
x86_64-w64-mingw32-windres runadmin.rc runadmin.res.o
x86_64-w64-mingw32-gcc -O2 -s -municode runadmin.c runadmin.res.o -o "$out"
rm runadmin.res.o
