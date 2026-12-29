#!/usr/bin/env python3
"""
Re-applies KiranChorati's changes on top of a fresh checkout of NuvioMedia/NuvioTV.

usage: python3 kiran/patch.py <path-to-nuvio-checkout>

"strict" edits are required for the app to work (India rows, login, build config):
if Nuvio changed the code they touch, this script FAILS the build with a clear message.
"soft" edits are cosmetic: if they no longer match, a warning is printed and the build continues.
"""
import glob
import os
import re
import shutil
import sys

ROOT = sys.argv[1]
# Which of KiranChorati's own TMDB rows (kiran/overlay/.../IndiaCatalog.kt) appear on Home:
#   "off"    - none: Home rows come from the addons, like stock Nuvio
#   "dubbed" - the addon rows, plus the "in Hindi" rows (films from other languages that have a Hindi version)
#   "all"    - only KiranChorati's own rows (Hindi, Marathi, "in Hindi", genres, "Trending on ..." services)
INDIA_ROWS = "dubbed"
INDIA_ROWS_ON_HOME = INDIA_ROWS == "all"
HERE = os.path.dirname(os.path.abspath(__file__))
J = "app/src/main/java/com/nuvio/tv/"
failures = []


def read(path):
    with open(os.path.join(ROOT, path), encoding="utf-8") as f:
        return f.read()


def write(path, text):
    with open(os.path.join(ROOT, path), "w", encoding="utf-8") as f:
        f.write(text)


def fail_or_warn(strict, msg):
    if strict:
        failures.append(msg)
        print(f"::error::{msg}")
    else:
        print(f"::warning::(cosmetic) {msg}")


def replace(path, old, new, strict=True, count=1, label=""):
    text = read(path)
    if old not in text:
        fail_or_warn(strict, f"{label or 'edit'}: expected code not found in {path}")
        return False
    write(path, text.replace(old, new, count))
    return True


def regex(path, pattern, repl, strict=True, label="", flags=0):
    text = read(path)
    new_text, n = re.subn(pattern, repl, text, count=1, flags=flags)
    if n != 1:
        fail_or_warn(strict, f"{label or 'edit'}: pattern not found in {path}")
        return False
    write(path, new_text)
    return True


# ---------------------------------------------------------------- 0. is the uploaded overlay complete?
import hashlib
manifest = os.path.join(HERE, "MANIFEST.txt")
if not os.path.exists(manifest):
    print("::error::kiran/MANIFEST.txt is missing, so the upload of the kiran folder is incomplete.")
    print("::error::Re-upload the whole kiran folder from KiranChorati-sync-repo.zip (in batches if GitHub limits the upload).")
    sys.exit(1)
if True:
    missing, damaged = [], []
    for line in open(manifest, encoding="utf-8"):
        line = line.strip()
        if not line:
            continue
        digest, rel = line.split("  ", 1)
        f = os.path.join(HERE, "overlay", rel)
        if not os.path.exists(f):
            missing.append(rel)
        elif hashlib.sha256(open(f, "rb").read()).hexdigest() != digest:
            damaged.append(rel)
    if missing or damaged:
        print(f"::error::kiran/overlay is incomplete or damaged: {len(missing)} files missing, {len(damaged)} different from the original.")
        for rel in (missing + damaged)[:12]:
            print(f"::error::  {rel}")
        print("::error::Re-upload the whole kiran folder from KiranChorati-sync-repo.zip (in batches if GitHub limits the upload).")
        sys.exit(1)
    print(f"overlay check ok ({sum(1 for _ in open(manifest))} files)")

# ---------------------------------------------------------------- 1. build config
B = "app/build.gradle.kts"
replace(B, 'applicationId = "com.nuvio.tv"', 'applicationId = "com.kiranchorati.tv"', label="applicationId")
replace(B, 'applicationId = "com.nuvio.app"', 'applicationId = "com.kiranchorati.app"', strict=False, label="playstore applicationId")
regex(B, r"versionCode = \d+",
      lambda m: 'versionCode = (project.findProperty("kiranVersionCode") as String?)?.toIntOrNull() ?: 1',
      label="versionCode")
regex(B, r'versionName = "[^"]*"',
      lambda m: 'versionName = (project.findProperty("kiranVersionName") as String?) ?: "1.0.0"',
      label="versionName")
regex(B, r'buildConfigField\("String", "GITHUB_OWNER",[^\n]*\)',
      lambda m: 'buildConfigField("String", "GITHUB_OWNER", "\\"${localProperties.getProperty("KIRAN_UPDATE_OWNER", "")}\\"")',
      label="update owner")
regex(B, r'buildConfigField\("String", "GITHUB_REPO",[^\n]*\)',
      lambda m: 'buildConfigField("String", "GITHUB_REPO", "\\"${localProperties.getProperty("KIRAN_UPDATE_REPO", "")}\\"")',
      label="update repo")
replace(B, 'namespace = "com.nuvio.tv"',
        'namespace = "com.nuvio.tv"\n    lint { checkReleaseBuilds = false; abortOnError = false; checkDependencies = false }',
        label="lint off")

# ---------------------------------------------------------------- 2. app name
for f in glob.glob(os.path.join(ROOT, "app/src/main/res/values*/strings.xml")):
    rel = os.path.relpath(f, ROOT)
    t = read(rel)
    t2 = re.sub(r'(<string name="app_name"[^>]*>)[^<]*(</string>)', r"\1KiranChorati\2", t)
    if t2 != t:
        write(rel, t2)

# ---------------------------------------------------------------- 3. theme (saffron on warm black), made the default
palette = '''    // KiranChorati signature palette: saffron accent on warm near-black, with a bright focus ring.
    val Amber = ThemeColorPalette(
        secondary = Color(0xFFFF9F1C),
        secondaryVariant = Color(0xFFE07B00),
        onSecondary = Color(0xFF1A0F00),
        onSecondaryVariant = Color(0xFF1A0F00),
        focusRing = Color(0xFFFFF3DD),
        focusBackground = Color(0xFF2B1B08),
        background = Color(0xFF090807),
        backgroundElevated = Color(0xFF141110),
        backgroundCard = Color(0xFF1C1815),
        surface = Color(0xFF181513),
        surfaceVariant = Color(0xFF26211D),
        panel = Color(0xFF141110),
        field = Color(0xFF1F1B18),
        menu = Color(0xFF181513),
        modal = Color(0xFF141110)
    )

'''
tc = read(J + "ui/theme/ThemeColors.kt")
start = tc.find("    val Amber = ThemeColorPalette(")
end = tc.find("    val Rose = ThemeColorPalette(")
if start < 0 or end < start:
    fail_or_warn(False, "Amber palette block not found in ThemeColors.kt")
else:
    write(J + "ui/theme/ThemeColors.kt", tc[:start] + palette + tc[end:])

for f in ["domain/model/ThemeAccess.kt", "MainActivity.kt",
          "ui/screens/settings/ThemeSettingsViewModel.kt", "ui/theme/Theme.kt",
          "ui/screens/profile/ProfileSelectionViewModel.kt"]:
    t = read(J + f)
    if "AppTheme.WHITE" not in t and "ThemeColors.White }" not in t:
        fail_or_warn(False, f"default theme not found in {f}")
        continue
    t = t.replace("AppTheme.WHITE", "AppTheme.AMBER").replace("staticCompositionLocalOf { ThemeColors.White }",
                                                               "staticCompositionLocalOf { ThemeColors.Amber }")
    write(J + f, t)

# ---------------------------------------------------------------- 4. sign-in: email + password form, no first-launch gate
replace(J + "data/local/ServerConfigurationStore.kt",
        "capabilities = ServerCapabilities(\n            emailPasswordAuth = false,",
        "capabilities = ServerCapabilities(\n            emailPasswordAuth = true,",
        label="email/password sign-in")
AVM = J + "ui/screens/account/AccountViewModel.kt"
replace(AVM, "get() = serverConfiguration.isCustom && serverConfiguration.capabilities.emailPasswordAuth",
        "get() = serverConfiguration.capabilities.emailPasswordAuth", label="email form switch")
replace(AVM,
        "            else -> R.string.account_error_unexpected\n        }\n        return context.getString(resId)",
        '            else -> R.string.account_error_unexpected\n        }\n'
        '        val text = context.getString(resId)\n'
        '        // KiranChorati: show the real cause for unrecognised errors so they can be diagnosed.\n'
        '        return if (resId == R.string.account_error_unexpected) {\n'
        '            val detail = (e::class.java.simpleName + ": " + compactRaw).take(220)\n'
        '            "$text [$detail]"\n'
        '        } else {\n'
        '            text\n'
        '        }',
        strict=False, label="detailed sign-in errors")
main = J + "MainActivity.kt"
if regex(main, r"hasSeenAuthQrOnFirstLaunch == false &&\n(\s+)authState !is AuthState\.FullAccount &&",
         lambda m: "!KIRAN_SKIP_ACCOUNT_SETUP &&\n" + m.group(1) + "hasSeenAuthQrOnFirstLaunch == false &&\n"
                   + m.group(1) + "authState !is AuthState.FullAccount &&",
         strict=False, label="skip first-launch sign-in"):
    write(main, read(main).rstrip("\n") + "\n\nprivate const val KIRAN_SKIP_ACCOUNT_SETUP = true\n")

# ---------------------------------------------------------------- 5. India rows (built-in TMDB catalogs, shown first)
CR = J + "data/repository/CatalogRepositoryImpl.kt"
replace(CR, "import com.nuvio.tv.data.mediaserver.ServerCatalog\n",
        "import com.nuvio.tv.data.india.IndiaCatalog\nimport com.nuvio.tv.data.mediaserver.ServerCatalog\n",
        label="India import")
replace(CR, "    private val serverCatalog: ServerCatalog,\n",
        "    private val serverCatalog: ServerCatalog,\n    private val indiaCatalog: IndiaCatalog,\n",
        label="India injection (main constructor)")
# Nuvio's Hilt-injected constructor delegates to the main one, so it must pass the new parameter too.
replace(CR, "        serverCatalog: ServerCatalog,\n        profileManager: ProfileManager\n",
        "        serverCatalog: ServerCatalog,\n        indiaCatalog: IndiaCatalog,\n        profileManager: ProfileManager\n",
        label="India injection (Hilt constructor parameter)")
replace(CR, "        serverCatalog = serverCatalog,\n        activeProfileIdFlow = profileManager.activeProfileId,",
        "        serverCatalog = serverCatalog,\n        indiaCatalog = indiaCatalog,\n        activeProfileIdFlow = profileManager.activeProfileId,",
        label="India injection (constructor delegation)")
replace(CR, "        if (ServerCatalog.isServerAddon(addonBaseUrl)) return\n",
        "        if (ServerCatalog.isServerAddon(addonBaseUrl) || IndiaCatalog.isIndiaAddon(addonBaseUrl)) return\n",
        strict=False, label="skip India prefetch")
replace(CR, "        if (ServerCatalog.isServerAddon(addonBaseUrl)) {\n            val row = try {",
        '''        if (IndiaCatalog.isIndiaAddon(addonBaseUrl)) {
            val row = try {
                indiaCatalog.catalog(addonBaseUrl, addonId, addonName, catalogId, catalogName, type, skip, extraArgs)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "India catalog failed catalogId=$catalogId", error)
                emit(NetworkResult.Error(error.message ?: "Could not load this row"))
                return@flow
            }
            emit(NetworkResult.Success(row))
            return@flow
        }

        if (ServerCatalog.isServerAddon(addonBaseUrl)) {
            val row = try {''',
        label="India catalog fetch")

replace(J + "ui/screens/home/HomeViewModel.kt",
        "    internal val serverCatalog: ServerCatalog,\n",
        "    internal val serverCatalog: ServerCatalog,\n    internal val indiaCatalog: com.nuvio.tv.data.india.IndiaCatalog,\n",
        label="India in HomeViewModel")

if INDIA_ROWS_ON_HOME:
    replace(J + "ui/screens/home/HomeViewModelCatalogPipeline.kt",
            "            addonRepository.installedAddonsLoaded,\n            serverCatalog.addons\n"
            "        ) { installed, installedLoaded, servers ->\n"
            "            (installed.enabledAddons() + servers) to installedLoaded\n",
            "            addonRepository.installedAddonsLoaded,\n            serverCatalog.addons,\n            indiaCatalog.addons\n"
            "        ) { installed, installedLoaded, servers, india ->\n"
            "            // KiranChorati: Home shows only the India rows. The account's own addons still power streams and search.\n"
            "            (if (india.isNotEmpty()) india else KiranHomeRows.apply(installed.enabledAddons() + servers)) to installedLoaded\n",
            label="India rows in home pipeline")

if INDIA_ROWS == "off":
    replace(J + "ui/screens/home/HomeViewModelCatalogPipeline.kt",
            "            (installed.enabledAddons() + servers) to installedLoaded\n",
            "            // KiranChorati: hide rows named in kiran/.../KiranHomeRows.kt (for example TorBox)\n"
            "            KiranHomeRows.apply(installed.enabledAddons() + servers) to installedLoaded\n",
            label="hide unwanted Home rows")

if INDIA_ROWS == "dubbed":
    replace(J + "ui/screens/home/HomeViewModelCatalogPipeline.kt",
            "            addonRepository.installedAddonsLoaded,\n            serverCatalog.addons\n"
            "        ) { installed, installedLoaded, servers ->\n"
            "            (installed.enabledAddons() + servers) to installedLoaded\n",
            "            addonRepository.installedAddonsLoaded,\n            serverCatalog.addons,\n            indiaCatalog.addons\n"
            "        ) { installed, installedLoaded, servers, india ->\n"
            "            // KiranChorati: the addons' rows (minus hidden ones), then the built-in \"in Hindi\" rows\n"
            "            (KiranHomeRows.apply(installed.enabledAddons() + servers) + india) to installedLoaded\n",
            label="addon rows plus Hindi-dubbed rows")

UT = J + "ui/screens/home/HomeViewModelCatalogUtils.kt"
ut = read(UT)
anchor = "            catalogOrder.addAll(mergedOrder)\n        }\n    }\n}\n"
if ut.count(anchor) != 1:
    fail_or_warn(True, "India-first ordering: anchor not found in HomeViewModelCatalogUtils.kt")
else:
    ut = ut.replace(anchor, '''            catalogOrder.addAll(mergedOrder)
        }
    }
    pinIndiaRowsFirst(addons)
}

/** KiranChorati: pinned rows (the India rows, and names listed in KiranHomeRows) always lead Home, ahead of any saved/synced row order. */
private fun HomeViewModel.pinIndiaRowsFirst(addons: List<Addon>) {
    val pinnedKeys = addons
        .filter { !com.nuvio.tv.data.india.IndiaCatalog.isIndiaAddonId(it.id) }
        .flatMap { addon ->
            addon.catalogs
                .filter { KiranHomeRows.isPinned(addon, it) }
                .map { catalogKey(addonId = addon.id, type = it.apiType, catalogId = it.id) }
        }
    val indiaOnlyKeys = addons
        .filter { com.nuvio.tv.data.india.IndiaCatalog.isIndiaAddonId(it.id) }
        .flatMap { addon ->
            addon.catalogs.map { catalogKey(addonId = addon.id, type = it.apiType, catalogId = it.id) }
        }
    // pinned addon rows first, then the built-in India rows, then everything else
    val indiaKeys = pinnedKeys + indiaOnlyKeys
    if (indiaKeys.isEmpty()) return
    synchronized(catalogStateLock) {
        val indiaSet = indiaKeys.toSet()
        val head = indiaKeys.filter { it in catalogOrder }
        val rest = catalogOrder.filterNot { it in indiaSet }
        catalogOrder.clear()
        catalogOrder.addAll(head + rest)
    }
}
''')
    write(UT, ut)

# ---------------------------------------------------------------- 5b. look: boot animation + left sidebar by default
MAIN = J + "MainActivity.kt"
old_head = ("@Composable\ninternal fun StartupSplashOverlay(\n    showSplash: Boolean,\n"
            "    startupDestination: StartupDestination,\n    splashBackground: SplashBackground,\n"
            "    intro: LaunchAnimationState? = null,\n    onSplashHidden: () -> Unit\n) {\n")
new_head = old_head + """    // KiranChorati: keep the boot animation up just long enough to be seen on a normal launch.
    var holdBoot by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1700)
        holdBoot = false
    }
    StartupSplashOverlayBase(
        showSplash = showSplash || holdBoot,
        startupDestination = startupDestination,
        splashBackground = splashBackground,
        intro = intro,
        onSplashHidden = onSplashHidden
    )
}

@Composable
private fun StartupSplashOverlayBase(
    showSplash: Boolean,
    startupDestination: StartupDestination,
    splashBackground: SplashBackground,
    intro: LaunchAnimationState? = null,
    onSplashHidden: () -> Unit
) {
"""
if replace(MAIN, old_head, new_head, label="boot animation host"):
    replace(MAIN, "        val initialLaunch = remember { intro?.playing == true }\n",
            "        // Nuvio's own launch animation never runs now, so tell it that it is finished;\n"
            "        // otherwise it would keep the splash on screen for ever.\n"
            "        LaunchedEffect(Unit) { intro?.playing = false }\n"
            "        com.nuvio.tv.ui.components.KiranBootAnimation(modifier = modifier)\n"
            "        if (true) return\n"
            "        val initialLaunch = remember { intro?.playing == true }\n",
            label="boot animation")

regex(J + "data/local/LayoutPreferenceDataStore.kt",
      r"(prefs\[modernSidebarEnabledKey\] \?: prefs\[legacyModernSidebarEnabledKey\] \?: )false",
      lambda m: m.group(1) + "true",
      strict=False, label="left sidebar on by default")

replace(J + "data/local/LayoutPreferenceDataStore.kt",
        "enabled = prefs[cardDepthEnabledKey] ?: false,",
        "enabled = prefs[cardDepthEnabledKey] ?: true,",
        strict=False, label="glass cards on by default")

# ---------------------------------------------------------------- 5c. Hindi-content, India-only Home
HVM = J + "ui/screens/home/HomeViewModel.kt"
if INDIA_ROWS_ON_HOME:
    replace(HVM, "            observeCollections()\n",
            "            // KiranChorati: no synced collection rows on Home\n",
            strict=False, label="no synced collections on Home")
    replace(J + "ui/screens/home/HomeCatalogPrefetcher.kt",
            "val addons = addonRepository.getInstalledAddons().first().enabledAddons()",
            "val addons = emptyList<com.nuvio.tv.domain.model.Addon>() // KiranChorati: Home does not show addon rows, so do not pre-load them",
            strict=False, label="no addon row pre-fetch")

# skip the "choose your experience" and "choose your layout" screens
replace(MAIN, "                    val effectiveExperienceMode = mainUiPrefs.experienceMode\n"
              "                        ?: if (layoutChosen) ExperienceMode.ADVANCED else null\n",
        "                    val effectiveExperienceMode = mainUiPrefs.experienceMode ?: ExperienceMode.ADVANCED\n",
        strict=False, label="skip experience selection")
replace(MAIN, "                        layoutChosen -> Screen.Home.route\n"
              "                        else -> Screen.LayoutSelection.route\n",
        "                        else -> Screen.Home.route\n",
        strict=False, label="skip layout selection")

# Hindi audio by default (the interface and metadata stay in English). Changeable in Settings > Playback.
regex(J + "data/local/PlayerSettingsDataStore.kt",
      r"prefs\[preferredAudioLanguageKey\] \?: AudioLanguageOption\.DEVICE",
      lambda m: 'prefs[preferredAudioLanguageKey] ?: "hi"',
      strict=False, label="Hindi audio by default")

# ---------------------------------------------------------------- 6. new files and brand images
shutil.copytree(os.path.join(HERE, "overlay"), ROOT, dirs_exist_ok=True)
regex(J + "data/india/IndiaCatalog.kt", r'ROWS_MODE = "[a-z]+"', lambda m: f'ROWS_MODE = "{INDIA_ROWS}"', label="India rows mode")

if failures:
    print("\nKiranChorati patch no longer matches this version of Nuvio:")
    for m in failures:
        print("  -", m)
    print("Ask Claude to refresh kiran/patch.py for the latest Nuvio code.")
    sys.exit(1)
print("KiranChorati patch applied cleanly.")
