# Traveler branding

Sources of the Traveler look: logo files and the palette they use. The look is
based on the Alacrity Education design (palette and fonts). The mark itself is
original work.

## Files

| File | Use |
| ---- | --- |
| `traveler-mark.svg` | Mark only, square, violet with one accent square. Favicon, authentik favicon, small spots. Readable at 16 px. |
| `traveler-logo.svg` | Mark and the word "Traveler" (Lexend Deca SemiBold, converted to paths, so it needs no font). Admin web header and login page, authentik logo. |
| `traveler-mark-white.svg` | White mark on a transparent background. Source of the Android launcher foreground and monochrome layer. |
| `traveler-app-icon.svg` | White mark on a #3F3170 square, 1024 x 1024. Source of the iOS app icon. |
| `traveler-flow-background.svg` | Plain `#FBFBFD` with a faint grid. Background of the authentik sign-in flow. |
| `build-logo.py` | Rebuilds `traveler-logo.svg` from the Lexend Deca font. |

The apps use copies of the logo files: `admin-web/public/` and the Android vector
drawables and iOS icon in `mobile/`. authentik uses the files in this folder
directly (`infra/test/compose.yaml` mounts them read-only, see
`infra/test/DEPLOY.md`, "Branding"). When the mark changes, change it here first
and update the copies. `traveler-flow-background.svg` is the calm background of
the authentik sign-in pages.

## Palette

| Role | Colour |
| ---- | ------ |
| Brand (primary) | `#3F3170` |
| Accent | `#6550A3` |
| Ink | `#16141F` (muted `#55525F`) |
| Surfaces | `#FBFBFD`, `#F2F2F6`, `#E4E4EC` (hairlines) |
| Success / warning / error | `#1F7A4D` / `#A85A00` / `#B3261E` |

Geometry is near-square (2 px radius on controls) and flat, with no shadows.

## Rebuilding the logo

```sh
python3 -m venv /tmp/brand-venv && /tmp/brand-venv/bin/pip install fonttools brotli
/tmp/brand-venv/bin/python build-logo.py "LexendDeca[wght].ttf" > traveler-logo.svg
```

`LexendDeca[wght].ttf` comes from the google/fonts repository
(`ofl/lexenddeca`). The mobile app icon PNG is rendered with
`rsvg-convert -w 1024 -h 1024 traveler-app-icon.svg`.

## Fonts and licence

Lexend and Lexend Deca are by the Lexend Project Authors and licensed under the
SIL Open Font License 1.1 (<https://openfontlicense.org>). Embedding them in
apps and in the logo outlines is allowed. The admin web app bundles them through
the `@fontsource-variable` packages and the mobile app as compose resources;
the licence text is in [`OFL.txt`](OFL.txt).
The logo files are Traveler's own and covered by the repository licence.

The mobile fonts (`mobile/shared/src/commonMain/composeResources/font/`) are static
instances of the variable Lexend and Lexend Deca fonts from the same source
(fontTools `instancer` at the weights in use, then `pyftsubset` to Latin,
Latin Extended-A/B and punctuation, which covers Romanian and English).
