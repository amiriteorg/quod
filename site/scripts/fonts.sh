#!/usr/bin/env bash
# Subset the site's fonts to Latin and write them as woff2 into public/assets/fonts/.
#
#   scripts/fonts.sh <ebgaramond-dir> <inter-web-dir> <LibreBaskerville.ttf>
#
# <ebgaramond-dir>  holds "EBGaramond-Italic[wght].ttf"
#                   (https://github.com/google/fonts/tree/main/ofl/ebgaramond)
# <inter-web-dir>   is the web/ folder of an Inter 4 release (InterVariable.woff2)
# LibreBaskerville  is the app's bundled copy in Packages/QuodKit/Sources/QuodCore/Resources/Fonts
#
# Needs fontTools (pyftsubset) with the Python `brotli` module for woff2 in and out.
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
out="$here/public/assets/fonts"
garamond="${1:?ebgaramond dir}"
inter="${2:?inter web dir}"
baskerville="${3:?LibreBaskerville.ttf}"
mkdir -p "$out"

# Google Fonts' "latin" range, plus arrows, the end-of-proof square and the minus sign.
latin="U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+20AC,U+2122,U+2190-2193,U+2212,U+2215,U+220E,U+FEFF,U+FFFD"

# Only the OpenType features the site uses: kerning, ligatures and figure styles.
features="kern,liga,clig,calt,ccmp,locl,mark,mkmk,lnum,onum,pnum,tnum,case,frac,sups,ordn"

subset() { # <source> <dest> <unicodes> [extra args...]
  local src="$1" dest="$2" unicodes="$3"
  shift 3
  pyftsubset "$src" --output-file="$out/$dest" --flavor=woff2 --unicodes="$unicodes" \
    --name-IDs='0,1,2,3,4,5,6,13,14' --no-hinting "$@"
}

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# Inter: one variable file for text and display. Weights 400-700 are kept, and the optical-size
# axis (14-32) is what turns Inter into Inter Display at large sizes.
fonttools varLib.instancer "$inter/InterVariable.woff2" wght=400:700 -o "$tmp/inter.ttf" -q
subset "$tmp/inter.ttf" inter-var.woff2 "$latin" --layout-features="$features"

# EB Garamond appears only in italic asides, so only the italic ships, pinned at 400.
fonttools varLib.instancer "$garamond/EBGaramond-Italic[wght].ttf" wght=400 -o "$tmp/italic.ttf" -q
subset "$tmp/italic.ttf" ebgaramond-italic.woff2 "$latin" --layout-features="$features"

# Libre Baskerville reserves its name, and a subset is a Modified Version under the OFL, so the
# digits-only subset is renamed "Quod Book Digits" (name IDs 1, 3, 4, 6, 16 and 17).
fonttools varLib.instancer "$baskerville" wght=400 -o "$tmp/baskerville.ttf" -q
subset "$tmp/baskerville.ttf" quod-book-digits.woff2 "U+0020,U+0030-0039" --layout-features='*'
python="$(head -1 "$(command -v pyftsubset)" | sed 's/^#!//')"
"$python" - "$out/quod-book-digits.woff2" <<'PY'
import sys
from fontTools.ttLib import TTFont
path = sys.argv[1]
font = TTFont(path)
names = font["name"]
if "STAT" in font:
    del font["STAT"]  # its axis names point at the removed instance names
for record in list(names.names):
    if record.nameID in (1, 3, 4, 6, 16, 17) or record.nameID >= 256:
        names.removeNames(nameID=record.nameID)
for name_id, value in ((1, "Quod Book Digits"), (3, "Quod Book Digits"), (4, "Quod Book Digits"),
                       (6, "QuodBookDigits")):
    names.setName(value, name_id, 3, 1, 0x409)
font.save(path)
PY

ls -l "$out"
