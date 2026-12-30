# Agent notes (youView)

## Application id vs Kotlin namespace

- **applicationId (package on device):** `io.github.awajsbro.youview`
- **debug applicationId:** `io.github.awajsbro.youview.debug`
- **Kotlin / R / Activity namespace:** `app.youview` (do not rename packages unless asked)
- FileProvider authority: `${applicationId}.files`
- Intent *action* strings may still say `app.youview.*` (action names, not the install id). For `adb` package filters use `-p io.github.awajsbro.youview` (or `.debug`).

## Release signing (private key)

The old public keystore under `signing/` was removed. Do **not** commit keystores.

- GitHub Actions secret: `YOUVIEW_SIGNING_BUNDLE` = `<hexPassword>:<base64 PKCS12>`
- Alias: `youview` (same store and key password)
- Expected cert SHA-256: `release-cert-sha256.txt` (release fails if the APK signer differs)
- Prepare/decode: `scripts/ci-prepare-signing.sh` (temp file outside the workspace, masks values, cleans up)
- Verify secret only (no publish): workflow **Verify signing secret** (`workflow_dispatch`, or push to `cursor/replace-release-signing-38db`) or `./scripts/verify-signing-bundle.sh`
- Build release: `./scripts/build-release.sh` (requires the secret or `YOUVIEW_KEYSTORE` + passwords)
- **Add `YOUVIEW_SIGNING_BUNDLE` before merging** a signing PR; `workflow_dispatch` for a new workflow file only works after that file is on `main`.

There is no APK Signature Scheme v3 rotation/lineage from the leaked key. Users uninstall the old `app.youview` package and install the new id once.

## Test / emulator builds (no release key)

```bash
./scripts/build-test-apk.sh           # arm64 debug + test hooks (default)
./scripts/build-test-apk.sh x86_64    # x86_64 debug (CI emulator-smoke)
```

Uses the Android debug keystore, `applicationIdSuffix=.debug`, default `YOUVIEW_VERSION_CODE=100000`, and a `YOUVIEW_VERSION_NAME` containing `test` so `BuildConfig.ENABLE_TEST_HOOKS` is true.

## PR test APKs (GitHub prereleases)

Publish arm64 test APKs on a **non-latest** prerelease tagged `pr<N>-test` (example: `pr9-test`):

```bash
gh release create pr9-test --prerelease --latest=false ...
```

Do not use `--latest` and do not upload test assets onto a production `vN` tag.
