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
    val saved=SavedBox(db,media)
    val progress=ConcurrentHashMap<String,String>()
    private val sender=Executors.newSingleThreadExecutor()
    private val writes=Executors.newSingleThreadExecutor()
    private val binding=Executors.newSingleThreadExecutor()
    private val unlocking=Executors.newSingleThreadExecutor()
    private val waking=java.util.concurrent.atomic.AtomicBoolean()
    private val dirty=java.util.concurrent.atomic.AtomicBoolean(true)
    @Volatile var power=false
    private var timer:ScheduledFuture<*>?=null
    private var checked=0L
    @Volatile var visible=false
    @Volatile var enabled=false
        @Synchronized set(value){
            if(field==value)return
            field=value
            timer?.cancel(false)
            lastCycle=0L
            if(value){
                api.paused=false
                dirty.set(true)
                timer=serial.scheduleAtFixedRate({cycle()},0,500,TimeUnit.MILLISECONDS)
            }else{
                if(power)api.pause()
                db.dropCache()
            }
        }
    fun unlock(work:()->ByteArray,done:(ByteArray)->Unit){
        val current=event
        unlocking.execute{
            val result=runCatching(work).getOrElse{byteArrayOf()}
            main.post{if(event===current&&visible)done(result) else emit("unlockCancelled")}
        }
    }
    private val vaultWorker=Executors.newSingleThreadExecutor()
    fun saveWork(work:()->Boolean,done:(Boolean)->Unit){
        val current=event
        vaultWorker.execute{
            val result=runCatching{work()}.getOrDefault(false)
            main.post{if(event===current&&current!=null)done(result)}
        }
    }
    private val reader=Executors.newSingleThreadExecutor()
    fun <T> read(work:()->T,done:(T)->Unit){
        val current=event
        reader.execute{
            try{val result=work();main.post{if(current!=null&&event===current)done(result)}}
            catch(_:Exception){emit("error","Unable to load local messages")}
        }
    }
    fun rebind(){
        dirty.set(true)
        if(enabled)syncBindings()
    }
    private fun syncBindings(){
        if(!dirty.getAndSet(false))return
        binding.execute{
            try{
                val prefs=db.get("local","prefs")?:J()
                val sub=if(prefs.optBoolean("notify")&&!power&&context.allowed())db.get("local","push") else null
                val kinds=A()
                if(prefs.optBoolean("messages",true))kinds.put("message")
                if(prefs.optBoolean("files",true))kinds.put("media")
                if(prefs.optBoolean("requests",true))for(k in listOf("approved","declined","request","connected"))kinds.put(k)
                if(prefs.optBoolean("online",true))kinds.put("online")
                val settings=obj("mobile" to true,"sub" to sub,"kinds" to kinds,"silent" to !prefs.optBoolean("sounds",true))
                val stamp=if(sub==null)"" else java.security.MessageDigest.getInstance("SHA-256").digest(settings.toString().bytes()).b64()
                var changed=false
                for(s in db.list("rooms")){
                    if(!enabled){dirty.set(true);break}
                    val rid=s.str("rid")
                    if(!s.ready()&&s.str("state")!="pending")continue
                    if(db.get("binding",rid)?.str("stamp").orEmpty()==stamp)continue
                    changed=true
                    // Record a pending subscription before I/O so a lost response still gets revoked.
                    if(sub!=null)db.put("binding",rid,obj("stamp" to "pending"))
                    try{
                        api.call("subscribe",settings.copyJson(),s)
                        db.put("binding",rid,obj("stamp" to stamp))
                    }catch(_:Exception){dirty.set(true)}
                }
                if(changed)emit("bindings",if(dirty.get())"Waiting for connection. Keep KOX open to retry." else if(sub==null)"Server alerts disconnected" else "Server alerts connected")
            }catch(_:Exception){dirty.set(true)}
        }
    }
    private val pingPending=java.util.concurrent.atomic.AtomicBoolean()
    fun ping(){
        if(!enabled)return
        kick()
        if(pingPending.compareAndSet(false,true))serial.execute{
            pingPending.set(false)
            val current=focus
            if(enabled&&current.isNotBlank())db.get("rooms",current)?.let{sync(it)}
        }
    }
    private val receiptWorker=Executors.newSingleThreadExecutor()
    private val receiptId=java.util.concurrent.atomic.AtomicLong()
    fun receipts(s:J,seq:Long,done:(List<J>?)->Unit){
        val ticket=receiptId.incrementAndGet()
        receiptWorker.execute{
            if(!enabled||ticket!=receiptId.get()||focus!=s.str("rid"))return@execute
            val rows=runCatching{api.call("info",obj("seq" to seq),s).arr("readers").rows()}.getOrNull()
            main.post{if(visible&&ticket==receiptId.get())done(rows)}
        }
    }
    fun queue(s:J,d:J){writes.execute{runCatching{enqueue(s,d)}.onFailure{emit("error","Could not save message. Check device storage.")}}}
    fun retry(m:J){
        val mid=m.str("mid")
        if(mid in active)return
        if(db.get("out",mid)==null)return
        m.remove("failed");attempts.remove(mid);db.put("out",mid,m);kick()
    }
    fun kick(){
        if(enabled&&waking.compareAndSet(false,true))sender.execute{
            waking.set(false)
            runCatching{flush()}.onFailure{emit("error","Could not open the outbox")}
        }
    }
    private fun alert(s:J,kind:String,body:String){
        if(s.optBoolean("muted"))return
        val prefs=db.get("local","prefs")?:return
        if(!enabled&&power)return
        val rid=s.str("rid")
        if(!enabled&&!power&&s.optBoolean("mobileLinked")&&db.get("local","push")!=null&&
            db.get("binding",rid)?.str("stamp").orEmpty() !in listOf("","pending"))return
        context.alert(prefs,kind,s.str("rid"),s.title(),body)
    }
    @Volatile private var rapidUntil=0L
    @Volatile var focus=""
        set(value){
            if(value.isNotEmpty()&&field!=value)rapidUntil=now()+12_000L
            field=value
        }
    @Volatile var typing=0L
    @Volatile var event:((String,String)->Unit)?=null
    private var position=0
    private var tick=0
    @Volatile private var lastCycle=0L
    private var generation=0
    private val active=ConcurrentHashMap.newKeySet<String>()
    private val attempts=ConcurrentHashMap<String,Long>()
    private val pendingEvents=ConcurrentHashMap.newKeySet<String>()
    private fun emit(key:String,value:String=""){
        if(key=="transfer"||key=="update"){
            val id=key+value
            if(pendingEvents.add(id))main.postDelayed({
                pendingEvents.remove(id)
                if(visible)event?.invoke(key,value)
            },if(key=="transfer")65L else 12L)
        }else main.post{event?.invoke(key,value)}
    }
    fun <T> task(work:()->T,done:(T)->Unit={}){
        val current=event
        serial.execute{
            try{val v=work();main.post{if(current!=null&&event===current)done(v)}}
            catch(e:Exception){emit("error",e.message?:"Try again when connected")}
        }
    }
    fun change(rid:String,action:String,data:J=J(),done:()->Unit={}){
        task({
            val s=db.get("rooms",rid)?:error("Chat unavailable")
            api.call(action,data,s)
            when(action){
                "end"->archive(s)
                "cancel"->forget(rid)
                else->sync(s)
            }
        }){done()}
    }
    fun archive(s:J){
        val rid=s.str("rid")
        s.put("state","closed").put("unread",0).put("pending",A()).put("code","")
        s.remove("offline")
        db.save(s)
        db.remove("binding",rid);db.remove("notified",rid)
        context.manager.cancel(rid,261)
        emit("update",rid)
    }
    fun quiesce(){
        serial.submit{}.get(25,TimeUnit.SECONDS)
        vaultWorker.submit{}.get(25,TimeUnit.SECONDS)
        check(active.isEmpty()&&db.list("out",1).isEmpty()){"Finish queued sends first"}
    }
    fun forget(rid:String){
        db.remove("notified",rid)
        AttachmentProvider.clear(rid)
        db.remove("binding",rid);db.remove("rooms",rid);db.remove("drafts",rid)
        saved.migrate()
        db.list("out").filter{it.str("rid")==rid}.forEach{db.remove("out",it.str("mid"))}
        db.list("acks").filter{it.str("rid")==rid}.forEach{db.remove("acks",rid+"/"+it.optLong("seq"))}
        db.list(rid,Int.MAX_VALUE).filter{it.has("file")}.forEach{media.parts(it.str("file")).deleteRecursively()}
        db.clear(rid);db.dropCache()
        emit("update",rid)
    }
    fun hideMessage(rid:String,seq:Long){
        val key=seq.toString()
        val m=db.get(rid,key)?:return
        saved.migrate()
        if(m.has("file"))media.parts(m.str("file")).deleteRecursively()
        db.remove(rid,key)
        db.get("rooms",rid)?.let{db.save(it.put("last",db.list(rid,1).firstOrNull()?.preview()?:""))}
    }
    fun cleanRoom(rid:String,items:BooleanArray){
        require(active.isEmpty()){"Wait for transfers to finish"}
        val s=db.get("rooms",rid)?:return
        saved.migrate()
        val all=db.list(rid,Int.MAX_VALUE)
        if(items[1]||items[2])all.filter{it.has("file")}.forEach{media.parts(it.str("file")).deleteRecursively()}
        if(items[2]){
            db.clear(rid)
            db.save(s.put("last","").put("unread",0))
        }
        emit("update",rid)
    }
    fun reset(req:J){
        require(active.isEmpty()){"Wait for file transfers to finish."}
        api.call("reset",req,db.device())
        generation++
        AttachmentProvider.clear();saved.clear();db.reset();File(context.filesDir,"parts").deleteRecursively()
        progress.clear();attempts.clear();focus=""
    }
    fun enqueue(s:J,d:J){
        if(!power)rapidUntil=now()+15_000L
        val rid=s.str("rid")
        d.put("rid",rid).put("sender",s.str("id"))
        if(!d.has("mid"))d.put("mid",uuid())
        db.put("out",d.getString("mid"),d)
        emit("update",rid)
        kick()
    }
    fun attach(s:J,uri:Uri) {
        val rid=s.str("rid");val job=uuid()
        active.add(job)
        transfers.execute{
            try{
                val d=media.prepare(s,uri){progress[job]=it;emit("transfer",rid)}
                if(db.get("rooms",rid)!=null)enqueue(s,d)
            }catch(e:Exception){emit("error",e.message?:"File unavailable")}
            finally{active.remove(job);progress.remove(job);emit("transfer",rid)}
        }
    }
    private fun failJob(d:J,e:Throwable){
        val id=d.str("mid")
        val cause=e.cause?:e
        attempts[id]=now()+if(cause is ApiError&&cause.status==429)5000 else 900
        if(cause is ApiError && cause.status in listOf(400,401,403,404,410,413,422,507)){
            d.put("failed",cause.message)
            if(cause.status==507)emit("error","Server busy. Please try again later.")
            db.put("out",id,d)
        }
        emit("update",d.str("rid"))
    }
    private fun flush(){
        val jobs=db.list("out").asReversed()
        for(d in jobs){
            if(!enabled)break
            val mid=d.str("mid")
            if(d.has("failed")||mid in active||(attempts[mid]?:0)>now())continue
            val s=db.get("rooms",d.str("rid"))?:continue
            if(!s.ready())continue
            if(d.has("file")&&!d.optBoolean("uploaded")){
                if(active.size>=4)continue
                if(!active.add(mid))continue
                transfers.execute{
                    try{
                        media.transfer(s,d,true){pct->progress[mid]="Sending $pct%";emit("transfer",s.str("rid"))}
                        if(db.get("out",mid)!=null)db.put("out",mid,d.put("uploaded",true))
                    }catch(e:Exception){failJob(d,e)}
                    finally{active.remove(mid);progress.remove(mid);kick()}
                }
                continue
            }
            if(!active.add(mid))continue
            try{
                if(db.get("out",mid)==null)continue
                val payload=d.copyJson().apply{remove("rid");remove("sender");remove("uploaded")}
                val ack=api.send(s,payload)
                d.put("seq",ack.getLong("seq")).put("sent",ack.str("sent"))
                val rid=s.str("rid")
                db.commitSent(rid,mid,d)
                attempts.remove(mid)
                emit("update",rid)
                serial.execute{
                    db.get("rooms",rid)?.takeIf{it.optLong("after")<d.optLong("seq")}?.let{
                        db.save(it.put("updated",now()).put("last",d.preview()))
                        emit("update",rid)
                    }
                }
            }catch(e:Exception){failJob(d,e);if(e is IOException&&e !is ApiError)break}
            finally{active.remove(mid)}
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
    fun download(s:J,m:J,to:Uri?=null,preview:Boolean=false,save:Boolean=false,external:Boolean=false){
        if(!media.full(m)&&(!s.ready()||m.optBoolean("serverRemoved"))){emit("error","This attachment was not downloaded before server removal.");return}
        val file=id(m.getString("file"));val rid=s.str("rid")
        if(!active.add(file)){if(preview||external||save||to!=null)emit("error","Download already in progress. Try again when it finishes.");return}
        transfers.execute{
            try{
                media.transfer(s,m,false){progress[file]="Receiving $it%";emit("transfer",rid)}
                task({if(db.get(rid,m.optLong("seq").toString())!=null)acknowledge(m)})
                if(external)emit("external",m.toString())
                if(save)emit("saveReady",m.toString())
                if(preview)emit("preview",m.toString())
                emit("update",rid)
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
        if(d.str("sender")==s.str("id")&&!d.optBoolean("invalid")&&d.str("mid").isNotEmpty()){
            db.commitSent(rid,d.str("mid"),d)
        }
        db.message(rid,d)
        s.put("after",maxOf(seq,s.optLong("after"))).put("last",d.preview()).put("updated",now())
        if(d.str("sender")!=s.str("id")&&!d.optBoolean("invalid")){
            if(!d.has("file")||media.full(d))acknowledge(d)

            if(old==null&&(!enabled||focus!=rid)){
                val category=if(d.has("file"))"files" else "messages"
                s.put("unread",s.optInt("unread")+1)
                if((db.get("notified",rid)?.optLong(category)?:0)<seq)alert(s,category,d.preview())
            }
        }
    }
    internal fun applyChange(s:J,x:J){
        val rid=s.str("rid");val seq=x.getLong("seq")
        val m=db.get(rid,seq.toString())?:return
        when(val kind=x.str("kind")){
            "delete"->{
                // A moderation event changes server availability, never local ownership.
                m.put("serverRemoved",true)
                db.message(rid,m)
                return
            }
            "edit"->{
                val env=obj("sender" to m.str("sender"),"payload" to x.str("payload"),"client_id" to m.str("mid"))
                val d=api.decode(s,env)
                m.put("text",d.str("text")).put("version",x.optLong("version"))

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
        if(x.str("kind")=="edit"&&m.str("sender")!=s.str("id"))acknowledge(m)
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
            if(v.has("mobileLinked")){
                val linked=v.optBoolean("mobileLinked")
                s.put("mobileLinked",linked)
                if(!linked&&s.str("state")!="rejected"&&db.get("local","push")!=null){
                    val stamp=db.get("binding",rid)?.str("stamp").orEmpty()
                    if(stamp!=""&&stamp!="pending"){
                        db.remove("binding",rid);dirty.set(true)
                    }
                }
            }
            if(v.optInt("android")>290&&checked==0L){checked=now();emit("updateAvailable")}
            if(s.optBoolean("onlineAlerts")&&!s.optBoolean("muted")&&!activeRoom){
                val person=s.arr("people").rows().firstOrNull{it.str("id")!=s.str("id")&&it.optBoolean("online")&&oldState[it.str("id")]==false}
                if(person!=null)alert(s,"online",s.nameOf(person.str("id"))+" is online")
            }
            if(activeRoom)s.put("unread",0)
            if(s.ready()){
                if(activeRoom&&!power&&v.arr("messages").length()>0)rapidUntil=now()+15_000L
                for(m in v.arr("messages").rows())incoming(s,m)
                for(x in v.arr("changes").rows())runCatching{applyChange(s,x)}
                if(!v.isNull("activity"))s.put("activity",v.optLong("activity"))
                if(s.arr("pending").length()>requests&&!activeRoom)alert(s,"requests","Someone is waiting for approval")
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
                    // Limit the encrypted roster row to fit an Android SQLite cursor window.
                    if(photos.toString().length>850000){
                        val keep=s.arr("people").rows().take(25).map{it.str("id")}.toSet()
                        photos.keys().asSequence().toList().filterNot{it in keep}.forEach{photos.remove(it)}
                    }
                    s.put("photos",photos).put("revs",revs)
                }
            }
            s.remove("offline")
            if(original!=s.toString()||v.arr("changes").length()>0){
                db.save(s);emit("update",rid)
                if(wasPending&&s.ready()){
                    if(enabled)emit("approved",rid) else alert(s,"requests","Your join request was approved")
                }else if(wasPending&&s.str("state")=="rejected")alert(s,"requests","Your request was declined")
            }
        }catch(e:Exception){
            if(e is ApiError&&e.status==410){archive(s);return}
            else s.put("offline",true)
            if(s.toString()!=original){db.save(s);emit("update",rid)}
        }
    }
    private fun cycle(){
        val start=android.os.SystemClock.elapsedRealtime()
        if(!enabled||lastCycle!=0L&&start-lastCycle<(if(power)2700 else if(focus.isNotEmpty()&&now()<rapidUntil)400 else 850))return
        lastCycle=start
        kick()
        runCatching{
            val list=db.roomsForPolling()
            if(tick%12==0)syncBindings()
            list.firstOrNull{it.str("rid")==focus}?.let{if(enabled)sync(it.copyJson())}
            val other=list.filter{it.str("rid")!=focus}
            if(other.isNotEmpty()&&enabled){
                val next=other[position.mod(other.size)]
                if(other.size==1||tick%4==0||!next.ready())position++
                val refresh=linkedSetOf<J>()
                if(other.size==1||tick%4==0||!next.ready())refresh.add(next)
                if(other.size>1){
                    val batch=other.drop((tick%((other.size+29)/30))*30).take(30)
                    val sessions=A(batch.map{obj("token" to it.str("token"),"after" to it.optLong("after"))})
                    val updates=api.call("inbox",obj("sessions" to sessions))
                    for(item in updates.arr("items").rows())batch.find{it.str("rid")==item.str("rid")}?.let{refresh.add(it)}
                    val exited=updates.arr("exited")
                    for(i in 0 until exited.length())batch.getOrNull(exited.optInt(i))?.let{refresh.add(it)}
                }
                for(s in refresh)if(enabled)sync(s.copyJson())
            }
            if(enabled&&tick++%2==0)confirm()
        }
    }
    fun close(){
        enabled=false;event=null
        listOf(vaultWorker,receiptWorker,serial,reader,transfers,sender,writes,binding,unlocking).forEach{it.shutdownNow()}
        media.close()
    }
}
