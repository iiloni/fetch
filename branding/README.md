# fetch-brand-source

Brand source assets and design tokens for **Fetch** (Android browser).

## Structure

```text
fetch-brand/
├── stable/                     # Royal Iris (#5B55E6 -> #3E37BD -> #241F7D, diagonal)
│   ├── fetch-adaptive-background-stable.svg
│   ├── fetch-adaptive-foreground-stable.svg
│   ├── fetch-favicon-stable.svg
│   ├── fetch-icon-stable-small.svg
│   ├── fetch-icon-stable.svg
│   ├── fetch-maskable-stable.svg
│   └── fetch-stable-tokens.json
├── preview/                    # Shared Preview (#8C68FF -> #6044CF -> #3B2AA6, horizontal)
│   └── (same 7 files)
├── dev/                        # Shared Dev (#9AD6FA -> #69B3F4 -> #3C86EC, diagonal)
│   └── (same 7 files)
├── shared/
│   ├── fetch-adaptive-monochrome.svg
│   └── fetch-brand-tokens.json
├── specs/
│   └── fetch-brand-spec.md
└── validation/
    ├── fetch-brand-proof-sheet.png
    └── validate.py
```

## Quick Validation

```bash
python3 validation/validate.py
```
