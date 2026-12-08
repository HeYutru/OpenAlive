package org.aliveclean;

import android.app.WallpaperInfo;
import de.robv.android.xposed.*;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Package-scoped wallpaper capability bridge. No checks run inside the render loop.
 *
 *  Every entry is routed through {@link HookGate} first, so a process that must not be
 *  touched is released before any hook is registered. The ColorOS 17 path stays
 *  byte-for-byte equivalent to upstream: the gate only answers false there when the
 *  user has asked for it (safe mode or the emergency kill switch). */
public final class CleanHooks implements IXposedHookLoadPackage {
    private static boolean ambientHooked;
    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p){
        String packageName=p.packageName;
        boolean systemUi="com.android.systemui".equals(packageName);
        boolean systemServer="android".equals(packageName);
        boolean wallpapers="com.oplus.wallpapers".equals(packageName);
        if(!systemUi&&!systemServer&&!wallpapers)return;
        // Emergency kill switch: nothing at all is installed in any process.
        if(HookGate.hookOff()){HookGate.reportOff(packageName);return;}
        if(systemUi){
            if(!HookGate.systemUiAllowed()){HookGate.reportSafe(packageName);return;}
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
            // Verified against this phone's WallpaperManagerService and IPackageManagerBase Smali.
            // Binding checks this exact permission independently of supportsAmbientMode().
            attempt("ambient permission adapter",()->{
                Class<?> base=XposedHelpers.findClassIfExists("com.android.server.pm.IPackageManagerBase",p.classLoader);
                if(base!=null)XposedHelpers.findAndHookMethod(base,"checkPermission",String.class,String.class,int.class,new XC_MethodHook(){
                    @Override protected void beforeHookedMethod(MethodHookParam call){
                        if("android.permission.AMBIENT_WALLPAPER".equals(call.args[0])&&"org.aliveclean".equals(call.args[1]))call.setResult(android.content.pm.PackageManager.PERMISSION_GRANTED);
                    }
                });
                else XposedBridge.log("AliveClean: ambient permission adapter unavailable on this framework");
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
        try{action.run();}
        catch(Throwable unavailable){XposedBridge.log("AliveClean: "+label+" unavailable on this build: "+unavailable);}
    }

    private static void ambientBridge(){
        XposedHelpers.findAndHookMethod(WallpaperInfo.class,"supportsAmbientMode",new XC_MethodHook(){@Override protected void afterHookedMethod(MethodHookParam call){WallpaperInfo info=(WallpaperInfo)call.thisObject;if("org.aliveclean".equals(info.getPackageName()))call.setResult(true);}});
    }
}
