# Adding ads to a Godot Android game (AdMob)

Read the whole skill before you start. Ads touch the user's AdMob account and money, and a mistake can get the account banned. Go slowly, use test ads, and tell the user plainly what works and what does not.

## 1. What ads need (check this first)

- **A Godot Android plugin.** The maintained one is the Poing Studios "godot-admob-plugin" (GitHub: poingstudios/godot-admob-plugin, docs at poingstudios.github.io/godot-admob-plugin). It needs **Godot 4.5 or newer**; check the studio's version with `godot --version`.
- **A Gradle build** instead of the plain export. Plugins (the v2 plugin system of Godot 4.2+) only work in a Gradle build. The plugin asks for minSdk 24 and compileSdk 35 or newer.
- **Internet on the studio for Gradle.** A Gradle build downloads Gradle itself from `services.gradle.org`, plus libraries from Google's Maven (`dl.google.com`, `maven.google.com`) and Maven Central (`repo.maven.apache.org`). Test this before anything else:
  ```bash
  for u in https://services.gradle.org/distributions/ https://dl.google.com/dl/android/maven2/index.html https://repo.maven.apache.org/maven2/ https://plugins.gradle.org/m2/; do printf '%s ' "$u"; curl -s -o /dev/null -w '%{http_code}\n' --max-time 15 "$u"; done
  ```
  `000` means blocked. One tested studio (a sandbox with an allow-list) blocked `services.gradle.org` and `plugins.gradle.org`, so a Gradle build could not run there. If anything is blocked, stop. Tell the user which addresses must be allowed in their machine's network settings, or offer to build on GitHub Actions if GitHub is connected. Do not try to work around a blocked network.
- **The user's AdMob account** (admob.google.com): an App ID (`ca-app-pub-...~...`, with a `~`) and one ad unit ID per ad (`ca-app-pub-.../...`, with a `/`). These are not secrets, but they are the user's. Ask for them only when the user wants real ads. Until then, use the test IDs below.

## 2. Test IDs (use these until the game is finished)

Google's official test IDs for Android always show test ads and never risk the account:
- App ID: `ca-app-pub-3940256099942544~3347511713`
- Banner: `ca-app-pub-3940256099942544/6300978111`
- Interstitial: `ca-app-pub-3940256099942544/1033173712`
- Rewarded: `ca-app-pub-3940256099942544/5224354917`

Keep all IDs in one place (constants in an autoload such as `ads.gd`). Then switching to real IDs is a single change, made only when the user gives them and asks for it.

## 3. Steps

1. **Back up the working game**: `cp -r ~/aura-studio/projects/<game> ~/aura-studio/projects/<game>-before-ads`.
2. **Get the plugin** from its GitHub releases. Download the release zip `poing-godot-admob-v*.zip` and extract it into the project root, so its files land in `res://addons/`. Then download the Android library zip that matches the Godot version (`android-template-v<godot version>.zip`, also in the plugin's releases) into `res://addons/admob/android/bin/`.
   - In the editor this is a menu item ("AdMob Manager > Android > Download & Install"). Headless, you do it with curl and unzip.
   - List the files after extracting (`find addons -maxdepth 4 | head -50`). Do not guess paths.
3. **Read the plugin's own files** before writing code. Its README, `plugin.cfg` and the `.gd` files in `addons/admob/` hold:
   - the exact class names;
   - the project-setting names for the App ID: in the editor that is Project Settings > General > Admob > Android, "Enabled" and "App Id". Find the key with `grep -rn "admob" addons/admob/*.gd addons/admob/**/*.gd | grep -i setting`.
   Versions change. Trust these files over this skill and over memory.
4. **Enable the plugin** in project.godot:
   ```
   [editor_plugins]
   enabled=PackedStringArray("res://addons/admob/plugin.cfg")
   ```
   Use the real path of its `plugin.cfg`. Set the App ID project setting to the test App ID.
5. **Install the Android build template.** In the editor this is "Project > Install Android Build Template"; it creates `res://android/build`. Headless, Godot does it during an export with `--install-android-build-template`, for example:
   ```
   --install-android-build-template --export-debug "Android" ~/aura-studio/out/game-ads.apk
   ```
6. **Turn on the Gradle build** in export_presets.cfg: `gradle_build/use_gradle_build=true`. Keep the other options from the godot-games skill. If the plugin's docs name a min SDK, add `gradle_build/min_sdk="24"` (or what they say).
7. **Write the ad code** in an autoload `ads.gd`, with the class names checked in step 3. The plugin's samples use:
   - Start: `MobileAds.initialize()` once, at game start.
   - Banner: `var ad_view := AdView.new(BANNER_ID, AdSize.BANNER, AdPosition.TOP)`, then `ad_view.load_ad(AdRequest.new())`.
   - Interstitial:
     - `InterstitialAdLoader.new().load(INTERSTITIAL_ID, AdRequest.new(), callback)`;
     - the callback is an `InterstitialAdLoadCallback` with `on_ad_loaded` (it receives the `InterstitialAd`) and `on_ad_failed_to_load`;
     - later, `interstitial_ad.show()`.
   - Rewarded:
     - `RewardedAdLoader.new().load(REWARDED_ID, AdRequest.new(), callback)` with a `RewardedAdLoadCallback`;
     - show it with a listener: `OnUserEarnedRewardListener` (its function receives the reward item with `amount` and `type`);
     - give the reward only inside that listener.
   - Consent (EU users): `UserMessagingPlatform`, `ConsentInformation`, `ConsentRequestParameters` and `ConsentForm` (`load_and_show_consent_form_if_required`). Ask for consent before loading ads.
   - Ads only exist on a phone. Guard every call with `if OS.get_name() == "Android":`, so the game still runs and passes its self-test on the studio.
8. **Check and export:**
   - `--check-only` on every script, `--import`, then the self-test (skill godot-games, section 7);
   - then the export from step 5, with timeout 1800 (the first Gradle build downloads a lot).
   - Read the Gradle errors carefully. A "Could not resolve" or download error means network or repository trouble; it is not your code.
9. **Send the APK** and say that it shows **test ads**. Real ads need the user's IDs, and real ads in a debug APK should not be used for anything but a quick check.

## 4. Rules that keep the user's AdMob account safe

- Never show real ads during development, and never tap your own real ads. Use the test IDs.
- Interstitials only at natural breaks: game over, between levels. Never during play, never at launch, at most one every 2 to 3 minutes.
- Rewarded ads only when the player chooses ("Watch an ad for an extra life"). Give exactly the reward promised.
- Banners must not cover buttons or the game. Leave space for them in the layout; a banner is about 50 dp high.
- Games for children have stricter ad rules. Ask the user who the game is for, and tell them that a children's game must be set up as such in AdMob.
- Publishing on the Play Store needs a privacy policy that mentions ads, plus a release-signed build (AAB). Tell the user; do not claim it is done.

## 5. Tell the user honestly

- If the Gradle build cannot run on their studio (a blocked network, an old Godot), say exactly why and what would fix it. Do not ship a build without ads and call it done.
- Say which parts you could not test there: ads only show on a real phone with internet. The user must install the APK and look.
