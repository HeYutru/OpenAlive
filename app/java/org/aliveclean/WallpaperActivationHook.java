package org.aliveclean;

import android.app.Application;
import android.content.*;
import android.os.Build;
import de.robv.android.xposed.*;

/** Activation receipt for the wallpaper process.
 *
 *  The home page lamp used to be fed only by SystemUI, so the ColorOS 16 path — which
 *  deliberately never injects SystemUI — could never light it up even while Vector had
 *  loaded the module. The wallpaper process is the one process this build really hooks
 *  there, so it is the honest place to report from. Same receipt shape, same provider
 *  method; only the accepted caller list gained this package. */
final class WallpaperActivationHook {
    private static boolean registered;
    static void install(){
        XposedHelpers.findAndHookMethod(Application.class,"attach",Context.class,new XC_MethodHook(){
            @Override protected void afterHookedMethod(MethodHookParam call){
                Context context=(Context)call.thisObject;
                if(!"com.oplus.wallpapers".equals(context.getPackageName())||registered)return;
                registered=true;
                BroadcastReceiver receiver=new BroadcastReceiver(){
                    @Override public void onReceive(Context c,Intent intent){ModuleActivation.announce(context);}
                };
                IntentFilter filter=new IntentFilter(ModuleActivation.QUERY);
                if(Build.VERSION.SDK_INT>=33)context.registerReceiver(receiver,filter,Context.RECEIVER_EXPORTED);
                else context.registerReceiver(receiver,filter);
                ModuleActivation.announce(context);
            }
        });
    }
    private WallpaperActivationHook(){}
}
