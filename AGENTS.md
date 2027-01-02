# Working on Lumbre

Read README.md and test/FEATURES.md first. Check the latest main and relevant issues including comments before starting work. During longer changes, check main periodically and again before handoff. Keep unrelated work separate. The owner reviews periodically.

## Product decisions

- A family should be able to talk without accounts, a contact upload or a central message store. Keep the one-tribe experience simple. Keep listening opt-in.
- Each tribe has its own identity, keys, messages, admins and relay choices. Fix recipients when a message is created. Preserve who can see earlier messages when people join, leave or replace a phone.
- Expect phones to be offline, asleep, on different versions and receiving packets out of order. Avoid polling when Android can tell us about connectivity. Consider power use with the screen off.
- Explain permissions in plain English and Spanish at the point of use. Keep unrelated features usable after denial. Make sensitive actions, especially sharing a route, visible and easy to stop.
- The app is Kotlin, so that an iPhone can use its core later. The tests stay in Java: they decided while the code under them changed its language.
- Keep Android code out of the core. Hearth makes decisions, Camp connects one tribe to Radio, Radio shares Android services. Look at Part for independent features and Plugin for optional sensors.
- Use Android and Java APIs and the existing shell build. Keep the GitHub updater in github/ and out of the Play build. Keep signing keys private and separate.

## Review and verification

1. Reproduce a fault before fixing it. For user-facing changes, describe the behaviour in test/FEATURES.md and exercise it in test/device. Include the test name or manual evidence in the PR.
2. Run sh test.sh with JDK 25 for core changes. For Kem.kt or test/core/OwnKem.kt, also sh lab/kem/compare.sh. Record the seed on failure. Repeat network-sensitive cases with varying arrival order and loss. Check the current workflows and test/what.sh for the applicable CI matrix.
3. Review the source diff before refreshing SHA256SUMS. sums.sh checks the full inventory as well as the hashes. For anything under vendor/, follow vendor/bouncycastle/README.md: pinned source only, no automatic update, and run vendor/check.sh.

       sh sums.sh new
       sh sums.sh

4. With ANDROID_HOME set to an SDK including platform 36, run sh build.sh and sh build.sh play for shared Android changes. The builds share the build directory, so run them in sequence. Build the device tests immediately after the GitHub build. Device scripts may uninstall the app. Use disposable emulators.
5. Check compact and large portrait screens, text scaling, the keyboard, system bars, and Spanish labels. Document which checks actually ran. Use physical devices for sleep, Bluetooth, audio quality, GPS and battery measurements.
6. While you work, run one part on a phone: after sh build.sh, test/device/try.sh 36 google_apis calls (or audio, trails, day, roads, life, scan, play), or test/device/run.sh calls on a connected one. A part that passes says nothing about the others. Before anything is signed, build.yml and play.yml run everything on that commit, and test/gate.py checks that they do.
7. A push to main can start a release workflow. Keep ordinary changes on a separate branch and distinguish local builds, CI, merge and release in the handoff.
