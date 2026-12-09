package org.aliveclean;

import android.app.WallpaperManager;
import android.content.ComponentName;
import de.robv.android.xposed.*;

/** Keeps this module's live wallpaper on the lock screen slot only.
 *
 *  Android 16's IWallpaperManager.setWallpaperComponent(ComponentName) is FLAG_SYSTEM, i.e.
 *  the home slot. With no wallpaper of its own the lock screen mirrors home, and AOD renders
 *  the lock slot's engine in ambient mode - so one engine ends up drawing home, lock and AOD.
 *  That is exactly the reported chain: change the home wallpaper and the lock screen follows,
 *  change the lock wallpaper and home follows.
 *
 *  Rewriting {@code which} to FLAG_LOCK at the entry points breaks it: the home slot keeps the
 *  user's own wallpaper, the lock slot and AOD share our engine, and the two sides stop
 *  following each other. A home slot that this build already occupied has to be replaced once
 *  by the user with an ordinary photo; nothing here touches it, because clearing it would throw
 *  away the wallpaper the user picked.
 *
 *  Switch: persist.openalive.lockonly, default 1 (on). Set to 0 to restore the framework's own
 *  both-or-home behaviour without uninstalling anything. */
final class LockOnlyWallpaper {
    static final String SWITCH="persist.openalive.lockonly";
    private static final String OWN="org.aliveclean";
    private static boolean reported;

    static void install(ClassLoader loader){
        Class<?> host=XposedHelpers.findClassIfExists(
                "com.android.server.wallpaper.WallpaperManagerService",loader);
        if(host==null){
            XposedBridge.log("AliveClean: WallpaperManagerService absent, lock-only pinning off");
            return;
        }
        int armed=0;
        // Two-argument-name convenience entry points go through the four argument overload, and
        // the four argument overload goes through setWallpaperDescriptionInternal. Pinning the
        // overload covers every caller, including the framework's own internal ones.
        try{
            XposedHelpers.findAndHookMethod(host,"setWallpaperComponent",ComponentName.class,
                    String.class,int.class,int.class,new XC_MethodHook(){
                @Override protected void beforeHookedMethod(MethodHookParam call){
                    if(!enabled()||!ours(call.args[0]))return;
                    pin(call);
                }
            });
            armed++;
        }catch(Throwable unavailable){
            XposedBridge.log("AliveClean: lock-only pin unavailable on setWallpaperComponent: "+unavailable);
        }
        // Android 14+ route used by the system wallpaper picker; the component travels inside a
        // WallpaperDescription, so it has to be pulled out before the check.
        Class<?> description=XposedHelpers.findClassIfExists("android.app.wallpaper.WallpaperDescription",loader);
        if(description!=null){
            try{
                XposedHelpers.findAndHookMethod(host,"setWallpaperComponentChecked",description,
                        String.class,int.class,int.class,new XC_MethodHook(){
                    @Override protected void beforeHookedMethod(MethodHookParam call){
                        if(!enabled()||!ours(componentOf(call.args[0])))return;
                        pin(call);
                    }
                });
                armed++;
            }catch(Throwable unavailable){
                XposedBridge.log("AliveClean: lock-only pin unavailable on setWallpaperComponentChecked: "+unavailable);
            }
        }
        XposedBridge.log("AliveClean: lock-only wallpaper pin armed on "+armed+" entry point(s), which="+3);
    }

    private static void pin(XC_MethodHook.MethodHookParam call){
        int which=(Integer)call.args[2];
        if((which&WallpaperManager.FLAG_SYSTEM)==0)return;
        call.args[2]=WallpaperManager.FLAG_LOCK;
        if(!reported){
            reported=true;
            XposedBridge.log("AliveClean: live wallpaper pinned to FLAG_LOCK, home slot left alone");
        }
    }

    private static Object componentOf(Object description){
        try{return XposedHelpers.callMethod(description,"getComponent");}
        catch(Throwable unavailable){return null;}
    }

    private static boolean ours(Object component){
        return component instanceof ComponentName
                && OWN.equals(((ComponentName)component).getPackageName());
    }

    private static boolean enabled(){
        return "1".equals(HookGate.property(SWITCH,"1").trim());
    }

    private LockOnlyWallpaper(){}
}
