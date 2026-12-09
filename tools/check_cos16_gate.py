#!/usr/bin/env python3
"""Static proof that the ColorOS 16 path cannot reach a SystemUI hook.

Run: python3 tools/check_cos16_gate.py
Exit code 0 means every assertion held. No device required; this complements, and does
not replace, the on-device check described in docs/coloros16.md.
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
HOOKS = ROOT / "app/java/org/aliveclean/CleanHooks.java"
GATE = ROOT / "app/java/org/aliveclean/HookGate.java"
KIND = ROOT / "app/java/org/aliveclean/BuildKind.java"
STRINGS = ROOT / "app/res/values/strings.xml"
MANIFEST = ROOT / "app/AndroidManifest.xml"

failures = []


def check(condition, message):
    if not condition:
        failures.append(message)


def text(path):
    if not path.exists():
        failures.append("missing file: %s" % path)
        return ""
    return path.read_text(encoding="utf-8")


hooks = text(HOOKS)
gate = text(GATE)
kind = text(KIND)
strings = text(STRINGS)
manifest = text(MANIFEST)


def position(source, needle):
    index = source.find(needle)
    return index if index >= 0 else 10 ** 9


# 1. The kill switch must be evaluated before any install call in CleanHooks.
first_install = min(position(hooks, "ModuleActivationHook::install"),
                    position(hooks, "NativeClockApplyPolicy.install"),
                    position(hooks, "ColorOsBridge.install"),
                    position(hooks, "ColorOsNativeClockFonts.install"))
check(position(hooks, "HookGate.hookOff()") < first_install,
      "hookOff() must be checked before the first install call")
check("reportOff" in hooks, "kill switch must log through HookGate.reportOff")

# 2. SystemUI must consult systemUiAllowed() before installing anything.
start = hooks.find("if(systemUi){")
end = hooks.find("if(systemServer){")
check(start >= 0 and end > start, "systemui branch must be present")
systemui_block = hooks[start:end] if start >= 0 and end > start else ""
check("HookGate.systemUiAllowed()" in systemui_block,
      "systemui branch must consult HookGate.systemUiAllowed()")
check(systemui_block.find("HookGate.systemUiAllowed()") < systemui_block.find("ModuleActivationHook::install"),
      "systemui gate must run before ModuleActivationHook install")
check(systemui_block.find("HookGate.systemUiAllowed()") < systemui_block.find("ColorOsBridge.install"),
      "systemui gate must run before ColorOsBridge.install")

# 3. system_server must be gated as well (no non-essential hook on C16).
server_block = hooks[position(hooks, "boolean systemServer"):]
check("HookGate.systemServerAllowed()" in server_block,
      "system_server branch must consult HookGate.systemServerAllowed()")

# 4. Both gates must be hard-false on an unverified vendor build.
for method in ("systemUiAllowed", "systemServerAllowed"):
    match = re.search(r"static boolean %s\(\)\{(.*?)\}" % method, gate, re.S)
    check(match is not None, "HookGate.%s must exist" % method)
    if match:
        body = match.group(1)
        check("!BuildKind.unverifiedVendor()" in body,
              "%s must hard-disable unverified vendor builds" % method)
        check("!hookOff()" in body, "%s must honor the kill switch" % method)
        check("!safeMode()" in body, "%s must honor safe mode" % method)

# 5. ColorOS 16 detection must exist and cover the Android 16 fallback.
check("colorOs16()" in kind, "BuildKind.colorOs16 must exist")
check("SDK_INT==36" in kind, "BuildKind must fall back to Android 16 SDK 36")

# 6. Default scope must ship the four processes the transition path needs, and the
#    per-process gate remains the only thing that can keep one of them out.
scope = re.search(r'<string-array name="xposed_scope">(.*?)</string-array>', strings, re.S)
check(scope is not None, "xposed_scope array must exist")
if scope:
    items = re.findall(r"<item>(.*?)</item>", scope.group(1))
    check("com.android.systemui" in items,
          "default scope must contain com.android.systemui (screen-off transition)")
    check("android" in items,
          "default scope must contain android (AMBIENT_WALLPAPER binding adapter)")
    check("com.oplus.wallpapers" in items, "default scope must contain com.oplus.wallpapers")
    check("org.aliveclean" in items, "default scope must contain org.aliveclean")

# 7. The emergency console must be reachable from the module UI.
check("SafeModeActivity" in manifest, "SafeModeActivity must be declared")
check(".SafeModeActivity" in manifest, "SafeModeActivity must be declared with its short name")

# 8. The wallpaper component must be chosen from a live permission probe, so the picker
#    never offers an ambient wallpaper the system is about to refuse. Probe granted means
#    the system_server adapter is installed; denied keeps the plain component.
PICKER = ROOT / "app/java/org/aliveclean/WallpaperTarget.java"
SAFE_COMPONENT = ROOT / "app/java/org/aliveclean/CleanWallpaperSafe.java"
AMBIENT_XML = ROOT / "app/res/xml/wallpaper.xml"
PLAIN_XML = ROOT / "app/res/xml/wallpaper_nonambient.xml"
picker = text(PICKER)
check(text(AMBIENT_XML).find('android:supportsAmbientMode="true"') >= 0,
      "wallpaper.xml must stay ambient")
check(text(PLAIN_XML).find('android:supportsAmbientMode="false"') >= 0,
      "wallpaper_nonambient.xml must disable ambient mode")
check(SAFE_COMPONENT.exists(), "CleanWallpaperSafe must exist")
check(".CleanWallpaperSafe" in manifest, "CleanWallpaperSafe service must be declared")
check("@xml/wallpaper_nonambient" in manifest,
      "CleanWallpaperSafe must point at the non-ambient metadata")
check("ambientReady" in picker and "AMBIENT_WALLPAPER" in picker,
      "WallpaperTarget must probe AMBIENT_WALLPAPER instead of assuming a build kind")
check("PERMISSION_GRANTED" in picker and "CleanWallpaperSafe.class" in picker,
      "the probe must fall back to the plain component when it is not granted")
check("HookGate.fullMode()" not in picker,
      "the component choice must not depend on the trial window (probe is authoritative)")
check('"WallpaperPicker.component("' not in text(ROOT / "app/java/org/aliveclean/WallpaperPicker.java"),
      "the picker must stay free of build-specific dependencies (it is compiled in isolation)")
for ui in ("MainActivity", "VivoEditorActivity"):
    body = text(ROOT / ("app/java/org/aliveclean/%s.java" % ui))
    check("new ComponentName(this,CleanWallpaper.class)" not in body and "WallpaperTarget.of(this)" in body,
          "%s must resolve the wallpaper component through WallpaperTarget.of()" % ui)
check("org.aliveclean.CleanWallpaperSafe" in text(ROOT / "app/java/org/aliveclean/AppliedWallpaper.java"),
      "AppliedWallpaper must recognize the non-ambient component")

# 9. The activation lamp must be reachable without touching SystemUI: the wallpaper
#    process leaves the receipt instead, and the provider accepts that caller.
PROVIDER = ROOT / "app/java/org/aliveclean/NativeClockStatusProvider.java"
wallpaper_block = hooks[position(hooks, "if(!HookGate.wallpaperAllowed())return;"):]
check("WallpaperActivationHook::install" in wallpaper_block,
      "the wallpaper branch must install the activation receipt")
check(text(PROVIDER).find('!caller("com.oplus.wallpapers")') >= 0,
      "the provider must accept the wallpaper process as a module caller")

# 10. The full-feature path must stay opt-in and time-bounded, so a boot loop heals
#     itself instead of needing a reachable UI or adb.
check("fullMode()" in gate, "HookGate.fullMode must exist")
check("static boolean windowActive()" in gate and "System.currentTimeMillis()/1000L" in gate,
      "the test window must expire on wall-clock time")
for method in ("systemUiAllowed", "systemServerAllowed"):
    match = re.search(r"static boolean %s\(\)\{(.*?)\}" % method, gate, re.S)
    check(match is not None and "fullMode()" in match.group(1),
          "%s must consult the full-feature window" % method)
check("catch(Throwable unavailable)" in hooks,
      "each installer must be isolated so one missing method cannot kill the process")
check('"persist.openalive.full_until"' in text(ROOT / "app/java/org/aliveclean/RootBridge.java"),
      "the window deadline must be writable through the allowlisted root bridge")

# 11. The window must not survive a reboot, must be clamped to an hour, and must never be
#     honoured from a stale or malformed property pair. This is the forced-restart path:
#     arm at minute 59, pull the battery, and the next boot has to come up in safe mode.
check("persist.openalive.full_from" in gate and "persist.openalive.full_from" in
      text(ROOT / "app/java/org/aliveclean/RootBridge.java"),
      "the window start must be persisted through the allowlisted root bridge")
check("SystemClock.elapsedRealtime" in gate,
      "the gate must derive the boot instant without any process having to stay alive")
check("from<boot-BOOT_SLACK" in gate,
      "a window opened in a previous boot must be rejected")
check("until-from>MAX_WINDOW+WINDOW_SLACK" in gate,
      "a window longer than an hour must be rejected, so a typo cannot become permanent")
check("if(from<=0||until<=0)return false;" in gate,
      "a window without a start stamp must be rejected (fail closed)")
for name in ("armTrial", "armPermanent", "armSafe"):
    match = re.search(r"private void %s\(\)\{(.*?)\n    \}" % name, text(ROOT / "app/java/org/aliveclean/SafeModeActivity.java"), re.S)
    check(match is not None, "SafeModeActivity.%s must be present" % name)
    if match is not None and name != "armTrial":
        check("HookGate.FULL_FROM" in match.group(1),
              "%s must clear the window start stamp" % name)
check("HookGate.FULL_FROM,String.valueOf(from)" in text(ROOT / "app/java/org/aliveclean/SafeModeActivity.java"),
      "armTrial must stamp the window start")

# 12. The ambient adapter must survive a framework that moved its binding check, must say
#     which class it hooked, and must not become a global permission bypass.
check("com.android.server.pm.IPackageManagerBase" in hooks,
      "the adapter must try the Android 13+ binding class")
check("PackageManagerService$IPackageManagerImpl" in hooks,
      "the adapter must fall back to the older impl class")
check('"checkPermission",String.class,String.class,int.class' in hooks,
      "the adapter must hook the three-argument checkPermission")
check("caller!=Process.SYSTEM_UID&&caller!=appUid(" in hooks,
      "the adapter may only answer system_server and this app's own probe")
check("AliveClean: ambient permission adapter on " in hooks,
      "the adapter must log the class it hooked, or an unattached adapter looks like a rejected wallpaper")

if failures:
    print("COS16_GATE_FAILED checks=%d" % len(failures))
    for item in failures:
        print(" - " + item)
    sys.exit(1)

print("COS16_GATE_OK checks=12")
