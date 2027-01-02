# ML-KEM-1024: that of Bouncy Castle, and our own

Lumbre uses that of Bouncy Castle, in `Kem.kt`. Until 2 January 2027 it used our own, which is now `test/core/OwnKem.kt`. [#180](https://github.com/fergdlt-ag/lumbre/issues/180) has the comparison and the decision. Here both have to go on giving the same.

| | |
|---|---|
| `sh lab/kem/compare.sh` | Yes or no: do both do what NIST and Wycheproof have published, and do they understand each other? Also in `check.yml`, and so before every version |
| `sh lab/kem/compare.sh speed` | how long each takes on this computer, and how much memory it throws away. Never a yes or no. Each thing in a process of its own, prepared by the other of the two: so the first time is really the first |
| `sh lab/kem/phone.sh` | the examples and the times on a phone or emulator that `adb` sees. It does not touch the Lumbre that is there |

- **Ours** knows only the 64 bytes of the seed, not the long private key of the standard, because Lumbre never writes that down. Examples with the long key are counted as "does not know how to do". It leaves the sizes to whoever calls it.
- **The versions of before** are made by putting our own into copies of `Peers` and `CallKeys`. So an identity that they have saved is opened by this one, and back, both agree on their keys, and call each other.

## The examples

`VECTORS` has the SHA-256 of each file. They are fetched from these versions, and are not kept here:

- [NIST ACVP](https://github.com/usnistgov/ACVP-Server) at `3adf083`, by the National Institute of Standards and Technology, under its own terms: free to use and to pass on with its notice. Key generation, encapsulation, decapsulation, and the checks of keys.
- [Wycheproof](https://github.com/C2SP/wycheproof) at `cb2308f`, Apache 2.0.

An altered ciphertext is not an error in the standard: it gives another secret, which tells nobody anything. So that secret has to be the right one too. What has to be refused is a key that is not reduced, or anything of another length.

`Conform.java` has written down how many there are of each kind. One that is missing, twice or too much is a failure, and so is one that somebody does not know how to do, except those with the long key for ours.

## What this does not say

That the protocol around it is right. How it is on a real phone: what an emulator measures is the computer under it. How long somebody waits for a call: both ends are worked out here one after the other, without any network.
