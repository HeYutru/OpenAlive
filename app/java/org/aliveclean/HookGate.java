package org.aliveclean;

import de.robv.android.xposed.XposedBridge;

/** One place that decides whether a process may receive a hook at all.
 *
 *  Two independent switches, both readable without a Context so they work on the very
 *  first line of handleLoadPackage and can therefore stop every hook, including the
 *  passive ones:
 *
 *  - persist.openalive.hookoff   emergency kill switch (1 = install nothing, anywhere)
 *  - persist.openalive.safemode  safe mode, defaults to on for ColorOS 16 / Android 16
 *
 *  ColorOS 16 additionally hard-disables the SystemUI and system_server paths, because
 *  this module has never been verified against those processes on that build. Clearing
 *  safe mode does not re-open them. */
final class HookGate {
    static final String SAFE_MODE="persist.openalive.safemode";
    static final String HOOK_OFF="persist.openalive.hookoff";
    /** Full-feature test mode: "1" is permanent, FULL_UNTIL is an epoch-seconds window.
     *  The window is the bootloop escape: it expires on wall-clock time, so a device stuck
     *  in a restart loop comes back safe once the deadline passes, with no user action. */
    static final String FULL="persist.openalive.full";
    static final String FULL_UNTIL="persist.openalive.full_until";

    private static boolean reportedOff,reportedSafe,reportedServer;

    static String property(String key,String fallback){
        try{
            Class<?> systemProperties=Class.forName("android.os.SystemProperties");
            Object value=systemProperties.getMethod("get",String.class,String.class).invoke(null,key,fallback);
            return value==null?fallback:value.toString();
        }catch(Throwable unavailable){return fallback;}
    }

    static boolean hookOff(){return "1".equals(property(HOOK_OFF,"0").trim());}

    /** Explicit property wins; otherwise every unverified vendor build starts safe. */
    static boolean safeMode(){
        String value=property(SAFE_MODE,"").trim();
        if("1".equals(value))return true;
        if("0".equals(value))return false;
        return BuildKind.unverifiedVendor();
    }

    static boolean fullMode(){
        if("1".equals(property(FULL,"0").trim()))return true;
        String until=property(FULL_UNTIL,"").trim();
        if(until.isEmpty())return false;
        try{return Long.parseLong(until)>System.currentTimeMillis()/1000L;}
        catch(NumberFormatException expiredOrGarbage){return false;}
    }

    /** Seconds left in the test window, 0 when only the permanent switch is on. */
    static long fullModeRemaining(){
        if("1".equals(property(FULL,"0").trim()))return -1;
        String until=property(FULL_UNTIL,"").trim();
        if(until.isEmpty())return 0;
        try{long left=Long.parseLong(until)-System.currentTimeMillis()/1000L;return left>0?left:0;}
        catch(NumberFormatException expiredOrGarbage){return 0;}
    }

    static boolean systemUiAllowed(){return !hookOff()&&!safeMode()&&(!BuildKind.unverifiedVendor()||fullMode());}

    static boolean systemServerAllowed(){return !hookOff()&&!safeMode()&&(!BuildKind.unverifiedVendor()||fullMode());}

    static boolean wallpaperAllowed(){return !hookOff();}

    static synchronized void reportOff(String packageName){
        if(reportedOff)return;
        reportedOff=true;
        XposedBridge.log("AliveClean: hookoff is set; no hook installed in "+packageName);
    }

    static synchronized void reportSafe(String packageName){
        if(reportedSafe)return;
        reportedSafe=true;
        XposedBridge.log("AliveClean: ColorOS "+BuildKind.colorOsMajor()+" safe mode; "+packageName
                +" gets no hook, wallpaper features only");
    }

    private HookGate(){}
}
