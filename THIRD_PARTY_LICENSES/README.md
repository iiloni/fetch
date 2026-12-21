# Third-party licenses

Assets bundled in Fetch under licenses other than the repository's MIT license.

| Asset | Where it lives | License | Source |
| --- | --- | --- | --- |
| Figtree (Regular, Medium, SemiBold, Bold) | `core/design/src/main/res/font/figtree_*.ttf` | SIL Open Font License 1.1, [`Figtree-OFL.txt`](Figtree-OFL.txt) | Static TTFs from [erikdkennedy/figtree](https://github.com/erikdkennedy/figtree) `fonts/ttf` |
| Bricolage Grotesque (SemiBold, Bold, ExtraBold) | `core/design/src/main/res/font/bricolage_grotesque_*.ttf` | SIL Open Font License 1.1, [`BricolageGrotesque-OFL.txt`](BricolageGrotesque-OFL.txt) | Static TTFs (default optical size) from [ateliertriay/bricolage](https://github.com/ateliertriay/bricolage) `fonts/ttf` |

The font files are unmodified apart from their file names, which Android resources require
to be lowercase. Each file also carries its copyright and license in its `name` table. Fetch
never downloads fonts at runtime.

The "Fetch" lettering (`app/src/main/res/drawable/fetch_lettering.xml`) is artwork outlined from
[Manrope](https://github.com/google/fonts/tree/main/ofl/manrope) ExtraBold, which is under the SIL
Open Font License 1.1. The font itself is not bundled.
