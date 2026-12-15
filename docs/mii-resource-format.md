# The Mii resource file, `CFL_Res.dat`

The models and textures 3DS titles draw Miis from. It is the one file of the shared data archive `0004009B00010202`. Titles load it whole at start-up and index it without checking, so every item must be there.

Sources: the layout was first published in [citra_system_archives](https://github.com/B3n30/citra_system_archives/blob/master/mii/mii-archive-format.md) (Weiyi Wang, GPL-2.0-or-later). This page states the same facts in our own words and adds what we found by running titles with test files. No code or text is taken from there. Writer and reader: `crates/zakuro-core/src/services/mii_resource/container.rs`.

All numbers are little-endian.

## File

| Offset | Type | Meaning |
|---|---|---|
| 0 | u16 | section count, 20 |
| 2 | u16 | 0x0509. TODO(unknown): probably a version |
| 4 | u32 × 20 | where each section starts, from the start of the file |

## Section

| Offset | Type | Meaning |
|---|---|---|
| 0 | u16 | item count N |
| 2 | u16 | size of the largest item in bytes |
| 4 | u32 × N | one word an item: bits 0-21 are where it starts, counted from the end of this table; bits 22-31 are 0, or 1 + the index of the item whose data this one uses (its own size is then 0) |
| 4 + 4N | u32 | where the last item ends, counted the same way |

Items follow, each padded to 4 bytes. An item may be empty.

| # | Items | Kind | Holds |
|---|---|---|---|
| 0 | 4 | model | beards |
| 1 | 264 | model | what a hair style wears (a ribbon, a clip); empty for most styles |
| 2 | 12 | model | faces |
| 3 | 264 | model | the skull under the hair |
| 4 | 1 | model | the card glasses are drawn on |
| 5 | 264 | model | hair |
| 6 | 12 | model | the canvas the eyes, eyebrows, mouth, mustache and mole are drawn on, one a face |
| 7 | 18 | model | the card a nose's lines are drawn on |
| 8 | 18 | model | noses |
| 9 | 132 | texture | the pictures for section 1; empty for most styles |
| 10 | 62 | texture | eyes |
| 11 | 24 | texture | eyebrows |
| 12 | 3 | texture | beards drawn on the skin |
| 13 | 12 | texture | wrinkles |
| 14 | 12 | texture | makeup |
| 15 | 9 | texture | glasses |
| 16 | 2 | texture | moles |
| 17 | 37 | texture | mouths |
| 18 | 6 | texture | mustaches |
| 19 | 18 | texture | a nose's lines |

Sections 1, 3 and 5 have two models for each of the 132 hair styles: 2 × style is the one titles were seen to draw. Found with test files: Mario Tennis Open draws it for a flipped and an unflipped Mii alike (so a flip is the title mirroring it), and Mario Golf: World Tour draws it too, under its cap. TODO(unknown): no title here was seen to draw 2 × style + 1. In a console's file it is the same hair with its top left out, so the built-in file takes it to be the hair as worn under a hat and makes it that way. A console's file leaves sections 1 and 9 empty for all but 14 styles, which is why they are read as things some hair styles wear. Sections 2 and 6 are indexed by the face shape, sections 7, 8 and 19 by the nose.

## Model item

Coordinates: x to the Mii's left, y up, z out of the face. The chin is near y = 0 and a head is about 54 units wide.

1. Section 2 only: three `vec3<f32>`, where the hair, the nose and glasses, and the beard go on this face.
2. Section 5 only: six `vec3<f32>`, three pairs of a hat's turn (Euler angles) and place. Mario Golf: World Tour places its cap by them (moving the place moves the cap). TODO(unknown): which of the three pairs it reads, and what the other two are for.
3. `u16` position count C (at most 256, indices are bytes), `u16` normal count (0, 1 or C), `u16` texture coordinate count (0, 1 or C), `u16` index list count (0 or 1).
4. C vertices: the position, three `s16` at 256 to the unit; then the normal, three `s16` at 256 to the unit, if there is one a position; then the texture coordinate, two `s16` at 8192 to one repeat of the picture, if there is one a position.
5. The one normal for all positions, if the normal count is 1. Then the one texture coordinate, if that count is 1.
6. If there is an index list: `u16` 4 (TODO(unknown): no other value seen; it is OpenGL's number for separate triangles), `u16` index count, then that many `u8`, three a triangle, counter-clockwise seen from outside.
7. Section 6 only: two bytes a triangle, the cells it covers of a 16 × 16 grid laid over the texture: first and last column (high and low half of the first byte), first and last row (second byte). TODO(unknown): what titles use it for, and the exact rounding: taking the cell each corner falls in reproduces 86 to 100% of a console's values, depending on the field.
8. Padding to 4 bytes.

A part that is not there (no hair) is an item with four zero counts after its floats.

The canvas's texture coordinates run up the face: v grows with y.

## Texture item

| Offset | Type | Meaning |
|---|---|---|
| 0 | u16 | width |
| 2 | u16 | height |
| 4 | u8 | levels, 1 |
| 5 | u8 | format |
| 6 | u8 | wrap across: 0 clamp, 1 repeat, 2 mirror |
| 7 | u8 | wrap up and down |
| 8 | | texels |

The texels are those of a picture as wide and high as the next powers of two (8 at least), with the real picture in its first columns and rows. They are stored in tiles of 8 × 8, left to right and row after row; inside a tile the bits of the column and the row interleave (Z order), as the 3DS's GPU reads textures.

Formats seen in use: 2 is opacity alone at 4 bits (two texels a byte, the first in the low half); 4 is brightness and opacity at 4 bits each (brightness in the high half); 10 is red, green, blue and opacity at 4 bits each (a `u16` with red highest). The public description lists the others: 0 I4, 1 I8, 3 A8, 5 IA8, 6 RG8, 7 RGB565, 8 RGB8, 9 RGB5A1, 11 RGBA8, 12 ETC1, 13 ETC1A4; none of them was tried here.

What a console's file uses, which the built-in one follows:

| Section | Size | Format | Wrap across |
|---|---|---|---|
| 10 eyes | 38 × 32 | 10 | clamp |
| 11 eyebrows | 36 × 32 | 2 | clamp |
| 12, 13 beards, wrinkles | 32 × 64 | 2 | mirror |
| 14 makeup | 32 × 64 | 10 | mirror |
| 15 glasses | 64 × 64 | 4 | mirror |
| 16 moles | 16 × 16 | 2 | clamp |
| 17 mouths | 44 × 32 | 10 | clamp |
| 18 mustaches | 32 × 64 | 2 | mirror |
| 19 a nose's lines | 64 × 64 | 2 | clamp |

A part that is "none" is a clear 8 × 8 texture. In a console's file the few pictures of section 9 that are there have format 0 and repeat both ways; the built-in file has only clear ones.

## How titles colour the textures

Found by running Mario Tennis Open with test textures of one channel each, on a test Mii with blue eyes and the third mouth colour:

- Opacity-only textures are filled with one colour: the hair's for eyebrows.
- Eyes: blue is filled with the Mii's eye colour, green with white, and a texel that is only opaque is black. Red came out black there and light blue in Mario Golf: World Tour, so the built-in eyes leave it at zero. TODO(unknown): what red is for.
- Mouths: red is filled with the Mii's mouth colour, green with a darker shade of it, blue with white, and a texel that is only opaque is black. Checked in Mario Tennis Open only.
- The first stored row of an eye, eyebrow or mouth picture is its top row.
- Eye and eyebrow pictures are drawn with the outer corner at the left of the picture for both eyes: the title mirrors one. A mouth is drawn as it is.
- Mustaches, glasses and what is drawn on the skin (sections 12 to 15) hold one half of the face and mirror it: the picture's right edge is the middle of the face, its left edge the outside. The first stored row is the top. For the pictures of sections 12 to 14 the face model's texture coordinates say where: u from 0 at the side of the face to 1 at its middle, v from 0 at the chin to 1 at the top.
- Makeup is drawn in its own colours. Glasses: brightness 1 is filled with the glasses' colour, brightness 0 is black, and opacity lets the face through (a tinted lens).
- Found with lopsided test pictures in Mario Tennis Open. TODO(unknown): a nose's lines (section 19) were not tried; the built-in file has only clear ones.
