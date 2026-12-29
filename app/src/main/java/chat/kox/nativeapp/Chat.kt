package chat.kox.nativeapp
import android.content.*
import android.graphics.*
import android.net.Uri
import android.view.*
import android.widget.*
import android.text.InputType
import android.webkit.MimeTypeMap
import java.time.*
import java.time.format.DateTimeFormatter

fun MainActivity.room(s:J){
    if(locked)return
    clear("Chat");session=s;count=60;latest="";engine.focus=rid
    manager.cancel(rid,261)
    val bar=row().pad(6,8).apply{background=shape(surface,0)}
    val peer=s.arr("people").rows().firstOrNull{it.str("id")!=s.str("id")}?.str("id")?:""
    chatQuery=""
    bar.addView(action("ArrowLeft","Back to chats"){home(previousTab)})
    bar.addView(avatar(s.title(),if(s.has("group"))s.sub("group").str("photo") else s.sub("photos").str(peer),42).apply{setOnClickListener{infoPage()}})
    val titles=col().pad(8,0)
    titles.addView(label(s.title(),18,true).apply{maxLines=1})
    caption=label("Connecting…",12,false,sub);titles.addView(caption)
    titles.setOnClickListener{infoPage()}
    bar.addView(titles.flex())
    bar.addView(action("Search","Search messages"){searchMessages(s)})
    bar.addView(action("Settings","Chat settings"){infoPage()})
    root.addView(bar)
    requests=col().pad(12,0);root.addView(requests)
    val lines=col().pad(12,10)
    timeline=lines
    val scroll=ScrollView(this).apply{isFillViewport=true;addView(lines,MATCH,WRAP)}
    if(prefs.optBoolean("wallpaper",true)){
        val paper=android.graphics.drawable.BitmapDrawable(resources,BitmapFactory.decodeResource(resources,R.drawable.paper))
        paper.setTileModeXY(Shader.TileMode.REPEAT,Shader.TileMode.REPEAT)
        paper.alpha=if(light)195 else 145
        scroll.background=paper
    }
    log=scroll;root.fill(scroll)
    notice=label("",12,false,sub).pad(14,1)
    root.addView(notice)
    quoted=label("",14,true).apply{visibility=View.GONE;pad(18,9);setOnClickListener{reply=null;visibility=View.GONE}}
    root.addView(quoted)
    if(rid !in drafts)db.get("drafts",rid)?.let{drafts[rid]=it.str("text")}
    val field=field("Message",drafts[rid]?:"",6500)
    editor=field
    field.setSelection(field.length())
    field.isSingleLine=false;field.maxLines=4;field.minLines=1
    field.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    field.watch{t->
        engine.typing=if(t.isBlank()||!prefs.optBoolean("typing",true))0 else now()
        if(t=="@"||t.endsWith(" @")){
            val options=session.sub("names").keys().asSequence().filter{it!=session.str("id")}.map{who->
                val name=session.nameOf(who)
                name to {field.setText(t+name+" ");field.setSelection(field.length())}
            }.toList()
            if(options.isNotEmpty())options("Mention a member",options)
        }
    }
    val compose=row().pad(8,10).apply{setBackgroundColor(if(light)0xDFF1F2FA.toInt() else 0xCF10142B.toInt())}
    compose.addView(action("Plus","Add attachment",false,highlight){attachments()}.apply{background=glass(surface,25)})
    compose.addView(field,LinearLayout.LayoutParams(0,WRAP,1f).apply{setMargins(dp(6),0,dp(6),0)})
    compose.addView(action("SendHorizontal","Send",true){
        val text=field.text.toString().trim()
        if(text.isNotEmpty()){
            if(session.has("group")&&!session.optBoolean("host")&&session.optInt("policy") and (1 or api.flags(text))!=0)return@action toast("This message type is disabled by the group admin")
            val names=session.sub("names")
            val mentions=A()
            for(who in names.keys()){
                val tag="@"+names.str(who)
                if(text.contains(tag))mentions.put(A(listOf(tag,who)))
            }
            val d=obj("text" to text,"mentions" to mentions).apply{reply?.let{put("reply",it)}}
            sendText(d);field.setText("");reply=null;quoted?.visibility=View.GONE
        }
    })
    root.addView(compose)
    compose.visibility=if(s.ready())View.VISIBLE else View.GONE
    refreshChat()
    if(engine.enabled&&!engine.power)engine.ping()
}
fun MainActivity.sendText(d:J){
    val s=session
    if(!s.ready())return
    d.put("mid",uuid())
    timeline?.addView(label(d.str("text"),prefs.optInt("size",16),false,Color.WHITE).apply{
        gravity=Gravity.END;pad(14,9);background=glass(accent);maxWidth=(dm.widthPixels*.75f).toInt()
    },LinearLayout.LayoutParams(WRAP,WRAP).apply{gravity=Gravity.END})
    log?.post{log?.fullScroll(View.FOCUS_DOWN)}
    engine.queue(s,d)
}
fun MainActivity.refreshChat(){
    val target=timeline?:return
    val key=rid
    val n=count
    val wanted=jump
    engine.read({
        val s=db.get("rooms",key)
        val messages=db.list(key,n).asReversed().toMutableList()
        if(wanted>0&&messages.none{it.optLong("seq")==wanted})db.get(key,wanted.toString())?.let{messages.add(0,it)}
        val jobs=db.list("out").asReversed().filter{it.str("rid")==key}
        Triple(s,messages,jobs)
    }){(room,lines,jobs)->
        if(target!==timeline)return@read
        if(room==null){home();return@read}
        if(room.ready()!=session.ready()||room.title()!=session.title()||room.sub("photos").toString()!=session.sub("photos").toString()||room.sub("group").str("photo")!=session.sub("group").str("photo")){room(room);return@read}
        session=room
        val others=room.arr("people").rows().filter{it.str("id")!=room.str("id")}
        val typing=others.firstOrNull{it.optBoolean("typing")}
        val online=others.count{it.optBoolean("online")}
        caption?.text=when{
            room.str("state")=="closed"->"Chat closed"
            room.optBoolean("offline")->"Reconnecting…"
            typing!=null->room.nameOf(typing.str("id"))+" is typing…"
            room.has("group")->"${others.size+1} members · $online online"
            online>0->"Online"
            others.isEmpty()->"Waiting for others"
            else->"Offline"
        }
        caption?.setTextColor(if(typing!=null||online>0)highlight else sub)
        val frame=requests!!
        frame.removeAllViews()
        if(room.optBoolean("host")&&room.str("code").isNotBlank()&&others.isEmpty()){
            frame.addView(row().apply{
                pad(12,4);background=glass(surface)
                addView(label("Room code  "+room.str("code"),15,true,highlight).flex())
                addView(action("Copy","Copy room code"){copy(room.str("code"))})
                addView(action("Share2","Share room code"){share("Join my KOX Chat with code "+room.str("code"))})
            },MATCH,WRAP)
        }
        val waiting=room.arr("pending").rows()
        if(waiting.isNotEmpty())frame.addView(button("Review ${waiting.size} join request(s)",true){review(waiting.first())},MATCH,WRAP)
        if(room.has("pinned")&&!room.isNull("pinned")){
            val pin=lines.firstOrNull{it.optLong("seq")==room.optLong("pinned")}
            if(pin!=null)frame.addView(label("Pinned   "+safe(pin.preview()),13,true,sub))
        }
        val oldY=log!!.scrollY;val bottom=oldY+log!!.height>=target.height-dp(95)
        val until=lines.lastOrNull()?.optLong("seq")?.toString().orEmpty()+jobs.size
        val fresh=latest.isEmpty()||latest!=until
        latest=until
        target.removeAllViews()
        if(!room.ready()){
            target.addView(label(when(room.str("state")){"closed"->"This room is closed";"rejected"->"Request declined";else->"Waiting for approval"},22,true))
            if(room.str("state")=="pending")target.addView(button("Cancel request"){engine.change(key,"cancel"){home()}},MATCH,WRAP)
        }
        if(lines.size==count)target.addView(button("Earlier messages"){count+=60;refreshChat()},MATCH,WRAP)
        target.addView(label("End-to-end encrypted",12,false,sub).apply{gravity=Gravity.CENTER},MATCH,WRAP)
        if(lines.isEmpty()&&jobs.isEmpty()&&room.ready()){
            target.gap(34)
            target.addView(label(if(others.isEmpty())"Invite someone with your room code" else "Say hello to start the conversation",14,true,sub).apply{gravity=Gravity.CENTER},MATCH,WRAP)
        }
        var day=""
        var selected:View?=null
        val bySeq=lines.associateBy{it.optLong("seq")}
        for(m in lines+jobs){
            val mine=m.str("sender")==room.str("id")
            val date=runCatching{Instant.parse(m.str("sent")).atZone(ZoneId.systemDefault()).toLocalDate()}.getOrNull()
            val title=if(date==null||date==LocalDate.now())"Today" else date.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
            if(title!=day){
                day=title
                target.addView(label(day,12,true,sub).apply{background=shape(surface,16);pad(13,6)},LinearLayout.LayoutParams(WRAP,WRAP).apply{gravity=Gravity.CENTER_HORIZONTAL;setMargins(0,dp(9),0,dp(12))})
            }
            val wrap=row().apply{gravity=if(mine)Gravity.END else Gravity.START}
            val fg=if(mine)Color.WHITE else ink
            val muted=if(mine)0xE6FFFFFF.toInt() else sub
            val card=col().pad(if(m.has("file"))6 else 12,if(m.has("file"))6 else 8).apply{
                background=glass(if(mine)accent else surface).apply{
                    val r=dp(19).toFloat();val t=dp(4).toFloat()
                    cornerRadii=if(mine)floatArrayOf(r,r,r,r,t,t,r,r) else floatArrayOf(r,r,r,r,r,r,t,t)
                }
            }
            val max=(dm.widthPixels*0.71).toInt()
            fun add(t:String,size:Int=15,color:Int=fg,bold:Boolean=false){
                card.addView(label(t,size,bold,color).apply{maxWidth=max;pad(2,2)},WRAP,WRAP)
            }
            if(!mine&&room.has("group"))add(room.nameOf(m.str("sender")),13,highlight,true)
            if(m.has("reply")){
                val ref=m.sub("reply").optLong("seq")
                card.addView(label(safe(bySeq[ref]?.preview()?:"Earlier message"),13,true,muted).apply{
                    maxWidth=max;maxLines=2;background=shape(0x21000000,9);pad(10,6)
                    setOnClickListener{jump=ref;refreshChat()}
                },WRAP,WRAP)
            }
            if(m.has("file")){
                if(m.str("thumb").isNotBlank())card.addView(avatar(m.str("name"),m.str("thumb"),192).apply{
                    background=shape(0,12);clipToOutline=true
                    layoutParams=LinearLayout.LayoutParams(minOf(max,dp(256)),dp(178))
                    if(this is ImageView)scaleType=ImageView.ScaleType.CENTER_CROP
                    contentDescription="Preview "+m.str("name")
                }) else card.addView(row().apply{
                    layoutParams=LinearLayout.LayoutParams(minOf(max,dp(248)),WRAP)
                    background=shape(0x20000000,13);pad(10,10)
                    addView(artIcon("FileText",40,fg).apply{background=shape(0x26ffffff,12);pad(8)})
                    addView(label(m.str("name").substringAfterLast('.', "File").uppercase().take(8),13,true,fg).pad(10,2).flex())
                    addView(artIcon(if(media.full(m))"FileCheck2" else "FileDown",26,fg))
                })
                card.addView(label(safe(m.str("name")),14,true,fg).apply{
                    maxWidth=max;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;pad(5,7)
                })
                if(!m.has("seq")){
                    val mid=m.str("mid")
                    card.addView(ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
                        tag="bar:$mid"
                        progressTintList=android.content.res.ColorStateList.valueOf("#73E5FF".color())
                        progress=engine.progress[mid]?.substringAfterLast(' ')?.removeSuffix("%")?.toIntOrNull()?:0
                    },minOf(max,dp(218)),dp(10))
                }
                val state=if(media.full(m))"Open or save" else "Download"
                card.addView(label(android.text.format.Formatter.formatFileSize(this,m.optLong("size"))+if(m.has("seq"))"  ·  $state" else "",12,false,muted).pad(6,1))
            }else add(safe(m.str("text")),prefs.optInt("size",16),if(safe(m.str("text"))!=m.str("text"))rose else fg)
            val seq=m.optLong("seq")
            val poll=m.arr("poll")
            if(wanted>0&&seq==wanted)selected=wrap
            if(seq>0&&poll.length() in 2..8)for(i in 0 until poll.length()){
                val votes=m.sub("votes")
                val total=votes.keys().asSequence().count{votes.optInt(it,-1)==i}
                card.addView(button(safe(poll.optString(i))+" · $total"){
                    engine.task({api.react(room,seq,"vote",i);db.get("rooms",key)?.let{engine.sync(it)}})
                }.apply{maxWidth=max;minWidth=minOf(max,dp(184))},WRAP,WRAP)
            }
            val acts=m.sub("reactions")
            if(acts.length()>0)add(acts.keys().asSequence().map{acts.str(it).take(6)}.joinToString(" "),14)
            val time=runCatching{Instant.parse(m.str("sent")).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))}.getOrDefault("")
            val read=others.isNotEmpty()&&others.all{it.optLong("seen")>=seq}
            val stamp=when{
                m.has("failed")->"Failed · tap to retry"
                seq==0L->engine.progress[m.str("mid")]?:if(room.optBoolean("offline"))"Offline · retrying" else "Sending…"
                else->(if(m.optBoolean("star"))"★  " else "")+(if(m.optLong("version")>0)"edited · " else "")+time
            }
            card.addView(label(stamp,11,false,if(m.has("failed"))rose else muted).apply{
                pad(2,1)
                if(seq>0&&mine){
                    val icon=symbol(if(read)"CheckCheck" else "Check",18,if(read)"#60E0FF".color() else muted)
                    setCompoundDrawables(null,null,icon,null);compoundDrawablePadding=dp(4)
                    contentDescription=stamp+if(read)" · Read" else " · Sent"
                }
            },LinearLayout.LayoutParams(WRAP,WRAP).apply{gravity=Gravity.END})
            if(seq==0L)card.getChildAt(card.childCount-1).tag=m.str("mid")
            card.setOnClickListener{
                if(seq==0L)queueOptions(m)
                else if(m.has("file"))viewAttachment(room,m)
                else if(!links(m.str("text")))messageMenu(room,m)
            }
            card.setOnLongClickListener{if(seq==0L)queueOptions(m) else messageMenu(room,m);true}
            wrap.addView(card,WRAP,WRAP);target.addView(wrap,MATCH,WRAP);target.gap(6)
        }
        if(fresh&&bottom&&wanted==0L)target.addOnLayoutChangeListener(object:View.OnLayoutChangeListener{
            override fun onLayoutChange(v:View,l:Int,t:Int,r:Int,b:Int,ol:Int,ot:Int,oright:Int,ob:Int){
                v.removeOnLayoutChangeListener(this)
                if(timeline===v)log?.scrollTo(0,v.height)
            }
        })
        log?.post{
            if(target===timeline){
                val v=selected
                if(v!=null&&jump==wanted){
                    jump=0;log?.scrollTo(0,maxOf(0,v.top-dp(56)));v.alpha=.45f;v.animate().alpha(1f).setDuration(750).start()
                }else log?.scrollTo(0,if(fresh&&bottom)target.height else oldY)
            }
        }
    }
}
fun MainActivity.queueOptions(m:J){
    val mid=m.str("mid")
    if(engine.progress.containsKey(mid))return toast("Transfer in progress")
    options("Queued message",listOf("Retry" to {engine.task({engine.retry(m)}){refreshChat()}},
        "Remove from queue" to {engine.task({db.remove("out",mid)}){refreshChat()}}))
}
fun MainActivity.messageMenu(s:J,m:J){
    val seq=m.getLong("seq");val key=s.str("rid")
    val own=m.str("sender")==s.str("id")
    val actions=mutableListOf<Pair<String,()->Unit>>()
    fun add(title:String,fn:()->Unit){actions.add(title to fn)}
    if(s.ready()){
        add("Reply"){reply=obj("seq" to seq,"sender" to m.str("sender"));quoted?.text="↪ "+safe(m.preview())+"    ×";quoted?.visibility=View.VISIBLE;editor?.requestFocus()}
        add("React"){options("Reaction",listOf("👍","❤️","😂","👏","😮","😢","Remove").map{v->v to {engine.task({api.react(s,seq,"react",if(v=="Remove")J.NULL else v)})}})}
        if(own&&!m.has("file")&&!m.has("poll"))add("Edit"){prompt("Edit message",m.str("text"),max=6500){t->
            if(t.isNotEmpty())engine.change(key,"edit",obj("seq" to seq,"version" to m.optLong("version"),"flags" to api.flags(t),"payload" to api.encode(s,obj("mid" to m.str("mid"),"text" to t).apply{if(m.has("reply"))put("reply",m.sub("reply"))})))
        }}
        if(s.has("group")){
            val pinned=s.optLong("pinned")==seq
            if(s.optInt("rights") and 32!=0||s.optInt("policy") and 1024==0)add(if(pinned)"Unpin" else "Pin"){engine.change(key,"pin",obj("seq" to if(pinned)null else seq))}
            if(s.optInt("rights") and 2!=0)add("Delete for everyone"){confirm("Delete message?","Remove this message from the group.","Delete"){engine.change(key,"moderate",obj("seq" to seq))}}
        }
    }
    val marked=engine.saved.contains(m)
    add(if(marked)"Remove from Saved" else "Save message"){
        fun keep(){
            withSaved{
                if(m.has("file")&&!marked)toast("Saving a private copy…")
                engine.read({runCatching{
                    if(marked)engine.saved.remove(engine.saved.ref(m))
                    else{
                        engine.saved.save(s,m)
                        db.get(key,seq.toString())?.let{db.message(key,it.put("star",true))}
                    }
                }.isSuccess.also{engine.saved.lock()}}){ok->
                    toast(if(!ok)"Could not save changes. Check storage and connection." else if(marked)"Removed from Saved" else "Saved on this device")
                    if(screen=="Chat")refreshChat()
                    if(screen=="Saved"&&engine.saved.locked())home("Saved")
                }
            }
        }
        if(m.has("file")&&!marked&&!media.full(m))confirm("Download to Saved?","Keep an independent copy on this device.","Download"){keep()} else keep()
    }
    if(!m.has("file")&&m.str("text").isNotBlank())add("Forward"){
        val chats=db.list("rooms").filter{it.ready()&&it.str("rid")!=key}
        if(chats.isEmpty())toast("Create or join another chat first")
        else options("Forward to",chats.map{other->other.title() to {
            engine.queue(other,obj("text" to safe(m.str("text"))));toast("Forwarding…")
        }})
    }
    add("Copy"){copy(safe(m.str("text",m.str("name"))))}
    if(m.has("file"))add("Save attachment"){saveAttachment(s,m)}
    add("Delete for me"){
        confirm("Delete local copy?","Saved messages will stay on this device.","Delete"){
            engine.task({engine.hideMessage(key,seq)}){refreshChat()}
        }
    }
    if(own)add("Message info"){engine.task({api.call("info",obj("seq" to seq),s)}){v->
        val readers=v.arr("readers").rows().joinToString("\n"){s.nameOf(it.str("id"))+" · "+it.str("read_at",if(it.optBoolean("seen"))"Read" else "No read time")}
        confirm("Message info","Sent "+m.str("sent")+"\n"+readers,"OK"){}
    }}
    options(safe(m.preview()),actions)
}
fun MainActivity.review(p:J){
    val s=session
    val profile=runCatching{api.applicant(s,p)}.getOrNull()
    val name=profile?.str("name")?.take(48).orEmpty()
    val actions=mutableListOf<Pair<String,()->Unit>>()
    fun choose(yes:Boolean){engine.task({api.decide(s,p,yes)}){toast(if(yes)"Accepted" else "Declined")}}
    if(name.isNotBlank())actions.add("Accept" to {choose(true)})
    actions.add("Reject" to {choose(false)})
    options(name.ifBlank{"Invalid request"}+"\nDOB · "+profile?.str("dob").orEmpty().take(10),actions)
}
fun MainActivity.attachments(){
    options("Add to chat",listOf("Photos or videos" to {pickFiles(true)},"Files" to {pickFiles(false)},"Poll" to {
        val q=field("Question",lim=180);val fields=(1..4).map{field("Option $it",lim=80)}
        val box=col().pad(18).apply{addView(q);fields.forEach{gap();addView(it)}}
        KoxForm(this).setTitle("New poll").setView(ScrollView(this).apply{addView(box)}).setPositiveButton("Send"){_,_->
            val answers=fields.map{it.text.toString().trim()}.filter{it.isNotBlank()}.distinct()
            if(q.text.isBlank()||answers.size<2)toast("Enter a question and two choices")
            else sendText(obj("text" to q.text.toString(),"poll" to A(answers)))
        }.setNegativeButton("Cancel",null).show().protectDialog()
    }))
}
fun MainActivity.pickFiles(photos:Boolean){
    fileRoom=session
    val i=Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
    if(photos)i.putExtra(Intent.EXTRA_MIME_TYPES,arrayOf("image/*","video/*"))
    auth=true;startActivityForResult(i,21)
}
fun MainActivity.saveAttachment(s:J,m:J){
    val n=runCatching{fileName(m.str("name"))}.getOrElse{return toast("This file type is blocked")}
    val mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substringAfterLast('.').lowercase())?:"application/octet-stream"
    if(!media.full(m)){engine.download(s,m,save=true);return}
    pendingFile=m;fileRoom=s
    db.put("local","export",obj("rid" to s.str("rid"),"seq" to m.optLong("seq")))
    auth=true
    runCatching{startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE,n),22)}
        .onFailure{auth=false;db.remove("local","export");toast("Enable the Android Files app to save documents.")}
}
private val linksRegex=Regex("""(?i)https?://[^\s<>"']+|[\w.%+-]+@[\w.-]+\.[a-z]{2,24}|(?:\b[a-z0-9-]+\.)+[a-z]{2,24}(?:/[^\s<>"]*)?|\+?\d[\d ().-]{5,20}\d""")
fun MainActivity.safe(text:String):String=linksRegex.replace(text){if(prefs.sub("blocked").has(it.value.trimEnd('.',',','!','?'))) "Scam Link" else it.value}
fun MainActivity.links(text:String):Boolean{
    val list=linksRegex.findAll(text).map{it.value.trimEnd('.',',','!','?')}.distinct().take(20).toList()
    if(list.isEmpty())return false
    fun show(value:String){
        if(prefs.sub("blocked").has(value))return toast("Scam Link · blocked on this device")
        val options=mutableListOf<Pair<String,()->Unit>>("Copy" to {copy(value)},"Share" to {share(value)})
        fun link(t:String,u:String){options.add(t to {launch(Intent(Intent.ACTION_VIEW,Uri.parse(u)))})}
        when{
            value.first().isDigit()&&value.none{it.isLetter()}||value.startsWith("+")->{
                val digits=value.filter{it.isDigit()}
                options.add("Call" to {launch(Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",value,null)))})
                link("WhatsApp","https://wa.me/$digits");link("Telegram","https://t.me/+$digits")
            }
            "@" in value&&"://" !in value->options.add("Send email" to {launch(Intent(Intent.ACTION_SENDTO,Uri.fromParts("mailto",value,null)))})
            else->{
                val url=if(value.startsWith("http",true)&&"://" in value)value else "https://$value"
                if(Uri.parse(url).userInfo==null)link("Open link",url)
                options.add("Mark as scam" to {prefs.put("blocked",prefs.sub("blocked").put(value,true));savePrefs();refreshChat()})
            }
        }
        options(value,options)
    }
    if(list.size==1)show(list.first())else options("Choose an item",list.map{v->safe(v) to {show(v)}})
    return true
}

fun MainActivity.searchMessages(s:J,filesOnly:Boolean=false){
    val key=s.str("rid")
    clear("Search messages");backAction={room(db.get("rooms",key)?:s)}
    head(if(filesOnly)"Shared files" else "Search messages")
    val q=field("Search text and file names")
    root.addView(col().pad(15,5).apply{addView(q)})
    val box=content()
    fun find(t:String){
        val ticket=++changed
        engine.read({db.list(key,Int.MAX_VALUE).filter{(!filesOnly||it.has("file"))&&safe(it.str("text")+" "+it.str("name")).contains(t,true)}.take(100)}){matches->
            if(ticket!=changed)return@read
            box.removeAllViews()
            if(matches.isEmpty())hint(box,"No matching messages on this device.")
            for(m in matches)entry(box,if(m.has("file"))"FileText" else "MessageCircle",safe(m.preview()),s.nameOf(m.str("sender"))){
                jump=m.optLong("seq");room(db.get("rooms",key)?:s)
            }
        }
    }
    q.watch{find(it)};find("")
}

fun MainActivity.viewAttachment(s:J,m:J){
    val ext=m.str("name").substringAfterLast('.').lowercase()
    val canView=ext in listOf("pdf","jpg","jpeg","png","webp","gif","bmp","txt","csv","log","md","json")&&m.optLong("size") in 1..12_582_912
    val actions=mutableListOf<Pair<String,()->Unit>>()
    val cached=media.full(m)
    if(canView)actions.add((if(cached)"Preview in KOX" else "Download and preview") to {
        if(cached)openPreview(s,m) else engine.download(s,m,preview=true)
    })
    if(!cached)actions.add("Download to encrypted storage" to {engine.download(s,m)})
    actions.add("Save to device" to {saveAttachment(s,m)})
    options(m.str("name"),actions)
}
fun MainActivity.pdfPage(s:J,m:J,index:Int){
    val source=screen
    val ticket=changed
    engine.read({
        val file=java.io.File.createTempFile("view-",".pdf",cacheDir)
        try{
            val descriptor=android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_WRITE)
            descriptor.use{fd->
                val out=java.io.FileOutputStream(file)
                file.delete()
                out.use{it.write(media.preview(s,m))}
                android.system.Os.lseek(fd.fileDescriptor,0,android.system.OsConstants.SEEK_SET)
                android.graphics.pdf.PdfRenderer(fd).use{pdf->
                    pdf.openPage(index).use{page->
                        val scale=1500.0/maxOf(1,page.height,page.width)
                        val b=Bitmap.createBitmap(maxOf(1,(page.width*scale).toInt()),maxOf(1,(page.height*scale).toInt()),Bitmap.Config.ARGB_8888)
                        b.eraseColor(Color.WHITE)
                        page.render(b,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        b to pdf.pageCount
                    }
                }
            }
        }finally{file.delete()}
    }){(bitmap,pages)->
        if(locked||screen!=source||changed!=ticket)return@read
        clear("Preview");backAction={room(db.get("rooms",s.str("rid"))?:s)}
        head("PDF preview",true,action("Download","Save to device"){saveAttachment(s,m)})
        val box=content()
        box.addView(label(m.str("name"),16,true).pad(0,8))
        box.addView(ImageView(this).apply{setImageBitmap(bitmap);adjustViewBounds=true;contentDescription="Page "+(index+1)},MATCH,WRAP)
        box.addView(row().apply{
            addView(action("ChevronLeft","Previous page"){if(index>0)pdfPage(s,m,index-1)}.apply{isEnabled=index>0;alpha=if(isEnabled)1f else .3f})
            addView(label("Page ${index+1} of $pages",14,true).apply{gravity=Gravity.CENTER}.flex())
            addView(action("ChevronRight","Next page"){if(index+1<pages)pdfPage(s,m,index+1)}.apply{isEnabled=index+1<pages;alpha=if(isEnabled)1f else .3f})
        })
    }
}
fun MainActivity.openPreview(s:J,m:J){
    val name=m.str("name")
    if(name.endsWith(".pdf",true))return pdfPage(s,m,0)
    engine.read({
        val data=media.preview(s,m)
        if(category(name) in listOf(16,128)){
            val o=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(data,0,data.size,o)
            require(o.outWidth>0&&o.outHeight>0)
            o.inJustDecodeBounds=false;o.inSampleSize=1
            while(maxOf(o.outHeight,o.outWidth)/o.inSampleSize>1500)o.inSampleSize*=2
            BitmapFactory.decodeByteArray(data,0,data.size,o) to ""
        }else null to String(data,0,minOf(64000,data.size),Charsets.UTF_8)
    }){(bitmap,text)->
        if(screen!="Chat"||s.str("rid")!=rid)return@read
        clear("Preview");backAction={room(db.get("rooms",s.str("rid"))?:s)}
        head("Preview")
        val box=content()
        box.addView(label(name,17,true))
        if(bitmap!=null)box.addView(ImageView(this).apply{
            setImageBitmap(bitmap);adjustViewBounds=true;contentDescription=name
        },MATCH,WRAP)
        else box.addView(label(text.ifBlank{"Preview unavailable"},15).apply{setTextIsSelectable(true)})
        box.gap();box.addView(button("Save or open with…",true){saveAttachment(s,m)})
    }
}
