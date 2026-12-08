package org.aliveclean;

import android.content.ComponentName;
import android.content.Context;

/** Which wallpaper service this build should hand to the system picker.
 *
 *  ColorOS binds an ambient-capable wallpaper only when its package holds the signature
 *  level AMBIENT_WALLPAPER permission; upstream satisfied that check with a system_server
 *  hook. On the ColorOS 16 path no system process is hooked, so the plain variant is used
 *  there instead: it applies normally and simply does not offer lock screen / AOD pairing.
 *  Kept out of WallpaperPicker because tools/check_wallpaper_picker.py compiles that file
 *  in isolation against Android stubs. */
final class WallpaperTarget {
    private WallpaperTarget(){}
    static ComponentName of(Context context){
        // ColorOS 16 stays on the plain component even though it is no longer "unverified":
        // ambient pairing needs the AMBIENT_WALLPAPER grant, and that only exists while the
        // system_server hook is installed, i.e. in full mode.
        boolean gated=BuildKind.colorOs16()||BuildKind.unverifiedVendor();
        boolean plain=gated&&!HookGate.fullMode();
        return new ComponentName(context,plain?CleanWallpaperSafe.class:CleanWallpaper.class);
    }
}
