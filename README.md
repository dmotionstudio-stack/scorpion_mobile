# Scorpion for Android

Scorpion's chat, voice and orb for Android phones. The AI model runs on the phone itself (llama.cpp through the Llamatik library), so chats and answers stay on the phone. The only time the app uses the internet is to download a model you choose, after showing you its size.

- **Chat** with a local model, answers streaming in with their formatting, with Stop, Copy, Listen, Share and Retry.
- **Several chats**, kept only on the phone: open, search, share or delete them (Menu → Chats). *About you* tells the model what to keep in mind; *Memory* sets how far back it reads.
- **Ask Scorpion** from other apps: share text to it, or select text and choose Ask Scorpion.
- **Voice**: tap the orb or Talk to speak; answers can be read aloud with the phone's own voice.
- **Models** (Menu → Models): Qwen3 4B (2.5 GB, best answers for phones with 8 GB or more), Qwen3 1.7B, Qwen2.5 1.5B, or any `.gguf` file on the phone.

## Build

The APK is built by GitHub Actions (`.github/workflows/android.yml`): every push makes a downloadable build artifact, and a tag like `android-v0.1.0` publishes it as a GitHub release. To build on your own computer you need JDK 17, the Android SDK (platform 35) and Gradle 8.14: `gradle assembleDebug`.

Written for a POCO X6 5G (Snapdragon 7s Gen 2, 12 GB). The desktop app and Scorpion OS live in the main `scorpion` repository.

## The orb and the humanoid

The orb screen is the same 3D orb and humanoid as Scorpion for desktop: `app/src/main/assets/orb/` holds `orb.js` and `humanoid.js` copied from the `scorpion` repository (`src/renderer/`) with the three.js files they need, drawn in a web view. The page is served from the app's own files and every other address is blocked, so the orb never uses the network. Orb by Sagar Tamang (MIT licence) and three.js (MIT licence): both licences are in `assets/orb/licenses/`. When the desktop orb changes, copy the two files over again.

Menu → *Orb screen* makes it fill the phone; *Look* switches between the orb and the humanoid; *Colour* changes the accent.

## Where the APK comes from

Each tag `android-v…` makes a GitHub release and, once the four Cloudflare R2 secrets (`R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUCKET`) are set in this repository, copies the APK to the website's bucket: scorpionai.tech/android offers it (a GitHub release holds files up to 2 GB; R2 has no such limit). See `docs/cloudflare-downloads.md` in the `scorpion` repository.

## Type and colour

The app is set in DM Serif Display (headings and the answers over the orb), IBM Plex Sans (reading) and IBM Plex Mono (labels and values), all under the SIL Open Font Licence: the font files and their licences are in app/src/main/assets/fonts/. There are six colour palettes (Ink, Paper, Moss, Dusk, Slate, Clay).
