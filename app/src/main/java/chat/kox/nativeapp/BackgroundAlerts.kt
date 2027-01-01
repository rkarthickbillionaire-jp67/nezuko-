package chat.kox.nativeapp

import android.app.job.*
import android.app.*
import java.util.concurrent.*
import android.content.*
import android.os.Handler
import android.os.Looper

const val ALERT_JOB=283
fun J.checkAlerts()=optBoolean("notify")&&!optBoolean("power")&&optBoolean("backgroundAlerts",true)

// Android schedules bounded checks, including after a reboot. No persistent service,
// reads, typing updates, room key exchange, media transfer or local transcript writes.
fun Context.configureChecks(p:J){
    val scheduler=getSystemService(JobScheduler::class.java)
    if(!p.checkAlerts()||!allowed()){scheduler.cancel(ALERT_JOB);stopService(Intent(this,LiveAlerts::class.java));return}
    if(scheduler.getPendingJob(ALERT_JOB)==null){
        val job=JobInfo.Builder(ALERT_JOB,ComponentName(this,BackgroundAlerts::class.java))
            .setPeriodic(15*60_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true).build()
        runCatching{scheduler.schedule(job)}
    }
}

fun alertBatch(rooms:List<J>)=obj("sessions" to A(rooms.map{obj("token" to it.str("token"),"after" to it.optLong("after"))}))
fun freshAlert(s:J,row:J,last:J,p:J):Pair<String,String>?{
    if(!p.checkAlerts()||s.optBoolean("muted")||row.optBoolean("linked")||s.str("rid")!=row.str("rid"))return null
    if(p.optBoolean("requests",true)){
        val state=row.str("state")
        if(s.str("state")=="pending"&&state in listOf("accepted","rejected")&&last.str("decision")!=state)
            return "requests" to "decision"
        if(row.optInt("requests")>maxOf(s.arr("pending").length(),last.optInt("requests")))return "requests" to "requests"
    }
    if(!s.ready())return null
    val kind=listOf("messages","files").filter{
        p.optBoolean(it,true)&&row.optLong(it)>maxOf(s.optLong("after"),last.optLong(it))
    }.maxByOrNull{row.optLong(it)}?:return null
    return kind to kind
}
class BackgroundAlerts:JobService(){
    @Volatile private var running:Api?=null
    override fun onStopJob(params:JobParameters):Boolean{
        val old=running;running=null;old?.pause()
        return false
    }
    override fun onStartJob(params:JobParameters):Boolean{
        if(LiveAlerts.active||shared.enabled||!allowed())return false
        val client=Api()
        running=client
        Thread({
            try{
                pollAlerts(client){running===client&&!LiveAlerts.active}
            }catch(_:Exception){/* The next scheduled run will retry. */}
            finally{
                Handler(Looper.getMainLooper()).post{if(running===client){running=null;jobFinished(params,false)}}
            }
        },"KOX alert check").start()
        return true
    }
}

private fun Context.pollAlerts(client:Api,live:Boolean=false,running:()->Boolean){
    val db=shared.db
    fun ready()=running()&&!shared.enabled&&allowed()&&db.get("local","prefs")?.checkAlerts()==true
    if(ready()){
        val list=db.list("rooms",Int.MAX_VALUE).filter{!it.optBoolean("muted")&&(it.ready()||it.str("state")=="pending")}
        for(batch in list.chunked(30)){
            if(!ready())break
            val rows=client.call("alertDigest",alertBatch(batch)).arr("items").rows()
            for(row in rows){
                val rid=row.str("rid")
                if(batch.none{it.str("rid")==rid})continue
                if(!ready())break
                val s=db.get("rooms",rid)?:continue
                val p=db.get("local","prefs")?:break
                val prev=db.get("notified",rid)?:J()
                // A server registration is not proof this install is still paired.
                if(live||db.get("local","push")==null)row.put("linked",false)
                val fresh=freshAlert(s,row,prev,p)
                if(fresh==null){
                    if(prev.optInt("requests")>row.optInt("requests"))
                        db.put("notified",rid,prev.put("requests",row.optInt("requests")))
                    continue
                }
                // Never expose text or the sender in a scheduled alert.
                if(!ready())break
                if(alert(p.put("lock",true),fresh.first,rid,"KOX Chat","")){
                    if(fresh.first=="messages"||fresh.first=="files"){
                        for(category in listOf("messages","files"))
                            if(p.optBoolean(category,true))prev.put(category,maxOf(prev.optLong(category),row.optLong(category)))
                    }
                    val k=fresh.second
                    prev.put(k,if(k=="decision")row.str("state") else row.optLong(k))
                    db.put("notified",rid,prev)
                }
            }
        }
    }
}

// A visible, explicitly requested session. Never started at boot or by the job.
class LiveAlerts:Service(){
    companion object{@Volatile var active=false;private set}
    private val client=Api()
    private val timer=Executors.newSingleThreadScheduledExecutor()
    private var end=0L
    private fun elapsed()=android.os.SystemClock.elapsedRealtime()
    override fun onBind(i:Intent?)=null
    override fun onStartCommand(i:Intent?,flags:Int,startId:Int):Int{
        if(i?.action=="stop"){stopSelf();return START_NOT_STICKY}
        if(active)return START_NOT_STICKY
        try{
            check(allowed()&&shared.db.get("local","prefs")?.checkAlerts()==true)
            manager.createNotificationChannel(NotificationChannel("live","Live session",NotificationManager.IMPORTANCE_LOW))
            check(manager.getNotificationChannel("live").importance!=NotificationManager.IMPORTANCE_NONE)
            val stop=PendingIntent.getService(this,0,Intent(this,LiveAlerts::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
            val n=Notification.Builder(this,"live").setSmallIcon(R.drawable.alert)
                .setContentTitle("KOX · Live alerts").setContentText("Checking for new activity for one hour")
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openRoom(""))
                .addAction(Notification.Action.Builder(null,"Stop",stop).build()).build()
            startForeground(284,n)
            end=elapsed()+3600000
            active=true
            timer.scheduleWithFixedDelay({
                try{
                    if(!active||elapsed()>=end||!allowed()||shared.db.get("local","prefs")?.checkAlerts()!=true)stopSelf()
                    else if(!shared.enabled)pollAlerts(client,true){active&&elapsed()<end}
                }catch(_:Exception){/* Retry on the next tick. */}
            },0L,10L,TimeUnit.SECONDS)
        }catch(_:Exception){stopSelf()}
        return START_NOT_STICKY
    }
    override fun onTimeout(startId:Int,fgsType:Int){stopSelf()}
    override fun onDestroy(){
        active=false;timer.shutdownNow();client.pause();stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
