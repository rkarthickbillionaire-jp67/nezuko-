package chat.kox.nativeapp

import android.app.*
import android.app.job.*
import android.content.*
import android.os.*
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Color


class Kox:Application(){
    val engine by lazy{Engine(this)}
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
    getSystemService(JobScheduler::class.java).cancel(260)
    if(!on||!allowed()){stopService(Intent(this,LiveAlerts::class.java));manager.cancelAll();getSystemService(JobScheduler::class.java).cancel(ALERT_JOB)}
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
fun Context.alert(p:J,category:String,rid:String,title:String,body:String):Boolean{
    val (name,text)=alertContent(p,category,title,body)?:return false
    if(!allowed())return false
    val sound=p.optBoolean("sounds",true)
    val id=if(sound)category else "quiet"
    val channel=mapOf("messages" to "Messages","files" to "Files","requests" to "Room requests","online" to "Presence","quiet" to "Silent alerts")
    val ch=NotificationChannel(id,channel[id]?:id,if(sound)NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW)
    if(!sound)ch.setSound(null,null)
    if(manager.getNotificationChannel(id)==null)manager.createNotificationChannel(ch)
    if(manager.getNotificationChannel(id)?.importance==NotificationManager.IMPORTANCE_NONE)return false
    val n=Notification.Builder(this,id).setSmallIcon(R.drawable.alert).setColor(Color.rgb(110,93,236))
        .setContentTitle(name).setContentText(text).setContentIntent(openRoom(rid)).setAutoCancel(true)
        .setCategory(Notification.CATEGORY_MESSAGE).setVisibility(Notification.VISIBILITY_PRIVATE).build()
    return runCatching{manager.notify(rid,261,n)}.isSuccess
}
fun validSubscription(nonce:String?,pending:J?,subscription:String?):J?=runCatching{
    require(nonce!=null&&nonce.matches(Regex("[0-9a-f]{64}"))&&pending!=null&&pending.str("nonce")==nonce&&pending.optLong("until")>now())
    require(subscription!=null&&subscription.length<4000)
    val sub=J(subscription)
    val u=java.net.URI(sub.getString("endpoint"))
    require(u.scheme=="https"&&u.host in listOf("fcm.googleapis.com","updates.push.services.mozilla.com","push.services.mozilla.com")&&u.userInfo==null&&u.port==-1)
    require(sub.sub("keys").str("auth").matches(Regex("[a-zA-Z0-9_-]{22}"))&&sub.sub("keys").str("p256dh").matches(Regex("[a-zA-Z0-9_-]{87}")))
    sub
}.getOrNull()
fun MainActivity.goToAlert(i:Intent?){
    val u=i?.data?:return
    if(u.scheme=="koxalerts"&&u.host=="pair"){
        val sub=validSubscription(u.getQueryParameter("nonce"),db.get("local","pair"),u.getQueryParameter("sub"))
        i.data=null
        if(sub==null||prefs.optBoolean("power")||!prefs.optBoolean("notify"))return toast("Please start pairing again from Notifications.")
        db.remove("local","pair")
        db.put("local","push",sub)
        engine.rebind()
        if(!locked)alertsPage()
        toast("Browser linked. Connecting rooms…")
        return
    }
    opening=when{
        u.scheme=="https"&&u.host=="kox-chat.vercel.app"&&u.path=="/mobile/open.html"->u.fragment
        u.scheme in listOf("koxalerts","kox")&&u.host=="chat"->u.lastPathSegment
        else->null
    }.orEmpty()
    i.data=null
    if(!locked)showOpening()
}
fun MainActivity.showOpening(){
    val key=opening;opening=""
    if(runCatching{id(key)}.isSuccess)db.get("rooms",key)?.let{room(it)}
}
