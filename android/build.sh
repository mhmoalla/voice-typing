#!/usr/bin/env bash
# برنامه‌ی اندروید را می‌سازد. روی لینوکس با Android SDK، NDK و Rust اجرا می‌شود؛ GitHub Actions همه را آماده دارد.
#   build.sh release        فایل نهایی بدون امضا (arm64 و armv7)                  -> out/app-unsigned.apk
#   build.sh test <abi>...  نسخه‌ی آزمایشی که به‌جای میکروفون فایل صدا می‌شنود  -> out/test-<abi>.apk
set -euo pipefail
cd "$(dirname "$0")"
ENGINE=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
MODELS=https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models
read -r VERSION CODE < version.txt
SDK=${ANDROID_HOME:?}
TOOLS=$(ls -d "$SDK"/build-tools/3[5-9].* | grep -v rc | sort -V | tail -1)
JAR=$(ls -d "$SDK"/platforms/android-3[56]/android.jar | sort -V | tail -1)
NDK=${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_HOME:?}}
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
echo "tools: $TOOLS | $JAR | $NDK"
mkdir -p work out

engine() {
    if [ -d work/tinyasr/src ]; then return; fi
    git init -q work/tinyasr
    git -C work/tinyasr remote add origin https://github.com/dkaraush/tinyasr
    git -C work/tinyasr sparse-checkout set src include
    git -C work/tinyasr fetch -q --depth 1 --filter=blob:none origin $ENGINE
    git -C work/tinyasr checkout -q FETCH_HEAD
}

model() { # نام، چکیده
    mkdir -p work/assets/models
    if [ ! -f "work/assets/models/$1" ]; then curl -fsSL --retry 5 "$MODELS/$1.gz" | gunzip > "work/assets/models/$1"; fi
    echo "$2  work/assets/models/$1" | sha256sum -c -
}

words() { # واژه‌نامه‌ی سوایپ و پیشنهاد کلمه
    if [ -f work/assets/words/fa.txt ]; then return; fi
    mkdir -p work/lists work/words
    local F=https://raw.githubusercontent.com/hermitdave/FrequencyWords/525f9b560de45753a5ea01069454e72e9aa541c6/content/2018
    curl -fsSL --retry 5 https://files.pythonhosted.org/packages/14/85/02f95ca414a5d629239a3fde8f4134a2355dd023044219192e48562dee71/hazm-0.12.1-py3-none-any.whl -o work/lists/hazm.whl
    curl -fsSL --retry 5 $F/fa/fa_full.txt -o work/lists/fa.txt
    curl -fsSL --retry 5 $F/en/en_50k.txt -o work/lists/en.txt
    (cd work/lists && sha256sum -c -) <<< "91507896f5b77dcfe26c710b457801e1204ab0d86dcb756a7ab5912719108db0  hazm.whl
e46be953c3a0b3db74ea307c6f6a21ce2c72217bde0ab1d79b3809209ab52501  fa.txt
5351ff405b1126ef555791dd4d9798a48e3e9a501a9fc481a9da957752cfb458  en.txt"
    python3 words/make.py work/lists/hazm.whl work/lists/fa.txt work/lists/en.txt work/words
    mkdir -p work/classes-test
    javac -nowarn -encoding UTF-8 -d work/classes-test src/ir/moalla/voicetype/Words.java test/SwipeTest.java
    java -cp work/classes-test ir.moalla.voicetype.SwipeTest work/words
    mkdir -p work/assets/words
    cp work/words/*.txt words/LICENSES.txt work/assets/words/
}

native() { # abi
    if [ -f "work/lib/$1/libvoice.so" ]; then return; fi
    local T C
    case $1 in
        arm64-v8a)   T=aarch64-linux-android;    C=aarch64-linux-android24-clang ;;
        armeabi-v7a) T=armv7-linux-androideabi;  C=armv7a-linux-androideabi24-clang ;;
        x86_64)      T=x86_64-linux-android;     C=x86_64-linux-android24-clang ;;
    esac
    rustup target add $T
    # کد ۳۲بیتیِ موتور NEON می‌خواهد؛ گوشی‌های اندروید ۷ به بالا آن را دارند
    export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_RUSTFLAGS='-C target-feature=+neon'
    (cd work/tinyasr && cargo build --release --features c-api --target $T)
    mkdir -p "work/lib/$1"
    "$BIN/$C" -shared -fPIC -O2 -Wall -Iwork/tinyasr/include jni/voice.c "work/tinyasr/target/$T/release/libtinyasr.a" \
        -llog -landroid -lm -ldl -Wl,--gc-sections -Wl,--no-undefined -Wl,-z,max-page-size=16384 -s -o "work/lib/$1/libvoice.so"
}

compile() { # خروجی کلاس‌ها، فایل‌های جاوا...
    local to=$1; shift
    mkdir -p "$to"
    javac -nowarn -encoding UTF-8 -source 11 -target 11 -Xlint:-options -cp "$JAR" -d "$to" "$@"
}

apk() { # خروجی، آزمایشی؟، abi...
    local to=$1 test=$2 debug=""; shift 2
    if [ "$test" = true ]; then debug=--debug-mode; fi
    local w=work/apk; rm -rf $w; mkdir -p $w/gen/ir/moalla/voicetype $w/pack/lib
    printf 'package ir.moalla.voicetype;\nfinal class Flavor { static final boolean TEST = %s; static final String VERSION = "%s"; }\n' "$test" "$VERSION" > $w/gen/ir/moalla/voicetype/Flavor.java
    "$TOOLS/aapt2" compile --dir res -o $w/res.zip
    "$TOOLS/aapt2" link -o $w/base.apk -I "$JAR" --manifest AndroidManifest.xml --java $w/gen -A work/assets -0 tzf -0 onnx -0 ttf \
        --min-sdk-version 24 --target-sdk-version 34 --version-name "$VERSION" --version-code "$CODE" $debug $w/res.zip
    compile $w/classes $(find src $w/gen -name '*.java')
    "$TOOLS/d8" --release --min-api 24 --lib "$JAR" --output $w/pack $(find $w/classes -name '*.class')
    for a in "$@"; do mkdir -p "$w/pack/lib/$a"; cp "work/lib/$a/libvoice.so" "$w/pack/lib/$a/"; done
    local base; base=$(realpath $w/base.apk)
    (cd $w/pack && zip -q -0 -r "$base" classes.dex lib)
    "$TOOLS/zipalign" -f -P 16 4 $w/base.apk "$to"
    ls -l "$to"
}

sign() { # فقط برای آزمایش؛ کلید واقعی هیچ وقت این‌جا نیست
    if [ ! -f work/test.jks ]; then keytool -genkeypair -keystore work/test.jks -storepass testtest -alias t -keyalg RSA -validity 1000 -dname CN=test; fi
    "$TOOLS/apksigner" sign --ks work/test.jks --ks-pass pass:testtest "$1"
}

mkdir -p work/assets/fonts
cp ../src/fonts/*.ttf ../src/fonts/Vazirmatn-LICENSE.txt ../engine/TinyASR-LICENSE.txt work/assets/fonts/
engine
model fa.tzf a80a02ad9ebf8d07b44ab748f7117a76406dab060b4db24d919095e4aab18d8e
model silero_vad.onnx f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31
words
if [ "$1" = release ]; then
    native arm64-v8a
    native armeabi-v7a
    apk out/app-unsigned.apk false arm64-v8a armeabi-v7a
    cp "$TOOLS/lib/apksigner.jar" out/
else
    shift
    for abi in "$@"; do native "$abi"; apk "out/test-$abi.apk" true "$abi"; sign "out/test-$abi.apk"; done
    # برنامه‌ی جدا با چند جور کادر، تا نوشتن در برنامه‌ی دیگران آزمایش شود
    w=work/host; rm -rf $w; mkdir -p $w
    "$TOOLS/aapt2" link -o $w/base.apk -I "$JAR" --manifest test/host/AndroidManifest.xml --min-sdk-version 24 --target-sdk-version 34 --debug-mode
    compile $w/classes test/host/HostActivity.java
    "$TOOLS/d8" --min-api 24 --lib "$JAR" --output $w $(find $w/classes -name '*.class')
    (cd $w && zip -q base.apk classes.dex)
    "$TOOLS/zipalign" -f 4 $w/base.apk out/host.apk
    sign out/host.apk
fi
