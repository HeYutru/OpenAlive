package org.aliveclean;

/** Same renderer as {@link CleanWallpaper}, but declared without ambient support.
 *
 *  ColorOS accepts an ambient-capable live wallpaper only when the owning package holds
 *  the privileged AMBIENT_WALLPAPER permission; upstream satisfied that check with a
 *  system_server hook. ColorOS 16 must stay free of system process hooks, so this build
 *  advertises a plain live wallpaper there instead: applying works, the lock screen and
 *  AOD pairing are not offered. */
public final class CleanWallpaperSafe extends CleanWallpaper {
}
