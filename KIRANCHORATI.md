# KiranChorati (Android TV)

A personal, Netflix-style Android TV app with India-first home rows. It signs in with your
Nuvio account (email and password) and plays through the addons on that account.

Built from the official open-source NuvioTV (GPL-3.0). See NOTICE.

## What changed from upstream
- Renamed to KiranChorati, new package id `com.kiranchorati.tv`, new icon, banner and wordmark
- Saffron-on-black theme set as the default, Modern home layout (hero banner and poster rows)
- New built-in India rows (data/india/IndiaCatalog.kt), loaded from TMDB and shown first on Home:
  Top 10 Movies/Shows in India, Trending in India, Bollywood Blockbusters, Indian Web Series,
  Tamil, Telugu, Malayalam, Kannada, Marathi, Bengali and Punjabi Cinema, Hindi and Tamil Series, New in Hindi
- Your own Nuvio addon catalogs still appear below the India rows
- Login, sync, addons and playback are unchanged from upstream

## Build the APK in the cloud (no Android Studio needed)
1. Create a **private** GitHub repo and push this folder to it (branch `main`).
2. Repo > Settings > Secrets and variables > Actions > New repository secret. Add:
   - `NUVIO_SUPABASE_URL`  = `https://api.nuvio.tv`
   - `NUVIO_SUPABASE_ANON_KEY` = the public `apikey` value you captured from nuvio.tv
   - `TMDB_API_KEY` = your TMDB key
3. Actions tab > "Build KiranChorati APK" > Run workflow. Takes roughly 15-30 minutes the first time.
4. Open the finished run and download the `KiranChorati-apk` artifact. Unzip it to get `KiranChorati.apk`.

## Signing (so updates install over the old version)
The first run has no keystore, so it makes a one-off key and uploads it as the artifact
`keystore-SAVE-THIS-PRIVATE`. To keep future builds signed with the same key, add two more secrets from it:
- `KIRAN_KEYSTORE_BASE64` = contents of `KIRAN_KEYSTORE_BASE64.txt`
- `KIRAN_KEYSTORE_PASSWORD` = contents of `PASSWORD.txt`
Then delete the keystore artifact. Without these, each build uses a new key and you must uninstall first.

## Install on the TV
Enable developer options and USB/network debugging, or use a "Send files to TV" / Downloader app, then sideload `KiranChorati.apk`.
Sign in with your Nuvio email and password (or the QR code option).

## Not verified
This was written without being able to compile Android code. The first cloud build may report a compile error;
paste the error log and it can be fixed quickly.
