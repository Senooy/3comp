# Where the built-in Mii parts come from

Titles draw Miis from the console's `CFL_Res.dat`. When the player has supplied none, Zakuroishi hands out one it makes itself: `crates/zakuro-core/src/services/mii_resource/`. The player's own file always wins (`system_archives::mii_data`).

**Licence.** Everything in that folder is original work of this project under the repository's MIT licence. There is no asset file: the models and textures are computed from the formulas in `shapes.rs` and `hair.rs` and the drawing calls in `mod.rs` each time. `cargo run -p zakuro-core --example mii_resource -- <file>` writes the result out.

**Rule.** Nothing of Nintendo's file is in the output or in this repository: no vertex, texel or transform value was copied, traced, resampled or fitted from it.

## What a console's file was used for

One was read locally, and never committed, to learn:

- the container layout, confirmed against the public description (`docs/mii-resource-format.md`), and that our writer reproduces a console's file byte for byte from its parsed items (the test `a_file_reads_and_writes_back_the_same`, with `MII_RESOURCE_REFERENCE` naming the file);
- how many items each section has, and each texture section's picture size, format and wrap;
- conventions, as ranges only: which way the axes point, that the chin is near y = 0, the rough size of a head, that triangles wind counter-clockwise;
- what the default Mii looks like in a title, to compare behaviour;
- what kind of part each index is. For this every part of the file was rendered to the screen once, a line of plain words was written for each (`docs/mii-resource-parts.md`), and the renders were deleted. The built-in parts were then made from those words and tuned only against renders of themselves, never side by side with, over, or measured against the console's.

## Where each part comes from

| Part | Source |
|---|---|
| Faces (12), back of the head, features' canvases | `shapes.rs` `Head`: a superellipsoid with a tapered jaw; the round head's sizes and each face's four numbers (`Head::face_shape`) chosen here from the words for that index |
| Places of nose, beard and hat on the head | computed from the head (`nose_place`, `beard_place`, `hat_place`); the hair's place is zero because the hair is modelled on the head. The hat's height over the crown was picked by eye so that Mario Golf: World Tour's cap clears our hair |
| Hair (132 styles, bare-headed and under a hat) | `hair.rs`: a layer over the round head down to a length at each point around it, with lumps and spikes for buns, tails and tufts; each style is a line of numbers chosen here from the words for that index |
| Noses (16 models) and what their lines are drawn on | `shapes.rs` `Nose`: half an ellipsoid with a narrowed bridge, four numbers a nose |
| Beards (3 models) | `shapes::beard`: lumps and a band over the jaw |
| Eye, eyebrow, mouth | one of each, the default Mii's, drawn in `mod.rs` from ellipses and strokes (`paint.rs`); every other index shares it |
| Everything else (mustaches, glasses, moles, wrinkles, makeup, beard pictures, nose lines, hair ornaments) | clear textures and empty models |

## Values that could not be chosen freely

These are fixed by how titles use the file, not by taste, so they match a console's file in kind:

- The item counts and the texture sizes, formats and wraps listed in the format page.
- The glasses card (section 4): titles stretch the glasses picture twice across a card and scale it themselves, so the card is a rectangle twice as wide as high around the origin. Ours is 60 × 30 with the picture twice across, which is what a console's is, corner for corner: a different size would draw glasses at a different size than the player set. It is four corners of a rectangle and no art, but it is the one model here that is not our own choice. The owner accepted this (2026-12-14).
- The overall size of the head, which has to fit the bodies and hats titles put it on. Ours was chosen as round numbers and checked by eye in two titles.
- How far the features' picture is stretched over the face (`CANVAS_SIDE`, `EYE_ROW`): titles place the eyes and mouth in the picture by their own formulas, so these two numbers were worked out from the public placement formulas for our head and then checked by eye against the default Mii in one title. They were not tuned further.

## Not from anywhere else

No third-party art, font or model is used. citra_system_archives (GPL-2.0-or-later) and the Wii U library's public decompilations were read for facts about the format only.
