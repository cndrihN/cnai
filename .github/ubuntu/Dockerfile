# Build a complete ARM64 Ubuntu desktop rootfs for offline inclusion in the CNAI APK.
# The APK contains this archive; Android never downloads the OS at first launch.
FROM ubuntu:26.04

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

COPY cn-pdf-export.py /usr/local/lib/cnai/cn-pdf-export.py
COPY cnai-tool-smoke-test /usr/local/bin/cnai-tool-smoke-test
COPY cnai-disk-tools-smoke-test /usr/local/bin/cnai-disk-tools-smoke-test
COPY cn-security-tools.py /usr/local/lib/cnai/cn-security-tools.py
COPY SECURITY_TOOLS.md /usr/share/doc/cnai/SECURITY_TOOLS.md
COPY metasploit-framework.asc /usr/share/keyrings/metasploit-framework.asc
RUN mkdir -p /usr/share/doc/cnai \
    && chmod 0755 /usr/local/lib/cnai/cn-pdf-export.py /usr/local/bin/cnai-tool-smoke-test /usr/local/bin/cnai-disk-tools-smoke-test /usr/local/lib/cnai/cn-security-tools.py \
    && ln -sfn /usr/local/lib/cnai/cn-pdf-export.py /usr/local/bin/cn-pdf-export \
    && ln -sfn /usr/local/lib/cnai/cn-security-tools.py /usr/local/bin/cn-security-tools

RUN test "$(dpkg --print-architecture)" = "arm64" \
    && . /etc/os-release && test "$VERSION_ID" = "26.04" \
    && apt-get update \
    && apt-get install -y --no-install-recommends \
       7zip adb apt-file apktool bash bash-completion binutils brotli build-essential bzip2 ca-certificates \
       cifs-utils clang cmake coreutils cpio curl dbus dbus-x11 diffutils dnsutils dos2unix \
       audacity fd-find ffmpeg file findutils flac fonts-dejavu-core gawk gimp ghostscript git git-lfs grep gzip htop \
       iperf3 iproute2 iputils-ping inkscape imagemagick jq krita lame less lftp libc6-amd64-cross libgcc-s1-amd64-cross \
       libreoffice-base libreoffice-calc libreoffice-draw libreoffice-impress libreoffice-java-common libreoffice-writer \
       locales lsof lynis lz4 mdbtools mediainfo moreutils mtr-tiny nano net-tools netcat-openbsd nfs-common nikto nmap \
       ninja-build novnc openjdk-21-jdk-headless openssh-client opus-tools patch pigz pkg-config \
       openvas-scanner gvm poppler-utils procps psmisc python3 python3-docx python3-fpdf python3-odf \
       python3-openpyxl python3-pandas python3-pefile python3-pip python3-venv \
       ruby ruby-dev libcurl4-openssl-dev libxml2-dev libxslt1-dev \
       python3-xlrd python3-xlwt qemu-user qpdf radare2 rename \
       nodejs npm ripgrep rsync sed smbclient socat sox sqlmap sqlite3 strace sudo tar tcpdump telnet \
       tigervnc-standalone-server tnftp traceroute tree unzip util-linux vim-tiny vorbis-tools websockify \
       wapiti wget whois xfce4 xfce4-terminal xfonts-base x11-xserver-utils xmlstarlet xxd xz-utils yara \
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
    && curl -fL --retry 3 --retry-delay 2 https://github.com/projectdiscovery/nuclei/releases/download/v3.11.1/nuclei_3.11.1_linux_arm64.zip -o /tmp/nuclei_3.11.1_linux_arm64.zip \
    && echo '8044e3d9768ba0a744b2872c1a87e813006f013da97ca9f50f7661a4203bec07  /tmp/nuclei_3.11.1_linux_arm64.zip' | sha256sum -c - \
    && unzip -q /tmp/nuclei_3.11.1_linux_arm64.zip -d /tmp/cnai-nuclei \
    && install -m 0755 /tmp/cnai-nuclei/nuclei /usr/local/bin/nuclei \
    && rm -rf /tmp/nuclei_3.11.1_linux_arm64.zip /tmp/cnai-nuclei \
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


# Storage recovery, filesystem, image conversion, USB/MTP and virtualization stack.
# Install after refreshing APT metadata; service auto-start stays disabled by policy-rc.d.
RUN <<'CNAI_DISK_TOOLS_SETUP'
set -eu
apt-get update
apt-get install -y --no-install-recommends \
  libguestfs-tools virt-v2v virt-manager libvirt-daemon-system virtinst virt-install ovmf \
  qemu-system-arm qemu-system-x86 qemu-efi-aarch64 \
  testdisk gddrescue f3 gparted parted gdisk dosfstools exfatprogs ntfs-3g \
  e2fsprogs btrfs-progs xfsprogs f2fs-tools hfsprogs udftools smartmontools \
  hdparm nvme-cli qemu-utils xorriso genisoimage libarchive-tools 7zip disktype \
  squashfs-tools mtools kpartx binwalk dmg2img mtp-tools libmtp-runtime libmtp-common mkbootimg \
  go-mtpfs gvfs-backends usbutils udisks2 usb-modeswitch lsscsi pv rsync adb \
  fastboot fuse3

# jmtpfs was dropped from Ubuntu Resolute's ARM64 archive. Install the final
# Noble ARM64 build (same SONAME dependencies, newer glibc/runtime in Resolute)
# and verify the immutable archive checksum before handing dependency resolution to APT.
JMTPFS_DEB=/tmp/jmtpfs_0.5-4build2_arm64.deb
curl -fL --retry 3 --retry-delay 2 \
  https://ports.ubuntu.com/ubuntu-ports/pool/universe/j/jmtpfs/jmtpfs_0.5-4build2_arm64.deb \
  -o "$JMTPFS_DEB"
echo 'cbf7936e8b4ab932886d3aff9a6e540ddfb51dd9273d51e177fec4b5dea2f949  '"$JMTPFS_DEB" | sha256sum -c -
apt-get install -y --no-install-recommends "$JMTPFS_DEB"
rm -f "$JMTPFS_DEB"

# Ubuntu's mkbootimg package supplies mkbootimg and unpack_bootimg.
# Keep the conventional unpackbootimg spelling available for existing scripts.
test -x /usr/bin/mkbootimg
test -x /usr/bin/unpack_bootimg
ln -sfn /usr/bin/unpack_bootimg /usr/local/bin/unpackbootimg

# Build AOSP mkbootfs from its upstream source. The minimal fs_config shim
# preserves on-disk modes and uses root ownership for this host-side ramdisk tool.
MKBOOTFS_DIR=/tmp/cnai-mkbootfs
mkdir -p "$MKBOOTFS_DIR/include/private" "$MKBOOTFS_DIR/include/android-base"
curl -fsSL --retry 3 --retry-delay 2 \
  'https://android.googlesource.com/platform/system/core/+/refs/heads/main/mkbootfs/mkbootfs.cpp?format=TEXT' \
  -o "$MKBOOTFS_DIR/mkbootfs.cpp.b64"
base64 -d "$MKBOOTFS_DIR/mkbootfs.cpp.b64" > "$MKBOOTFS_DIR/mkbootfs.cpp"
python3 - "$MKBOOTFS_DIR/mkbootfs.cpp" <<'PY'
import hashlib
import pathlib
import sys

source = pathlib.Path(sys.argv[1]).read_bytes()
git_blob = b"blob " + str(len(source)).encode("ascii") + b"\0" + source
actual = hashlib.sha1(git_blob).hexdigest()
expected = "a45c6a20a064a8fc5b0011d0c742a7c999ccbf52"
if actual != expected:
    raise SystemExit(f"AOSP mkbootfs source checksum mismatch: {actual}")
print("AOSP_MKBOOTFS_SOURCE_VERIFIED=" + actual)
PY
cat > "$MKBOOTFS_DIR/include/private/android_filesystem_config.h" <<'HEADER'
#pragma once
HEADER
cat > "$MKBOOTFS_DIR/include/private/fs_config.h" <<'HEADER'
#pragma once
#include <stdbool.h>
#include <stdint.h>
void fs_config(const char *path, bool dir, const char *target_out_path,
               unsigned *uid, unsigned *gid, unsigned *mode,
               uint64_t *capabilities);
HEADER
cat > "$MKBOOTFS_DIR/include/android-base/file.h" <<'HEADER'
#pragma once
#include <fstream>
#include <iterator>
#include <string>

namespace android {
namespace base {
inline bool ReadFileToString(const std::string& path, std::string* content) {
    std::ifstream input(path, std::ios::binary);
    if (!input) return false;
    content->assign(std::istreambuf_iterator<char>(input),
                    std::istreambuf_iterator<char>());
    return input.good() || input.eof();
}
}  // namespace base
}  // namespace android
HEADER
cat > "$MKBOOTFS_DIR/fs_config_stub.cpp" <<'CPP'
#include <stdint.h>

// Host-side fallback: preserve the source file mode/ownership supplied by stat,
// use root ownership (the rootfs builder runs as root), and do not add Linux caps.
void fs_config(const char *, bool, const char *, unsigned *, unsigned *,
               unsigned *, uint64_t *capabilities) {
    if (capabilities) *capabilities = 0;
}
CPP
g++ -std=gnu++17 -O2 -Wall -Wextra \
  -I"$MKBOOTFS_DIR/include" \
  "$MKBOOTFS_DIR/mkbootfs.cpp" "$MKBOOTFS_DIR/fs_config_stub.cpp" \
  -o /usr/local/bin/mkbootfs
chmod 0755 /usr/local/bin/mkbootfs
rm -rf "$MKBOOTFS_DIR"

chmod 0755 /usr/local/bin/cnai-disk-tools-smoke-test
cnai-disk-tools-smoke-test

apt-get clean
rm -rf /var/lib/apt/lists/* /var/cache/apt/archives/* /tmp/* /var/tmp/*
CNAI_DISK_TOOLS_SETUP


# ARM64 web-development toolchain. PHP comes from DEB.SURY.ORG's signed
# Ubuntu Resolute ARM64 repository; Yarn uses its official signed Debian repo.
# Apache/MySQL services remain stopped at image-build/runtime startup by policy-rc.d.
RUN <<'CNAI_WEB_DEV_SETUP'
set -eu
apt-get update
apt-get install -y --no-install-recommends gnupg

install -d -m 0755 /usr/share/keyrings /etc/apt/sources.list.d
curl -fsSL --retry 3 --retry-delay 2 https://packages.sury.org/php/apt.gpg \
  -o /usr/share/keyrings/deb.sury.org-php.gpg
PHP_REPO_FINGERPRINT="$(gpg --batch --show-keys --with-colons /usr/share/keyrings/deb.sury.org-php.gpg | awk -F: '$1 == "fpr" { print $10; exit }')"
test "$PHP_REPO_FINGERPRINT" = "15058500A0235D97F5D10063B188E2B695BD4743"
chmod 0644 /usr/share/keyrings/deb.sury.org-php.gpg
cat > /etc/apt/sources.list.d/php.sources <<'PHP_SOURCE'
Types: deb
URIs: https://packages.sury.org/php/
Suites: resolute
Components: main
Architectures: arm64
Signed-By: /usr/share/keyrings/deb.sury.org-php.gpg
PHP_SOURCE

curl -fsSL --retry 3 --retry-delay 2 https://dl.yarnpkg.com/debian/pubkey.gpg \
  -o /tmp/yarn-archive-keyring.asc
gpg --batch --dearmor --yes -o /usr/share/keyrings/yarn-archive-keyring.gpg /tmp/yarn-archive-keyring.asc
gpg --batch --show-keys --with-colons /usr/share/keyrings/yarn-archive-keyring.gpg \
  | awk -F: '$1 == "fpr" { print $10 }' \
  | grep -Fxq "4EF8150F4F2D7DE44F1DFF0BB42879CC6B38E118"
chmod 0644 /usr/share/keyrings/yarn-archive-keyring.gpg
cat > /etc/apt/sources.list.d/yarn.list <<'YARN_SOURCE'
deb [signed-by=/usr/share/keyrings/yarn-archive-keyring.gpg] https://dl.yarnpkg.com/debian/ stable main
YARN_SOURCE
rm -f /tmp/yarn-archive-keyring.asc

apt-get update
apt-cache policy php8.3-cli php8.4-cli
! apt-cache policy php8.3-cli php8.4-cli | grep -q 'Candidate: (none)'
apt-get purge -y cmdtest || true
apt-get install -y --no-install-recommends \
  apache2 composer mysql-client mysql-server yarn \
  php8.3-cli php8.3-common php8.3-fpm php8.3-curl php8.3-mbstring \
  php8.3-xml php8.3-zip php8.3-bcmath php8.3-mysql php8.3-gd \
  php8.3-intl php8.3-soap php8.3-opcache \
  php8.4-cli php8.4-common php8.4-fpm php8.4-curl php8.4-mbstring \
  php8.4-xml php8.4-zip php8.4-bcmath php8.4-mysql php8.4-gd \
  php8.4-intl php8.4-soap php8.4-opcache
update-alternatives --set php /usr/bin/php8.4
a2enmod proxy_fcgi setenvif rewrite
a2enconf php8.4-fpm
printf 'ServerName localhost\n' > /etc/apache2/conf-available/cnai-servername.conf
a2enconf cnai-servername

# JADX is Java-based and architecture-independent; it runs on the native ARM64 JDK.
JADX_VERSION=1.5.7
curl -fL --retry 3 --retry-delay 2 \
  "https://github.com/skylot/jadx/releases/download/v${JADX_VERSION}/jadx-${JADX_VERSION}.zip" \
  -o /tmp/jadx.zip
echo '1755e4242ade71a077438723689f404079592ec7764a3a0572f98fef94ebcbf3  /tmp/jadx.zip' | sha256sum -c -
mkdir -p "/opt/jadx-${JADX_VERSION}"
unzip -q /tmp/jadx.zip -d "/opt/jadx-${JADX_VERSION}"
test -x "/opt/jadx-${JADX_VERSION}/bin/jadx"
ln -sfn "/opt/jadx-${JADX_VERSION}/bin/jadx" /usr/local/bin/jadx
ln -sfn "/opt/jadx-${JADX_VERSION}/bin/jadx-gui" /usr/local/bin/jadx-gui
rm -f /tmp/jadx.zip

# Fail the image build if any advertised command or PHP runtime is unusable.
test "$(php8.3 -r 'echo PHP_MAJOR_VERSION . "." . PHP_MINOR_VERSION;')" = "8.3"
test "$(php8.4 -r 'echo PHP_MAJOR_VERSION . "." . PHP_MINOR_VERSION;')" = "8.4"
php8.3 -r 'foreach (["curl", "mbstring", "xml", "zip", "bcmath", "mysqli", "gd", "intl", "soap"] as $ext) { if (!extension_loaded($ext)) { fwrite(STDERR, "Missing PHP 8.3 extension: $ext\\n"); exit(1); } }'
php8.4 -r 'foreach (["curl", "mbstring", "xml", "zip", "bcmath", "mysqli", "gd", "intl", "soap"] as $ext) { if (!extension_loaded($ext)) { fwrite(STDERR, "Missing PHP 8.4 extension: $ext\\n"); exit(1); } }'
php -v
composer --version --no-ansi
node --version
npm --version
yarn --version
apache2ctl -t
php-fpm8.3 -t
php-fpm8.4 -t
mysqld --version
mysql --version
ffmpeg -version | head -n 1
cmake --version | head -n 1
jadx --version

# Smoke-test a real temporary MySQL server without enabling or persisting a service.
MYSQL_SMOKE_DIR="$(mktemp -d /tmp/cnai-mysql-smoke.XXXXXX)"
MYSQL_SMOKE_DATA_DIR="$MYSQL_SMOKE_DIR/data"
chown -R mysql:mysql "$MYSQL_SMOKE_DIR"
MYSQL_SMOKE_PID=""
cleanup_mysql_smoke() {
  if [ -s "$MYSQL_SMOKE_DIR/mysql.pid" ]; then
    MYSQL_SERVER_PID="$(cat "$MYSQL_SMOKE_DIR/mysql.pid")"
    kill "$MYSQL_SERVER_PID" 2>/dev/null || true
  fi
  if [ -n "$MYSQL_SMOKE_PID" ]; then wait "$MYSQL_SMOKE_PID" 2>/dev/null || true; fi
  rm -rf "$MYSQL_SMOKE_DIR"
}
trap cleanup_mysql_smoke EXIT
command -v runuser >/dev/null
# Run as the mysql OS account from the start. Passing --user=mysql to a root-started
# mysqld makes MySQL try to chown its new data directory after dropping privileges.
runuser -u mysql -- mysqld --no-defaults --datadir="$MYSQL_SMOKE_DATA_DIR" \
  --initialize-insecure --log-error="$MYSQL_SMOKE_DIR/initialize.log"
runuser -u mysql -- mysqld --no-defaults --datadir="$MYSQL_SMOKE_DATA_DIR" \
  --socket="$MYSQL_SMOKE_DIR/mysql.sock" --pid-file="$MYSQL_SMOKE_DIR/mysql.pid" \
  --skip-networking --log-error="$MYSQL_SMOKE_DIR/server.log" &
MYSQL_SMOKE_PID=$!
MYSQL_READY=0
for attempt in $(seq 1 30); do
  if mysqladmin --no-defaults --socket="$MYSQL_SMOKE_DIR/mysql.sock" -uroot ping >/dev/null 2>&1; then
    MYSQL_READY=1
    break
  fi
  if ! kill -0 "$MYSQL_SMOKE_PID" 2>/dev/null; then
    cat "$MYSQL_SMOKE_DIR/server.log" >&2 || true
    exit 1
  fi
  sleep 1
done
if [ "$MYSQL_READY" != "1" ]; then
  cat "$MYSQL_SMOKE_DIR/server.log" >&2 || true
  exit 1
fi
test "$(mysql --no-defaults --socket="$MYSQL_SMOKE_DIR/mysql.sock" -uroot -Nse 'SELECT 1')" = "1"
cleanup_mysql_smoke
trap - EXIT
apt-get clean
rm -rf /var/lib/apt/lists/* /var/cache/apt/archives/* /tmp/* /var/tmp/*
CNAI_WEB_DEV_SETUP

# Complete the supported ARM64 security CLI set. Vendor-only products are listed by
# cn-security-tools instead of being redistributed or represented by fake executables.
RUN <<'CNAI_SECURITY_TOOLS_SETUP'
set -eu
apt-get update
apt-get install -y --no-install-recommends \
  ffuf gobuster openscap-scanner \
  pkgconf libidn2-dev libpcre2-dev libssl-dev zlib1g-dev

# Official Rapid7 signing key and ARM64 Debian repository.
gpg --batch --dearmor --yes -o /usr/share/keyrings/metasploit-framework.gpg /usr/share/keyrings/metasploit-framework.asc
chmod 0644 /usr/share/keyrings/metasploit-framework.gpg
cat > /etc/apt/sources.list.d/metasploit-framework.list <<'METASPLOIT_SOURCE'
deb [arch=arm64 signed-by=/usr/share/keyrings/metasploit-framework.gpg] https://downloads.metasploit.com/data/releases/metasploit-framework/apt lucid main
METASPLOIT_SOURCE

# TuxCare documents this signed APT repository for Ubuntu ARM64.
curl -fsSL --retry 3 --retry-delay 2 https://repo.tuxcare.com/radar/tuxcare.gpg \
  -o /usr/share/keyrings/tuxcare.gpg
chmod 0644 /usr/share/keyrings/tuxcare.gpg
cat > /etc/apt/sources.list.d/tuxcare-radar.sources <<'TUXCARE_SOURCE'
Types: deb
URIs: https://repo.tuxcare.com/radar/ubuntu/26.04
Suites: stable
Components: main
Architectures: arm64
Signed-By: /usr/share/keyrings/tuxcare.gpg
TUXCARE_SOURCE

apt-get update
apt-get install -y --no-install-recommends metasploit-framework tuxcare-radar

# WPScan is distributed as a Ruby gem. Its database API token remains customer-managed.
gem install wpscan --version 4.2.1 --no-document

# OWASP ZAP official Linux package, executed on the already-installed ARM64 OpenJDK.
curl -fL --retry 3 --retry-delay 2 \
  https://github.com/zaproxy/zaproxy/releases/download/v2.17.1/ZAP_2.17.1_Linux.tar.gz \
  -o /tmp/ZAP_2.17.1_Linux.tar.gz
echo '422ef5424c291a6ed7154894e83df3f4e6fbad511465c0ceaf0fc47b0eb24a58  /tmp/ZAP_2.17.1_Linux.tar.gz' | sha256sum -c -
tar -xzf /tmp/ZAP_2.17.1_Linux.tar.gz -C /opt
test -x /opt/ZAP_2.17.1/zap.sh
ln -sfn /opt/ZAP_2.17.1/zap.sh /usr/local/bin/zap.sh
rm -f /tmp/ZAP_2.17.1_Linux.tar.gz

# Trivy ARM64 release.
curl -fL --retry 3 --retry-delay 2 \
  https://github.com/aquasecurity/trivy/releases/download/v0.77.0/trivy_0.77.0_Linux-ARM64.tar.gz \
  -o /tmp/trivy_0.77.0_Linux-ARM64.tar.gz
echo 'fd74c0251b136a68532f1cdbe38c3a52c2da1b4f11b0b81f643babfbc36ca595  /tmp/trivy_0.77.0_Linux-ARM64.tar.gz' | sha256sum -c -
tar -xzf /tmp/trivy_0.77.0_Linux-ARM64.tar.gz -C /tmp
install -m 0755 /tmp/trivy /usr/local/bin/trivy
rm -f /tmp/trivy_0.77.0_Linux-ARM64.tar.gz /tmp/trivy

# Grype ARM64 release.
curl -fL --retry 3 --retry-delay 2 \
  https://github.com/anchore/grype/releases/download/v0.124.0/grype_0.124.0_linux_arm64.tar.gz \
  -o /tmp/grype_0.124.0_linux_arm64.tar.gz
echo 'aa47fcf12b17facbb55c7d620ce2eb819e2bc4a2fd3f1b5a67c416532cb5f145  /tmp/grype_0.124.0_linux_arm64.tar.gz' | sha256sum -c -
tar -xzf /tmp/grype_0.124.0_linux_arm64.tar.gz -C /tmp
install -m 0755 /tmp/grype /usr/local/bin/grype
rm -f /tmp/grype_0.124.0_linux_arm64.tar.gz /tmp/grype

# Syft ARM64 release.
curl -fL --retry 3 --retry-delay 2 \
  https://github.com/anchore/syft/releases/download/v1.58.0/syft_1.58.0_linux_arm64.tar.gz \
  -o /tmp/syft_1.58.0_linux_arm64.tar.gz
echo '3d9c44f7ce58599d3bd81461dfec1db79d0df5590485376831b079896448b1e2  /tmp/syft_1.58.0_linux_arm64.tar.gz' | sha256sum -c -
tar -xzf /tmp/syft_1.58.0_linux_arm64.tar.gz -C /tmp
install -m 0755 /tmp/syft /usr/local/bin/syft
rm -f /tmp/syft_1.58.0_linux_arm64.tar.gz /tmp/syft

# OSV-Scanner ARM64 binary.
curl -fL --retry 3 --retry-delay 2 \
  https://github.com/google/osv-scanner/releases/download/v2.8.1/osv-scanner_linux_arm64 \
  -o /usr/local/bin/osv-scanner
echo '883a9bd165b837e92a745ec87d7a307d663420009f553d1a78415a399a7d63fc  /usr/local/bin/osv-scanner' | sha256sum -c -
chmod 0755 /usr/local/bin/osv-scanner

# Skipfish Modernized v3.1.0 is an optional community scanner. Prefer the maintainer's
# immutable uploaded release artifact and verify its published SHA-256. GitLab's tag
# archive endpoint returned HTTP 403 from hosted runners; do not let that optional
# upstream availability block the complete Ubuntu rootfs build.
SKIPFISH_ARCHIVE=/tmp/skipfish-modernized-3.1.0.tar.gz
if curl -fL --connect-timeout 15 --max-time 60 --retry 1 --retry-delay 2 \
  https://gitlab.com/-/project/85852111/uploads/ffd1e592cf0934d61ad400c4df7d4da9/skipfish-modernized-3.1.0.tar.gz \
  -o "$SKIPFISH_ARCHIVE"; then
  echo '806820fdadcc698861ef77e695ea03bc1ed7e4387c6346bb9c5af727fff90dd6  '"$SKIPFISH_ARCHIVE" | sha256sum -c -
  mkdir -p /tmp/skipfish-modernized-build
  tar -xzf "$SKIPFISH_ARCHIVE" -C /tmp/skipfish-modernized-build --strip-components=1
  cd /tmp/skipfish-modernized-build
  make
  make test
  test -x ./skipfish-modernized
  install -m 0755 ./skipfish-modernized /usr/local/bin/skipfish-modernized
  cd /
  rm -rf /tmp/skipfish-modernized-build "$SKIPFISH_ARCHIVE"
else
  echo "WARNING: Skipfish Modernized v3.1.0 source is unavailable from GitLab; omitting this optional scanner. cn-security-tools doctor will report it as optional_upstream_unavailable." >&2
  rm -f "$SKIPFISH_ARCHIVE"
fi

# Verify every required local CLI and run non-invasive localhost/document smoke tests.
cn-security-tools doctor
cnai-tool-smoke-test
apt-get clean
rm -rf /var/lib/apt/lists/* /var/cache/apt/archives/* /tmp/* /var/tmp/*
CNAI_SECURITY_TOOLS_SETUP

# Android SDK command-line tools, build-tools and platform for offline APK builds.
# Google publishes Linux build-tools native binaries for x86-64 only; qemu-user
# runs aapt/aapt2/aidl/zipalign on ARM64 via the wrappers installed below.
RUN <<'CNAI_SDK_SETUP'
set -eu
# Pin command-line tools 22.0: command-line tools 23+ make sdkmanager --licenses
# a deprecated no-op, but CNAI needs the accepted licence files for headless Gradle builds.
mkdir -p /opt/android-sdk/cmdline-tools /opt/android-sdk/build-tools \
  /opt/android-sdk/platforms /root/.gradle /tmp/cnai-sdk

curl -fL --retry 3 --retry-delay 2 \
  https://dl.google.com/android/repository/commandlinetools-linux-15859902_latest.zip \
  -o /tmp/cnai-sdk/cmdline-tools.zip
echo '4e4c464f145a7512b57d088ac6c278c03c9eea610886b35a5e0804e74eedf583  /tmp/cnai-sdk/cmdline-tools.zip' | sha256sum -c -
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
# Accept every licence required by the SDK packages already embedded in this image.
# This is the headless equivalent of accepting licences in Android Studio.
yes | /opt/android-sdk/cmdline-tools/latest/bin/sdkmanager \
  --sdk_root=/opt/android-sdk --licenses
test -s /opt/android-sdk/licenses/android-sdk-license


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
CNAI_SDK_SETUP

WORKDIR /workspace
CMD ["/bin/bash"]
