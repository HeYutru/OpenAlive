package org.aliveclean;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.*;

/** ColorOS 16 compatibility console. Three persisted gates, all read by the hook side
 *  without a Context, plus a status readout of what the current process will do. */
public final class SafeModeActivity extends Activity {
    private TextView status,safeState,offState,fullState,error;
    private Switch safeSwitch,offSwitch;
    private Button trial,permanent,backSafe;
    private boolean writing;
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        ScrollView scroll=new ScrollView(this);
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad=dp(20);
        page.setPadding(pad,dp(24),pad,dp(24));
        scroll.addView(page,new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));

        page.addView(title("ColorOS 16 兼容设置"));
        page.addView(paragraph("本页开关写入系统属性，重启后生效。改动只影响模块是否向系统进程注入 Hook，不会修改任何只读系统文件。"));

        page.addView(title("当前系统"));
        status=paragraph("");
        page.addView(status);

        page.addView(title("全功能试验"));
        page.addView(paragraph("开启后本机将真正向“系统界面”和“系统框架”注入 Hook，息屏壁纸、锁屏衔接、通知光效才会全部工作。这是本系统上唯一的全功能路径，也是最可能导致系统界面崩溃或开机循环的路径。\n\n60 分钟试验按表面时间自动到期，到期后自动回到安全模式；同时窗口不跨重启——强制重启或崩溃重启后，开机一律是安全模式。两条保险任意一条成立，系统就回到安全模式，不需要能进系统，也不需要 adb。"));
        trial=button("开启 60 分钟全功能试验");
        page.addView(trial);
        permanent=button("永久开启全功能（风险最高）");
        page.addView(permanent);
        backSafe=button("立即回到安全模式");
        page.addView(backSafe);
        fullState=paragraph("");
        page.addView(fullState);

        page.addView(title("安全模式"));
        page.addView(paragraph("开启时模块不向系统界面注入任何 Hook，只保留壁纸端渲染与模块自身界面。ColorOS 16 上默认开启；只有在全功能模式下才允许关闭。"));
        safeSwitch=toggle();
        safeSwitch.setText("安全模式");
        page.addView(safeSwitch);
        safeState=paragraph("");
        page.addView(safeState);

        page.addView(title("紧急自救"));
        page.addView(paragraph("开启后，下次重启时模块在任何进程都不执行任何 Hook。遇到系统界面反复崩溃或无法开机时用这个开关，恢复后记得关回来。"));
        offSwitch=toggle();
        offSwitch.setText("完全禁用所有 Hook");
        page.addView(offSwitch);
        offState=paragraph("");
        page.addView(offState);

        error=paragraph("");
        error.setTextColor(0xffee5c5c);
        page.addView(error);

        page.addView(title("如果已经无法开机"));
        page.addView(paragraph("1. 进入 LSPosed 管理器，把本模块的作用域里“系统界面”“系统框架”取消勾选；\n2. 或直接停用/卸载模块；\n3. 若只是全功能试验导致，等试验窗口过期后再重启一次即可自动恢复安全模式。全程不需要清除数据。"));

        setContentView(scroll);
        refresh();
        safeSwitch.setOnCheckedChangeListener((button,checked)->{if(!writing)write(HookGate.SAFE_MODE,checked);});
        offSwitch.setOnCheckedChangeListener((button,checked)->{if(!writing)write(HookGate.HOOK_OFF,checked);});
        trial.setOnClickListener(view->armTrial());
        permanent.setOnClickListener(view->armPermanent());
        backSafe.setOnClickListener(view->armSafe());
    }

    /** 60-minute window: long enough to exercise every feature once, short enough that a
     *  boot loop heals itself. */
    private void armTrial(){
        long from=System.currentTimeMillis()/1000L;
        long until=from+60*60;
        confirm("开启 60 分钟全功能试验",
                "本次开机内，系统界面与系统框架都会被注入 Hook，60 分钟后自动回到安全模式。\n\n"
                +"窗口不跨重启：强制重启、断电或崩溃重启之后，开机一律回到安全模式，必须重新开启。\n\n现在写入？",
                ()->apply(new String[][]{
                        {HookGate.SAFE_MODE,"0"},
                        {HookGate.FULL,"0"},
                        {HookGate.FULL_FROM,String.valueOf(from)},
                        {HookGate.FULL_UNTIL,String.valueOf(until)}},"已解锁，重启后生效；窗口仅在本次开机内有效。"));
    }

    private void armPermanent(){
        confirm("永久开启全功能",
                "永久模式没有自动到期保护：一旦造成开机循环，只能在 LSPosed 管理器里停用模块，或进 Recovery 用 su 执行 setprop persist.openalive.hookoff 1。\n\n仍然继续？",
                ()->apply(new String[][]{
                        {HookGate.SAFE_MODE,"0"},
                        {HookGate.FULL_UNTIL,"0"},
                        {HookGate.FULL_FROM,"0"},
                        {HookGate.FULL,"1"}},"已永久解锁，重启后生效。"));
    }

    private void armSafe(){
        apply(new String[][]{
                {HookGate.FULL,"0"},
                {HookGate.FULL_FROM,"0"},
                {HookGate.FULL_UNTIL,"0"},
                {HookGate.SAFE_MODE,"1"}},"已回到安全模式，重启后生效。");
    }

    private void confirm(String title,String message,Runnable action){
        new AlertDialog.Builder(this)
                .setTitle(title).setMessage(message)
                .setNegativeButton("取消",null)
                .setPositiveButton("继续",(dialog,which)->action.run())
                .show();
    }

    private void apply(String[][] writes,String done){
        error.setText("");
        writing=true;
        setControlsEnabled(false);
        new Thread(()->{
            String failure=null;
            try{
                for(String[] pair:writes)RootBridge.setProperty(this,pair[0],pair[1]);
            }catch(Exception problem){failure=problem.getMessage();}
            final String message=failure;
            runOnUiThread(()->{
                writing=false;
                setControlsEnabled(true);
                if(message!=null){error.setTextColor(0xffee5c5c);error.setText("写入失败："+message+"\n请确认模块已获得 Root 授权。");}
                else if(done!=null){error.setTextColor(0xff35ba79);error.setText(done);}
                refresh();
            });
        },"OpenAliveGateWrite").start();
    }

    private void write(String key,boolean enabled){
        apply(new String[][]{{key,enabled?"1":"0"}},null);
    }

    private void setControlsEnabled(boolean enabled){
        safeSwitch.setEnabled(enabled);offSwitch.setEnabled(enabled);
        trial.setEnabled(enabled);permanent.setEnabled(enabled);backSafe.setEnabled(enabled);
    }

    private void refresh(){
        int major=BuildKind.colorOsMajor();
        int sdk=android.os.Build.VERSION.SDK_INT;
        String version=major>0?"ColorOS "+major:"ColorOS 版本未识别";
        boolean full=HookGate.fullMode();
        status.setText(version+"  ·  Android SDK "+sdk
                +(BuildKind.unverifiedVendor()?"\n判定：未验证的厂商版本，系统注入默认关闭":"\n判定：已验证路径")
                +"\n系统注入："+(full?"全功能已解锁":"已关闭"));
        boolean safe=HookGate.safeMode(),off=HookGate.hookOff();
        writing=true;
        safeSwitch.setChecked(safe);offSwitch.setChecked(off);
        writing=false;
        offState.setText(off?"当前：已禁用全部 Hook，重启后不注入任何进程":"当前：未启用");
        long left=HookGate.fullModeRemaining();
        fullState.setText(left<0
                ?"当前：永久全功能已开启，系统界面与系统框架都会被注入"
                :left>0
                    ?"当前：全功能试验中，剩余 "+(left/60)+" 分 "+(left%60)+" 秒，到期自动回落安全模式"
                    :"当前：未开启，系统界面与系统框架不注入");
        boolean cannotOpenSafeMode=BuildKind.unverifiedVendor()&&!full;
        safeSwitch.setEnabled(!cannotOpenSafeMode);
        safeState.setText(safe
                ?"当前：开启，系统界面与系统框架不注入"
                :"当前：关闭，系统界面与系统框架按门禁注入");
        if(cannotOpenSafeMode)safeState.append("\nColorOS 16 默认锁定安全模式；先开启上方的全功能试验，本开关才会解锁。");
        setControlsEnabled(true);
        safeSwitch.setEnabled(!cannotOpenSafeMode);
    }

    private TextView title(String text){
        TextView view=new TextView(this);
        view.setText(text);view.setTextSize(17);view.setTextColor(0xfff2f3f5);
        view.setPadding(0,dp(18),0,dp(6));
        return view;
    }
    private TextView paragraph(String text){
        TextView view=new TextView(this);
        view.setText(text);view.setTextSize(13);view.setLineSpacing(dp(3),1f);view.setTextColor(0xffa8adb5);
        view.setPadding(0,dp(2),0,dp(6));
        return view;
    }
    private Switch toggle(){
        Switch view=new Switch(this);
        view.setTextSize(15);view.setTextColor(0xfff2f3f5);
        view.setPadding(0,dp(8),0,dp(8));
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }
    private Button button(String text){
        Button view=new Button(this);
        view.setText(text);view.setTextSize(14);view.setAllCaps(false);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(6);view.setLayoutParams(lp);
        return view;
    }
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
}
