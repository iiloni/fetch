# Third-party licenses

Assets bundled in Fetch under licenses other than the repository's MIT license.

| Asset | Where it lives | License | Source |
| --- | --- | --- | --- |
| Figtree (Regular, Medium, SemiBold, Bold) | `core/design/src/main/res/font/figtree_*.ttf` | SIL Open Font License 1.1, [`Figtree-OFL.txt`](Figtree-OFL.txt) | Static TTFs from [erikdkennedy/figtree](https://github.com/erikdkennedy/figtree) `fonts/ttf` |
| Bricolage Grotesque (SemiBold, Bold, ExtraBold) | `core/design/src/main/res/font/bricolage_grotesque_*.ttf` | SIL Open Font License 1.1, [`BricolageGrotesque-OFL.txt`](BricolageGrotesque-OFL.txt) | Static TTFs (default optical size) from [ateliertriay/bricolage](https://github.com/ateliertriay/bricolage) `fonts/ttf` |
| Dark Reader's engine | `core/engine/src/main/assets/extensions/darkpages/darkreader/darkreader.js` | MIT, [`DarkReader-MIT.txt`](DarkReader-MIT.txt) | `darkreader.js` from the npm package [darkreader](https://www.npmjs.com/package/darkreader) 4.9.135 |
| Dark Reader's site lists | `core/engine/src/main/assets/extensions/darkpages/darkreader/*.config` | MIT, as above | `src/config` in [darkreader/darkreader](https://github.com/darkreader/darkreader) 4.9.137 |
| Public Suffix List (top-level domains of its ICANN section) | `core/engine/src/main/kotlin/org/iloni/fetch/core/engine/PublicSuffixData.kt` | Mozilla Public License 2.0, [`MPL-2.0.txt`](MPL-2.0.txt) | [publicsuffix.org](https://publicsuffix.org/list/public_suffix_list.dat), at the version named in the file |

The font files are unmodified apart from their file names, which Android resources require
to be lowercase. Each file also carries its copyright and license in its `name` table. Fetch
never downloads fonts at runtime.

`PublicSuffixData.kt` is generated from the Public Suffix List and stays under its license, the
MPL 2.0; the rest of the module is MIT. Refresh it with `python3 -I scripts/update-public-suffixes.py`,
which downloads the current list, then run `./scripts/dev.sh test PublicSuffixes AddressResolver` and commit the result. Fetch
never downloads the list at runtime.

The "Fetch" lettering (`app/src/main/res/drawable/fetch_lettering.xml`) is artwork outlined from
[Manrope](https://github.com/google/fonts/tree/main/ofl/manrope) ExtraBold, which is under the SIL
Open Font License 1.1. The font itself is not bundled.

Dark Reader's files are unmodified; `scripts/tests/test_dark_pages.py` pins their hashes, and the
license ships beside them in the app. `detector.js` and `sites.js` next to them are Fetch's ports of
Dark Reader's `src/inject/detector.ts`, `src/utils/url.ts` and `src/generators/utils/parse.ts`
(4.9.137), under the same license.
