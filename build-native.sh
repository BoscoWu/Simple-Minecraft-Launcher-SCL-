#!/usr/bin/env bash
# ============================================================
#  Simple MC Launcher - 原生安装包构建
#
#  产物（各平台一个文件，双击安装，用户看不到 app/runtime）：
#    macOS  -> SimpleMCLauncher-<ver>.dmg
#    Linux  -> simplemclauncher_<ver>_amd64.deb
#
#  安装后的位置：
#    macOS  -> /Applications/SimpleMCLauncher.app
#    Linux  -> /opt/simplemclauncher/{bin,lib}  + /usr/bin 启动器
#
#  数据目录（pyLauncher）：放在用户主目录下的
#    macOS  -> ~/Library/Application Support/SimpleMCLauncher/pyLauncher
#    Linux  -> ~/.local/share/SimpleMCLauncher/pyLauncher
#  因为安装到 /opt 和 /Applications 后程序目录不可写。
# ============================================================
set -euo pipefail

APP_NAME="SimpleMCLauncher"
DISPLAY_NAME="Simple MC Launcher"
MAIN_CLASS="com.simplemc.launcher.LauncherApp"
MAIN_JAR="SimpleMCLauncher.jar"

cd "$(dirname "$0")"

APP_VERSION="$(sed -n 's|.*<version>\([0-9][^<]*\)</version>.*|\1|p' pom.xml | head -1)"
[ -n "$APP_VERSION" ] || { echo "ERROR: 无法读取版本号"; exit 1; }
echo "==> Version: $APP_VERSION"

WORK="target/native"
OUT="target/dist"
INPUT="$WORK/input"

rm -rf "$WORK"
mkdir -p "$INPUT" "$OUT"

# 先把 minecraft-launcher-lib 等 Python 依赖打包进 resources，
# 用户就不用联网 pip install（首次下载慢的主要原因）
export PYTHONIOENCODING=utf-8

echo "==> 准备内置 Python 依赖"
if command -v python3 >/dev/null 2>&1; then
    python3 packaging/vendor-py.py || echo "    跳过（可选步骤）"
elif command -v python >/dev/null 2>&1; then
    python packaging/vendor-py.py || echo "    跳过（可选步骤）"
else
    echo "    未找到 python，跳过内置依赖"
fi

if [ -f "src/main/resources/py/vendor.zip" ]; then
    echo "    内置 Python 依赖: OK ($(du -k src/main/resources/py/vendor.zip | cut -f1) KB)"
else
    echo "    WARN: 未生成 vendor.zip，用户端仍需联网安装依赖"
fi

echo "==> Maven package"
./mvnw -q -B -DskipTests package

[ -f "target/$MAIN_JAR" ] || { echo "ERROR: 缺少 target/$MAIN_JAR"; exit 1; }

# 只拷贝需要的 jar（避免把历史构建产物也塞进 classpath）
cp "target/$MAIN_JAR" "$INPUT/"
for jar in target/dependency/*.jar; do
    [ -f "$jar" ] || continue
    case "$(basename "$jar")" in
        *-mac.jar|*-mac-aarch64.jar|*-linux.jar|*-linux-aarch64.jar)
            cp "$jar" "$INPUT/"
            ;;
    esac
done
echo "    jar: $(ls -1 "$INPUT" | wc -l) 个"

# 运行时模块：缺 java.net.http 会没有网络，缺 EC 支持会 TLS 失败。
# JDK 17 与 21 的模块集合不同（如 jdk.crypto.ec 在较新版本已并入
# java.base），下面按当前 JDK 实际支持的模块过滤，避免 jlink 报错。
WANTED="java.base,java.desktop,java.net.http,java.logging,java.management"
WANTED="$WANTED,java.naming,java.prefs,java.xml,jdk.crypto.ec"
WANTED="$WANTED,jdk.crypto.cryptoki,jdk.charsets,jdk.jfr,jdk.unsupported"
AVAILABLE="$(java --list-modules | sed 's/@.*//' | tr -d '\r')"
MODULES=""
IFS=',' read -ra _arr <<< "$WANTED"
for m in "${_arr[@]}"; do
    if echo "$AVAILABLE" | grep -qx "$m"; then
        MODULES="${MODULES:+$MODULES,}$m"
    else
        echo "    跳过不存在的模块: $m"
    fi
done
ADD_MODULES="$MODULES,javafx.controls,javafx.graphics,javafx.base"

OS="$(uname -s)"
echo "==> OS: $OS"

COMMON_ARGS=(
    --name "$APP_NAME"
    --app-version "$APP_VERSION"
    --input "$INPUT"
    --main-jar "$MAIN_JAR"
    --main-class "$MAIN_CLASS"
    --module-path "$INPUT"
    --add-modules "$ADD_MODULES"
    --java-options "-Dfile.encoding=UTF-8"
    --java-options "-Xmx384m"
    --java-options "-Xms64m"
    --java-options "-XX:+UseSerialGC"
    --java-options "-XX:TieredStopAtLevel=1"
    --java-options "-XX:MinHeapFreeRatio=10"
    --java-options "-XX:MaxHeapFreeRatio=40"
    --vendor "BoscoWu"
    --description "极简 MC 启动器 / Simple MC Launcher"
)

case "$OS" in
    MINGW*|MSYS*|CYGWIN*)
        echo "ERROR: Windows 请用 packaging/build-exe.ps1 打单文件 exe"
        exit 1
        ;;

    Darwin)
        echo "==> jpackage app-image"
        # 先出 .app 再自己压 dmg：这样能在打包前改 Info.plist 的最低系统版本。
        # JDK 17.0.10 之后的 macOS 构建都按 macOS 11 编译，
        # 10.15 会直接报「不兼容」；CI 里 mac 任务固定用 17.0.9（minos 10.12）。
        APP_OUT="$WORK/app"
        rm -rf "$APP_OUT"
        mkdir -p "$APP_OUT"
        jpackage --type app-image "${COMMON_ARGS[@]}" \
            --dest "$APP_OUT" \
            --icon src/main/resources/icon.icns \
            --mac-package-name "$DISPLAY_NAME" \
            --mac-package-identifier "com.boscowu.simplemclauncher"

        APP="$APP_OUT/$APP_NAME.app"
        [ -d "$APP" ] || { echo "ERROR: 未生成 app"; exit 1; }

        PLIST="$APP/Contents/Info.plist"
        if [ -f "$PLIST" ]; then
            /usr/libexec/PlistBuddy -c "Delete :LSMinimumSystemVersion" "$PLIST" 2>/dev/null || true
            /usr/libexec/PlistBuddy -c "Add :LSMinimumSystemVersion string 10.12" "$PLIST" \
                || echo "    警告：写入 LSMinimumSystemVersion 失败"
            echo "    LSMinimumSystemVersion = $(/usr/libexec/PlistBuddy -c \
                'Print :LSMinimumSystemVersion' "$PLIST" 2>/dev/null)"
        fi

        # 改过 Info.plist 之后必须重新签名！
        # jpackage 会给 .app 打一个 ad-hoc 签名，plist 一变签名就失效，
        # Gatekeeper 会直接报「已损坏，无法打开。您应该推出磁盘映像」。
        echo "==> 重新签名（ad-hoc）"
        if command -v codesign >/dev/null 2>&1; then
            codesign --force --deep --sign - "$APP/Contents/runtime" 2>/dev/null \
                || echo "    警告：运行时签名失败"
            codesign --force --deep --sign - "$APP" 2>/dev/null \
                || echo "    警告：app 签名失败"
            if codesign --verify --deep --strict "$APP" 2>/dev/null; then
                echo "    签名校验通过"
            else
                echo "    警告：签名校验未通过（用户首次打开可能需要右键→打开）"
            fi
        else
            echo "    警告：没有 codesign，跳过"
        fi

        # 校验包内 JVM 的最低系统版本：JDK 17.0.10 之后都是 11.0，
        # 那样在 10.15 上会直接报「不兼容」。这里打印出来，便于确认。
        echo "==> 校验运行时 minos（需要 <= 10.15）"
        JVM_DYLIB="$(find "$APP" -name libjvm.dylib | head -1)"
        if [ -n "$JVM_DYLIB" ]; then
            if command -v python3 >/dev/null 2>&1 && [ -f packaging/check-macho.py ]; then
                python3 packaging/check-macho.py "$JVM_DYLIB" | tee "$WORK/minos.txt"
                if grep -q "10.15 跑不了" "$WORK/minos.txt"; then
                    echo "ERROR: 运行时要求 macOS 11+，10.15 打不开。"
                    echo "       请确认 CI 的 macOS JDK 固定在 17.0.9。"
                    exit 1
                fi
            else
                otool -l "$JVM_DYLIB" | grep -E "minos|LC_VERSION_MIN_MACOSX" -A1 | head -6 || true
            fi
        else
            echo "    警告：没找到 libjvm.dylib"
        fi

        echo "==> 制作 dmg 内容（app + Applications 快捷方式）"
        # 必须放一个指向 /Applications 的符号链接，用户才能「把 app 拖进
        # 应用程序文件夹」。之前直接 -srcfolder 只有 app 本身，
        # 打开 dmg 就是一个孤零零的 app，没地方拖。
        # 注意：直接在原目录里加链接，不要 cp -R 复制整个 app ——
        # 那个 app 里带完整运行时，复制一份会让 CI 磁盘爆掉
        # （实测报 "hdiutil: create failed - No space left on device"）。
        rm -f "$APP_OUT/Applications"
        ln -s /Applications "$APP_OUT/Applications"
        echo "    内容：$(ls -1 "$APP_OUT" | tr '\n' ' ')"

        echo "==> hdiutil 压 dmg"
        TARGET="$OUT/$APP_NAME-$APP_VERSION-macos.dmg"
        rm -f "$TARGET"
        hdiutil create -volname "$DISPLAY_NAME" -srcfolder "$APP_OUT" \
            -ov -format UDZO "$TARGET" >/dev/null

        [ -f "$TARGET" ] || { echo "ERROR: 未生成 dmg"; exit 1; }
        echo ""
        echo "==> 产物：$TARGET"
        ;;

    Linux)
        echo "==> jpackage deb"
        jpackage --type deb "${COMMON_ARGS[@]}" \
            --dest "$OUT" \
            --icon src/main/resources/icon.png \
            --linux-shortcut \
            --linux-menu-group "Game" \
            --linux-app-category "Game" \
            --linux-deb-maintainer "BoscoWu <noreply@github.com>"

        DEB=$(ls "$OUT"/*.deb 2>/dev/null | head -1)
        [ -n "$DEB" ] || { echo "ERROR: 未生成 deb"; exit 1; }
        TARGET="$OUT/$APP_NAME-$APP_VERSION-linux.deb"
        [ "$DEB" = "$TARGET" ] || mv "$DEB" "$TARGET"
        echo ""
        echo "==> 产物：$TARGET"
        ;;

    *)
        echo "ERROR: unsupported OS $OS"; exit 1
        ;;
esac

echo ""
echo "==> 检查产物"
case "$OS" in
    MINGW*|MSYS*|CYGWIN*)
        echo "ERROR: Windows 请用 packaging/build-exe.ps1"
        exit 1
        ;;
    Darwin)
        # 验证 dmg 里确实有 .app
        if hdiutil attach "$TARGET" -nobrowse -readonly -mountpoint "$WORK/mnt" >/dev/null 2>&1; then
            APP_BUNDLE=$(find "$WORK/mnt" -maxdepth 1 -name "*.app" | head -1)
            if [ -n "$APP_BUNDLE" ]; then
                echo "  OK   包含 $(basename "$APP_BUNDLE")"
                [ -d "$APP_BUNDLE/Contents/app" ] && echo "  OK   .app 内含 app/" || echo "  MISS .app 内 app/"
                [ -d "$APP_BUNDLE/Contents/runtime" ] && echo "  OK   .app 内含 runtime/" || echo "  MISS .app 内 runtime/"
            else
                echo "  MISS dmg 里没有 .app"
            fi
            hdiutil detach "$WORK/mnt" >/dev/null 2>&1 || true
        fi
        ;;
    Linux)
        if ar t "$TARGET" | grep -q data.tar; then
            echo "  OK   deb 结构正常"
        fi
        dpkg-deb -f "$TARGET" Package Version Architecture 2>/dev/null | while read -r k v; do
            echo "       $k: $v"
        done
        ;;
esac

ls -lh "$OUT" | grep -v "^total"
