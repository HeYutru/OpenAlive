package org.aliveclean;

import de.robv.android.xposed.XposedBridge;

/** One place that decides whether a process may receive a hook at all.
 *
 *  Four persisted switches, all readable without a Context so they work on the very first
 *  line of handleLoadPackage and can therefore stop every hook, including the passive ones:
 *
 *  - persist.openalive.hookoff     emergency kill switch (1 = install nothing, anywhere)
 *  - persist.openalive.safemode    safe mode, defaults to on for ColorOS 16 / Android 16
 *  - persist.openalive.full        permanent unlock (1 = always, no expiry)
 *  - persist.openalive.full_from / full_until   the 60-minute trial window
 *
 *  The trial window is deliberately belt-and-braces:
 *
 *  1. It expires on wall-clock time, so nothing has to stay alive to close it.
 *  2. It is clamped to one hour, so a mistyped or hostile value cannot become permanent.
 *  3. It does NOT survive a reboot. The gate compares full_from against the wall-clock
 *     instant this boot started (now minus SystemClock.elapsedRealtime). A window opened
 *     in a previous boot is ignored, so a forced restart always comes back in safe mode.
 *     This is what stops "armed at minute 59, reboot, SystemUI crashes during boot, boot
 *     loop" from ever starting: the boot that would loop never installs the hook. */
final class HookGate {
    static final String SAFE_MODE="persist.openalive.safemode";
    static final String HOOK_OFF="persist.openalive.hookoff";
    static final String FULL="persist.openalive.full";
    static final String FULL_UNTIL="persist.openalive.full_until";
    static final String FULL_FROM="persist.openalive.full_from";

    /** Longest window the gate will honour, in seconds. */
    static final long MAX_WINDOW=60L*60L;
    /** A few seconds of slack for the clock being stepped during the window. */
    private static final long WINDOW_SLACK=300L;
    /** Slack when deciding whether full_from predates the current boot. */
    private static final long BOOT_SLACK=180L;

    private static boolean reportedOff,reportedSafe,reportedServer;

    static String property(String key,String fallback){
        try{
            Class<?> systemProperties=Class.forName("android.os.SystemProperties");
            Object value=systemProperties.getMethod("get",String.class,String.class).invoke(null,key,fallback);
            return value==null?fallback:value.toString();
        }catch(Throwable unavailable){return fallback;}
    }

    /** Numeric property read that can never throw and never returns a negative number. */
    static long number(String key,long fallback){
        String raw=property(key,"").trim();
        if(raw.isEmpty())return fallback;
        try{
            long value=Long.parseLong(raw);
            return value>=0?value:fallback;
        }catch(NumberFormatException garbage){return fallback;}
    }

    static boolean hookOff(){return "1".equals(property(HOOK_OFF,"0").trim());}

    /** Explicit property wins; otherwise every unverified vendor build starts safe. */
    static boolean safeMode(){
        String value=property(SAFE_MODE,"").trim();
        if("1".equals(value))return true;
        if("0".equals(value))return false;
        return BuildKind.unverifiedVendor();
    }

    /** Wall-clock second at which this boot started, or 0 when it cannot be derived. */
    private static long bootEpochSeconds(){
        try{
            long now=System.currentTimeMillis()/1000L;
            long up=android.os.SystemClock.elapsedRealtime()/1000L;
            return now>up?now-up:0;
        }catch(Throwable unavailable){return 0;}
    }

    /** True only for a window that is still running, is at most an hour long, and was
     *  opened during this boot. Any doubt resolves to false, i.e. to safe mode. */
    static boolean windowActive(){
        long from=number(FULL_FROM,0);
        long until=number(FULL_UNTIL,0);
        if(from<=0||until<=0)return false;
        long now=System.currentTimeMillis()/1000L;
        if(until<=now)return false;
        if(until-from>MAX_WINDOW+WINDOW_SLACK)return false;
        long boot=bootEpochSeconds();
        if(boot<=0)return false;
        if(from<boot-BOOT_SLACK)return false;
        return true;
    }

    static boolean fullMode(){
        if("1".equals(property(FULL,"0").trim()))return true;
        return windowActive();
    }

    /** Seconds left in the test window, 0 when closed, -1 when the permanent switch is on. */
    static long fullModeRemaining(){
        if("1".equals(property(FULL,"0").trim()))return -1;
        if(!windowActive())return 0;
        long left=number(FULL_UNTIL,0)-System.currentTimeMillis()/1000L;
        return left>0?left:0;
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
