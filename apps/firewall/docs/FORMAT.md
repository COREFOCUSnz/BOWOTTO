# The `.fwl` container

Version 1. Implemented in `vault/VaultFormat.kt`, tested in `VaultFormatTest`.

A `.fwl` is not an image file. No gallery, media scanner, thumbnailer or file
manager will recognise it, and nothing outside this app can decrypt it. Files
live in `filesDir/vault/`, named with a random UUID — the name carries no
information about the picture.

## Layout

```
offset  size  contents
     0     4  magic, ASCII "FWL1"
     4     2  format version, u16 big-endian
     6     2  header length, u16 big-endian (32)
     8     8  created-at, epoch millis, i64 big-endian
    16     4  thumbnail section length, u32 big-endian
    20     4  metadata section length, u32 big-endian
    24     4  image section length, u32 big-endian
    28     4  CRC-32 of bytes 0..27

    32     -  thumbnail section
     -     -  metadata section
     -     -  image section
```

Each section is `nonce (12 bytes) || ciphertext || GCM tag (16 bytes)`, and the
stored length covers all three parts. Sections are AES-256-GCM under the vault
key, each with its own additional authenticated data:

| section   | AAD          | plaintext                       |
|-----------|--------------|---------------------------------|
| thumbnail | `fwl/thumb`  | JPEG, long edge 384px, q80      |
| metadata  | `fwl/meta`   | the record below                |
| image     | `fwl/image`  | JPEG at the source's resolution |

### Metadata record

Length-prefixed binary, written with `DataOutputStream`:

```
UTF   display name
i32   width
i32   height
i64   source size in bytes
i64   captured-at, epoch millis
```

## Why it is shaped this way

**Three sections, not one.** The grid needs a 384px thumbnail, not a 12MP
frame. Separate sections mean drawing the gallery decrypts about 30KB per
photo instead of several megabytes.

**A plaintext header.** It holds only three lengths, a version and a
timestamp — nothing that identifies the picture. Everything that could (the
original filename, its dimensions, its size) is in the sealed metadata section.
Keeping the lengths readable is what lets the gallery recognise a corrupted
file and skip it instead of falling over, and lets the reader seek straight to
the section it wants.

**A CRC over the header.** Not a security control — GCM already authenticates
every byte that matters. It is there so a truncated or garbled file is
diagnosed as damaged rather than surfacing as a decryption failure, which would
otherwise look identical to a wrong passcode.

**Per-section AAD.** Without it, a section could be lifted from one file and
dropped into the matching slot of another, or the image and thumbnail of the
same file could be swapped. Binding each section's tag to its role makes any
such move fail. `VaultFormatTest` crafts exactly that file — sealed image bytes
under a valid CRC-correct header claiming to be the thumbnail — and asserts the
reader rejects it.

**A fresh nonce per section per write.** Importing the same photo twice
produces entirely different files. Identical ciphertext would leak that two
entries hold the same picture.

## What is deliberately not stored

Photos are stored at full resolution. An upright JPEG keeps its own
compressed data, with the metadata segments cut out by `JpegMetadata` — no
decode, no re-encode, nothing lost. Anything else (HEIC, PNG, or a JPEG whose
EXIF says it needs rotating) is decoded, turned upright and re-encoded at full
size, which costs one generation of quality and is the price of getting the
rotation into the pixels before the tag describing it goes away.

On that second path, the re-encode is also what removes the metadata. Nothing from
the original file's metadata survives that: no GPS coordinates, no capture
time, no camera make, model or serial, no lens data, and no camera-embedded
preview thumbnail. EXIF orientation is read before the re-encode and applied to
the pixels, because there is no EXIF left afterwards to carry it.

The stored `captured-at` is the import time, not the original capture time. The
capture time is part of what the owner is hiding.

## Forward compatibility

The version field is checked and an unknown version is refused outright rather
than guessed at. A version 2 that adds a section would add its length field
inside a longer header, which is why `headerLength` is in the header and why
section offsets are computed from it rather than hardcoded.

## Version 2: video

A video is the same container with two differences, and photos are still
written as version 1, byte for byte as before.

```
offset  size  contents
     0     4  magic, ASCII "FWL1"
     4     2  format version = 2
     6     2  header length = 40
     8     8  created-at, epoch millis
    16     4  thumbnail section length
    20     4  metadata section length
    24     8  media section length, u64
    32     4  chunk size in bytes (1 MiB)
    36     4  CRC-32 of bytes 0..35
```

The media length is 64 bits because a clip outgrows what a signed 32-bit
length can describe. And the media section is not one sealed blob but a run of
chunks:

```
chunk := nonce (12) || ciphertext (<= chunk size) || GCM tag (16)
```

A photo can be decrypted whole. A clip cannot: it does not fit in memory, and
GCM yields nothing trustworthy until the entire ciphertext has been processed,
so a single blob would allow neither streaming nor seeking. Chunked, a player
asks for a byte range and only the chunks covering it are decrypted.

Chunking gives up, for free, the guarantee that the pieces are the right ones
in the right order. Each chunk's additional authenticated data puts it back:

```
"fwl/chunk" || file id (16 random bytes) || chunk index (u64) || is-last (1 byte)
```

- the **file id** stops a chunk being lifted into another file under the same key;
- the **index** stops chunks being reordered;
- the **is-last** flag stops whole chunks being cut off the end, which would
  otherwise leave every remaining chunk individually valid.

The file id is stored in the sealed metadata record, so it is authenticated
too. The video metadata record is the photo one followed by:

```
i64   duration, millis
16    file id
```

`ChunkedMediaTest` asserts each of those three properties by doing the attack.

## The index

Folders, and the names and places the owner has given things, are not in the
`.fwl` files at all. They live in one small sealed file, `index.fwx`, in the
same directory: AES-256-GCM under the vault key, AAD `fwl/index`.

```
i32   format = 1
i32   folder count
        UTF id, UTF name, i64 created-at        (per folder)
i32   item count
        UTF item id, UTF name or "", UTF folder id or ""   (per item)
```

Keeping this out of the media files means renaming or moving something
rewrites a few hundred bytes rather than a file that may be gigabytes, and it
means none of this changed how photos are stored. Losing the index loses the
organisation and nothing else: every item falls back to unfiled, under the
name it was imported with.
