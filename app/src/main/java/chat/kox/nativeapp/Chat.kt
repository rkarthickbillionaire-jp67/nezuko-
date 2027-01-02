package chat.kox.nativeapp
import android.content.*
import android.graphics.*
import android.net.Uri
import android.view.*
import android.widget.*
import android.text.InputType
import java.time.*
import java.time.format.DateTimeFormatter

// Pin only when following the conversation. Restore the same visible row
// when older messages are inserted or media above it changes height.
private class ChatScroll(ctx:Context,val lines:LinearLayout):ScrollView(ctx){
    var stick=false
    var anchor:View?=null
    var offset=0
    var anchorY=0
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        val wasAtEnd=height>0&&lines.height-scrollY<=height+1
        super.onLayout(changed,l,t,r,b)
        val item=anchor
        if(stick||wasAtEnd&&item==null)scrollTo(0,lines.height)
        else if(item!=null&&item.parent===lines&&scrollY==anchorY)scrollTo(0,item.top-offset)
        anchor=null;stick=false
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        if(oldh>0&&lines.height-scrollY<=oldh+1)stick=true
        super.onSizeChanged(w,h,oldw,oldh)
    }
}

fun MainActivity.room(s:J){
    if(locked)return
    clear("Chat");session=s;count=60;latest="";engine.focus=rid
    manager.cancel(rid,261)
    val bar=row().pad(6,5).apply{background=shape(surface,0)}
    val peer=s.arr("people").rows().firstOrNull{it.str("id")!=s.str("id")}?.str("id")?:""
    chatQuery=""
    bar.addView(action("ArrowLeft","Back to chats"){home(previousTab)})
    chatIdentity=col().apply{
        addView(avatar(s.title(),if(s.has("group"))s.sub("group").str("photo") else s.sub("photos").str(peer),42))
        setOnClickListener{infoPage()}
    }
    bar.addView(chatIdentity)
    val titles=col().pad(8,0)
    chatTitle=label(s.title(),18,true).apply{pad(4,2);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END}
    titles.addView(chatTitle)
    caption=label("Connecting…",13,false,sub).apply{pad(4,1);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END};titles.addView(caption)
    titles.setOnClickListener{infoPage()}
    bar.addView(titles.flex())
    bar.addView(action("Search","Search messages"){searchMessages(s)})
    bar.addView(action("Settings","Chat settings"){infoPage()})
    root.addView(bar)
    requests=col().pad(12,0);root.addView(requests)
    val lines=col().pad(12,10)
    timeline=lines
    val scroll=ChatScroll(this,lines).apply{isFillViewport=true;isSmoothScrollingEnabled=false;overScrollMode=View.OVER_SCROLL_NEVER;addView(lines,MATCH,WRAP)}
    if(prefs.optBoolean("wallpaper",true)){
        val paper=android.graphics.drawable.BitmapDrawable(resources,art.wallpaper)
        paper.setTileModeXY(Shader.TileMode.REPEAT,Shader.TileMode.REPEAT)
        paper.alpha=if(light)195 else 145
        scroll.background=paper
    }
    val recent=button("Latest"){scroll.scrollTo(0,lines.height)}.apply{
        visibility=View.GONE;minHeight=dp(40);pad(16,7);background=glass(surface,24)
        setCompoundDrawables(symbol("ArrowDown",18,highlight),null,null,null);compoundDrawablePadding=dp(7)
    }
    unreadJump=recent
    scroll.setOnScrollChangeListener{_,_,y,_,_->recent.visibility=if(y+scroll.height<lines.height-dp(96))View.VISIBLE else View.GONE}
    log=scroll
    root.fill(FrameLayout(this).apply{
        addView(scroll,MATCH,MATCH)
        addView(recent,FrameLayout.LayoutParams(WRAP,WRAP,Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply{bottomMargin=dp(8)})
    })
    notice=label("",12,false,sub).pad(14,1).apply{visibility=View.GONE;maxLines=1}
    root.addView(notice)
    quoted=label("",14,true).apply{visibility=View.GONE;pad(18,9);setOnClickListener{reply=null;visibility=View.GONE}}
    root.addView(quoted)
    if(rid !in drafts)db.get("drafts",rid)?.let{drafts[rid]=it.str("text")}
    val field=field("Type a message",drafts[rid]?:"",6500)
    editor=field
    field.background=null;field.pad(6,10)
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
    val compose=row().pad(6,5).apply{
        background=glass(if(light)Color.WHITE else blend(surface,0xff090e21.toInt(),.37f),33)
    }
    compose.addView(action("Plus","Add attachment",false,highlight){attachments()}.apply{background=shape(blend(surface,accent,.18f),26)})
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
    root.addView(compose,LinearLayout.LayoutParams(MATCH,WRAP).apply{setMargins(dp(10),dp(6),dp(10),dp(8))})
    compose.visibility=if(s.ready())View.VISIBLE else View.GONE
    refreshChat()
    if(engine.enabled&&!engine.power)engine.ping()
}
fun MainActivity.sendText(d:J){
    val s=session
    if(!s.ready())return
    d.put("mid",uuid())
    // Draw one real outbox row as soon as the local write completes.
    // A second temporary bubble causes a size jump on every send.
    log?.let{it.scrollTo(0,timeline?.height?:0)}
    engine.queue(s,d)
}
fun MainActivity.refreshChat(){
    val target=timeline?:return
    val key=rid
    val n=count
    val wanted=jump
    val ticket=++chatRead
    engine.read({
        if(ticket!=chatRead)return@read null
        val s=db.get("rooms",key)
        val messages=db.list(key,n).asReversed().toMutableList()
        if(wanted>0&&messages.none{it.optLong("seq")==wanted})db.get(key,wanted.toString())?.let{messages.add(0,it)}
        val jobs=db.list("out").asReversed().filter{it.str("rid")==key}
        val available=(messages+jobs).filter{it.has("file")&&media.full(it)}.map{it.str("file")}.toSet()
        val signatures=(messages+jobs).map{it.toString()}
        Triple(s,messages to jobs,available to signatures)
    }){result->
        if(target!==timeline||ticket!=chatRead||result==null)return@read
        val room=result.first
        val (lines,jobs)=result.second
        val (available,signatures)=result.third
        if(room==null){home();return@read}
        if(room.ready()!=session.ready()){room(room);return@read}
        fun photo(r:J)=if(r.has("group"))r.sub("group").str("photo") else r.sub("photos").str(r.arr("people").rows().firstOrNull{it.str("id")!=r.str("id")}?.str("id")?:"")
        if(room.title()!=session.title()||photo(room)!=photo(session)){
            chatTitle?.text=room.title()
            chatIdentity?.apply{removeAllViews();addView(avatar(room.title(),photo(room),42))}
        }
        session=room
        val others=room.arr("people").rows().filter{it.str("id")!=room.str("id")}
        val typing=others.firstOrNull{it.optBoolean("typing")}
        val online=others.count{it.optBoolean("online")}
        val statusText=when{
            room.str("state")=="closed"->"Local history · Read only"
            room.optBoolean("offline")->"Reconnecting…"
            typing!=null->room.nameOf(typing.str("id"))+" is typing…"
            room.has("group")->"${others.size+1} members · $online online"
            online>0->"Online"
            others.isEmpty()->"Waiting for others"
            else->"Offline"
        }
        if(caption?.text!=statusText)caption?.text=statusText
        caption?.setTextColor(if(room.ready()&&(typing!=null||online>0))highlight else sub)
        val frame=requests!!
        val frameKey=listOf(room.str("code"),others.isEmpty(),room.str("pending"),room.str("pinned"),lines.firstOrNull{it.optLong("seq")==room.optLong("pinned")}?.preview())
        if(frame.tag!=frameKey){
        frame.tag=frameKey;frame.removeAllViews()
        if(room.ready()&&room.optBoolean("host")&&room.str("code").isNotBlank()&&others.isEmpty()){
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
        }
        val oldY=log!!.scrollY;val bottom=oldY+log!!.height>=target.height-dp(95)
        val until=lines.lastOrNull()?.optLong("seq").toString()+"-"+jobs.lastOrNull()?.str("mid")
        val fresh=latest.isEmpty()||latest!=until
        latest=until
        val view=log as ChatScroll
        val anchor=if(!bottom&&wanted==0L)(0 until target.childCount).asSequence()
            .map{target.getChildAt(it)}.firstOrNull{it is LinearLayout&&it.bottom>oldY} else null
        val offset=anchor?.top?.minus(oldY)?:0
        val rows=Rows(target)
        val animateNew=fresh&&target.childCount>0&&bottom&&wanted==0L&&prefs.optBoolean("motion",true)
        if(!room.ready()){
            rows.put("state",room.str("state")){label(when(room.str("state")){"closed"->"Saved on this device";"rejected"->"Request declined";else->"Waiting for approval"},22,true)}
            if(room.str("state")=="pending")rows.put("cancel"){button("Cancel request"){engine.change(key,"cancel"){home()}}}
        }
        if(lines.size==count)rows.put("more"){button("Earlier messages"){count+=60;refreshChat()}}
        rows.put("lock"){label("End-to-end encrypted",12,false,sub).apply{gravity=Gravity.CENTER}}
        if(lines.isEmpty()&&jobs.isEmpty()&&room.ready()){
            rows.put("empty",others.isEmpty()){label(if(others.isEmpty())"Invite someone with your room code" else "Say hello to start the conversation",14,true,sub).apply{gravity=Gravity.CENTER;pad(12,34)}}
        }
        var day=""
        var selected:View?=null
        val bySeq=lines.associateBy{it.optLong("seq")}
        val once=LocalDate.now()
        val zone=ZoneId.systemDefault()
        val fmt=DateTimeFormatter.ofPattern("HH:mm")
        val oldestSeen=others.minOfOrNull{it.optLong("seen")}?:0L
        for((position,m) in (lines+jobs).withIndex()){
            val mine=m.str("sender")==room.str("id")
            val seq=m.optLong("seq")
            val whenSent=runCatching{Instant.parse(m.str("sent")).atZone(zone)}.getOrNull()
            val date=whenSent?.toLocalDate()
            val title=if(date==null||date==once)"Today" else date.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
            if(title!=day){
                day=title
                rows.put("day:$day:$seq",title){label(title,12,true,sub).apply{
                    background=shape(surface,16);pad(13,6)
                    layoutParams=LinearLayout.LayoutParams(WRAP,WRAP).apply{gravity=Gravity.CENTER_HORIZONTAL;setMargins(0,dp(9),0,dp(12))}
                }}
            }
            val read=seq>0&&oldestSeen>=seq
            val cached=m.str("file") in available
            val rowId=if(seq>0)"m:$seq" else "job:"+m.str("mid")
            val signature=listOf(signatures[position],read,room.nameOf(m.str("sender")),room.has("group"),room.ready(),cached,room.optBoolean("offline")&&seq==0L,bySeq[m.sub("reply").optLong("seq")]?.preview())
            val rendered=rows.put(rowId,signature){
            val wrap=row().apply{
                gravity=if(mine)Gravity.END else Gravity.START
                layoutParams=LinearLayout.LayoutParams(MATCH,WRAP)
            }
            val fg=if(mine)Color.WHITE else ink
            val muted=if(mine)0xE6FFFFFF.toInt() else sub
            val card=col().pad(if(m.has("file"))6 else 12,if(m.has("file"))6 else 8).apply{
                background=glass(if(mine)blend(accent,0xff101634.toInt(),if(light).12f else .38f) else surface).apply{
                    val r=dp(19).toFloat();val t=dp(4).toFloat()
                    cornerRadii=if(mine)floatArrayOf(r,r,t,t,r,r,r,r) else floatArrayOf(t,t,r,r,r,r,r,r)
                }
            }
            val max=minOf(dp(410),(dm.widthPixels*(if(m.has("file")||m.has("poll"))0.835 else 0.74)).toInt())
            val wide=if(m.has("file")||m.has("poll"))minOf(max,dp(323)) else 0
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
            val poll=m.arr("poll")
            if(m.has("file"))fileCard(card,room,m,max,fg,muted,cached)
            else{
                if(poll.length()>0)card.addView(label("Poll",13,true,muted).apply{
                    setCompoundDrawables(symbol("ChartNoAxesColumn",17,muted),null,null,null);compoundDrawablePadding=dp(7)
                })
                val msg=safe(m.str("text"))
                add(msg,prefs.optInt("size",16),if(msg!=m.str("text"))rose else fg,poll.length()>0)
            }
            if(seq>0&&poll.length() in 2..8)for(i in 0 until poll.length()){
                val votes=m.sub("votes")
                val total=votes.keys().asSequence().count{votes.optInt(it,-1)==i}
                val chosen=votes.optInt(room.str("id"),-1)==i
                card.gap(5)
                card.addView(button(safe(poll.optString(i))+"   ·   $total"){
                    engine.task({api.react(room,seq,"vote",i);db.get("rooms",key)?.let{engine.sync(it)}})
                }.apply{
                    gravity=Gravity.CENTER_VERTICAL;setTextColor(fg)
                    background=shape(if(chosen)0x49a0ceff else if(mine)0x1fffffff else 0x186e78cb,14)
                    setCompoundDrawables(symbol(if(chosen)"CircleCheck" else "Plus",18,fg),null,null,null)
                    compoundDrawablePadding=dp(9);minHeight=dp(44)
                },wide,WRAP)
            }
            val acts=m.sub("reactions")
            if(acts.length()>0){
                val counts=acts.keys().asSequence().map{acts.str(it).take(6)}.groupingBy{it}.eachCount()
                card.gap(6)
                card.addView(label(counts.entries.joinToString("   "){it.key+" "+it.value},13,true,fg).apply{
                    pad(9,5);background=shape(0x207c91ed,16);maxWidth=max
                },WRAP,WRAP)
            }
            val time=whenSent?.format(fmt).orEmpty()
            val stamp=when{
                m.has("failed")->"Failed · tap to retry"
                seq==0L->engine.progress[m.str("mid")]?:if(room.optBoolean("offline"))"Offline · retrying" else "Sending…"
                else->(if(m.optLong("version")>0)"edited · " else "")+time
            }
            if(m.optBoolean("serverRemoved"))add("Local copy · Removed from server",12,muted)
            footer(card,m,mine,read,stamp,muted,wide)
            card.setOnClickListener{
                if(seq==0L)queueOptions(m)
                else if(m.has("file"))viewAttachment(session,m)
                else if(!links(m.str("text")))messageMenu(session,m)
            }
            card.setOnLongClickListener{if(seq==0L)queueOptions(m) else messageMenu(session,m);true}
            if(seq>0&&room.ready())swipeReply(card,m)
            wrap.addView(card,WRAP,WRAP)
            if(animateNew&&position==lines.size+jobs.size-1&&(seq==0L||!mine)){
                card.alpha=.65f;card.animate().alpha(1f).setDuration(140).start()
            }
            wrap
            }
            if(wanted>0&&seq==wanted)selected=rendered
            rows.put("space:$rowId"){Space(this).apply{layoutParams=LinearLayout.LayoutParams(1,dp(6))}}
        }
        rows.finish()
        if(target.isLayoutRequested){
            if(bottom&&wanted==0L)view.stick=true
            view.anchor=anchor;view.offset=offset;view.anchorY=oldY
        }
        log?.post{
            if(target===timeline&&chatRead==ticket){
                val v=selected
                if(v!=null&&jump==wanted){
                    jump=0;view.stick=false;view.scrollTo(0,maxOf(0,v.top-dp(56)))
                    if(prefs.optBoolean("motion",true)){v.alpha=.6f;v.animate().alpha(1f).setDuration(260).start()}
                }else if(fresh&&bottom)log?.scrollTo(0,target.height)
                unreadJump?.visibility=if((log?.scrollY?:0)+(log?.height?:0)<target.height-dp(96))View.VISIBLE else View.GONE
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
    if(s.ready()&&!m.optBoolean("serverRemoved")){
        add("Reply"){replyTo(m)}
        if(own&&!m.has("file")&&!m.has("poll"))add("Edit"){prompt("Edit message",m.str("text"),max=6500){t->
            if(t.isNotEmpty())engine.change(key,"edit",obj("seq" to seq,"version" to m.optLong("version"),"flags" to api.flags(t),"payload" to api.encode(s,obj("mid" to m.str("mid"),"text" to t).apply{if(m.has("reply"))put("reply",m.sub("reply"))})))
        }}
        if(s.has("group")){
            val pinned=s.optLong("pinned")==seq
            if(s.optInt("rights") and 32!=0||s.optInt("policy") and 1024==0)add(if(pinned)"Unpin" else "Pin"){engine.change(key,"pin",obj("seq" to if(pinned)null else seq))}
            if(s.optInt("rights") and 2!=0)add("Remove from server"){confirm("Delete message?","Remove the server copy. Synced copies remain on devices.","Delete"){engine.change(key,"moderate",obj("seq" to seq))}}
        }
    }
    val marked=engine.saved.contains(m)
    add(if(marked)"Remove from Saved" else "Save message"){bookmark(s,m)}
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
    messageSheet(s,m,actions)
}
fun MainActivity.bookmark(s:J,m:J){
    val marked=engine.saved.contains(m)
    val key=s.str("rid")
    val seq=m.getLong("seq")
        fun keep(){
            fun work(){
                if(m.has("file")&&!marked)toast("Saving a private copy…")
                engine.saveWork({runCatching{
                    if(marked)engine.saved.remove(engine.saved.ref(m))
                    else{
                        engine.saved.save(s,m)
                        if(m.has("file")&&m.str("sender")!=s.str("id")&&media.full(m))engine.acknowledge(m)
                        db.get(key,seq.toString())?.let{db.message(key,it.put("star",true))}
                    }
                }.isSuccess}){ok->
                    if(screen!="Saved"&&screen!="Saved preview")engine.saved.lock()
                    toast(if(!ok)"Could not save changes. Check storage and connection." else if(marked)"Removed from Saved" else "Added to Saved")
                    if(screen=="Chat")refreshChat()
                    if(screen=="Saved"&&engine.saved.locked())home("Saved")
                }
            }
            if(marked||engine.saved.requiresUnlock())withSaved{work()} else work()
        }
        keep()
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
    val mime=attachmentMime(n)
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
    val canView=previewable(m)
    val actions=mutableListOf<Pair<String,()->Unit>>()
    val cached=media.full(m)
    if(canView)actions.add((if(cached)"Preview in KOX" else "Download and preview") to {
        if(cached)openPreview(s,m) else engine.download(s,m,preview=true)
    })
    if(!cached)actions.add("Download to encrypted storage" to {engine.download(s,m)})
    actions.add("Save to device" to {saveAttachment(s,m)})
    actions.add("Open with" to {openWith(s,m)})
    options(m.str("name"),actions)
}
fun MainActivity.pdfPage(s:J,m:J,index:Int,saved:Boolean=false){
    val source=screen
    val ticket=changed
    engine.read({
        val file=java.io.File.createTempFile("view-",".pdf",cacheDir)
        try{
            val descriptor=android.os.ParcelFileDescriptor.open(file,android.os.ParcelFileDescriptor.MODE_READ_WRITE)
            descriptor.use{fd->
                val out=java.io.FileOutputStream(file)
                file.delete()
                out.use{it.write(if(saved)engine.saved.preview(m) else media.preview(s,m))}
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
        if(saved){
            if(!engine.visible||engine.saved.locked())return@read
            clear("Saved preview");backAction={home("Saved")}
        }else{clear("Preview");backAction={room(db.get("rooms",s.str("rid"))?:s)}}
        head("PDF preview",true,action("Download","Save to device"){if(saved)downloadSaved(m) else saveAttachment(s,m)})
        val box=content()
        box.addView(label(m.str("name"),16,true).pad(0,8))
        if(saved)savedFileActions(box,m,false)
        box.addView(ImageView(this).apply{setImageBitmap(bitmap);adjustViewBounds=true;contentDescription="Page "+(index+1)},MATCH,WRAP)
        box.addView(row().apply{
            addView(action("ChevronLeft","Previous page"){if(index>0)pdfPage(s,m,index-1,saved)}.apply{isEnabled=index>0;alpha=if(isEnabled)1f else .3f})
            addView(label("Page ${index+1} of $pages",14,true).apply{gravity=Gravity.CENTER}.flex())
            addView(action("ChevronRight","Next page"){if(index+1<pages)pdfPage(s,m,index+1,saved)}.apply{isEnabled=index+1<pages;alpha=if(isEnabled)1f else .3f})
        })
    }
}
fun MainActivity.openPreview(s:J,m:J,saved:Boolean=false){
    val name=m.str("name")
    if(name.endsWith(".pdf",true))return pdfPage(s,m,0,saved)
    engine.read({
        val data=if(saved)engine.saved.preview(m) else media.preview(s,m)
        if(category(name) in listOf(16,128)){
            val o=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(data,0,data.size,o)
            require(o.outWidth>0&&o.outHeight>0)
            o.inJustDecodeBounds=false;o.inSampleSize=1
            while(maxOf(o.outHeight,o.outWidth)/o.inSampleSize>1500)o.inSampleSize*=2
            BitmapFactory.decodeByteArray(data,0,data.size,o) to ""
        }else null to String(data,0,minOf(64000,data.size),Charsets.UTF_8)
    }){(bitmap,text)->
        if(locked||(if(saved)screen!="Saved" else screen!="Chat"||s.str("rid")!=rid))return@read
        if(saved){
            if(!engine.visible||engine.saved.locked())return@read
            clear("Saved preview");backAction={home("Saved")}
        }else{clear("Preview");backAction={room(db.get("rooms",s.str("rid"))?:s)}}
        head("Preview")
        val box=content()
        box.addView(label(name,17,true))
        if(bitmap!=null)box.addView(ImageView(this).apply{
            setImageBitmap(bitmap);adjustViewBounds=true;contentDescription=name
        },MATCH,WRAP)
        else box.addView(label(text.ifBlank{"Preview unavailable"},15).apply{setTextIsSelectable(true)})
        box.gap();if(saved)savedFileActions(box,m,false) else box.addView(button("Save or open with…",true){saveAttachment(s,m)})
    }
}

@Suppress("ClickableViewAccessibility")
private fun MainActivity.swipeReply(card:View,m:J){
    val slop=ViewConfiguration.get(this).scaledTouchSlop
    val threshold=dp(50)
    var x=0f;var y=0f;var taken=false;var hit=false
    card.setOnTouchListener{v,e->
        val dx=x-e.rawX
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{x=e.rawX;y=e.rawY;taken=false;hit=false}
            MotionEvent.ACTION_MOVE->{
                if(!taken&&dx>slop&&dx>1.6f*kotlin.math.abs(y-e.rawY)){
                    taken=true;v.cancelLongPress();v.isPressed=false
                    v.parent.requestDisallowInterceptTouchEvent(true)
                }
                if(taken){
                    if(dx>=threshold&&!hit)v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    hit=dx>=threshold
                    v.translationX=-dx.coerceIn(0f,dp(58).toFloat())
                }
            }
            MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_UP->if(taken){
                v.parent.requestDisallowInterceptTouchEvent(false)
                if(prefs.optBoolean("motion",true))v.animate().translationX(0f).setDuration(115).start() else v.translationX=0f
                if(hit&&e.actionMasked==MotionEvent.ACTION_UP&&dx>=threshold)replyTo(m)
            }
        }
        taken
    }
}
