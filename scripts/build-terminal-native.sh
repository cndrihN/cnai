#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

cn_repo=$(cd "$(dirname "$0")/.." && pwd)
cn_ndk=${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}
if [[ -z "$cn_ndk" ]]; then
    printf '%s\n' '请设置 ANDROID_NDK_HOME，指向 gradle/libs.versions.toml 指定的 Android NDK。' >&2
    exit 64
fi
python3 - "$cn_ndk/source.properties" "$cn_repo/gradle/libs.versions.toml" <<'PY'
import pathlib, re, sys
properties = pathlib.Path(sys.argv[1])
catalog = pathlib.Path(sys.argv[2]).read_text()
version = re.search(r'^ndk\s*=\s*"([^"]+)"\s*$', catalog, re.MULTILINE)
if version is None:
    raise SystemExit('版本目录缺少 ndk 条目')
expected = version.group(1)
if not properties.is_file():
    raise SystemExit('无法读取 NDK source.properties：' + str(properties))
values = dict(line.split('=', 1) for line in properties.read_text().splitlines() if '=' in line)
revision = next((value.strip() for key, value in values.items() if key.strip() == 'Pkg.Revision'), '')
if revision != expected:
    raise SystemExit('此构建固定使用 NDK ' + expected + '，实际版本：' + (revision or '未知'))
PY
case $(uname -s) in
    Darwin) cn_host=darwin-x86_64 ;;
    Linux) cn_host=linux-x86_64 ;;
    *) printf '%s\n' '仅支持 macOS 或 Linux 构建主机。' >&2; exit 64 ;;
esac
cn_toolchain="$cn_ndk/toolchains/llvm/prebuilt/$cn_host/bin"
cn_sources=${CN_NATIVE_SOURCES:-$cn_repo/.analysis/cn-native-sources}
cn_build=${CN_NATIVE_BUILD:-$cn_repo/.analysis/cn-native-build}
cn_output="$cn_repo/app/src/main/jniLibs"
cn_api=34
trap 'printf "本地构建失败，请检查 %s 下的 configure.log / build.log。\n" "$cn_build" >&2' ERR
mkdir -p "$cn_sources" "$cn_build/tools" "$cn_output"
ln -sf "$cn_toolchain/llvm-readelf" "$cn_build/tools/readelf"
export PATH="$cn_build/tools:$PATH"
export PYTHONHASHSEED=1
export PYTHON=python3
export LC_ALL=C

fetch_source() {
    local name=$1 url=$2 digest=$3 directory=$4
    local archive="$cn_sources/$name.tar.gz"
    if [[ -f "$cn_sources/$name.tgz" ]]; then
        archive="$cn_sources/$name.tgz"
    fi
    if [[ ! -f "$archive" ]]; then
        if [[ -f "$cn_repo/app/src/main/assets/native-sources/$name.tgz" ]]; then
            cp "$cn_repo/app/src/main/assets/native-sources/$name.tgz" "$archive"
        else
            curl --fail --location --retry 3 "$url" -o "$archive.partial"
            mv "$archive.partial" "$archive"
        fi
    fi
    python3 - "$archive" "$digest" <<'PY'
import hashlib, pathlib, sys
actual = hashlib.sha256(pathlib.Path(sys.argv[1]).read_bytes()).hexdigest()
if actual != sys.argv[2]:
    raise SystemExit('源码 SHA-256 不匹配：' + sys.argv[1])
PY
    if [[ ! -d "$cn_sources/$directory" ]]; then
        tar -xzf "$archive" -C "$cn_sources"
    fi
}

fetch_source proot https://github.com/termux/proot/archive/refs/tags/v5.1.107.92.tar.gz \
    a1b070f55ec32b78e5033621476533d7230eb110275fe0cc3ee79c4fb334cfaa proot-5.1.107.92
fetch_source talloc https://www.samba.org/ftp/talloc/talloc-2.4.3.tar.gz \
    dc46c40b9f46bb34dd97fe41f548b0e8b247b77a918576733c528e83abd854dd talloc-2.4.3
fetch_source shmem https://github.com/termux/libandroid-shmem/archive/refs/tags/v0.7.tar.gz \
    1e5ff8459bc0a8c229dd8a94b27d119987e09ef3414331c2b5ebfff20b98e867 libandroid-shmem-0.7

cn_abi=arm64-v8a
cn_target=aarch64-linux-android
cn_cc="$cn_toolchain/$cn_target$cn_api-clang"
cn_abi_build="$cn_build/$cn_abi"
mkdir -p "$cn_abi_build" "$cn_output/$cn_abi"
printf '编译 PTY：%s\n' "$cn_abi"
"$cn_cc" -O2 -Wall -Wextra -Werror -fPIE -pie \
    -Wl,-z,max-page-size=16384 -Wl,-z,relro,-z,now \
    -ffile-prefix-map="$cn_repo"=. \
    "$cn_repo/app/src/main/cpp/cn_pty.c" -o "$cn_output/$cn_abi/libcn_pty.so"
"$cn_toolchain/llvm-strip" "$cn_output/$cn_abi/libcn_pty.so"

cn_prefix="$cn_abi_build/prefix"
mkdir -p "$cn_prefix/include/sys" "$cn_prefix/lib"
# 在临时构建副本生成配置，固定源码缓存保持原样。
if [[ ! -d "$cn_abi_build/talloc" ]]; then
    cp -R "$cn_sources/talloc-2.4.3" "$cn_abi_build/talloc"
fi
cat > "$cn_abi_build/talloc/cross-answers.txt" <<'ANSWERS'
Checking uname sysname type: "Linux"
Checking uname machine type: "dontcare"
Checking uname release type: "dontcare"
Checking uname version type: "dontcare"
Checking simple C program: OK
building library support: OK
Checking for large file support: OK
Checking for -D_FILE_OFFSET_BITS=64: OK
Checking for WORDS_BIGENDIAN: OK
Checking for C99 vsnprintf: OK
Checking for HAVE_SECURE_MKSTEMP: OK
rpath library support: OK
-Wl,--version-script support: FAIL
Checking correct behavior of strtoll: OK
Checking correct behavior of strptime: OK
Checking for HAVE_IFACE_GETIFADDRS: OK
Checking for HAVE_IFACE_IFCONF: OK
Checking for HAVE_IFACE_IFREQ: OK
Checking getconf LFS_CFLAGS: OK
Checking for large file support without additional flags: OK
Checking for working strptime: OK
Checking for HAVE_SHARED_MMAP: OK
Checking for HAVE_MREMAP: OK
Checking for HAVE_INCOHERENT_MMAP: OK
Checking getconf large file support flags work: OK
ANSWERS
(
    cd "$cn_abi_build/talloc"
    export CC="$cn_cc" AR="$cn_toolchain/llvm-ar"
    export CFLAGS="-O2 -fPIC -D__STDC_WANT_LIB_EXT1__=1 -ffile-prefix-map=$cn_repo=."
    ./configure --prefix="$cn_prefix" --disable-rpath --disable-python \
        --cross-compile --cross-answers=cross-answers.txt > configure.log 2>&1
    python3 buildtools/bin/waf build --targets=talloc > build.log 2>&1
    "$cn_toolchain/llvm-ar" rcs "$cn_prefix/lib/libtalloc.a" bin/default/talloc.c.*.o
    cp talloc.h "$cn_prefix/include/talloc.h"
)
mkdir -p "$cn_abi_build/shmem"
cp "$cn_sources/libandroid-shmem-0.7/shmem.c" "$cn_sources/libandroid-shmem-0.7/shm.h" "$cn_abi_build/shmem/"
patch -s -p1 -d "$cn_abi_build/shmem" < "$cn_repo/scripts/native/shmem-app-temp.patch"
"$cn_cc" -O2 -fPIC -std=c11 -ffile-prefix-map="$cn_repo"=. \
    -c "$cn_abi_build/shmem/shmem.c" -o "$cn_abi_build/shmem.o"
"$cn_toolchain/llvm-ar" rcs "$cn_prefix/lib/libandroid-shmem.a" "$cn_abi_build/shmem.o"
cp "$cn_sources/libandroid-shmem-0.7/shm.h" "$cn_prefix/include/sys/shm.h"
mkdir -p "$cn_abi_build/proot"
cp -R "$cn_sources/proot-5.1.107.92/." "$cn_abi_build/proot/"
patch -s -p1 -d "$cn_abi_build/proot" < "$cn_repo/scripts/native/proot-bionic-headers.patch"
(
    cd "$cn_abi_build/proot/src"
    cn_loader_address=$("$cn_cc" -E -dM -DNO_LIBC_HEADER arch.h | awk '$2 == "LOADER_ADDRESS" {print $3}')
    make -j4 \
        CC="$cn_cc" STRIP="$cn_toolchain/llvm-strip" \
        OBJCOPY="$cn_toolchain/llvm-objcopy" OBJDUMP="$cn_toolchain/llvm-objdump" \
        GIT=false HAS_LOADER_32BIT= PROOT_UNBUNDLE_LOADER=/dev/null PROOT_WITH_LIBANDROID_SHMEM=1 \
        CPPFLAGS="-D_FILE_OFFSET_BITS=64 -D_GNU_SOURCE -I. -I$cn_prefix/include" \
        CFLAGS="-O2 -Wall -Wextra -fPIE -fno-stack-protector -ffile-prefix-map=$cn_repo=. -DWITH_LIBANDROID_SHMEM -DPROOT_UNBUNDLE_LOADER=\"\\\"/dev/null\\\"\" -DVERSION=\"\\\"5.1.107.92\\\"\"" \
        LDFLAGS="-pie -L$cn_prefix/lib -ltalloc -landroid-shmem -landroid -llog -Wl,-z,noexecstack,-z,max-page-size=16384,-z,relro,-z,now" \
        LOADER_LDFLAGS="-static -nostdlib -Wl,--build-id=none,-Ttext=$cn_loader_address,--rosegment,-z,noexecstack,-z,max-page-size=16384" \
        > build.log 2>&1
    cp proot "$cn_output/$cn_abi/libproot_exec.so"
    cp loader/loader "$cn_output/$cn_abi/libproot_loader.so"
    "$cn_toolchain/llvm-strip" "$cn_output/$cn_abi/libproot_exec.so" "$cn_output/$cn_abi/libproot_loader.so"
)
printf 'PRoot 与配对 loader 已生成：%s\n' "$cn_abi"

# 源码分发包从实际构建入口生成，避免 APK 内维护另一份脚本和补丁。
python3 - "$cn_repo" <<'PY'
import gzip, io, pathlib, tarfile, sys
root = pathlib.Path(sys.argv[1])
paths = [root / 'scripts/build-terminal-native.sh', root / 'app/src/main/cpp/cn_pty.c',
         root / 'gradle/libs.versions.toml']
paths += sorted((root / 'scripts/native').glob('*.patch'))
paths += [root / 'scripts/native/README.md']
destination = root / 'app/src/main/assets/native-sources/cn-native-build.tgz'
with destination.open('wb') as raw, gzip.GzipFile(filename='', mode='wb', fileobj=raw, mtime=0) as compressed:
    with tarfile.open(fileobj=compressed, mode='w') as archive:
        for path in paths:
            data = path.read_bytes()
            info = tarfile.TarInfo(str(path.relative_to(root)))
            info.size = len(data)
            info.mode = 0o755 if path.suffix == '.sh' else 0o644
            archive.addfile(info, io.BytesIO(data))
PY

python3 - "$cn_output" "$cn_toolchain/llvm-readelf" <<'PY'
import hashlib, pathlib, re, subprocess, sys
root = pathlib.Path(sys.argv[1])
for path in sorted(root.glob('*/*.so')):
    headers = subprocess.check_output([sys.argv[2], '-lW', str(path)], text=True)
    alignments = [int(line.split()[-1], 16) for line in headers.splitlines() if line.lstrip().startswith('LOAD')]
    if not alignments or min(alignments) < 16384:
        raise SystemExit('ELF 未满足 16 KiB 页对齐：' + str(path))
    dynamic = subprocess.check_output([sys.argv[2], '-d', str(path)], text=True)
    libraries = re.findall(r'Shared library: \[(.+?)\]', dynamic)
    if set(libraries) - {'libc.so', 'libdl.so', 'libm.so', 'libandroid.so', 'liblog.so'}:
        raise SystemExit('ELF 存在未打包的动态依赖：' + str(path))
    print(hashlib.sha256(path.read_bytes()).hexdigest(), path.relative_to(root))
PY
