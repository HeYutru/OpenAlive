package org.aliveclean;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

/** Which wallpaper service this build should hand to the system picker.
 *
 *  An ambient-capable wallpaper is bound only while its package appears to hold the
 *  signature level AMBIENT_WALLPAPER permission. That answer is produced by our own
 *  system_server adapter, so it doubles as a runtime probe: ask the package manager the
 *  exact question WallpaperManagerService asks. Granted means the adapter is live and the
 *  ambient component will bind, i.e. lock screen and AOD pairing exist. Anything else - a
 *  scope without "android", the emergency kill switch, or a framework that moved the check
 *  - answers denied and the plain component is offered instead.
 *
 *  Choosing from the probe rather than from the build kind means the picker never offers a
 *  component the system is about to reject. Kept out of WallpaperPicker because
 *  tools/check_wallpaper_picker.py compiles that file in isolation against Android stubs. */
final class WallpaperTarget {
    private static final String AMBIENT="android.permission.AMBIENT_WALLPAPER";
    private WallpaperTarget(){}
    static ComponentName of(Context context){
        return new ComponentName(context,ambientReady(context)?CleanWallpaper.class:CleanWallpaperSafe.class);
    }
    static boolean ambientReady(Context context){
        try{
            return context.getPackageManager().checkPermission(AMBIENT,context.getPackageName())
                    ==PackageManager.PERMISSION_GRANTED;
        }catch(Throwable unavailable){return false;}
    }
}
