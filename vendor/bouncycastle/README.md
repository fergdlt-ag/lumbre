# Bouncy Castle: ML-KEM, and the part that speaks TLS 1.3

- **`Kem.kt`**: two phones agree on the keys of their messages with its ML-KEM-1024 and its SHA-3.
- **`CallKeys.kt`**: two phones that call each other agree on fresh keys with TLS 1.3. It speaks the protocol, with the ML-KEM of `Kem`. The rest of the encryption is that of Android (SHA-384, HMAC, AES-256-GCM).

Only these two files of Lumbre may use it, and `build.sh` makes sure of that. Everything about curves, certificates and signatures throws in `CallKeys`.

The owner accepted it on 2 January 2027, as the exception to the rule of no code from others, with two conditions: treat it as a target of attacks on the supply chain, and update it only if a bulletin touches what we use.
The discussion is in [#157](https://github.com/fergdlt-ag/lumbre/issues/157) and [#158](https://github.com/fergdlt-ag/lumbre/issues/158).

On the same day he decided to take ML-KEM from it too, as the most critical part deserves the code that most people use and look at ([#180](https://github.com/fergdlt-ag/lumbre/issues/180)).
Our own is not thrown away: it is `test/core/OwnKem.kt`, and both have to give the same before every version. It is also the way back: the keys that are saved and what goes over the air are the same.

## What is here

| | |
|---|---|
| `core/`, `tls/`, `util/` | 380 source files of Bouncy Castle 1.87, unchanged, at the same paths as theirs |
| `lumbre/` | one file that is ours and not theirs, see below |
| `LICENSE.md` | theirs, unchanged. It is also in the app, under `assets/bouncycastle` |
| `COMMIT` | ours: the commit of [bcgit/bc-java](https://github.com/bcgit/bc-java) that they come from, and its name |
| `SEEN` | ours: bulletins that somebody has looked at, and why they do not touch us |
| `../check.sh`, `../watch.py`, `../watch_test.py` | ours, see below |

Those 380 are what `javac` opens to compile the few classes that `Kem.kt` and `CallKeys.kt` name, and not one more. R8 then leaves out of the app whatever nobody calls.

**The one that is ours** is `CryptoServicesRegistrar.java`, two short functions in the place of theirs. Theirs keeps the settings for all that Bouncy Castle can do, and for that it names elliptic curves, DSA and Diffie-Hellman: 98 files more.
ML-KEM and SHA-3 ask it for two things only. Whether the settings forbid this: theirs says no as long as nobody has made any, and ours always. And for randomness if nobody gives any: ours refuses, because `Kem` always brings its own.
`check.sh` makes sure that there is only this one. With a new version of theirs, look at what they ask it for.
Only source. No compiled packages, and no Maven.

## What protects us, and from what

1. **Is it theirs?** `sh vendor/check.sh` fetches the commit and compares every file, byte by byte. CI does it every day, and in every pull request that touches this folder.
   This proves where the files come from. It does not prove that what they published is good.
2. **Is it what somebody has looked at?** `sh sums.sh` compares everything that goes into the app with `SHA256SUMS`: content, no file more, none less, no links. `build.sh` and `test.sh` do it before they compile anything,
   and they compile only `*/src/main/java` of this folder. `test/sums.sh` proves in CI that an extra, missing, changed or linked file is refused before the compiler starts. `sh sums.sh new` writes the list again: only after reading the difference.
3. **What may it do?** `build.sh` refuses code here that loads other code, uses reflection, starts programs or fetches from the web. R8 drops what is not used.
4. **The signing key** is on another machine, which compiles nothing and runs nothing of this. See the README of Lumbre.
5. **Is there a known hole?** See the next part.

## Bulletins

`.github/workflows/vendor.yml` runs every day at 05:47 UTC on `main`, and by hand from **Actions > What we keep from others, every day > Run workflow**. Its last good run is there too. It may read the code and write tickets, and has no secrets.
The same look, without the ticket, comes before every version: with a bulletin that nobody has looked at, nothing is signed.
It talks to `api.osv.dev` and `github.com`.

- It asks [OSV](https://osv.dev) for our version, by commit and by the three names in Maven: some bulletins know only the one, some only the other. Asking only by name missed CVE-2026-59646 in version 1.84. So each run also tries 1.84, and fails if that one is not found.
- **Somebody has to look at every bulletin.** Those that name a file of ours are marked LOOK FIRST. That a bulletin names none is no proof: they are often incomplete.
- It also calls when one of our files has changed in their latest version, in case a repair came without a bulletin. And when it could not ask.
- All of it goes to one ticket. What is new is a comment there, once.

An alarm never updates anything. Whoever looks at it decides:

- **It does not touch us.** One line in `SEEN`, by pull request: the twelve letters, the name, and the reason with what it is based on. For example
  `0123456789ab CVE-2026-00000 in the check of RSA signatures. CallKeys offers none, and Platform.createCertificate throws: CallKeysTest`.
  The letters are made of what the bulletin says (text, versions, severity, under all its names), our commit and our list of files. If one of them changes, it calls again.
- **It touches us.** Fetch their new version, and read `git diff OLD NEW --` of our files. Copy them, write `COMMIT`, run `vendor/check.sh`, `sh sums.sh new`, `test.sh`, both builds, and open a pull request.
  If the new version brings a problem of its own, go back to the commit before. If there is no repair yet, switch calls off in a new version.

## Measured

In the laboratory (branch `lab-bouncy` at `c5789d4`, `lab/bouncy/measure.sh`, [run](https://github.com/fergdlt-ag/lumbre/actions/runs/53284365476), [report](https://github.com/fergdlt-ag/lumbre/issues/158#issuecomment-8304805697)):

| Compressed code after R8 | | More |
|---|---:|---:|
| Lumbre without it | 463 KB | |
| With the protocol only, as here | 625 KB | +162 KB |
| With its own encryption too | 1,022 KB | +559 KB |

Of 297 source files something was left after R8. Here were 345 then, because the compiler also opens those of which nothing is left. What the released app weighs has to be measured there.

Both ends together, on one emulated phone: 25 ms the first time and 9 ms afterwards with Android 8, 40 and 13 ms with Android 16. That is only the agreement on the keys, without any network.
**Not measured:** a real phone, memory, battery, how often a call with mobile data works, and the delay from mouth to ear.

## What is not promised

- Nobody independent has reviewed how we put this together, and there was no second implementation of exactly this (PSK with ML-KEM-1024 alone) to compare with. Both have to happen before calls are more than a trial that one switches on.
- Those who write TLS do not advise ML-KEM alone for everybody. Here the key that the two phones already have is mixed in as well: whoever breaks ML-KEM still needs that one, which was itself agreed with ML-KEM.
- Each call makes a new ML-KEM key and throws it away at the end, as far as Java lets us: it may leave copies in memory. Whoever later gets the lasting keys of a phone, but not what was in its memory during the call, should not be able to open a recorded call.
  Whoever controls a phone during the call hears it.
