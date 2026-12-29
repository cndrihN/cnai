# CNAI release pipeline

CNAI's Android release is produced by the **CNAI - Build and Release** workflow.

## Automatic sequence

1. Validate repository migration scripts and run the Android unit-test suite.
2. Build and verify the Debug APK and, when signing configuration is available, the signed Release APK.
3. Package the universal ARM64 XAPK files and verify their source APKs.
4. Split assets larger than the GitHub Release per-asset upload limit into ordered parts, with a manifest and SHA-256 hashes.
5. Publish the size-limited assets to the versioned GitHub Release.
6. Only after the build-and-release job succeeds, the dependent Oracle job downloads the signed Release APK parts (or the verified Debug APK when no signed Release APK was produced), reassembles the complete APK on Oracle, and verifies its SHA-256.
7. Transfer the verified single APK back to GitHub Actions and publish a one-file download artifact. The Release notes include its download link and checksum.

The Oracle job is a dependent job (`needs: build-and-release`), not a parallel test/build job. It does not run Gradle, unit tests, or instrumentation tests.

## One-file download

GitHub Release assets have a per-file size limit. When the reconstructed APK is below that limit, the complete APK can be attached directly to the Release. When it is too large, the workflow publishes one ZIP artifact containing exactly one complete APK and adds its link to the Release notes. Extract that ZIP to get the installable APK; no manual part assembly or Python command is required.

The automatic single-file artifact is retained for 90 days. The split release assets and their manifests remain available in the versioned Release.

## Release target safety

The build records the exact source commit used to produce the APK. Before creating a Release, the workflow checks whether `main` advanced during the build. If the intervening commits only modify workflow files, it targets the current `main` commit because the application source is unchanged. If application or other source files changed, it stops release publication rather than attaching an older APK to a newer source revision.

## Oracle configuration

The workflow uses these repository Actions secrets:

- `CN_ORACLE_PRIVATE_KEY`
- `CN_ORACLE_USERNAME`
- `CN_ORACLE_PORT`
- `CN_ORACLE_IP`

The Oracle host must have Python 3 and at least 8 GiB of free temporary storage for the split parts and reconstructed APK.
