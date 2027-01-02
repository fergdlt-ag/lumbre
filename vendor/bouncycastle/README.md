# Bouncy Castle, the part that speaks TLS 1.3

Two phones that call each other agree on fresh keys with TLS 1.3. This is the protocol, and only the protocol: what encrypts is Android and our own `Kem`, see `CallKeys.kt`.
No other file of Lumbre may use it, and `build.sh` makes sure of that.

- `COMMIT` says which version: the number of the commit at https://github.com/bcgit/bc-java, and its name.
- Every file here is theirs, unchanged, at the same path. `sh vendor/check.sh` fetches that commit and compares them one by one. CI does so in every pull request that touches them, and every day.
- These are the files that the compiler asks for, and not one more. Of these, R8 leaves out what nobody calls.
- Only source. No compiled packages, and no Maven.

## When do we update?

Only if a security bulletin touches what we use. `watch.py` asks every day, and all that it finds goes to one ticket, also when a new version has changed these files,
in case a repair came without a bulletin. Somebody looks at each. Nothing updates itself. Whoever finds that it does not touch us writes that into `SEEN`.

To update: read what changed in these files between both versions (`git diff OLD NEW -- FILES` in a clone of theirs), copy them, write the new commit into `COMMIT`, run `vendor/check.sh`, all the tests and `SHA256SUMS`.

Their licence is in `LICENSE.md`, and in the app.
