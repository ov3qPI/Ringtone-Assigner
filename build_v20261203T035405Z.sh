set -euo pipefail
SCRIPT_ID=build_v20261203T035405Z
REV=20261203T035405Z
APP=mit.ringtoneassigner.q7m4k2
DOC=/storage/emulated/0/Documents
DEST="$DOC/apk/ringtone_assigner_v$REV.apk"
KEY="$DOC/pem/$APP.key.pem"
CERT="$DOC/pem/$APP.cert.pem"
MODE=${RINGTONE_TEST_MODE:-focused}
case "$MODE" in focused|full|skip) ;; *) echo 'Invalid RINGTONE_TEST_MODE' >&2; exit 1;; esac
for tool in aapt2 aapt kotlinc java javac zipalign apksigner clang clang++ cmake ninja llvm-readelf llvm-strip openssl curl sha256sum unzip zip tar ffmpeg cmp termux-open; do command -v "$tool" >/dev/null || { echo "Missing tool: $tool" >&2; exit 1; }; done
[[ $(uname -m) == aarch64 ]] || { echo 'This build targets aarch64 Termux' >&2; exit 1; }
mkdir -p "$DOC/apk" "$DOC/pem" "$DOC/log" "$HOME/.cache/ringtone_assigner"
[[ ! -e "$DEST" ]] || { echo "Output already exists: $DEST" >&2; exit 1; }
for dir in "$DOC/apk" "$DOC/pem" "$DOC/log"; do [[ -w "$dir" ]] || { echo "Not writable: $dir" >&2; exit 1; }; done
printf '%s\n' "$SCRIPT_ID" "Application: $APP" "Tests: $MODE"
mkdir -p work/dex work/package/lib/arm64-v8a work/package/assets
if [[ ! -e "$KEY" && ! -e "$CERT" ]]; then
    [[ ${RINGTONE_NEW_KEY:-0} == 1 ]] || { echo 'Signing pair absent. Restore the original pair, or explicitly set RINGTONE_NEW_KEY=1 for a new installation.' >&2; exit 1; }
    umask 077
    openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out work/key.pem
    openssl req -new -x509 -key work/key.pem -out work/cert.pem -days 10000 -subj '/CN=Ringtone Assigner/'
    (set -C; cat work/key.pem > "$KEY"; cat work/cert.pem > "$CERT")
fi
[[ -s "$KEY" && -s "$CERT" ]] || { echo 'Incomplete signing pair; restore both original PEM files.' >&2; exit 1; }
openssl pkey -in "$KEY" -passin pass: -check -noout
openssl pkey -in "$KEY" -passin pass: -pubout -outform DER > work/keypub.der
openssl x509 -in "$CERT" -pubkey -noout | openssl pkey -pubin -outform DER > work/certpub.der
cmp work/keypub.der work/certpub.der
openssl x509 -in "$CERT" -checkend 0 -noout
openssl pkcs8 -topk8 -nocrypt -in "$KEY" -passin pass: -outform DER -out work/signing.pk8
EXPECTED=$(openssl x509 -in "$CERT" -outform DER | sha256sum | cut -d' ' -f1)
printf 'Signing certificate SHA-256: %s\n' "$EXPECTED"
D8_JAR="${PREFIX:?Termux PREFIX is not set}/share/java/d8.jar"
[[ -s "$D8_JAR" ]] || { echo "Official Termux D8 JAR missing: $D8_JAR. Run pkg reinstall d8, then retry." >&2; exit 1; }
java -cp "$D8_JAR" com.android.tools.r8.D8 --version
fetch() {
    local name=$1 url=$2 digest=$3 cached="$HOME/.cache/ringtone_assigner/$1"
    if [[ ! -s "$cached" ]] || ! printf '%s  %s\n' "$digest" "$cached" | sha256sum -c --status; then
        curl -fL --retry 3 --connect-timeout 25 "$url" -o "work/$name"
        printf '%s  %s\n' "$digest" "work/$name" | sha256sum -c -
        mv "work/$name" "$cached"
    fi
    printf '%s  %s\n' "$digest" "$cached" | sha256sum -c -
}
fetch platform-35_r02.zip https://dl.google.com/android/repository/platform-35_r02.zip 0988cacad01b38a18a47bac14a0695f246bc76c1b06c0eeb8eb0dc825ab0c8e0
fetch wavpack-5.9.0.tar.xz https://github.com/dbry/WavPack/releases/download/5.9.0/wavpack-5.9.0.tar.xz b5291bc4e6d69ebbd3da3800c5bf4a70f19bb92679b23e09b3b612c1e648d1ff
unzip -q "$HOME/.cache/ringtone_assigner/platform-35_r02.zip" '*/android.jar' -d work/sdk
ANDROID_JAR=$(find "$PWD/work/sdk" -name android.jar -type f -print -quit)
[[ -s "$ANDROID_JAR" ]] || { echo 'Platform android.jar missing' >&2; exit 1; }
tar -xJf "$HOME/.cache/ringtone_assigner/wavpack-5.9.0.tar.xz" -C work
WV="$PWD/work/wavpack-5.9.0"
JDK=$(dirname "$(dirname "$(realpath "$(command -v javac)")")")
[[ -f "$JDK/include/jni.h" && -f "$JDK/include/linux/jni_md.h" ]] || { echo 'JDK JNI headers missing' >&2; exit 1; }
cmake -S "$WV" -B work/wv -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_C_COMPILER=clang -DCMAKE_CXX_COMPILER=clang++ -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DBUILD_SHARED_LIBS=OFF -DWAVPACK_BUILD_PROGRAMS=OFF -DWAVPACK_ENABLE_ASM=OFF -DWAVPACK_ENABLE_THREADS=OFF -DWAVPACK_ENABLE_DSD=ON -DWAVPACK_ENABLE_LEGACY=ON -DBUILD_TESTING=OFF
cmake --build work/wv --target wavpack --parallel 2
WVLIB=$(find "$PWD/work/wv" -name libwavpack.a -type f -print -quit)
[[ -s "$WVLIB" ]]
NATIVE_FLAGS=(-O2 -I"$JDK/include" -I"$JDK/include/linux" -I"$WV/include")
clang "${NATIVE_FLAGS[@]}" -fPIC -shared -fvisibility=hidden -Wl,--no-undefined,-z,max-page-size=16384,-soname,libwvdecode.so -o work/package/lib/arm64-v8a/libwvdecode.so src/wvdecode.c "$WVLIB" -lm
llvm-strip --strip-unneeded work/package/lib/arm64-v8a/libwvdecode.so
llvm-readelf -d work/package/lib/arm64-v8a/libwvdecode.so | tee work/native-deps.txt
if grep 'NEEDED' work/native-deps.txt | grep -Ev '\[(libc\.so|libm\.so|libdl\.so)\]' ; then echo 'Unexpected native dependency' >&2; exit 1; fi
if [[ "$MODE" != skip ]]; then
    kotlinc src/Files.kt tests/FilesTest.kt -include-runtime -d work/tests.jar
    java -jar work/tests.jar
    clang "${NATIVE_FLAGS[@]}" -DTEST_MAIN -o work/test-decode src/wvdecode.c "$WVLIB" -lm
    ffmpeg -v error -f lavfi -i sine=frequency=440:sample_rate=44100:duration=0.3 -ac 2 -c:a pcm_s16le work/test.wav
    ffmpeg -v error -i work/test.wav -c:a wavpack work/test.wv
    work/test-decode work/test.wv work/decoded.wav
    ffmpeg -v error -i work/test.wav -f s16le work/original.pcm
    ffmpeg -v error -i work/decoded.wav -f s16le work/decoded.pcm
    cmp work/original.pcm work/decoded.pcm
    printf 'bad' > work/invalid.wv
    if work/test-decode work/invalid.wv work/invalid.wav; then echo 'Invalid WavPack accepted' >&2; exit 1; fi
    if [[ "$MODE" == full ]]; then
        ffmpeg -v error -f lavfi -i sine=frequency=550:sample_rate=48000:duration=0.4 -ac 1 -c:a pcm_s16le work/mono.wav
        ffmpeg -v error -i work/mono.wav -c:a wavpack -f wv work/.hidden
        work/test-decode work/.hidden work/mono-decoded.wav
        ffmpeg -v error -i work/mono.wav -f s16le work/mono-original.pcm
        ffmpeg -v error -i work/mono-decoded.wav -f s16le work/mono-decoded.pcm
        cmp work/mono-original.pcm work/mono-decoded.pcm
    fi
    echo 'Native decoder tests passed'
else
    echo 'Tests intentionally skipped; all source still compiled.'
fi
cp "$WV/license.txt" work/package/assets/wavpack-license.txt 2>/dev/null || cp "$WV/COPYING" work/package/assets/wavpack-license.txt
cp LICENSE work/package/assets/app-license.txt
kotlinc src/Files.kt src/ToneProvider.kt src/MainActivity.kt -classpath "$ANDROID_JAR" -jvm-target 1.8 -no-reflect -include-runtime -d work/app.jar
java -cp "$D8_JAR" com.android.tools.r8.D8 --release --min-api 30 --lib "$ANDROID_JAR" --output work/dex work/app.jar
cp work/dex/classes*.dex work/package/
aapt2 link -I "$ANDROID_JAR" --manifest AndroidManifest.xml -o work/base.apk
(cd work/package; zip -q -r ../base.apk classes*.dex lib assets)
zipalign -f 4 work/base.apk work/aligned.apk
apksigner sign --key work/signing.pk8 --cert "$CERT" --out work/final.apk work/aligned.apk
zipalign -c 4 work/final.apk
apksigner verify --verbose --print-certs work/final.apk | tee work/signature.txt
SIGNER_COUNT=$(awk '/^Number of signers: / {print $NF}' work/signature.txt)
[[ "$SIGNER_COUNT" == 1 ]] || { echo "Expected one APK signer; found: ${SIGNER_COUNT:-unreported}" >&2; exit 1; }
ACTUAL=$(awk '/^Signer #1 certificate SHA-256 digest: / || /^V[0-9]+(\.[0-9]+)? Signer: certificate SHA-256 digest: / {print tolower($NF)}' work/signature.txt | sort -u)
[[ "$ACTUAL" =~ ^[0-9a-f]{64}$ ]] || { echo 'Could not extract one unique APK signing certificate SHA-256 digest' >&2; exit 1; }
[[ "$ACTUAL" == "$EXPECTED" ]] || { printf 'Signer mismatch: expected %s, found %s\n' "$EXPECTED" "$ACTUAL" >&2; exit 1; }
printf 'APK signer matches expected certificate: %s\n' "$ACTUAL"
aapt dump badging work/final.apk > work/badging.txt
head -n 4 work/badging.txt
grep -F "package: name='$APP' versionCode='4' versionName='1.3.0'" work/badging.txt
unzip -tq work/final.apk
(set -C; cat work/final.apk > "$DEST")
cmp work/final.apk "$DEST"
printf 'Verified APK: %s\n' "$DEST"
