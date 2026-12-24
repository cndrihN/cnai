# Build a complete ARM64 Ubuntu desktop rootfs for offline inclusion in the CNAI APK.
# The APK contains this archive; Android never downloads the OS at first launch.
FROM --platform=linux/arm64 ubuntu:26.04

ENV DEBIAN_FRONTEND=noninteractive
ENV LANG=C.UTF-8
ENV LC_ALL=C.UTF-8

RUN test "$(dpkg --print-architecture)" = "arm64" \
    && . /etc/os-release && test "$VERSION_ID" = "26.04" \
    && apt-get update \
    && apt-get install -y --no-install-recommends \
       adb apktool bash build-essential ca-certificates clang cmake coreutils curl \
       dbus dbus-x11 diffutils fd-find file findutils fonts-dejavu-core gawk git grep \
       gzip jq less locales net-tools ninja-build novnc openjdk-21-jdk-headless \
       openssh-client patch pkg-config procps python3 python3-pip python3-venv \
       nodejs npm ripgrep rsync sed sqlite3 sudo tar tigervnc-standalone-server \
       unzip util-linux websockify wget xfce4 xfce4-terminal xfonts-base \
       x11-xserver-utils xz-utils zip zstd \
    && mkdir -p /etc/apt/apt.conf.d /usr/local/bin /root/.vnc /workspace /opt \
    && printf 'APT::Sandbox::User "root";\nAcquire::Retries "2";\nAcquire::http::Pipeline-Depth "0";\n' \
       > /etc/apt/apt.conf.d/99cnai-rootless \
    && printf '#!/bin/sh\nexit 101\n' > /usr/sbin/policy-rc.d \
    && chmod 0755 /usr/sbin/policy-rc.d \
    && printf '#!/bin/sh\nset -eu\nexport LC_ALL=C.UTF-8 DEBIAN_FRONTEND=noninteractive\ncase "${1:-}" in install) shift; apt-get update; apt-get install -y --no-install-recommends "$@";; update) apt-get update;; *) echo "usage: eta-apt install PACKAGE... | update" >&2; exit 64;; esac\n' \
       > /usr/local/bin/eta-apt \
    && chmod 0755 /usr/local/bin/eta-apt \
    && curl -fL --retry 3 --retry-delay 2 https://services.gradle.org/distributions/gradle-9.9.3-bin.zip -o /tmp/gradle-9.9.3-bin.zip \
    && echo '4f2135b741f272acc88c168a52202a0a63fceee0cd61ee753da79694cd2b1e4b  /tmp/gradle-9.9.3-bin.zip' | sha256sum -c - \
    && unzip -q /tmp/gradle-9.9.3-bin.zip -d /opt \
    && ln -sfn /opt/gradle-9.9.3/bin/gradle /usr/local/bin/gradle \
    && rm -f /tmp/gradle-9.9.3-bin.zip \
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

WORKDIR /workspace
CMD ["/bin/bash"]
