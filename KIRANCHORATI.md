# KiranChorati (Android TV)

A personal, Netflix-style Android TV app built from the open-source Nuvio TV app (GPL-3.0, see NOTICE).
This repo does not contain Nuvio's code. It contains only KiranChorati's changes:

- `kiran/patch.py`: re-applies the changes onto Nuvio's code (name, saffron theme, email sign-in, India rows, update source)
- `kiran/overlay/`: new files and images copied over Nuvio's code (the India catalog, the boot animation, all icons, banners and wordmarks)
- `kiran/tools/make_brand.py`: regenerates every brand image (run it, then commit the result in `kiran/overlay/.../res`)
- `.github/workflows/build-apk.yml`: the automation

## How the automatic updates work
Every day at about 03:17 UTC, GitHub:
1. looks up the newest tag on NuvioMedia/NuvioTV and compares it with the one in your latest release notes ("Nuvio-upstream: ...");
2. if it is new, downloads Nuvio's code, runs `kiran/patch.py`, builds a signed release APK, and publishes a GitHub Release (`v1.0.<run number>`);
3. your Fire TV then offers the update in **Settings > About**, and it stays named KiranChorati.

You can also run it yourself: Actions > Build KiranChorati APK > Run workflow (leave the box blank for the newest Nuvio, or type a Nuvio tag).

## One-time setup (repository secrets)
Settings > Secrets and variables > Actions:
`NUVIO_SUPABASE_URL`, `NUVIO_SUPABASE_ANON_KEY`, `TMDB_API_KEY`, and the signing key `KIRAN_KEYSTORE_BASE64` + `KIRAN_KEYSTORE_PASSWORD`.
- The repo must be **public** (the app downloads updates without logging in).
- Without the saved signing key no release is published, because Android rejects updates signed with a different key.
  If the first run makes a one-off key it uploads it as the artifact `keystore-SAVE-THIS-PRIVATE`: copy its two files into those two secrets.

## When a daily run fails (red cross)
Nuvio changed code that a KiranChorati edit depends on. Your last good release keeps working; nothing breaks on the TV.
The failed step prints which edit no longer matches. Open a chat with Claude, attach this repo's `kiran/` folder and the error text, and ask it to refresh `kiran/patch.py`.
GitHub also pauses scheduled runs in repos with no activity for 60 days: if updates stop, open the Actions tab and click Enable.

## Files that are safe to ignore
Older copies of Nuvio's source in this repo (from earlier setups) are no longer used and can be deleted whenever you like.
