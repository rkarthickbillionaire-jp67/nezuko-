package chat.kox.nativeapp

import android.app.*
import android.app.job.*
import android.content.*
import android.os.*
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Color
import java.util.concurrent.Future

class Kox:Application(){
    val engine by lazy{Engine(this).also{it.start()}}
}
val Context.shared get()=(applicationContext as Kox).engine
val Context.manager get()=getSystemService(NotificationManager::class.java)
fun Context.allowed()=(Build.VERSION.SDK_INT<33||checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)&&manager.areNotificationsEnabled()
fun Context.openRoom(id:String):PendingIntent{
    val target=Intent(this,MainActivity::class.java).apply{
        action="chat.kox.OPEN"
        data=Uri.Builder().scheme("kox").authority("chat").appendPath(id).build()
        flags=Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    return PendingIntent.getActivity(this,0,target,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
fun Context.setupAlerts(on:Boolean){
    val scheduler=getSystemService(JobScheduler::class.java)
    if(!on||!allowed()){
        scheduler.cancel(260)
        stopService(Intent(this,LiveSync::class.java))
        manager.cancelAll()
        return
    }
    if(scheduler.getPendingJob(260)==null)scheduler.schedule(
        JobInfo.Builder(260,ComponentName(this,InboxJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(15*60_000L).setPersisted(true).build())
}
fun J.protected()=optBoolean("lock")||has("pinHash")
fun alertContent(prefs:J,category:String,title:String,body:String):Pair<String,String>?{
    if(!prefs.optBoolean("notify")||!prefs.optBoolean(category,true))return null
    val hidden=prefs.protected()
    val preview=prefs.optBoolean("preview")&&!hidden
    val generic=when(category){
        "files"->"New encrypted attachment"
        "requests"->"Chat request updated"
        "online"->"A member is online"
        else->"New encrypted message"
    }
    return (if(hidden)"KOX Chat" else title.take(60)) to if(preview)body.take(190) else generic
}
fun Context.alert(p:J,category:String,rid:String,title:String,body:String){
    val (name,text)=alertContent(p,category,title,body)?:return
    if(!allowed())return
    val sound=p.optBoolean("sounds",true)
    val id=if(sound)category else "quiet"
    val channel=mapOf("messages" to "Messages","files" to "Files","requests" to "Room requests","online" to "Presence","quiet" to "Silent alerts")
    val ch=NotificationChannel(id,channel[id]?:id,if(sound)NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW)
    if(!sound)ch.setSound(null,null)
    manager.createNotificationChannel(ch)
    val n=Notification.Builder(this,id).setSmallIcon(R.drawable.alert).setColor(Color.rgb(110,93,236))
        .setContentTitle(name).setContentText(text).setContentIntent(openRoom(rid)).setAutoCancel(true)
        .setCategory(Notification.CATEGORY_MESSAGE).setVisibility(Notification.VISIBILITY_PRIVATE).build()
    runCatching{manager.notify(rid,261,n)}
}
class InboxJob:JobService(){
    private var work:Future<*>?=null
    override fun onStartJob(params:JobParameters):Boolean{
        if(!allowed()||shared.enabled||shared.live)return false
        work=shared.checkInbox{jobFinished(params,false)}
        return true
    }
    override fun onStopJob(params:JobParameters):Boolean{work?.cancel(false);return false}
}
class LiveSync:Service(){
    private val timer=Handler(Looper.getMainLooper())
    override fun onBind(i:Intent?)=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action=="stop"||!allowed()){stopSelf();return START_NOT_STICKY}
        manager.createNotificationChannel(NotificationChannel("live","Live sync",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,1,Intent(this,LiveSync::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val n=Notification.Builder(this,"live").setSmallIcon(R.drawable.alert).setContentTitle("KOX Chat · Live sync")
            .setContentText("Checking for messages for up to one hour").setOngoing(true)
            .setContentIntent(openRoom("")).addAction(Notification.Action.Builder(null,"Stop",stop).build()).build()
        try{startForeground(270,n)}catch(_:RuntimeException){stopSelf();return START_NOT_STICKY}
        shared.live=true
        timer.removeCallbacksAndMessages(null)
        timer.postDelayed({stopSelf()},3600_000L)
        return START_NOT_STICKY
    }
    override fun onTimeout(startId:Int,fgsType:Int){stopSelf()}
    override fun onDestroy(){timer.removeCallbacksAndMessages(null);shared.live=false;super.onDestroy()}
}
fun MainActivity.goToAlert(i:Intent?){
    if(i?.action!="chat.kox.OPEN")return
    opening=i.data?.lastPathSegment.orEmpty()
    i.action=null
    if(!locked)showOpening()
}
fun MainActivity.showOpening(){
    val key=opening;opening=""
    if(runCatching{id(key)}.isSuccess)db.get("rooms",key)?.let{room(it)}
}
