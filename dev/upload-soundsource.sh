#!/bin/bash
# upload-soundsource.sh - mirror the meludia sound universe to vm06.
#
# Syncs audio/ + playlists/ (the on-demand fetch source) and manifests/
# (the package download indexes, built by dev/build-manifests.py) to
# eclabs-vm06-web:/var/kunden/webs/z11/www/soundsource.z11.de/.
# Resumable, safe to re-run any time; rsync only transfers the delta.
#
# Usage: bash dev/upload-soundsource.sh
{
rsync -a --no-o --no-g --info=progress2 /var/www/meludia-soundfiles/payload/www/audio/ eclabs-vm06-web:/var/kunden/webs/z11/www/soundsource.z11.de/audio/
echo "audio rc=$?"
rsync -a --no-o --no-g --info=progress2 /var/www/meludia-soundfiles/payload/www/playlists/ eclabs-vm06-web:/var/kunden/webs/z11/www/soundsource.z11.de/playlists/
echo "playlists rc=$?"
rsync -a --no-o --no-g --info=progress2 /var/www/meludia-soundfiles/manifests/ eclabs-vm06-web:/var/kunden/webs/z11/www/soundsource.z11.de/manifests/
echo "manifests rc=$?"
echo DONE
}
