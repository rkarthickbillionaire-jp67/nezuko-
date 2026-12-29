package chat.kox.nativeapp

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.util.concurrent.*
import java.io.File
import java.io.IOException
import java.time.Instant

fun J.title()=str("title").ifBlank{str("code").ifBlank{"Private chat"}}
fun J.preview()=str("name").ifBlank{str("text")}.take(100)
fun J.ready()=str("state") in listOf("accepted","host")
fun J.nameOf(who:String)=if(who==str("id"))"You" else sub("names").str(who,"Member")

class Engine(val context:Context,val db:Store=Store(context),val api:Api=Api()){
    private val serial=ScheduledThreadPoolExecutor(1)
    private val transfers=Executors.newFixedThreadPool(2)
    private val main=Handler(Looper.getMainLooper())
    val media=Media(context,api)
    val progress=ConcurrentHashMap<String,String>()
    @Volatile var enabled=false
    @Volatile var focus=""
    @Volatile var typing=0L
    @Volatile var event:((String,String)->Unit)?=null
    private var position=0
    private var tick=0
    private var generation=0
    private val active=ConcurrentHashMap.newKeySet<String>()
    private val attempts=mutableMapOf<String,Long>()
    private fun emit(key:String,value:String=""){ main.post{event?.invoke(key,value)} }
    fun <T> task(work:()->T,done:(T)->Unit={}){
        serial.execute{
            try{val v=work();main.post{if(event!=null)done(v)}}
            catch(e:Exception){emit("error",e.message?:"Try again when connected")}
        }
    }
    fun change(rid:String,action:String,data:J=J(),done:()->Unit={}){
        task({
            val s=db.get("rooms",rid)?:error("Chat unavailable")
            api.call(action,data,s)
            if(action=="end"||action=="cancel")forget(rid) else sync(s)
        }){done()}
    }
    fun forget(rid:String){
        db.remove("rooms",rid)
        db.list("stars").filter{it.str("rid")==rid}.forEach{db.remove("stars","$rid/"+it.optLong("seq"))}
        db.list("out").filter{it.str("rid")==rid}.forEach{db.remove("out",it.str("mid"))}
        db.list("acks").filter{it.str("rid")==rid}.forEach{db.remove("acks",rid+"/"+it.optLong("seq"))}
        db.list(rid).filter{it.has("file")}.forEach{media.parts(it.str("file")).deleteRecursively()}
        db.clear(rid)
        emit("update",rid)
    }
    fun reset(req:J){
        require(active.isEmpty()){"Wait for file transfers to finish."}
        api.call("reset",req,db.device())
        generation++
        db.reset();File(context.filesDir,"parts").deleteRecursively()
        progress.clear();attempts.clear();focus=""
    }
    fun enqueue(s:J,d:J){
        val rid=s.str("rid")
        d.put("rid",rid).put("sender",s.str("id"))
        if(!d.has("mid"))d.put("mid",uuid())
        db.put("out",d.getString("mid"),d)
        emit("update",rid)
    }
    fun attach(s:J,uri:Uri) {
        val rid=s.str("rid");val job=uuid()
        active.add(job)
        transfers.execute{
            try{
                val d=media.prepare(s,uri){progress[job]=it;emit("transfer",rid)}
                task({if(db.get("rooms",rid)!=null)enqueue(s,d)})
            }catch(e:Exception){emit("error",e.message?:"File unavailable")}
            finally{active.remove(job);progress.remove(job);emit("transfer",rid)}
        }
    }
    private fun failJob(d:J,e:Throwable){
        val id=d.str("mid")
        val cause=e.cause?:e
        attempts[id]=now()+5000
        if(cause is ApiError && cause.status in listOf(400,403,404,410,422)){
            d.put("failed",cause.message)
            db.put("out",id,d)
        }
        emit("update",d.str("rid"))
    }
    private fun flush(){
        val jobs=db.list("out").asReversed()
        for(d in jobs){
            val mid=d.str("mid")
            if(d.has("failed")||mid in active||(attempts[mid]?:0)>now())continue
            val s=db.get("rooms",d.str("rid"))?:continue
            if(!s.ready())continue
            if(d.has("file")&&!d.optBoolean("uploaded")){
                if(active.size>=4)continue
                active.add(mid)
                transfers.execute{
                    try{
                        media.transfer(s,d,true){pct->progress[mid]="Sending $pct%";emit("transfer",s.str("rid"))}
                        task({if(db.get("out",mid)!=null)db.put("out",mid,d.put("uploaded",true))})
                    }catch(e:Exception){task({failJob(d,e)})}
                    finally{active.remove(mid);progress.remove(mid)}
                }
                continue
            }
            try{
                val payload=d.copyJson().apply{remove("rid");remove("sender");remove("uploaded")}
                val ack=api.send(s,payload)
                d.put("seq",ack.getLong("seq")).put("sent",ack.str("sent"))
                db.message(s.str("rid"),d)
                db.remove("out",mid);attempts.remove(mid)
                db.save(s.put("updated",now()).put("last",d.preview()))
                emit("update",s.str("rid"))
            }catch(e:Exception){failJob(d,e);if(e is IOException)break}
            break
        }
    }
    fun acknowledge(m:J){
        val seq=m.getLong("seq");val rid=m.getString("rid")
        db.put("acks","$rid/$seq",obj("rid" to rid,"seq" to seq,"edit" to m.optLong("version"),"file" to m.opt("file")))
    }
    private fun confirm(){
        val acks=db.list("acks",60)
        if(acks.isEmpty())return
        val rid=acks.first().str("rid")
        val items=acks.filter{it.str("rid")==rid}
        val s=db.get("rooms",rid)
        if(s!=null)try{api.call("stored",obj("items" to A(items)),s)}catch(e:ApiError){if(e.status !in listOf(403,410))throw e}
        for(a in items)db.remove("acks",rid+"/"+a.optLong("seq"))
    }
    fun download(s:J,m:J,to:Uri?=null){
        val file=id(m.getString("file"));val rid=s.str("rid")
        if(!active.add(file))return
        transfers.execute{
            try{
                media.transfer(s,m,false){progress[file]="Receiving $it%";emit("transfer",rid)}
                task({if(db.get(rid,m.optLong("seq").toString())!=null)acknowledge(m)})
                if(to!=null){media.export(s,m,to);emit("file",to.toString())}
            }catch(e:Exception){emit("error",e.cause?.message?:e.message?:"File unavailable")}
            finally{progress.remove(file);active.remove(file);emit("transfer",rid)}
        }
    }
    private fun incoming(s:J,m:J){
        val rid=s.str("rid");val seq=m.getLong("seq")
        val old=db.get(rid,seq.toString())
        val d=try{api.decode(s,m)}catch(_:Exception){obj("text" to "Could not verify this message","invalid" to true)}
        for(k in listOf("file","seq","sender","rid","star","failed","reactions","votes","sent"))d.remove(k)
        d.put("seq",seq).put("sender",m.getString("sender")).put("rid",rid).put("sent",m.str("sent")).put("version",m.optLong("edit_version"))
        if(m.str("attachment").isNotEmpty())d.put("file",id(m.str("attachment")))
        if(old!=null)for(k in listOf("star","reactions","votes"))d.put(k,old.opt(k))
        db.message(rid,d)
        s.put("after",maxOf(seq,s.optLong("after"))).put("last",d.preview()).put("updated",now())
        if(d.str("sender")!=s.str("id")&&!d.optBoolean("invalid")){
            val prefs=db.get("local","prefs")?:J()
            if(!d.has("file")||media.full(d))acknowledge(d)
            else if(prefs.optBoolean("auto"))download(s,d)
            if(old==null&&focus!=rid){
                s.put("unread",s.optInt("unread")+1)
                if(!s.optBoolean("muted")&&prefs.optBoolean(if(d.has("file"))"files" else "messages",true))
                    emit("notice",obj("rid" to rid,"title" to s.title(),"text" to if(prefs.optBoolean("preview")&&!prefs.optBoolean("lock"))d.preview() else "New encrypted message").toString())
            }
        }
    }
    private fun applyChange(s:J,x:J){
        val rid=s.str("rid");val seq=x.getLong("seq")
        val m=db.get(rid,seq.toString())?:return
        when(val kind=x.str("kind")){
            "delete"->{
                if(m.has("file"))media.parts(m.str("file")).deleteRecursively()
                db.remove(rid,seq.toString());db.remove("stars","$rid/$seq")
                s.put("last",db.list(rid,1).firstOrNull()?.preview()?:"")
                return
            }
            "edit"->{
                val env=obj("sender" to m.str("sender"),"payload" to x.str("payload"),"client_id" to m.str("mid"))
                val d=api.decode(s,env)
                m.put("text",d.str("text")).put("version",x.optLong("version"))
                if(m.str("sender")!=s.str("id"))acknowledge(m)
                if(seq==s.optLong("after"))s.put("last",m.preview())
            }
            "react","vote"->{
                val key=if(kind=="react")"reactions" else "votes"
                val v=api.change(s,x)
                val values=m.sub(key)
                if(v==J.NULL)values.remove(x.str("member")) else values.put(x.str("member"),v)
                m.put(key,values)
            }
        }
        db.message(rid,m)
    }
    fun sync(s:J){
        val rid=s.str("rid")
        if(s.str("state") in setOf("closed","rejected"))return
        val original=s.toString()
        val activeRoom=enabled&&focus==rid
        val requests=s.arr("pending").length()
        val wasPending=s.str("state")=="pending"
        try{
            val oldState=s.arr("people").rows().associate{it.str("id") to it.optBoolean("online")}
            val v=api.sync(s,activeRoom,activeRoom&&now()-typing<2300)
            if(s.optBoolean("onlineAlerts")&&!s.optBoolean("muted")&&!activeRoom){
                val person=s.arr("people").rows().firstOrNull{it.str("id")!=s.str("id")&&it.optBoolean("online")&&oldState[it.str("id")]==false}
                if(person!=null)emit("notice",obj("rid" to rid,"title" to s.title(),"text" to "A member is online").toString())
            }
            if(activeRoom)s.put("unread",0)
            if(s.ready()){
                for(m in v.arr("messages").rows())incoming(s,m)
                for(x in v.arr("changes").rows())runCatching{applyChange(s,x)}
                if(!v.isNull("activity"))s.put("activity",v.optLong("activity"))
                if(s.arr("pending").length()>requests&&(db.get("local","prefs")?:J()).optBoolean("requests",true))emit("request",rid)
                if(s.optBoolean("publish")){
                    val profile=db.get("local","profile")?:J()
                    val photo=profile.str("photo").takeIf{profile.optBoolean("share")&&it.isNotEmpty()}
                    val key=s.str("raw").un64()
                    api.call("profile",obj("portrait" to photo?.let{Keys.seal(key,"portrait:"+s.str("id"),it)},"label" to profile.str("name").takeIf{it.isNotBlank()}?.let{Keys.seal(key,"name",it)}),s)
                    s.remove("publish")
                }
                val photos=s.sub("photos")
                val revs=s.sub("revs")
                val ids=s.arr("people").rows().filter{it.optInt("portrait_rev")>revs.optInt(it.str("id"))}.take(25).map{it.str("id")}
                if(ids.isNotEmpty()) {
                    val portraits=api.call("portraits",obj("ids" to A(ids)),s).arr("items")
                    for(p in portraits.rows()){
                        val who=p.str("id")
                        val photo=runCatching{Keys.open(s.str("raw").un64(),"portrait:$who",p.str("portrait")) as String}.getOrDefault("")
                        photos.put(who,photo);revs.put(who,p.optInt("portrait_rev"))
                    }
                    s.put("photos",photos).put("revs",revs)
                }
            }
            s.remove("offline")
            if(original!=s.toString()||v.arr("changes").length()>0){
                db.save(s);emit("update",rid)
                if(wasPending&&s.ready())emit("approved",rid)
            }
        }catch(e:Exception){
            if(e is ApiError&&e.status==410)s.put("state","closed")
            else s.put("offline",true)
            if(s.toString()!=original){db.save(s);emit("update",rid)}
        }
    }
    fun start(){
        serial.scheduleWithFixedDelay({
            if(enabled)runCatching{
                flush()
                val list=db.list("rooms")
                list.firstOrNull{it.str("rid")==focus}?.let{sync(it)}
                val other=list.filter{it.str("rid")!=focus&&it.str("state") !in listOf("rejected","closed")}
                if(other.isNotEmpty()&&(focus.isEmpty()||tick%4==0))sync(other[position++.mod(other.size)])
                if(tick++%3==0)confirm()
            }.onFailure{if(it !is IOException)emit("error","Sync paused. Reopen KOX Chat.")}
        },200,650,TimeUnit.MILLISECONDS)
    }
    fun close(){enabled=false;event=null;serial.shutdownNow();transfers.shutdownNow();media.close()}
}
