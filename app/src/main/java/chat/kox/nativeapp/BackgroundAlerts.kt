package chat.kox.nativeapp

import android.app.job.*
import android.content.*
import android.os.Handler
import android.os.Looper

const val ALERT_JOB=283
fun J.checkAlerts()=optBoolean("notify")&&!optBoolean("power")&&optBoolean("backgroundAlerts",true)

// Android schedules bounded checks, including after a reboot. No persistent service,
// reads, typing updates, room key exchange, media transfer or local transcript writes.
fun Context.configureChecks(p:J){
    val scheduler=getSystemService(JobScheduler::class.java)
    if(!p.checkAlerts()||!allowed()){scheduler.cancel(ALERT_JOB);return}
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
        if(shared.visible||!allowed())return false
        val client=Api()
        running=client
        Thread({
            try{
                val db=shared.db
                fun ready()=running===client&&!shared.visible&&allowed()&&db.get("local","prefs")?.checkAlerts()==true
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
                            val fresh=freshAlert(s,row,prev,p)
                            if(fresh==null){
                                if(prev.optInt("requests")>row.optInt("requests"))
                                    db.put("notified",rid,prev.put("requests",row.optInt("requests")))
                                continue
                            }
                            // Never expose text or the sender in a scheduled alert.
                            if(!ready())break
                            if(alert(p.put("lock",true),fresh.first,rid,"KOX Chat","")){
                                val k=fresh.second
                                prev.put(k,if(k=="decision")row.str("state") else row.optLong(k))
                                db.put("notified",rid,prev)
                            }
                        }
                    }
                }
            }catch(_:Exception){/* The next scheduled run will retry. */}
            finally{
                Handler(Looper.getMainLooper()).post{if(running===client){running=null;jobFinished(params,false)}}
            }
        },"KOX alert check").start()
        return true
    }
}
