# Release for Google Play

## Once: the upload key

Google holds the key that signs what users install (Play App Signing). You hold the *upload
key*, which proves that a new version comes from you. Run this on your own computer, outside
the repository. It asks for a password and a name; nobody else needs to see either.

```bash
mkdir -p ~/keys
keytool -genkeypair -v -storetype PKCS12 -keystore ~/keys/shot-timer-upload.p12 \
  -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

Add two lines to `~/.gradle/gradle.properties`, which is not part of any repository:

```properties
shotTimer.uploadStore=/Users/you/keys/shot-timer-upload.p12
shotTimer.uploadStorePassword=...
```

Keep a copy of the `.p12` file and its password in a password manager. A lost upload key can
be reset in Play Console, but that takes days.

## Every release

1. Check that the publisher in `app/src/main/res/values/publisher.xml` and `docs/privacy.html`
   still matches the developer account in Play Console.
2. Raise `versionCode` by one and set `versionName` in `app/build.gradle.kts`. Play never
   accepts the same `versionCode` twice.
3. Run the [device test plan](DEVICE_TEST_PLAN.md) on a phone.
4. Build and check the signature:

   ```bash
   ./gradlew :domain:test :app:testDebugUnitTest :app:lintRelease :app:bundleRelease
   jarsigner -verify app/build/outputs/bundle/release/app-release.aab
   ```

   It must say `jar verified.`
5. Upload `app-release.aab` to the internal testing track, install it from Play on a phone,
   run one session with real shots, and only then promote it.

The privacy policy is in the app (`privacy_text`) and in [privacy.html](privacy.html). Its public
copy is `index.html` in the `pistol-timer-privacy` repository, shown at
<https://jsuchowiecki.github.io/pistol-timer-privacy/>, the address given in Play Console.
Change all three together.
