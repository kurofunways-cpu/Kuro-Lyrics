package io.github.kurofunways.lyrics;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.LinkedHashMap;

/** Keeps the process and the CPU available while a long task started by the user is running. */
public final class WorkService extends Service {
    private static final String CHANNEL="work",STATE="work";
    private static final int ONGOING=61,DONE=62;
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final class Work{final String title;String text="";int percent=-1;Work(String title){this.title=title;}}
    // Main thread only. A task leaves the list when it ends, fails or is cancelled.
    private static final LinkedHashMap<Object,Work> works=new LinkedHashMap<>();
    private static WorkService live;
    private static long shown;
    private PowerManager.WakeLock lock;
    private long locked;
    private int latest;

    private static void main(Runnable action){if(Looper.myLooper()==Looper.getMainLooper())action.run();else MAIN.post(action);}

    static void begin(Context context,Object token,String title){
        Context app=context.getApplicationContext();
        main(()->{
            works.put(token,new Work(title));
            app.getSharedPreferences(STATE,MODE_PRIVATE).edit().putString("title",title).putLong("since",System.currentTimeMillis()).apply();
            if(live!=null){live.show();return;}
            Intent intent=new Intent(app,WorkService.class);
            // Without this protection the task still runs, as it did before.
            try{if(Build.VERSION.SDK_INT>=26)app.startForegroundService(intent);else app.startService(intent);}
            catch(RuntimeException ignored){}
        });
    }
    static void update(Object token,String text,int percent){
        main(()->{
            Work work=works.get(token);if(work==null)return;
            work.text=text==null?"":text;work.percent=percent;
            if(live==null)return;
            live.keepAwake();
            long now=SystemClock.elapsedRealtime();
            if(now-shown>=1000){shown=now;live.post(ONGOING,live.ongoing());}
        });
    }
    static void end(Context context,Object token){
        Context app=context.getApplicationContext();
        main(()->{
            if(works.remove(token)==null)return;
            if(works.isEmpty())app.getSharedPreferences(STATE,MODE_PRIVATE).edit().clear().apply();
            if(live==null)return; // Not started yet: onStartCommand finds the empty list.
            if(works.isEmpty())live.finish();else live.show();
        });
    }
    /** Tells the user about a result that became ready while another app was on screen. */
    static void ready(Context context,String title,String text){
        Context app=context.getApplicationContext();
        main(()->{
            try{
                NotificationManager manager=channel(app);
                manager.notify(DONE,builder(app).setContentTitle(title).setContentText(text)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done).setAutoCancel(true).build());
            }catch(RuntimeException ignored){}
        });
    }
    static void dismissReady(Context context){((NotificationManager)context.getSystemService(NOTIFICATION_SERVICE)).cancel(DONE);}

    /** One explanation when Android closed the app in the middle of a task, or null. */
    static String interrupted(Context context){
        if(!works.isEmpty())return null;
        SharedPreferences state=context.getSharedPreferences(STATE,MODE_PRIVATE);
        String title=state.getString("title",null);
        if(title==null)return null;
        long since=state.getLong("since",0);
        state.edit().clear().apply();
        String reason="o aplicativo foi encerrado";
        if(Build.VERSION.SDK_INT>=30)try{
            for(ApplicationExitInfo exit:((ActivityManager)context.getSystemService(ACTIVITY_SERVICE)).getHistoricalProcessExitReasons(null,0,3)){
                if(exit.getTimestamp()<since)continue;
                switch(exit.getReason()){
                    case ApplicationExitInfo.REASON_LOW_MEMORY:reason="o Android precisou de memória";break;
                    case ApplicationExitInfo.REASON_CRASH:case ApplicationExitInfo.REASON_CRASH_NATIVE:reason="erro no aplicativo";break;
                    case ApplicationExitInfo.REASON_ANR:reason="o aplicativo não respondeu";break;
                    case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE:reason="limite de energia do Android";break;
                    case ApplicationExitInfo.REASON_USER_REQUESTED:case ApplicationExitInfo.REASON_USER_STOPPED:reason="fechado por você ou pelo gerenciador do celular";break;
                    default:break;
                }
                break;
            }
        }catch(RuntimeException ignored){}
        return title+" foi interrompida: "+reason+".";
    }
    /** Asked once, when the first long task starts. The task does not depend on the answer. */
    static void askNotifications(Activity activity){
        if(Build.VERSION.SDK_INT<33||activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED)return;
        SharedPreferences asked=activity.getSharedPreferences("asked",MODE_PRIVATE);
        if(asked.getBoolean("notifications",false))return;
        asked.edit().putBoolean("notifications",true).apply();
        activity.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},63);
    }

    private static NotificationManager channel(Context context){
        NotificationManager manager=(NotificationManager)context.getSystemService(NOTIFICATION_SERVICE);
        if(Build.VERSION.SDK_INT>=26)manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Tarefas em andamento",NotificationManager.IMPORTANCE_LOW));
        return manager;
    }
    @SuppressWarnings("deprecation")
    private static Notification.Builder builder(Context context){
        Notification.Builder builder=Build.VERSION.SDK_INT>=26?new Notification.Builder(context,CHANNEL):new Notification.Builder(context);
        Intent open=context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if(open!=null)builder.setContentIntent(PendingIntent.getActivity(context,0,open,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT));
        return builder.setOnlyAlertOnce(true).setColor(0xffc32c40);
    }
    private Notification ongoing(){
        Work work=null;for(Work each:works.values())work=each;
        Notification.Builder builder=builder(this).setSmallIcon(android.R.drawable.stat_notify_sync).setOngoing(true)
            .setContentTitle(work==null?"Kuro Lyrics":work.title).setContentText(work==null?"":work.text);
        if(work!=null)builder.setProgress(100,Math.max(0,work.percent),work.percent<0);
        return builder.build();
    }
    private void post(int id,Notification notification){
        try{((NotificationManager)getSystemService(NOTIFICATION_SERVICE)).notify(id,notification);}catch(RuntimeException ignored){}
    }
    private void show(){
        channel(this);
        // The type comes from the manifest. A refusal leaves the task running without protection.
        try{startForeground(ONGOING,ongoing());}catch(RuntimeException ignored){}
        keepAwake();
    }
    // Renewed by progress, so a stuck task cannot hold the CPU for more than two hours.
    private void keepAwake(){
        long now=SystemClock.elapsedRealtime();
        if(lock!=null&&lock.isHeld()&&now-locked<30*60000L)return;
        try{
            if(lock==null){
                lock=((PowerManager)getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"kurolyrics:work");
                lock.setReferenceCounted(false);
            }
            lock.acquire(2*60*60000L);locked=now;
        }catch(RuntimeException ignored){}
    }
    @SuppressWarnings("deprecation")
    private void finish(){
        if(lock!=null&&lock.isHeld())lock.release();
        stopForeground(true);
        // Ignored while a newer start is still on its way, which then finds what to do.
        stopSelfResult(latest);
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int id){
        latest=id;live=this;show();
        if(works.isEmpty())finish();
        return START_NOT_STICKY;
    }
    @Override public void onDestroy(){
        if(live==this)live=null;
        if(lock!=null&&lock.isHeld())lock.release();
        super.onDestroy();
    }
}
