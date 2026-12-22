#!/usr/bin/env bash
# Makes the engines Siphon's app carries, for arm64 Android, into native/out/. Nothing here is GPL:
#   Python     python.org's own Android build (PSF licence), cut to what is used
#   FFmpeg     built here from the released source, LGPL v3 (no --enable-gpl, no x264/x265), as shared libraries
#   QuickJS    quickjs-ng (MIT), solves the puzzles some sites hide their videos behind
#   yt-dlp     as released (Unlicense); the app updates it by itself later
#   starter    a few lines of our own that start Python
# Needs: the Android NDK, cmake, make, curl, zip. About 10 minutes on two cores. Sources are checked by SHA-256.
set -euo pipefail
R=$(cd "$(dirname "$0")" && pwd); W=${WORK:-$R/work}; NDK=${NDK:-$HOME/Android/Sdk/ndk/28.2.13676358}; J=${J:-2}
TC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin; CC=$TC/aarch64-linux-android26-clang; OUT=$R/out; L=$OUT/arm64-v8a; PAGE="-Wl,-z,max-page-size=16384"
PY_V=3.14.11 FF_V=8.1.2 QJS_V=0.18.0 YT_V=2026.12.12
mkdir -p "$W/src" "$L"

get() { # name url sha256
  [ -f "$W/src/$1" ] || curl -sfL -o "$W/src/$1" "$2"
  echo "$3  $W/src/$1" | sha256sum -c --quiet - || { rm -f "$W/src/$1"; echo "$1 isn't the file that was pinned" >&2; exit 1; }
}
get python.tar.gz "https://www.python.org/ftp/python/$PY_V/python-$PY_V-aarch64-linux-android.tar.gz" 7d4ee7897a964d7045a4f0938d19491583a5e747165d69ad25dfa038189e8ab4
get ffmpeg.tar.xz "https://ffmpeg.org/releases/ffmpeg-$FF_V.tar.xz" 464beb5e7bf0c311e68b45ae2f04e9cc2af88851abb4082231742a74d97b524c
get quickjs.tar.gz "https://github.com/quickjs-ng/quickjs/archive/refs/tags/v$QJS_V.tar.gz" 28bcd89aa3683fd2a946537e5ce3f11cc46b5cbf3383c7561aaef3df5ff9f1dd
get yt-dlp "https://github.com/yt-dlp/yt-dlp/releases/download/$YT_V/yt-dlp" 64dc23fcd1838b1c085d20b4e60c63add7d8847f93348f58f28dc91ddf9a07cf
get certifi.whl "https://files.pythonhosted.org/packages/6d/39/5eec3296860b94ac20bb8ed807725b88f6adfab3f343df592afd975f5f86/certifi-2026.11.20-py3-none-any.whl" 7422df25243767b9877031a2248cb14d09ddac9beee846f4cef3d5c9191d488f

# --- Python and its starter
[ -d "$W/py/prefix" ] || { mkdir -p "$W/py"; tar xzf "$W/src/python.tar.gz" -C "$W/py"; }
PY=$W/py/prefix
cat > "$W/starter.c" <<'C'
/* Starts Python. On Android a program must come as one of the app's library files, so this is one. */
int Py_BytesMain(int argc, char **argv);
int main(int argc, char **argv) { return Py_BytesMain(argc, argv); }
C
$CC -O2 -fPIE -pie "$W/starter.c" -o "$L/libsiphonpy.so" -L"$PY/lib" -lpython3.14 $PAGE
cp -L "$PY"/lib/libpython3.14.so "$PY"/lib/lib{crypto,ssl,sqlite3}_python.so "$L"/
S=$W/pyslim; rm -rf "$S"; mkdir -p "$S/lib"; cp -r "$PY/lib/python3.14" "$S/lib/"
( cd "$S/lib/python3.14"
  rm -rf test idlelib tkinter turtledemo ensurepip pydoc_data config-* site-packages/* turtle.py lib-dynload/*test* lib-dynload/_tkinter* _pyrepl unittest/test
  find . -name __pycache__ -prune -exec rm -rf {} +; find . -name '*.a' -delete; "$TC/llvm-strip" lib-dynload/*.so )
rm -f "$OUT/python.zip"; ( cd "$S" && zip -q -9 -r "$OUT/python.zip" lib )
cp "$W/src/yt-dlp" "$OUT/yt-dlp"; unzip -p "$W/src/certifi.whl" certifi/cacert.pem > "$OUT/certificates.pem"

# --- QuickJS
if [ ! -f "$L/libqjs.so" ]; then
  rm -rf "$W/quickjs"; mkdir -p "$W/quickjs"; tar xzf "$W/src/quickjs.tar.gz" --strip-components=1 -C "$W/quickjs"
  cmake -S "$W/quickjs" -B "$W/quickjs/b" -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DCMAKE_BUILD_TYPE=Release -DCMAKE_EXE_LINKER_FLAGS="$PAGE" > /dev/null
  cmake --build "$W/quickjs/b" --target qjs_exe "-j$J" > /dev/null; cp "$W/quickjs/b/qjs" "$L/libqjs.so"
fi

# --- FFmpeg: joins picture and sound, takes out the sound, cuts a part, writes tags. The phone's own encoder does video.
if [ ! -f "$L/libffmpeg.so" ]; then
  rm -rf "$W/ffmpeg"; mkdir -p "$W/ffmpeg"; tar xJf "$W/src/ffmpeg.tar.xz" --strip-components=1 -C "$W/ffmpeg"; cd "$W/ffmpeg"
  ./configure --target-os=android --arch=aarch64 --enable-cross-compile --cc=$CC --cxx=${CC}++ --nm=$TC/llvm-nm --ar=$TC/llvm-ar --ranlib=$TC/llvm-ranlib --strip=$TC/llvm-strip \
    --prefix="$W/ffout" --enable-shared --disable-static --enable-version3 --enable-small --disable-doc --disable-ffplay --disable-avdevice --disable-debug --disable-vulkan \
    --enable-openssl --extra-cflags="-I$PY/include" --extra-ldflags="-L$PY/lib $PAGE" --enable-jni --enable-mediacodec \
    --disable-encoders --enable-encoder=aac,alac,flac,pcm_s16le,mov_text,srt,subrip,webvtt,ass,ssa,ttml,mjpeg,png,opus,h264_mediacodec,hevc_mediacodec \
    --disable-filters --enable-filter=aresample,aformat,anull,null,atrim,trim,scale,format,setpts,asetpts,concat,crop,volume,loudnorm,copy,amix,pan,atempo,fps,hflip,vflip,transpose > "$W/ffconf.log" 2>&1 || { tail -5 "$W/ffconf.log"; exit 1; }
  grep -q 'License: LGPL' "$W/ffconf.log" || { echo "FFmpeg isn't LGPL as configured" >&2; exit 1; }
  make "-j$J" > "$W/ffmake.log" 2>&1 && make install >> "$W/ffmake.log" 2>&1 || { grep -m5 -i error "$W/ffmake.log"; exit 1; }
  cp "$W"/ffout/lib/lib*.so "$L"/; cp "$W/ffout/bin/ffmpeg" "$L/libffmpeg.so"; cp "$W/ffout/bin/ffprobe" "$L/libffprobe.so"
fi
"$TC/llvm-strip" "$L"/*.so; du -sh "$L" "$OUT"/*
