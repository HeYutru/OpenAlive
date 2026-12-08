package org.aliveclean;

/** Diagnostic switch.
 *
 *  Historically a compile-time constant, which meant a production build could never show
 *  whether a hook actually installed: success was silent and only failures appeared. That
 *  made "did it load?" impossible to answer from a device log without rebuilding.
 *
 *  It is now resolved once, at class-init, from the property below:
 *
 *      su -c setprop persist.openalive.trace 1     (then restart the target process)
 *      su -c setprop persist.openalive.trace 0     (back to silent)
 *
 *  Default is off, so shipped behaviour is unchanged: no routine trace in the log. The read
 *  is fail-safe (unreadable property -> off), happens exactly once, and costs a single static
 *  field read at every former call site. */
final class Diagnostics {
    /** Set to 1 to make the module narrate what it hooks and what it skips. */
    static final String TRACE_PROPERTY="persist.openalive.trace";

    static final boolean TRACE=resolve();

    private static boolean resolve(){
        try{
            return "1".equals(HookGate.property(TRACE_PROPERTY,"0").trim());
        }catch(Throwable unavailable){
            return false;
        }
    }

    private Diagnostics(){}
}
