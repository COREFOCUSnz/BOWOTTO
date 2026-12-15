# What Firewall protects against, and what it does not

Read this before trusting the app with anything that matters. An honest account
of the limits is more useful than a list of algorithms.

## The threat this is built for

Someone else has your unlocked phone in their hands. A partner scrolling
Gallery, a flatmate borrowing it for a map, a kid playing a game, a colleague
looking at a photo you showed them. They are curious, not equipped. They will
open apps, scroll galleries, and poke at anything that looks like a locked box.

Against that, the app is designed so that there is no locked box to poke at.

## How it works

**Key hierarchy.** The vault key is 256 random bits, generated once and never
derived from the passcode. It is wrapped twice:

```
kek      = PBKDF2-HMAC-SHA256(passcode, random 16-byte salt, 200,000 iterations)
wrapped  = AES-256-GCM(kek, vaultKey)
stored   = AndroidKeystore-AES-256-GCM(wrapped)
```

Opening a single photo therefore needs two independent things: the passcode,
*and* this physical handset. Copying the app's data off the phone and attacking
the PIN on a desktop does not work, because the outer layer can only be removed
by a Keystore key that cannot be exported — on most Samsung devices from the S9
onward that key lives in hardware. Every guess has to be made on the handset,
one Keystore call at a time.

Because the vault key is independent of the passcode, changing the passcode
rewraps 32 bytes rather than re-encrypting the whole gallery, and a weak
passcode never weakens the file encryption itself.

**Files.** Every photo becomes a `.fwl` in `filesDir/vault/` — private app
storage, invisible to other apps, never indexed by the media scanner, excluded
from cloud backup and device-to-device transfer. See [FORMAT.md](FORMAT.md).

**Metadata.** GPS, capture time, camera make and model, lens, and the
camera's own embedded preview thumbnail are all removed on import.

How that happens changed when photos stopped being downsized. While every
import was decoded and re-encoded, losing EXIF was free — a fresh encode has
no metadata to carry. Keeping the original compressed data means the stripping
is now deliberate code (`vault/JpegMetadata.kt`), which walks the JPEG's
segments and drops APP1 (EXIF and XMP), APP13 (the Photoshop/IPTC block) and
COM, copying everything else byte for byte. The colour segments — JFIF, ICC,
Adobe — are kept on purpose; a metadata stripper that quietly changed how
photos look would be a poor trade.

Being deliberate code, it can be wrong, so it is tested on bytes rather than
inferred. A photo whose EXIF says it needs rotating takes the re-encode path
instead: the rotation has to go into the pixels, because the tag describing it
is about to be removed.

**Screenshots.** Allowed, by default, inside the app — the owner asked for
this and it is their call. What is *not* allowed either way is the vault
appearing in the task switcher: someone who picks up the phone and double-taps
recents would otherwise see a photo out of the vault without ever meeting the
passcode. `FLAG_SECURE` conflates those two things, so the app separates them
(`util/ScreenPrivacy.kt`): on Android 13 and up it calls
`setRecentsScreenshotEnabled(false)`, which suppresses the thumbnail and leaves
screen capture alone; below 13, where no such API exists, it carries
`FLAG_SECURE` only while the window is backgrounded, which is when the
thumbnail is taken.

A switch in the vault turns screen capture back off, which restores
`FLAG_SECURE` on every vault window immediately. The truth table behind all of
this is four cells wide and is unit tested — get one wrong and either a
screenshot the owner asked for fails, or a vault photo lands in recents.

Two caveats on the below-13 path. The system takes the recents snapshot around
`onPause`, so applying the flag there is best-effort and OEM-dependent; and
while screen capture is enabled, anything the *owner* screenshots leaves the
vault and lands in Gallery as an ordinary unencrypted JPEG, where the whole
point of the app no longer applies to it.

**Getting photos back out.** SAVE OUT in the viewer writes the stored photo
to wherever you choose, through the system file picker. It uses the Storage
Access Framework rather than writing into Gallery, because a MediaStore write
below API 29 would need `WRITE_EXTERNAL_STORAGE` — a permission this app does
not hold and whose appearance fails the build. Nothing is written to a temp
file on the way; the bytes go from the decrypted section straight to the
destination stream.

Be clear about what an export is: an ordinary, unencrypted JPEG sitting
outside the vault. That is the point of it, and it is also the moment the
vault stops protecting that copy. Same trade as a screenshot — except a
screenshot costs about nine tenths of the resolution, since a phone screen is
roughly 1080 wide with the photo letterboxed inside it, against the photo's
full resolution in the vault.

What comes out is what went in. Photos are stored at their original
resolution, and an upright JPEG keeps its own compressed data untouched, so a
round trip through the vault and back out costs nothing at all. Export hands
over the stored bytes verbatim rather than decoding and recompressing — a test
asserts byte-for-byte equality across two exports precisely to keep it that
way.

Two exceptions, both costing a single JPEG generation and neither costing
resolution: a photo that is not a JPEG, and a JPEG that needs rotating.
Anything imported before this changed is still capped at 3072px; that is not
reversible, and the cap applied to it when it was stored.

**Video.** Space Flight also holds video. Three things differ from photos and
are worth knowing.

*It is downsized.* A clip whose short edge is over 720 pixels is transcoded
down to 720 on the way in, using the phone's own encoders. That is deliberate
and not reversible: the stored clip is the smaller one. If the phone cannot
transcode a particular clip, it is kept at the size it arrived rather than
refused.

*It passes through a file in the clear.* A photo is handled in memory; a clip
is too big, and both the transcoder and the scrubber need a real file. So for
the length of an import the video sits unencrypted in the app's private cache
directory, which no other app can read. It is overwritten and removed when the
import ends, whether it worked or not, and anything left by a crash is cleared
the next time the vault opens. This is the one moment a video exists on disk
unencrypted inside the app.

*Its metadata is removed differently.* An MP4 keeps location, device and
capture details in `udta` and `meta` boxes, and creation times in several
headers. They cannot simply be cut out - the file's sample tables hold
absolute byte offsets, and every one would be wrong by the size of the hole.
So each such box is retyped to `free`, which players skip, and its contents
overwritten with zeros, and the timestamps are cleared in place. A file this
app cannot parse as MP4 is refused rather than stored uncleaned.

Playback decrypts the chunks the player asks for, as it asks. Nothing is
written out in the clear to play a video.

**Folders and names.** Folder names, and any name you give an item, are kept
in one sealed index file under the same key as everything else; none of it is
readable on disk. Deleting a folder only unfiles what was in it. There is no
way to lose a photo by organising.

**Auto-lock.** The key is dropped from memory when the app leaves the screen —
no timer. The one exception is a two-minute grace window while the system photo
picker is in front, because the picker is another app and the vault would
otherwise lock itself mid-import.

**Permissions.** The app requests **no `INTERNET` permission**, so nothing in
the vault can leave the device over the network however wrong the rest of the
app might be, and that is verifiable by anyone who inspects the APK. It also
holds no storage or media permissions: importing goes through the system photo
picker, which grants access to exactly the photos you picked and nothing else.

One permission does appear in the built APK, and it is worth naming rather than
glossing: `nz.corefocus.firewall.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
It is not ours and not a capability — `androidx.core` merges it in as plumbing
for `ContextCompat.registerReceiver`, it is `signature`-protected, and it lives
in this app's own namespace, so only something signed with the same key could
ever hold it. It grants no access to the phone, the network, or storage.

CI checks both halves of this on every build: that `INTERNET` is absent by
name, and that nothing outside `nz.corefocus.firewall.*` appears at all. The
first version of that check asserted "no permissions whatsoever" and failed
immediately on the androidx one — which is how the paragraph above came to be
written, and a fair argument for asserting things against the artifact rather
than against the manifest you wrote.

**Wrong guesses.** Five free attempts, then an escalating lockout — 30s, 1min,
5min, 15min, 1hr. The lockout holds even against the correct passcode. There is
deliberately **no wipe-after-N-failures**: on a shared phone, someone fumbling
the PIN is far more likely than an attacker with the patience to sit through an
hour, and a vault that eats its owner's photos is worse than one that makes an
attacker wait.

## What it does not protect against

**A forensic examination of a seized phone.** A determined attacker with the
device, physical-extraction tooling and time is outside the threat model. The
Keystore wrap raises the cost a long way, but this is not a tool for evading a
state.

**A rooted or already-compromised phone.** Malware with root, or a keylogger,
reads the passcode as you type it. Nothing at this layer helps.

**Someone who watches you unlock it.** There is no shoulder-surfing defence
beyond the dots being dots.

**Someone who already knows the app is there.** Everything above the crypto is
disguise, not deniability. A person who knows what to look for will notice the
APK is larger than a Tetris game needs to be, or will find `filesDir/vault`
with a file manager that has root. It is a closed door in a corridor they were
not walking down — not a secret room.

**The passcode in memory.** It is held briefly as a Java `String`, which is
immutable and cannot be reliably wiped. The derived key material *is* wiped, but
the typed digits may sit in the heap until GC. Fixing this properly means a
`CharArray` all the way through the Compose state, which is worth doing and has
not been done.

**A forgotten passcode.** There is no recovery, no backup key, no reset. That is
the design. If the passcode is lost the photos are gone, and no one — including
whoever wrote this — can get them back.

**Anything not yet reviewed by someone else.** This code has unit tests and has
not had an independent security review.

**A Keystore that stops cooperating.** The device-bound wrap is a single point
of failure by design: if the Keystore entry is lost — a factory reset, some
restore paths, certain OEM migrations — the vault key cannot be unwrapped and
the photos are gone, exactly as if the passcode were forgotten. That is the
price of being device-bound, and it is why `unlock` reporting "wrong passcode"
for a Keystore fault was misleading enough to fix.

## What running it on a phone found

The first build to reach a handset could not create a vault at all. The
Keystore guard generated its own GCM nonce, which AndroidKeyStore rejects for
encryption when the key requires randomised encryption — *Caller-provided IV
not permitted*. It threw inside `setUp`, which had no handler, so the process
died and dropped the user back into the decoy game with no message.

Worth being precise about why the tests missed it. Every unit test runs the key
hierarchy against `DeviceGuard.PASSTHROUGH`, because there is no AndroidKeyStore
on a desktop JVM. So `KeystoreDeviceGuard.seal` had never executed anywhere, on
any machine, while the suite reported green — a whole layer of the design
untested and invisible. The comment in `VaultKeyManagerTest` even said the
guard's behaviour was "one Keystore call that only a device can prove", which
was true and should have been read as a gap rather than a note.

A second bug reached the phone right behind it, this one purely in layout: the
gallery's empty and loading branches used `Modifier.fillMaxSize()` inside a
Column, which takes the whole remaining height, so the screenshot toggle and
the ADD PHOTOS button were laid out past the bottom edge. You could unlock the
vault and then had no way to put anything in it. The branch with photos in it
used `weight(1f)` and was fine — which is why reading the code did not show it,
and why nothing but a real screen would have.

`app/src/androidTest/KeystoreVaultTest.kt` now covers the first on real hardware —
seal round-trips, a foreign Keystore key cannot unseal, a vault reopens after a
cold start, and `changePasscode` preserves the vault key — and CI runs it on an
emulator on every push. Decryption was never affected, which is why the fault
sat precisely on the one path that runs once per install.

`VaultScreenLayoutTest.kt` covers the second, asserting with
`assertIsDisplayed` — not `assertExists` — that the controls are actually
within the screen bounds in every state the gallery has. The button existed the
whole time; it was just somewhere nobody could reach.

The pattern across both: the only faults that reached a phone were in the code
paths no test could execute off a device. Everything the unit suite could
reach, it got right.

## Known gaps worth closing

- Passcode handling should be `CharArray` end to end (see above).
- The PBKDF2 iteration count is stored per vault so it can be raised later, but
  nothing yet re-derives an existing vault at a higher count.
- `VaultRepository.delete` overwrites the file with random bytes before
  unlinking. On a flash filesystem with wear levelling that does not guarantee
  the old blocks are unreachable; it only guarantees the file's own extent no
  longer holds ciphertext.
- There is no duress passcode (a second PIN that opens an empty vault). It is an
  obvious fit for this threat model.
- Nothing rate-limits how fast the passcode screen can be re-opened from the
  game; the lockout is enforced in the key manager, which is the right place,
  but a dedicated attacker gets unlimited *attempts at the attempt*.
