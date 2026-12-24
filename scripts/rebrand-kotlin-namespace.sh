#!/usr/bin/env bash
set -euo pipefail

OLD_PACKAGE="io.github.mangi.eta"
NEW_PACKAGE="com.cndrih.cnai"

if [[ "${GITHUB_REF:-refs/heads/main}" != "refs/heads/main" ]]; then
  echo "::error::The namespace migration is restricted to main."
  exit 1
fi

git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"

# Move both Kotlin source roots before rewriting package declarations/imports.
for source_root in app/src/main/kotlin app/src/test/kotlin app/src/androidTest/kotlin; do
  old_root="${source_root}/io/github/mangi/eta"
  new_root="${source_root}/com/cndrih/cnai"
  if [[ -d "$old_root" ]]; then
    mkdir -p "$(dirname "$new_root")"
    git mv "$old_root" "$new_root"
  fi
done

# Update every tracked UTF-8 text reference, not only Kotlin imports. This
# includes Gradle namespace, ProGuard/Xposed class entries and test fixtures.
python3 - "$OLD_PACKAGE" "$NEW_PACKAGE" <<'PY'
import os
import subprocess
import sys

old = sys.argv[1].encode("utf-8")
new = sys.argv[2].encode("utf-8")
script_path = b"scripts/rebrand-kotlin-namespace.sh"

tracked = subprocess.check_output(["git", "ls-files", "-z"]).split(b"\0")
changed = 0
for raw_path in filter(None, tracked):
    if raw_path == script_path:
        continue
    path = os.fsdecode(raw_path)
    try:
        data = open(path, "rb").read()
    except (FileNotFoundError, IsADirectoryError):
        continue
    if b"\0" in data or old not in data:
        continue
    rewritten = data.replace(old, new)
    with open(path, "wb") as stream:
        stream.write(rewritten)
    changed += 1

print(f"Updated namespace references in {changed} tracked text files.")
PY

# Fail closed if any production or test Kotlin source still declares/imports
# the former namespace. The script itself is intentionally excluded.
if grep -R -n -F "$OLD_PACKAGE" app/src/main/kotlin app/src/test/kotlin app/src/androidTest/kotlin 2>/dev/null; then
  echo "::error::Old Kotlin namespace references remain."
  exit 1
fi

# Verify Gradle namespace and the unchanged application ID.
grep -Fq "namespace = \"$NEW_PACKAGE\"" app/build.gradle.kts
grep -Fq 'applicationId = "com.cndrih.cnai"' app/build.gradle.kts

git add -A
if git diff --cached --quiet; then
  echo "No namespace changes were necessary; main is already rebranded."
else
  git commit -m "Rebrand Kotlin namespace to com.cndrih.cnai"
  git push origin HEAD:main
fi

# GITHUB_TOKEN pushes do not trigger push workflows. Start the existing
# build-and-release workflow explicitly after the namespace commit is on main.
gh workflow run .github/workflows/cnai-build.yml --ref main
echo "Dispatched CNAI validation/build workflow for the rebranded main branch."
