package org.aliveclean;

/** Read the vendor build identity without depending on any Xposed facility, so the
 *  value is available at the very first line of handleLoadPackage in every process. */
final class BuildKind {
    private static String property(String key){
        try{
            Class<?> systemProperties=Class.forName("android.os.SystemProperties");
            Object value=systemProperties.getMethod("get",String.class,String.class).invoke(null,key,"");
            return value==null?"":value.toString();
        }catch(Throwable unavailable){return "";}
    }
    private static int firstNumber(String value){
        if(value==null)return -1;
        for(int index=0;index<value.length();index++){
            if(!Character.isDigit(value.charAt(index)))continue;
            int end=index;
            while(end<value.length()&&Character.isDigit(value.charAt(end)))end++;
            try{return Integer.parseInt(value.substring(index,end));}catch(NumberFormatException invalid){return -1;}
        }
        return -1;
    }
    /** ColorOS major version, or -1 when the build does not advertise one. */
    static int colorOsMajor(){
        for(String key:new String[]{"ro.build.version.oplusrom","ro.build.version.oplusrom.display"}){
            int value=firstNumber(property(key));
            if(value>=11&&value<=30)return value;
        }
        int release=firstNumber(android.os.Build.VERSION.RELEASE);
        if(release>=11&&release<=30)return release;
        return -1;
    }
    static boolean colorOs16(){return colorOsMajor()==16;}
    /** Android 16 baseline, used only when the vendor property is unreadable. */
    static boolean android16(){return android.os.Build.VERSION.SDK_INT==36;}
    /** ColorOS 16 is the baseline this build targets, so it is explicitly not "unverified":
     *  the gate now starts with safe mode off there, and only an unknown ROM on an Android 16
     *  kernel still comes up gated. Restoring colorOs16() here brings back the old
     *  start-in-safe-mode behaviour, which is this module's only automatic boot-loop escape. */
    static boolean unverifiedVendor(){return colorOsMajor()<0&&android16();}
    private BuildKind(){}
}
