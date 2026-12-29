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
    clear("Chat");session=s;count=60;latest="";engine.focus=rid
    val bar=row().pad(12,8)
    bar.addView(button("‹"){home()}.apply{contentDescription="Back to chats";textSize=22f})
    val titles=col().pad(8,0)
    titles.addView(label(s.title(),18,true).apply{maxLines=1})
    caption=label("Connecting…",12,false,sub);titles.addView(caption)
    titles.setOnClickListener{infoPage()}
    bar.addView(titles.flex());bar.addView(button("•••"){infoPage()}.apply{contentDescription="Chat settings"})
    root.addView(bar)
    requests=col().pad(12,0);root.addView(requests)
    val lines=col().pad(12,10)
    timeline=lines
    val scroll=ScrollView(this).apply{isFillViewport=true;addView(lines,MATCH,WRAP)}
    log=scroll;root.fill(scroll)
    notice=label("",12,false,sub).pad(14,1)
    root.addView(notice)
    quoted=label("",14,true).apply{visibility=View.GONE;pad(18,9);setOnClickListener{reply=null;visibility=View.GONE}}
    root.addView(quoted)
    val field=field("Message",drafts[rid]?:"",6500)
    editor=field
    field.isSingleLine=false;field.maxLines=4;field.minLines=1
    field.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
    field.watch{t->
        engine.typing=if(t.isBlank())0 else now()
        if(t=="@"||t.endsWith(" @")){
            val options=session.sub("names").keys().asSequence().filter{it!=session.str("id")}.map{who->
                val name=session.nameOf(who)
                name to {field.setText(t+name+" ");field.setSelection(field.length())}
            }.toList()
            if(options.isNotEmpty())options("Mention a member",options)
        }
    }
    val compose=row().pad(9,10)
    compose.addView(button("+"){attachments()}.apply{contentDescription="Add attachment";textSize=19f})
    compose.addView(field,LinearLayout.LayoutParams(0,WRAP,1f).apply{setMargins(dp(6),0,dp(6),0)})
    compose.addView(button("➤",true){
        val text=field.text.toString().trim()
        if(text.isNotEmpty()){
            val names=session.sub("names")
            val mentions=A()
            for(who in names.keys()){
                val tag="@"+names.str(who)
                if(text.contains(tag))mentions.put(A(listOf(tag,who)))
            }
            val d=obj("text" to text,"mentions" to mentions).apply{reply?.let{put("reply",it)}}
            sendText(d);field.setText("");reply=null;quoted?.visibility=View.GONE
        }
    }.apply{contentDescription="Send"})
    root.addView(compose)
    compose.visibility=if(s.ready())View.VISIBLE else View.GONE
    refreshChat()
}
fun MainActivity.sendText(d:J){
    val s=session
    if(!s.ready())return
    d.put("mid",uuid())
    timeline?.addView(label(d.str("text")+"   ◷",16).apply{gravity=Gravity.END;pad(10,10)})
    log?.post{log?.fullScroll(View.FOCUS_DOWN)}
    engine.task({engine.enqueue(s,d)})
}
fun MainActivity.refreshChat(){
    val target=timeline?:return
    val key=rid
    val n=count
    engine.task({
        val s=db.get("rooms",key)
        val messages=db.list(key,n).asReversed()
        val jobs=db.list("out").asReversed().filter{it.str("rid")==key}
        Triple(s,messages,jobs)
    }){(room,lines,jobs)->
        if(target!==timeline)return@task
        if(room==null){home();return@task}
        if(room.ready()!=session.ready()||room.title()!=session.title()){room(room);return@task}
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
        val frame=requests!!
        frame.removeAllViews()
        if(room.optBoolean("host")&&room.str("code").isNotBlank()&&others.isEmpty()){
            frame.addView(button("Share room code   "+room.str("code")){share(room.str("code"))},MATCH,WRAP)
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
        val bySeq=lines.associateBy{it.optLong("seq")}
        for(m in lines+jobs){
            val mine=m.str("sender")==room.str("id")
            val wrap=row().apply{gravity=if(mine)Gravity.END else Gravity.START}
            val card=col().pad(12,8).apply{background=shape(if(mine)"#4C4099".color() else surface,17)}
            val max=(dm.widthPixels*0.71).toInt()
            fun add(t:String,size:Int=15,color:Int=ink,bold:Boolean=false){
                card.addView(label(t,size,bold,color).apply{maxWidth=max})
            }
            if(!mine)add(room.nameOf(m.str("sender")),12,"#BCB3FF".color(),true)
            if(m.has("reply"))add("↪  "+safe(bySeq[m.sub("reply").optLong("seq")]?.preview()?:"Earlier message"),13,sub)
            if(m.has("file")){
                if(m.str("thumb").isNotBlank())card.addView(avatar(m.str("name"),m.str("thumb"),88))
                add("▤  "+safe(m.str("name")),16,ink,true)
                val state=if(media.full(m))"Save or open" else "Download"
                add("${m.optLong("size")/1024} KB  ·  $state",12,sub)
            }else add(safe(m.str("text")),16,if(safe(m.str("text"))!=m.str("text"))rose else ink)
            val seq=m.optLong("seq")
            val poll=m.arr("poll")
            if(seq>0&&poll.length() in 2..8)for(i in 0 until poll.length()){
                val votes=m.sub("votes")
                val total=votes.keys().asSequence().count{votes.optInt(it,-1)==i}
                card.addView(button(safe(poll.optString(i))+" · $total"){
                    engine.task({api.react(room,seq,"vote",i);db.get("rooms",key)?.let{engine.sync(it)}})
                }.apply{maxWidth=max})
            }
            val acts=m.sub("reactions")
            if(acts.length()>0)add(acts.keys().asSequence().map{acts.str(it).take(6)}.joinToString(" "),14)
            val time=runCatching{Instant.parse(m.str("sent")).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))}.getOrDefault("")
            val read=others.isNotEmpty()&&others.all{it.optLong("seen")>=seq}
            val stamp=when{
                m.has("failed")->"Failed · tap to retry"
                seq==0L->engine.progress[m.str("mid")]?:"Queued"
                else->(if(m.optBoolean("star"))"★  " else "")+(if(m.optLong("version")>0)"edited · " else "")+time+if(mine)if(read)"  ✓✓" else "  ✓" else ""
            }
            add(stamp,11,if(m.has("failed"))rose else "#D0CFE6".color())
            if(seq==0L)card.getChildAt(card.childCount-1).tag=m.str("mid")
            card.setOnClickListener{
                if(seq==0L)queueOptions(m)
                else if(m.has("file"))saveAttachment(room,m)
                else if(!links(m.str("text")))messageMenu(room,m)
            }
            card.setOnLongClickListener{if(seq==0L)queueOptions(m) else messageMenu(room,m);true}
            wrap.addView(card);target.addView(wrap,MATCH,WRAP);target.gap(6)
        }
        log?.post{if(target===timeline)log?.scrollTo(0,if(fresh&&bottom)target.height else oldY)}
    }
}
fun MainActivity.queueOptions(m:J){
    val mid=m.str("mid")
    if(engine.progress.containsKey(mid))return toast("Transfer in progress")
    options("Queued message",listOf("Retry" to {engine.task({m.remove("failed");db.put("out",mid,m)}){refreshChat()}},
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
    add(if(m.optBoolean("star"))"Unsave" else "Save message"){engine.task({db.message(key,m.put("star",!m.optBoolean("star")))}){refreshChat()}}
    add("Copy"){copy(safe(m.str("text",m.str("name"))))}
    if(m.has("file"))add("Save attachment"){saveAttachment(s,m)}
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
        android.app.AlertDialog.Builder(this).setTitle("New poll").setView(ScrollView(this).apply{addView(box)}).setPositiveButton("Send"){_,_->
            val answers=fields.map{it.text.toString().trim()}.filter{it.isNotBlank()}.distinct()
            if(q.text.isBlank()||answers.size<2)toast("Enter a question and two choices")
            else sendText(obj("text" to q.text.toString(),"poll" to A(answers)))
        }.setNegativeButton("Cancel",null).show()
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
    pendingFile=m;fileRoom=s
    auth=true;startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE,n),22)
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
