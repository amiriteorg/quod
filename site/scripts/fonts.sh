#!/usr/bin/env bash
# Subset the site's one font, Inter, to Latin and write it as woff2 into public/assets/fonts/.
#
#   scripts/fonts.sh <inter-web-dir>
#
# <inter-web-dir>   is the web/ folder of an Inter 4 release (InterVariable.woff2)
#
# Needs fontTools (pyftsubset) with the Python `brotli` module for woff2 in and out.
set -euo pipefail

here="$(cd "$(dirname "$0")/.." && pwd)"
out="$here/public/assets/fonts"
inter="${1:?inter web dir}"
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
