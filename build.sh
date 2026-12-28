#!/data/data/com.termux/files/usr/bin/bash
# Builds PyIDE in Termux (aarch64). Usage: bash build.sh
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="$HOME/pyide"
OUT="$WORK/out"
JAR="$WORK/android.jar"
KEY="$WORK/release.jks"
PASS="$HOME/.pyide-keypass"
PYV=3.14.11
PKG="python-$PYV-aarch64-linux-android.tar.gz"
SHA=7d4ee7897a964d7045a4f0938d19491583a5e747165d69ad25dfa038189e8ab4
VERSION=2.0
CODE=24

pkg install -y openjdk-21 aapt aapt2 d8 apksigner clang zip unzip wget python python-pip
[ -d "$HOME/storage" ] || { echo "Run termux-setup-storage first"; exit 1; }
mkdir -p "$WORK"
cd "$WORK"

# Signing key: stays on your device, never in the repository
if [ ! -f "$PASS" ]; then
  if [ -f "$KEY" ]; then
    read -rsp "Password of your existing key (asked only once): " p; echo
    keytool -list -keystore "$KEY" -storepass "$p" >/dev/null
    (umask 077; printf '%s\n' "$p" > "$PASS")
  else
    (umask 077; head -c 24 /dev/urandom | base64 > "$PASS")
  fi
fi
[ -f "$KEY" ] || keytool -genkeypair -keystore "$KEY" -alias pyide -keyalg RSA -keysize 2048 \
  -validity 10000 -dname "CN=PyIDE" -storepass:file "$PASS"

if [ ! -f "$JAR" ]; then
  wget -O platform.zip https://dl.google.com/android/repository/platform-34-ext7_r03.zip
  unzip -jo platform.zip '*/android.jar' -d "$WORK"
  rm platform.zip
fi
[ -f "$PKG" ] || { wget -O part "https://www.python.org/ftp/python/$PYV/$PKG"; mv part "$PKG"; }
echo "$SHA  $PKG" | sha256sum -c -

rm -rf "$OUT"
LIBS="$OUT/apk/lib/arm64-v8a"
ASSETS="$OUT/apk/assets"
mkdir -p "$OUT/classes" "$OUT/ide" "$OUT/wheels" "$OUT/cpython" "$LIBS" "$ASSETS/web"

echo "Python"
tar -xzf "$PKG" -C "$OUT/cpython"
LIBPY=$(find "$OUT/cpython" -name libpython3.14.so | head -n 1)
LIBDIR=$(dirname "$LIBPY")
printf '#include <Python.h>\nint main(int c, char **v) { return Py_BytesMain(c, v); }\n' > "$OUT/launcher.c"
clang "$OUT/launcher.c" -I"$(dirname "$LIBDIR")/include/python3.14" "$LIBPY" -o "$LIBS/libpyrun.so"
cp "$LIBDIR"/*.so "$LIBS/"
(cd "$LIBDIR/python3.14" && zip -qr "$ASSETS/stdlib.zip" . \
  -x 'test/*' 'idlelib/*' 'tkinter/*' 'turtledemo/*' '*__pycache__*')

echo "Autocomplete libraries"
pip download --only-binary=:all: --no-deps -d "$OUT/wheels" jedi parso pyflakes
for w in "$OUT"/wheels/*.whl; do unzip -qo "$w" -d "$OUT/ide"; done
cp "$HERE"/python/*.py "$OUT/ide/"
cp -r "$HERE/python/turtlelib" "$OUT/ide/"
(cd "$OUT/ide" && zip -qr "$ASSETS/libs.zip" . -x '*__pycache__*')

echo "Editor"
cp "$HERE/web/index.html" "$ASSETS/web/"
python "$HERE/selfcheck.py" || exit 1
CDN=https://cdnjs.cloudflare.com/ajax/libs/codemirror/5.65.16
for f in codemirror.min.js codemirror.min.css mode/python/python.min.js theme/dracula.min.css \
    theme/monokai.min.css theme/eclipse.min.css addon/search/searchcursor.min.js addon/comment/comment.min.js \
    addon/edit/matchbrackets.min.js addon/edit/closebrackets.min.js \
    addon/hint/show-hint.min.js addon/hint/show-hint.min.css; do
  wget -q -O "$ASSETS/web/$(basename "$f")" "$CDN/$f"
done

echo "App"
python "$HERE/brand.py" || exit 1
aapt2 compile --dir "$HERE/res" -o "$OUT/res.zip"
aapt2 link -o "$OUT/unsigned.apk" -I "$JAR" --manifest "$HERE/AndroidManifest.xml" "$OUT/res.zip" \
  --min-sdk-version 26 --target-sdk-version 34 --version-code $CODE --version-name $VERSION
javac -Xlint:-options --release 8 -classpath "$JAR" -d "$OUT/classes" "$HERE"/src/com/pyide/app/*.java
d8 --min-api 26 --lib "$JAR" --output "$OUT/apk" $(find "$OUT/classes" -name '*.class')
XT=https://cdn.jsdelivr.net/npm/@xterm/xterm@5.5.0
wget -q -O "$ASSETS/web/xterm.js" "$XT/lib/xterm.js"
wget -q -O "$ASSETS/web/xterm.css" "$XT/css/xterm.css"
(cd "$OUT/apk" && zip -qr "$OUT/unsigned.apk" classes.dex lib assets)
zipalign -f -p 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
APK="$HOME/storage/downloads/MPyIDE-$VERSION.apk"
apksigner sign --ks "$KEY" --ks-pass file:"$PASS" --out "$APK" "$OUT/aligned.apk"
rm -f "$APK.idsig"
echo "Done: $APK"
