# Builds, tags and releases

[Build and release](https://github.com/doudar/AfferFree/actions/workflows/build-release.yml) runs on pull requests, pushes to main, version tags and manual dispatches. A normal branch push builds and tests the project without creating a release.

For a [Bike+ USB trace](BIKE_PLUS_USB.md), download the separate `AfferFree-vVERSION-usb-debug` Actions artifact. It contains the debug APK tested on the emulator, capture instructions and checksums. The artifact expires after 14 days. CI checks for the USB log tag in debug builds and rejects it in regular release builds.

The [v0.2.1 prerelease](https://github.com/doudar/AfferFree/releases/tag/v0.2.1) also includes that run's debug APK and its checksum for direct download. The workflow limits this exception to that prerelease. Debug APKs use a separate signing key.

## Publish a version

1. Update `afferfreeVersion` and increase `afferfreeVersionCode` in [gradle.properties](../gradle.properties). Use a numeric `major.minor.patch` version. Merge the change to main.
2. In GitHub Actions, open **Build and release**, choose **Run workflow** on main, then select `prerelease` or `release`. The default `build` only verifies the commit and stores the artifacts.
3. After tests pass, the publishing job tags the exact tested commit, checks the tag target and creates a release with the verified files. It does not overwrite an existing tag or release. If a tag already exists, use the run for the tag itself.

Alternatively, push a tag matching the project version. For version 0.3.0 the commands are

```sh
git tag -a v0.3.0 -m "AfferFree 0.3.0"
git push origin refs/tags/v0.3.0
```

Tag pushes for 0.x produce prereleases. Tag pushes from 1.0.0 onward produce standard releases. Manual selection overrides that convention. The workflow uses the provided GitHub token and grants write access only to the publish job. It tags and publishes in the same run because [events created by the GitHub token generally do not trigger another workflow](https://docs.github.com/en/actions/how-tos/write-workflows/choose-when-workflows-run/trigger-a-workflow). The publisher uses [GitHub CLI release creation](https://cli.github.com/manual/gh_release_create) with tag verification.

## Android signing

For repeatable upgrades, create and retain a private Android signing keystore. Follow the [Android app signing guide](https://developer.android.com/studio/publish/app-signing). Back it up outside Git and configure these GitHub Actions repository secrets.

| Secret | Value |
| --- | --- |
| `AFFERFREE_KEYSTORE_BASE64` | Base64 of the binary keystore, without wrapping |
| `AFFERFREE_KEY_ALIAS` | Signing key alias |
| `AFFERFREE_STORE_PASSWORD` | Keystore password |
| `AFFERFREE_KEY_PASSWORD` | Optional key password, defaults to the store password |

Only release builds request signing secrets. Partial signing configuration fails the build. With no signing configuration, packaging generates a temporary single-use certificate, labels the release APK `-test-key.apk` and includes a notice in the release. Different keys cannot update one another in place. Uninstalling an app removes its local data. Keep the same project key for all production releases.

## Verification and downloads

The build runs the protocol and CLI tests, checks Android lint, builds debug and release packages, and runs Binder tests on an Android emulator. Hosted builds use the [Google Cloud Maven Central mirror](https://storage-download.googleapis.com/maven-central/index.html) to reduce rate limiting on shared runners. A client APK with its own UID binds to the service. Its motor requests use test doubles. The emulator checks that missing USB hardware returns a connection error. [The packaging check](../scripts/ci/verify-usb.sh) verifies the USB and equipment actions, stock package query and service metadata. It allows the six legacy Binder descriptors and the passive binding's explicit package and component in DEX files, while rejecting the former stock bridge and platform lookup.

| File | Purpose |
| --- | --- |
| `AfferFree-VERSION.apk` or `AfferFree-VERSION-test-key.apk` | Installable Android service |
| `AfferFree-VERSION-client.aar` | Android client library with generated Binder bindings |
| `AfferFree-VERSION-cli.zip` | Desktop serial reader and synthetic examples |
| `AfferFree-VERSION-source.zip` | Buildable source, tests, wrapper, docs and CI |
| `AfferFree-0.2.1-usb-debug.apk` | Bike+ diagnostic build for the v0.2.1 prerelease only |
| `SHA256SUMS.txt` | Checksums of all uploaded APKs, the AAR and both ZIP files |

Download the listed assets into the same directory and run `sha256sum -c SHA256SUMS.txt`. To inspect the APK signature, use [apksigner](https://developer.android.com/tools/apksigner) with `verify --verbose --print-certs`. Compare the certificate fingerprint with a trusted earlier release before updating.

The [packaging script](../scripts/ci/package.sh) expects the Gradle outputs from the [workflow](../.github/workflows/build-release.yml), Android Build Tools 36.0.0, JDK 21, Bash, unzip, OpenSSL and sha256sum. Set `OUT_DIR` to an empty directory to run packaging locally. Reference APKs, private captures, test APKs and signing materials are excluded.
