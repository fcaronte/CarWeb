#!/bin/sh
# Rifà assets/demo.gif dai fotogrammi di questa cartella (PNG, in ordine di nome). Serve ffmpeg.
#   ./make-gif.sh [secondi-per-fotogramma [larghezza]]   (di serie 2.4 s e 820 px, la larghezza massima che GitHub mostra)
set -e
cd "$(dirname "$0")"
SEC=${1:-2.4}
W=${2:-820}
# una tavolozza per fotogramma: schermate diverse, ognuna con i suoi colori
ffmpeg -loglevel error -y -framerate "1/$SEC" -pattern_type glob -i '[0-9]*.png' \
  -vf "scale=$W:-1:flags=lanczos,split[a][b];[a]palettegen=stats_mode=single[p];[b][p]paletteuse=new=1:dither=sierra2_4a" \
  -loop 0 ../demo.gif
ls -l ../demo.gif
