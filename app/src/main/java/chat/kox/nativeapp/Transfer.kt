package chat.kox.nativeapp

import android.view.*
import android.widget.*
import java.util.concurrent.*
import android.text.format.Formatter
import android.graphics.Color

private val portable=listOf("light","accent","size","wallpaper","motion","hide","typing","secure","power","messages","files","requests","online","sounds","preview","backgroundAlerts","delay")
private fun transferable(s:J)=s.has("raw")&&(s.ready()||s.str("state")=="closed")
private fun portableRoom(s:J):J{
    val out=J()
    for(k in listOf("rid","id","raw","pub","hostPub","host","code","state","priv","title","group","names","reads","muted","after","activity","updated","photos","confirmedKey","daily","favorite"))
        if(s.has(k))out.put(k,s.opt(k))
    return out
}

class Transfer(private val a:MainActivity,val sender:Boolean){
    private val db=a.db
    private val api=Api()
    private val worker=Executors.newSingleThreadExecutor()
    private lateinit var mine:J
    private lateinit var body:LinearLayout
    private lateinit var status:TextView
    private lateinit var ids:TextView
    private lateinit var bar:ProgressBar
    private lateinit var info:TextView
    private lateinit var options:LinearLayout
    private lateinit var peer:Peer
    private var ktc=""
    private var mcc=""
    private val approved=CountDownLatch(1)
    private val selection=linkedSetOf<String>()
    private var files=true
    private var preferences=true
    private var collection=false
    private var total=0L
    private var done=0L
    private var actual=0L
    private var count=0
    private var lastPaint=0L
    private var tempName=""
    @Volatile private var closed=false
    @Volatile private var finalizing=false
    private var finished=false
    private val stagedRooms=mutableSetOf<String>()
    private val stagedFiles=mutableSetOf<String>()
    private val stagedSaved=mutableSetOf<String>()
    private fun rollback(){
        for(rid in stagedRooms)a.engine.forget(rid)
        for(file in stagedFiles)a.media.parts(file).deleteRecursively()
        for(ref in stagedSaved)a.engine.saved.remove(ref)
    }
    private fun ui(fn:()->Unit)=a.runOnUiThread{if(!closed&&a.transfer===this&&!a.locked)fn()}
    private fun stage(t:String)=ui{status.text=t}
    private fun display()=ui{ids.text=listOfNotNull(ktc.takeIf{it.isNotEmpty()}?.let{"KTC   $it"},mcc.takeIf{it.isNotEmpty()}?.let{"MCC   $it"}).joinToString("\n")}
    private fun tick(bytes:Long,weight:Long){
        actual+=bytes;done+=weight
        if(now()-lastPaint<110)return
        lastPaint=now()
        val pct=minOf(99,((done*100)/maxOf(1L,total)).toInt())
        val n=Formatter.formatShortFileSize(a,actual)
        ui{bar.visibility=View.VISIBLE;bar.progress=pct;info.text="$pct%   ·   $n   ·   $count items"}
    }
    private fun call(action:String,b:J=J())=api.call(action,b.put("ktc",ktc),mine)
    fun stop(){
        if(closed)return
        closed=true
        if(!finalizing&&!finished){
            worker.shutdownNow()
            if(ktc.isNotEmpty()&&::mine.isInitialized)Thread{runCatching{call("moveCancel")}}.start()
        }
        a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        a.engine.saved.lock()
        if(a.engine.visible&&!a.locked)a.engine.enabled=true
    }
    private fun action(t:String,fn:()->Unit)=with(a){
        options.gap(10);options.addView(button(t,true){fn()},MATCH,WRAP)
    }
    private fun run(work:()->Unit){
        worker.execute{
            try{work()}catch(e:Throwable){
                if(!sender&&!finalizing)runCatching{rollback()}
                if(!closed)ui{
                    options.removeAllViews()
                    status.text=when{
                        finished->"Transfer confirmed. Reopen KOX to finish."
                        finalizing->"Check both devices before retrying. Reopen Transfer to check ownership."
                        else->"Transfer stopped. Your source chats are safe."
                    }
                    info.text=if(e is ApiError)e.message else "Use a direct network or the same Wi-Fi. Keep both devices open."
                    action("Back to settings"){a.settingsPage()}
                }
            }finally{
                if(::peer.isInitialized)runCatching{peer.close()}
                worker.shutdown()
            }
        }
    }
    fun show()=with(a){
        body=page("KOX Transfer")
        transfer=this@Transfer
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val card=panel(body)
        ids=label("",21,true,highlight).pad(12,6).apply{gravity=Gravity.CENTER;letterSpacing=.06f;setOnClickListener{if(ktc.isNotEmpty())copy(if(sender)ktc else mcc)}}
        status=label(if(sender)"Choose what to move" else "Receive from your device",19,true).pad(12,6)
        info=label("",14,false,sub).pad(12,6)
        bar=ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal).apply{visibility=View.GONE;max=100}
        card.addView(status);card.addView(ids);card.addView(bar,MATCH,dp(12));card.addView(info)
        options=col();body.addView(options)
        hint(body,"Direct WebRTC · AES-256\nUse only your own devices. Verify both codes in person. Leave both screens open.")
        if(sender){
            info.text="After verification the selected chats and keys leave this device. Unselected chats stay."
            engine.read({db.list("rooms",Int.MAX_VALUE).filter(::transferable)}){rooms->
                if(closed)return@read
                options.addView(toggle("Include downloaded files",true){files=it})
                options.addView(toggle("Profile and settings",true){preferences=it})
                options.addView(toggle("Move Saved messages",false){collection=it})
                hint(options,"Files you exclude will be lost with the moved chats. Set up locks separately on the new device.")
                action("Generate KTC ID"){
                    if(selection.isEmpty()&&!collection){toast("Choose chats or Saved");return@action}
                    if(rooms.any{it.str("rid") in selection}&&!files){
                        confirm("Leave out files?","Excluded downloads in moved chats will be removed from this device. Your separate Saved copies stay safe.","Continue"){begin()}
                    }else begin()
                }
                section(options,"Selected chats")
                for(s in rooms){
                    val k=s.str("rid");selection.add(k)
                    options.addView(toggle(s.title(),true){if(it)selection.add(k) else selection.remove(k)})
                }
            }
        }else{
            info.text="Receive into an empty KOX library. Set your own app PIN first for protected transfers."
            val name=field("Temporary name","",32)
            val code=field("Sender’s KTC ID","",10)
            options.addView(name);options.gap();options.addView(code)
            worker.execute{mine=Keys.identity();mcc=transferCode(mine.str("pub"));display()}
            action("Confirm and connect"){
                tempName=name.text.toString().trim()
                val v=code.text.toString().trim().uppercase()
                if(mcc.isEmpty()||tempName.isEmpty()||!Regex("[0-9A-F]{10}").matches(v)){toast("Check your name and KTC ID");return@action}
                confirm("Receive from $v?","Only continue if you can see this KTC on your own sending device. Profile and preference data may be replaced.","Receive"){
                    ktc=v;display();begin()
                }
            }
        }
    }
    private fun begin(){
        val launch={
            options.removeAllViews()
            status.text="Connecting securely…";info.text=""
            a.engine.enabled=false
            run{
                a.engine.quiesce()
                if(sender){
                    mine=Keys.identity();ktc=transferCode(mine.str("pub"))
                    call("moveStart",obj("pub" to mine.str("pub")));display()
                    stage("Waiting for receiver · 10 min")
                    val pub=poll("pub")
                    mcc=transferCode(pub);display()
                    peer=Peer(a,true,transferKey(mine,pub,ktc,mcc));peer.create()
                    call("moveSignal",obj("signal" to peer.local()))
                    peer.remote(poll("signal"));peer.connected()
                    val hello=peer.read();check(hello.str("type")=="hello")
                    val title=hello.str("name").filter{!it.isISOControl()&&Character.getType(it)!=16}.take(32)
                    ui{
                        status.text=title
                        info.text="Check MCC on the other screen"
                        action("✓  MCC matches · Start transfer"){
                            a.confirm("Move selected data?","Verified chats and their keys will be removed here after the receiver saves them. Check MCC $mcc.","Move"){
                                options.removeAllViews();approved.countDown()
                            }
                        }
                    }
                    check(approved.await(3,TimeUnit.MINUTES))
                    sendAll(hello)
                }else{
                    check(db.list("rooms",1).isEmpty()&&db.list("kept",1).isEmpty())
                    val pub=call("moveJoin",obj("pub" to mine.str("pub"))).getString("pub")
                    check(transferCode(pub)==ktc)
                    peer=Peer(a,false,transferKey(mine,pub,ktc,mcc));peer.create()
                    peer.remote(poll("signal"));call("moveSignal",obj("signal" to peer.local()))
                    peer.connected()
                    peer.send(obj("type" to "hello","name" to tempName,"locked" to a.prefs.protected(),"savedLock" to a.engine.saved.protected()))
                    stage("Waiting for sender approval")
                    receiveAll()
                }
                ui{
                    status.text="Transfer verified"
                    bar.progress=100;bar.visibility=View.VISIBLE
                    info.text="100% · "+Formatter.formatShortFileSize(a,actual)+" · $count items"
                    action("Open chats"){a.recreate()}
                }
            }
        }
        if((sender&&collection)||(!sender&&a.engine.saved.protected()))a.withSaved(launch) else launch()
    }
    private fun poll(field:String):String{
        repeat(400){
            check(!closed)
            val v=call("movePoll")
            if(v.str(field).isNotEmpty())return v.str(field)
            Thread.sleep(1350)
        }
        error("Expired")
    }
    private fun sendItem(type:String,m:J,full:Boolean,read:(Int)->ByteArray){
        check(!closed)
        val obj=obj("type" to type,"m" to m,"full" to full)
        peer.send(obj);count++;tick(obj.toString().bytes().size.toLong(),1024L)
        if(full){
            val size=m.getLong("size")
            require(size in 1..MAX_FILE)
            for(i in 0 until ((size+BLOCK-1)/BLOCK).toInt()){
                val b=read(i)
                peer.send(chat.kox.nativeapp.obj("type" to "part","bytes" to b.b64()))
                check(peer.read().str("type")=="ack");tick(b.size.toLong(),b.size.toLong())
            }
        }
        if(count%16==0)check(peer.read().str("type")=="ack")
    }
    private fun sendAll(hello:J){
        if(a.prefs.protected()&&!hello.optBoolean("locked")||collection&&a.engine.saved.protected()&&!hello.optBoolean("savedLock"))
            throw ApiError(409,"Set matching lock types on the receiver first. Use new PINs.")
        stage("Moving private copies")
        val rooms=selection.map{db.get("rooms",it)!!}
        val kept=if(collection)a.engine.saved.entries() else emptyList()
        val lines=rooms.associateWith{db.list(it.str("rid"),Int.MAX_VALUE).asReversed()}
        total=lines.values.sumOf{it.sumOf{m->1024L+if(files&&m.has("file")&&a.media.full(m))m.optLong("size") else 0L}}+kept.sumOf{1024L+it.optLong("size")}
        val begin=obj("type" to "start","total" to total)
        if(preferences){
            val settings=J()
            for(k in portable)if(a.prefs.has(k))settings.put(k,a.prefs.get(k))
            begin.put("settings",settings).put("profile",a.profile)
        }
        peer.send(begin)
        for(s in rooms){
            val rid=s.str("rid")
            peer.send(obj("type" to "room","room" to portableRoom(s),"draft" to db.get("drafts",rid)?.str("text").orEmpty()))
            for(m in lines[s]!!){
                val file=m.str("file")
                val data=m.copyJson();data.remove("star")
                sendItem("line",data,files&&file.isNotEmpty()&&a.media.full(m)){i->
                    Keys.crypt(s.str("raw").un64(),"file:$file:$i",a.media.parts(file).resolve("$i").readBytes(),false)
                }
            }
        }
        for(m in kept){
            val ref=m.str("ref")
            val key=if(m.has("size"))a.engine.saved.fileKey(ref) else null
            try{sendItem("saved",m,m.has("size")){i->a.engine.saved.part(ref,i,key!!)}}finally{key?.fill(0)}
        }
        check(!closed)
        peer.send(obj("type" to "end","count" to count))
        stage("Verifying receiver…")
        val v=peer.read()
        check(!closed&&v.str("type")=="ready"&&v.getInt("count")==count)
        val sources=A(rooms.filter{it.ready()}.map{obj("rid" to it.str("rid"),"token" to it.str("token"))})
        finalizing=true
        val resume=obj("ktc" to ktc,"token" to mine.str("token"),"sender" to true,"keys" to A(selection.toList()),"saved" to A(kept.map{it.str("ref")}))
        db.put("local","handoff",resume)
        check(call("moveCommit",obj("sources" to sources,"receipt" to v.getString("receipt"))).optBoolean("committed"))
        finished=true
        runCatching{peer.send(obj("type" to "done"))}
        finishMove(a,resume)
    }
    private fun block(size:Long,i:Int):ByteArray{
        val r=peer.read();require(r.str("type")=="part")
        val b=r.getString("bytes").un64()
        require(b.size.toLong()==minOf(BLOCK.toLong(),size-i.toLong()*BLOCK))
        tick(b.size.toLong(),b.size.toLong())
        return b
    }
    private fun ack()=peer.send(obj("type" to "ack"))
    private fun receiveAll(){
        val start=peer.read();check(start.str("type")=="start")
        total=start.getLong("total");stage("Receiving private copies")
        val targets=A()
        var room=J()
        while(true){
            check(!closed)
            val r=peer.read()
            when(r.str("type")){
                "room"->{
                    room=portableRoom(r.sub("room"))
                    val rid=id(room.getString("rid"));val me=id(room.getString("id"))
                    check(transferable(room)&&db.get("rooms",rid)==null&&room.getString("raw").un64().size==32)
                    val token=Keys.bytes(32).hex()
                    if(room.ready())targets.put(obj("rid" to rid,"token" to token,"id" to me))
                    room.put("token",token).put("state","closed")
                    stagedRooms.add(rid)
                    db.save(room)
                    check(db.get("rooms",rid)!!.str("raw")==room.str("raw"))
                    if(r.str("draft").isNotEmpty())db.put("drafts",rid,obj("rid" to rid,"text" to r.str("draft").take(7000)))
                    continue
                }
                "line"->{
                    val m=r.sub("m");val rid=room.getString("rid");val seq=m.getLong("seq")
                    require(seq>0&&m.str("rid")==rid&&db.get(rid,seq.toString())==null)
                    id(m.getString("sender"));m.remove("star")
                    if(r.optBoolean("full")){
                        val file=id(m.getString("file"));fileName(m.getString("name"))
                        val dir=a.media.parts(file);val size=m.getLong("size");check(size in 1..MAX_FILE&&!dir.exists());stagedFiles.add(file);dir.mkdirs()
                        val key=room.str("raw").un64()
                        for(i in 0 until ((size+BLOCK-1)/BLOCK).toInt()){
                            val data=block(size,i)
                            val f=dir.resolve("$i")
                            f.writeBytes(Keys.crypt(key,"file:$file:$i",data,true))
                            check(Keys.crypt(key,"file:$file:$i",f.readBytes(),false).contentEquals(data));ack()
                        }
                        dir.resolve("done").createNewFile();a.media.checkLocal(room,m)
                    }
                    db.message(rid,m)
                    check(db.get(rid,seq.toString())?.getLong("seq")==seq)
                    room.put("last",m.preview());db.save(room)
                }
                "saved"->{
                    val m=r.sub("m")
                    val ref=m.getString("ref")
                    require(ref.matches(Regex("[0-9a-f-]{36}/[0-9]+"))&&db.get("kept",ref)==null)
                    stagedSaved.add(ref)
                    a.engine.saved.restore(m){i->if(i>0)ack();block(m.getLong("size"),i)}
                    if(m.has("size"))ack()
                }
                "end"->{check(r.getInt("count")==count);break}
                else->error("Unexpected record")
            }
            count++;tick(r.toString().bytes().size.toLong(),1024L)
            if(count%16==0)ack()
        }
        check(!closed&&done==total)
        val resume=obj("ktc" to ktc,"token" to mine.str("token"),"keys" to A(targets.rows().map{it.str("rid")}))
        if(start.has("settings"))resume.put("settings",start.sub("settings")).put("profile",start.opt("profile"))
        val ready=call("moveReady",obj("targets" to targets,"owner" to db.device().str("token")))
        db.put("local","handoff",resume)
        finalizing=true
        peer.send(ready.put("type","ready").put("count",count))
        stage("Verifying ownership…")
        repeat(35){
            if(call("movePoll").optBoolean("committed")){
                finished=true;finishMove(a,resume);return
            }
            Thread.sleep(1100)
        }
        error("Check ownership")
    }
}

private fun finishMove(a:MainActivity,j:J){
    val db=a.db
    val keys=j.arr("keys")
    for(i in 0 until keys.length()){
        val k=id(keys.getString(i))
        if(j.optBoolean("sender"))a.engine.forget(k)
        else db.get("rooms",k)?.let{db.save(it.put("state",if(it.optBoolean("host"))"host" else "accepted"))}
    }
    if(j.optBoolean("sender")){
        val items=j.arr("saved")
        for(i in 0 until items.length())a.engine.saved.remove(items.getString(i))
        a.runOnUiThread{a.drafts.keys.removeAll((0 until keys.length()).map{keys.getString(it)}.toSet());a.session=J()}
    }
    if(!j.optBoolean("sender")&&j.has("settings")){
        val prefs=a.prefs.copyJson()
        for(k in portable)if(j.sub("settings").has(k))prefs.put(k,j.sub("settings").get(k))
        db.put("local","prefs",prefs)
        if(j.has("profile"))db.put("local","profile",j.sub("profile"))
    }
    db.remove("local","handoff")
}
fun MainActivity.transferPage(){
    val b=page("KOX Transfer")
    val card=panel(b)
    card.addView(artIcon("ShieldCheck",54,highlight))
    card.addView(label("Move to a new device",21,true).pad(10,7))
    hint(card,"Your chats and files travel directly between devices. KOX coordinates the connection and changes access after verification.")
    val pending=db.get("local","handoff")
    if(pending!=null){
        b.addView(button("Check previous transfer",true){withSaved{
            engine.read({
                val ok=try{Api().call("movePoll",obj("ktc" to pending.str("ktc")),pending).optBoolean("committed")}catch(e:ApiError){if(e.status!=409)throw e;false}
                if(ok)finishMove(this,pending) else if(runCatching{Api().call("moveCancel",obj("ktc" to pending.str("ktc")),pending)}.isSuccess)db.remove("local","handoff")
                ok
            }){if(it)recreate() else toast("No verified transfer. Check both devices.")}
        }})
        return
    }
    b.gap()
    entry(b,"SendHorizontal","Send","Choose chats and verify the receiver"){Transfer(this,true).show()}
    entry(b,"Download","Receive","Enter a temporary name and the sender’s KTC"){Transfer(this,false).show()}
    hint(b,"Start with an empty inbox on the receiving device. Set a fresh PIN there if your chats or Saved are locked. Biometrics stay on the original device.")
}
