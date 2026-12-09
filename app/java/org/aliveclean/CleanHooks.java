package org.aliveclean;

import android.app.WallpaperInfo;
import android.os.Binder;
import android.os.Process;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Package-scoped wallpaper capability bridge. No checks run inside the render loop.
 *
 *  Every entry is routed through {@link HookGate} first, so a process that must not be
 *  touched is released before any hook is registered. The ColorOS 17 path stays
 *  byte-for-byte equivalent to upstream: the gate only answers false there when the
 *  user has asked for it (safe mode or the emergency kill switch).
 *
 *  Two hard rules this file exists to enforce:
 *
 *  1. Nothing thrown out of here may reach the host process. Installers are isolated one
 *     by one, and the whole route is wrapped again, because handleLoadPackage is called
 *     by the framework loader of SystemUI / system_server - an exception escaping it is
 *     a process-wide failure, i.e. a restart loop.
 *  2. The ambient-wallpaper permission adapter only answers the framework's own binding
 *     check (uid 1000) and this app's own probe. Answering every caller turned a one-line
 *     compatibility shim into a global permission bypass. */
public final class CleanHooks implements IXposedHookLoadPackage {
    private static boolean ambientHooked;
    private static boolean callerLogged;
    private static int appUid=-1;

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p){
        try{
            route(p);
        }catch(Throwable escaped){
            // Last gate. If this line is ever the reason SystemUI survives, the log says so.
            XposedBridge.log("AliveClean: load aborted in "
                    +(p==null?"unknown":p.packageName)+": "+escaped);
        }
    }

    private static void route(XC_LoadPackage.LoadPackageParam p){
        if(p==null)return;
        String packageName=p.packageName;
        boolean systemUi="com.android.systemui".equals(packageName);
        boolean systemServer="android".equals(packageName);
        boolean wallpapers="com.oplus.wallpapers".equals(packageName);
        if(!systemUi&&!systemServer&&!wallpapers)return;
        // Emergency kill switch: nothing at all is installed in any process.
        if(HookGate.hookOff()){HookGate.reportOff(packageName);return;}
        if(systemUi){
            if(!HookGate.systemUiAllowed()){HookGate.reportSafe(packageName);return;}
            XposedBridge.log("AliveClean: full mode armed for SystemUI, window left "
                    +(HookGate.fullModeRemaining()<0?"permanent":HookGate.fullModeRemaining()+"s"));
            // A missing method on an unverified build throws out of handleLoadPackage and
            // takes SystemUI down with it, which is the usual cause of a restart loop.
            // Every installer is therefore isolated: a build that lacks one entry point
            // loses that feature only.
            attempt("activation hook",ModuleActivationHook::install);
            attempt("clock fonts",()->ColorOsNativeClockFonts.install(p.classLoader));
            attempt("ambient bridge",()->{if(!ambientHooked){ambientBridge();ambientHooked=true;}});
            attempt("platform bridge",()->ColorOsBridge.install(p.classLoader));
            {if(Diagnostics.TRACE)XposedBridge.log("AliveClean: platform hooks v26 loaded in "+packageName);}
            return;
        }
        if(systemServer){
            if(!HookGate.systemServerAllowed()){HookGate.reportSafe(packageName);return;}
            attempt("ambient bridge",()->{if(!ambientHooked){ambientBridge();ambientHooked=true;}});
            // The home slot is FLAG_SYSTEM; pinning our component there is what made the lock
            // screen and AOD follow the home wallpaper.
            attempt("lock-only wallpaper",()->LockOnlyWallpaper.install(p.classLoader));
            // WallpaperManagerService checks this exact permission independently of
            // supportsAmbientMode(); the hook only answers that check.
            attempt("ambient permission adapter",()->{
                // The binding check lives in a different class from release to release:
                // IPackageManagerBase since 13, the impl class before that. Hook whichever
                // exists, and say which one landed - an adapter that silently missed is
                // indistinguishable from a wallpaper the picker refused.
                String[] candidates={
                    "com.android.server.pm.IPackageManagerBase",
                    "com.android.server.pm.PackageManagerService$IPackageManagerImpl",
                    "com.android.server.pm.PackageManagerService"
                };
                for(String name:candidates){
                    Class<?> host=XposedHelpers.findClassIfExists(name,p.classLoader);
                    if(host==null)continue;
                    try{
                        XposedHelpers.findAndHookMethod(host,"checkPermission",String.class,String.class,int.class,new XC_MethodHook(){
                            @Override protected void beforeHookedMethod(MethodHookParam call){
                                if(!"android.permission.AMBIENT_WALLPAPER".equals(call.args[0]))return;
                                if(!"org.aliveclean".equals(call.args[1]))return;
                                // Two identities may be answered: the framework's own binding
                                // check (system_server, uid 1000) and this app asking the same
                                // question on its own behalf to pick a component. Anyone else
                                // is left to the real package manager.
                                int caller=Binder.getCallingUid();
                                if(caller!=Process.SYSTEM_UID&&caller!=appUid(p.classLoader)){
                                    if(!callerLogged){
                                        callerLogged=true;
                                        XposedBridge.log("AliveClean: ambient permission asked by uid "+caller+", left to PackageManager");
                                    }
                                    return;
                                }
                                call.setResult(android.content.pm.PackageManager.PERMISSION_GRANTED);
                            }
                        });
                        XposedBridge.log("AliveClean: ambient permission adapter on "+name);
                        return;
                    }catch(Throwable unusable){
                        XposedBridge.log("AliveClean: ambient permission adapter cannot hook "+name+": "+unusable);
                    }
                }
                XposedBridge.log("AliveClean: ambient permission adapter unavailable on this framework");
            });
            {if(Diagnostics.TRACE)XposedBridge.log("AliveClean: platform hooks v26 loaded in "+packageName);}
            return;
        }
        if(!HookGate.wallpaperAllowed())return;
        attempt("wallpaper receipt",WallpaperActivationHook::install);
        attempt("apply policy",()->NativeClockApplyPolicy.install(p.classLoader));
        attempt("wallpaper clock fonts",()->ColorOsNativeClockFonts.install(p.classLoader));
        {if(Diagnostics.TRACE)XposedBridge.log("AliveClean: wallpaper hooks v26 loaded in "+packageName);}
    }

    private static void attempt(String label,Runnable action){
        try{
            action.run();
        }catch(Throwable unavailable){
            XposedBridge.log("AliveClean: "+label+" unavailable on this build: "+unavailable);
        }
    }

    /** uid of this module, resolved inside system_server so the app's own permission probe
     *  can be answered without opening the adapter to every caller. -1 when unresolvable,
     *  which simply narrows the adapter back to the framework's binding check. */
    private static int appUid(ClassLoader loader){
        if(appUid>=0)return appUid;
        try{
            Object manager=XposedHelpers.callStaticMethod(XposedHelpers.findClass("android.app.AppGlobals",loader),"getPackageManager");
            Object uid=XposedHelpers.callMethod(manager,"getPackageUid","org.aliveclean",0L,0);
            if(uid instanceof Integer&&(Integer)uid>=0)appUid=(Integer)uid;
        }catch(Throwable unresolved){appUid=-1;}
        return appUid;
    }

    private static void ambientBridge(){
        XposedHelpers.findAndHookMethod(WallpaperInfo.class,"supportsAmbientMode",new XC_MethodHook(){@Override protected void afterHookedMethod(MethodHookParam call){WallpaperInfo info=(WallpaperInfo)call.thisObject;if(info!=null&&"org.aliveclean".equals(info.getPackageName()))call.setResult(true);}});
    }
}
