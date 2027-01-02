# Our ML-KEM-1024 and that of Bouncy Castle

Should Lumbre go on with `Kem.kt`, or take the ML-KEM-1024 of Bouncy Castle, whose TLS it uses already? This is the comparison that [#180](https://github.com/fergdlt-ag/lumbre/issues/180) asks for. Nothing here goes into the app.

| | |
|---|---|
| `sh lab/kem/compare.sh` | Yes or no: do both do what NIST and Wycheproof have published, and do they understand each other? Also in `check.yml`, and so before every version |
| `sh lab/kem/compare.sh speed` | how long each takes on this computer, and how much memory it throws away. Never a yes or no. Each thing in a process of its own, prepared by the other of the two: so the first time is really the first |
| `sh lab/kem/compare.sh size` | what the app weighs with each, after R8: the whole unsigned APK, packed as `build.sh` does. Needs `ANDROID_HOME`, and `UNSIGNED=1 sh build.sh` before |
| `sh lab/kem/phone.sh` | the examples and the times on a phone or emulator that `adb` sees. It does not touch the Lumbre that is there |

## What is compared

- **Theirs** is the lightweight API of Bouncy Castle 1.87 at the commit in `vendor/bouncycastle/COMMIT`, without its provider. `KemBouncy.java` gives it the four operations of `Kem.kt`.
  `FILES` has the 134 files that it needs besides those that the app has already, with their SHA-256. They are fetched each time, looked at, and compiled. They are not in `vendor`, nor in `SHA256SUMS`, and the app cannot see them.
- **Ours** is `src/app/lumbre/Kem.kt` as it is. It knows only the 64 bytes of the seed, not the long private key of the standard, because Lumbre never writes that down. Examples with the long key are counted as "does not know how to do".
  It leaves the sizes to whoever calls it, as `Peers` and `CallKeys` do, so the comparison asks for them in the same place.
- **A version that had changed** is made by putting the other ML-KEM into copies of `Peers` and `CallKeys`: so an identity that one has saved is opened by the other, both agree on their keys, and call each other.

## The examples

`VECTORS` has the SHA-256 of each file. They are fetched from these versions, and are not kept here:

- [NIST ACVP](https://github.com/usnistgov/ACVP-Server) at `3adf083`, by the National Institute of Standards and Technology, under its own terms: free to use and to pass on with its notice. Key generation, encapsulation, decapsulation, and the checks of keys.
- [Wycheproof](https://github.com/C2SP/wycheproof) at `cb2308f`, Apache 2.0.

An altered ciphertext is not an error in the standard: it gives another secret, which tells nobody anything. So that secret has to be the right one too. What has to be refused is a key that is not reduced, or anything of another length.

`Conform.java` has written down how many there are of each kind. One that is missing, twice or too much is a failure, and so is one that somebody does not know how to do, except those with the long key for ours.

## Bulletins

`vendor/watch.py` asks for the whole version of Bouncy Castle, so bulletins about these files come to the same ticket, marked LOOK and not LOOK FIRST, as they are not among ours. If they ever went into the app, they would have to move to `vendor`.

## What this does not say

Whether either of them gives something away by how long it takes, which nobody has measured here. That the protocol around it is right. How it is on a real phone: what an emulator measures is the computer under it. How long somebody waits for a call: both ends are worked out here one after the other, without any network.
