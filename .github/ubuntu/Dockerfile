# Build a complete ARM64 Ubuntu desktop rootfs for offline inclusion in the CNAI APK.
# The APK contains this archive; Android never downloads the OS at first launch.
FROM --platform=linux/arm64 ubuntu:26.04

ENV DEBIAN_FRONTEND=noninteractive
ENV LANG=C.UTF-8
ENV LC_ALL=C.UTF-8
ENV ANDROID_HOME=/opt/android-sdk
ENV JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64
ENV KOTLIN_HOME=/opt/kotlin-compiler-2.4.21/kotlinc
ENV ANDROID_SDK_ROOT=/opt/android-sdk
ENV ANDROID_BUILD_TOOLS=37.0.0
ENV ANDROID_PLATFORM=android-37.2
ENV REPO_OS_OVERRIDE=linux
ENV PATH=/usr/local/bin:/opt/kotlin-compiler-2.4.21/kotlinc/bin:/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/build-tools/37.0.0:/usr/local/sbin:/usr/sbin:/usr/bin:/sbin:/bin

RUN test "$(dpkg --print-architecture)" = "arm64" \
    && . /etc/os-release && test "$VERSION_ID" = "26.04" \
    && apt-get update \
    && apt-get install -y --no-install-recommends \
       7zip adb apktool bash bash-completion binutils brotli build-essential bzip2 ca-certificates \
       cifs-utils clang cmake coreutils cpio curl dbus dbus-x11 diffutils dnsutils dos2unix \
       fd-find ffmpeg file findutils flac fonts-dejavu-core gawk ghostscript git git-lfs grep gzip htop \
       iperf3 iproute2 iputils-ping jq lame less lftp libc6-amd64-cross libgcc-s1-amd64-cross \
       libreoffice-base libreoffice-calc libreoffice-impress libreoffice-java-common libreoffice-writer \
       locales lsof lz4 mdbtools mediainfo moreutils mtr-tiny nano net-tools netcat-openbsd nfs-common nmap \
       ninja-build novnc openjdk-21-jdk-headless openssh-client opus-tools patch pigz pkg-config \
       poppler-utils procps psmisc python3 python3-docx python3-odf python3-openpyxl python3-pandas \
       python3-pip python3-pptx python3-venv python3-xlrd python3-xlwt qemu-user qpdf rename \
       nodejs npm ripgrep rsync sed smbclient socat sox sqlite3 strace sudo tar tcpdump telnet \
       tigervnc-standalone-server tnftp traceroute tree unzip util-linux vim-tiny vorbis-tools websockify \
       wget whois xfce4 xfce4-terminal xfonts-base x11-xserver-utils xmlstarlet xxd xz-utils \
       yq zip zstd \
    && mkdir -p /etc/apt/apt.conf.d /etc/apt/keyrings /usr/local/bin /root/.vnc /workspace /opt \
    && curl -fsSL --retry 3 --retry-delay 2 https://cli.github.com/packages/githubcli-archive-keyring.gpg \
       -o /etc/apt/keyrings/githubcli-archive-keyring.gpg \
    && chmod 0644 /etc/apt/keyrings/githubcli-archive-keyring.gpg \
    && printf 'deb [arch=%s signed-by=/etc/apt/keyrings/githubcli-archive-keyring.gpg] https://cli.github.com/packages stable main\n' "$(dpkg --print-architecture)" \
       > /etc/apt/sources.list.d/github-cli.list \
    && apt-get update \
    && apt-get install -y --no-install-recommends gh \
    && printf 'APT::Sandbox::User "root";\nAcquire::Retries "2";\nAcquire::http::Pipeline-Depth "0";\n' \
       > /etc/apt/apt.conf.d/99cnai-rootless \
    && printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d \
    && chmod 0755 /usr/sbin/policy-rc.d \
    && printf '#!/bin/sh\nset -eu\nexport LC_ALL=C.UTF-8 DEBIAN_FRONTEND=noninteractive\ncase "${1:-}" in install) shift; apt-get update; apt-get install -y --no-install-recommends "$@";; update) apt-get update;; *) echo "usage: cn-apt install PACKAGE... | update" >&2; exit 64;; esac\n' \
       > /usr/local/bin/cn-apt \
    && chmod 0755 /usr/local/bin/cn-apt \
    && curl -fL --retry 3 --retry-delay 2 https://services.gradle.org/distributions/gradle-9.9.4-bin.zip -o /tmp/gradle-9.9.4-bin.zip \
    && echo 'b2e9488498a2495d12f499d55c9a16fc48b1961ef051d384e13276e333de9f9b  /tmp/gradle-9.9.4-bin.zip' | sha256sum -c - \
    && unzip -q /tmp/gradle-9.9.4-bin.zip -d /opt \
    && ln -sfn /opt/gradle-9.9.4/bin/gradle /usr/local/bin/gradle \
    && rm -f /tmp/gradle-9.9.4-bin.zip \
    && curl -fL --retry 3 --retry-delay 2 https://github.com/JetBrains/kotlin/releases/download/v2.4.21/kotlin-compiler-2.4.21.zip -o /tmp/kotlin-compiler-2.4.21.zip \
    && echo '7cc140e76daf416a0424a5557f99afd7ca89ebd463ea1101261e3e01c33e75cd  /tmp/kotlin-compiler-2.4.21.zip' | sha256sum -c - \
    && mkdir -p /opt/kotlin-compiler-2.4.21 \
    && unzip -q /tmp/kotlin-compiler-2.4.21.zip -d /opt/kotlin-compiler-2.4.21 \
    && test -x /opt/kotlin-compiler-2.4.21/kotlinc/bin/kotlinc \
    && ln -sfn /opt/kotlin-compiler-2.4.21/kotlinc/bin/kotlinc /usr/local/bin/kotlinc \
    && ln -sfn /opt/kotlin-compiler-2.4.21/kotlinc/bin/kotlin /usr/local/bin/kotlin \
    && ln -sfn /opt/kotlin-compiler-2.4.21/kotlinc/bin/kapt /usr/local/bin/kapt \
    && ln -sfn /opt/kotlin-compiler-2.4.21/kotlinc/bin/kotlinc-js /usr/local/bin/kotlinc-js \
    && ln -sfn /opt/kotlin-compiler-2.4.21/kotlinc/bin/kotlin-dce-js /usr/local/bin/kotlin-dce-js \
    && ln -sfn /opt/kotlin-compiler-2.4.21/kotlinc/bin/kotlinp /usr/local/bin/kotlinp \
    && rm -f /tmp/kotlin-compiler-2.4.21.zip \
    && printf '#!/bin/sh\nunset SESSION_MANAGER\nunset DBUS_SESSION_BUS_ADDRESS\nexec dbus-launch --exit-with-session startxfce4 >>/root/.vnc/xfce.log 2>&1\n' \
       > /root/.vnc/xstartup \
    && chmod 0755 /root/.vnc/xstartup \
    && mkdir -p /proc /sys /dev/shm /tmp /storage/emulated/0 \
    && chmod 1777 /tmp /dev/shm \
    && apt-get clean \
    && rm -rf /var/lib/apt/lists/* /var/cache/apt/archives/* /tmp/* /var/tmp/* \
    && rm -f /etc/machine-id /var/lib/dbus/machine-id \
    && touch /etc/machine-id \
    && ln -sf /etc/machine-id /var/lib/dbus/machine-id

# Android SDK command-line tools, build-tools and platform for offline APK builds.
# Google publishes Linux build-tools native binaries for x86-64 only; qemu-user
# runs aapt/aapt2/aidl/zipalign on ARM64 via the wrappers installed below.
RUN <<'CNAI_SDK_SETUP'
set -eu
mkdir -p /opt/android-sdk/cmdline-tools /opt/android-sdk/build-tools \
  /opt/android-sdk/platforms /root/.gradle /tmp/cnai-sdk

curl -fL --retry 3 --retry-delay 2 \
  https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip \
  -o /tmp/cnai-sdk/cmdline-tools.zip
echo 'c71a5ad028f8cd0ed744b0876beb0007f93d082a7ba3e215685bb2b6420da9d3  /tmp/cnai-sdk/cmdline-tools.zip' | sha256sum -c -
unzip -q /tmp/cnai-sdk/cmdline-tools.zip -d /tmp/cnai-sdk/cmdline-tools
mv /tmp/cnai-sdk/cmdline-tools/cmdline-tools /opt/android-sdk/cmdline-tools/latest

curl -fL --retry 3 --retry-delay 2 \
  https://dl.google.com/android/repository/build-tools_r37_linux.zip \
  -o /tmp/cnai-sdk/build-tools.zip
echo '01af179347cbcd9c208b7f8171f7b21f6dd1d2f85bcd15e88caa51d5d7b86060  /tmp/cnai-sdk/build-tools.zip' | sha256sum -c -
unzip -q /tmp/cnai-sdk/build-tools.zip -d /tmp/cnai-sdk/build-tools
mv /tmp/cnai-sdk/build-tools/android-37.0 /opt/android-sdk/build-tools/37.0.0
rm -rf /opt/android-sdk/build-tools/37.0.0/renderscript \
  /opt/android-sdk/build-tools/37.0.0/lld-bin \
  /opt/android-sdk/build-tools/37.0.0/llvm-rs-cc \
  /opt/android-sdk/build-tools/37.0.0/bcc_compat \
  /opt/android-sdk/build-tools/37.0.0/lib64/libLLVM_android.so \
  /opt/android-sdk/build-tools/37.0.0/lib64/libclang_android.so \
  /opt/android-sdk/build-tools/37.0.0/lib64/libbcc.so \
  /opt/android-sdk/build-tools/37.0.0/lib64/libbcinfo.so

curl -fL --retry 3 --retry-delay 2 \
  https://dl.google.com/android/repository/platform-37.2_r02.zip \
  -o /tmp/cnai-sdk/platform.zip
echo '17af98ec1427a1fed9ea278184aba71e53b87eca103655602f9fc64ef11ea4d3  /tmp/cnai-sdk/platform.zip' | sha256sum -c -
unzip -q /tmp/cnai-sdk/platform.zip -d /tmp/cnai-sdk/platform
mv /tmp/cnai-sdk/platform/android-37.2 /opt/android-sdk/platforms/android-37.2
rm -rf /opt/android-sdk/platforms/android-37.2/data/res \
  /opt/android-sdk/platforms/android-37.2/android-stubs-src.jar

printf 'android.aapt2FromMavenOverride=/usr/local/bin/aapt2\n' > /root/.gradle/gradle.properties
rm -rf /tmp/cnai-sdk

cat > /usr/local/bin/cnai-android-sdk-tool <<'WRAPPER'
#!/bin/sh
set -eu
tool="$(basename "$0")"
exec /usr/bin/qemu-x86_64 -L /usr/x86_64-linux-gnu \
  "/opt/android-sdk/build-tools/${ANDROID_BUILD_TOOLS:-37.0.0}/$tool" "$@"
WRAPPER
chmod 0755 /usr/local/bin/cnai-android-sdk-tool
for tool in aapt aapt2 aidl zipalign dexdump split-select; do
  ln -sfn /usr/local/bin/cnai-android-sdk-tool "/usr/local/bin/$tool"
done
ln -sfn /opt/android-sdk/build-tools/37.0.0/apksigner /usr/local/bin/apksigner
ln -sfn /opt/android-sdk/build-tools/37.0.0/d8 /usr/local/bin/d8
printf '#!/bin/sh\nexec /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager "$@"\n' > /usr/local/bin/sdkmanager
chmod 0755 /usr/local/bin/sdkmanager

cat > /usr/local/bin/cn-android-build <<'NOTICE'
CNAI's embedded Ubuntu includes the Android SDK command-line build chain:
  ANDROID_HOME=/opt/android-sdk
  sdkmanager, aapt, aapt2, aidl, zipalign, apksigner, d8, android.jar (API 37.2)

Google's Linux build-tools binaries are x86-64 only, so native tools are run
through qemu-user on ARM64. Java tools (sdkmanager, apksigner, d8,
Gradle, Kotlin) run natively on ARM64.

Build an APK from a Gradle project:
  cd /workspace/<project> && ./gradlew assembleDebug
  apksigner verify --verbose app/build/outputs/apk/debug/app-debug.apk

Install additional SDK components (for example an NDK or another platform):
  sdkmanager "ndk;27.2.12479018"

Source checkout helper: run cnai-checkout for the CNAI repository.
NOTICE
chmod 0755 /usr/local/bin/cn-android-build
ln -sfn /usr/local/bin/cn-android-build /usr/local/bin/eta-android-build
ln -sfn /usr/local/bin/cn-apt /usr/local/bin/cn-apt
CNAI_SDK_SETUP

WORKDIR /workspace
CMD ["/bin/bash"]
