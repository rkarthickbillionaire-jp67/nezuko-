package chat.kox.nativeapp

import android.app.Dialog
import android.view.*
import android.widget.*
import android.graphics.*
import android.graphics.drawable.*
import android.content.res.ColorStateList
import android.text.TextUtils
import java.time.*
import java.time.format.DateTimeFormatter

// Keep the same view and listeners for an unchanged row. Reordering and
// pagination move existing views instead of replacing the entire scroll area.
class Rows(private val host:LinearLayout){
    private data class Row(val key:String,val signature:Any)
    private val old=HashMap<String,View>()
    private var pos=0
    init{
        for(i in 0 until host.childCount){
            val v=host.getChildAt(i)
            (v.tag as? Row)?.let{old[it.key]=v}
        }
    }
    fun put(key:String,signature:Any=key,make:()->View):View{
        val token=Row(key,signature)
        val previous=old[key]
        val child=if(previous?.tag==token)previous else make().apply{tag=token}
        if(host.getChildAt(pos)!==child){
            if(previous?.parent===host)host.removeView(previous)
            host.addView(child,pos)
        }
        pos++
        return child
    }
    fun finish(){if(host.childCount>pos)host.removeViews(pos,host.childCount-pos)}
}

private fun MainActivity.tile(k:String,text:String,fg:Int,bg:Int,vertical:Boolean=false,fn:()->Unit)=label(text,if(vertical)15 else 13,true,fg).apply{
    val image=symbol(k,if(vertical)24 else 17,fg)
    if(vertical)setCompoundDrawables(null,image,null,null) else setCompoundDrawables(image,null,null,null)
    compoundDrawablePadding=dp(if(vertical)7 else 4)
    pad(5,if(vertical)14 else 9)
    minHeight=dp(44);gravity=Gravity.CENTER
    background=RippleDrawable(ColorStateList.valueOf(0x27aaaaee),shape(bg,if(vertical)19 else 13),null)
    isFocusable=true;filterTouchesWhenObscured=true;setOnClickListener{fn()}
}

fun MainActivity.fileCard(card:LinearLayout,s:J,m:J,max:Int,fg:Int,muted:Int,cached:Boolean){
    val width=minOf(max,dp(323))
    val sent=m.optLong("seq")>0
    val mid=m.str("mid")
    val supported=previewable(m)
    val mine=m.str("sender")==s.str("id")
    val tone=if(mine)0x21ffffff else if(light)0x10093280 else 0x10ffffff
    val c=if(mine)Color.WHITE else ink
    fun see(){
        if(!supported)openWith(session,m)
        else if(cached)openPreview(session,m) else engine.download(session,m,preview=true)
    }
    if(m.str("thumb").startsWith("data:image/")){
        val image=avatar(m.str("name"),m.str("thumb"),165)
        if(image is ImageView)card.addView(image.apply{
            scaleType=ImageView.ScaleType.FIT_CENTER
            background=shape(0x37000000,14);clipToOutline=true
            contentDescription="Preview "+m.str("name")
            if(sent)setOnClickListener{see()}
        },width,minOf(dp(245),(width*.84f).toInt()))
    }
    val icon=when(category(m.str("name"))){16,128->"Image";32->"Video";64->"Music";else->"FileText"}
    card.addView(row().pad(3,9).apply{
        addView(artIcon(icon,40,c).apply{pad(9);background=shape(tone,12)})
        addView(col().pad(7,0).apply{
            addView(label(safe(m.str("name")),15,true,fg).apply{maxLines=2;ellipsize=TextUtils.TruncateAt.MIDDLE;pad(0,2)},MATCH,WRAP)
            val state=if(!sent)"" else if(cached)" · Saved on device" else if(!s.ready()||m.optBoolean("serverRemoved"))" · Not downloaded" else " · Tap to download"
            addView(label(android.text.format.Formatter.formatShortFileSize(this@fileCard,m.optLong("size"))+state,12,false,muted).pad(0,2))
        }.flex())
    },width,WRAP)
    if(!sent){
        card.addView(ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply{
            tag="bar:$mid";progressTintList=ColorStateList.valueOf("#73E5FF".color())
            progress=engine.progress[mid]?.substringAfterLast(' ')?.removeSuffix("%")?.toIntOrNull()?:0
        },width,dp(10))
        return
    }
    if(!cached&&(!s.ready()||m.optBoolean("serverRemoved")))return
    val actions=row()
    val stacked=width<dp(280)||resources.configuration.fontScale>1.10f
    fun item(k:String,t:String,fn:()->Unit){
        if(actions.childCount>0)actions.addView(Space(this),dp(5),1)
        val v=tile(k,t,c,tone,stacked,fn)
        if(stacked){v.textSize=12f;v.pad(2,7);v.compoundDrawablePadding=dp(4)}
        actions.addView(v.flex())
    }
    if(supported)item("Eye","Preview"){see()}
    else if(!cached)item("Download","Get file"){engine.download(session,m)}
    item("Download","Save"){saveAttachment(session,m)}
    item("Share2","Open with"){openWith(session,m)}
    card.addView(actions,width,WRAP)
}
fun previewable(m:J)=m.str("name").substringAfterLast('.').lowercase() in listOf("pdf","jpg","jpeg","png","webp","gif","bmp","txt","csv","log","md","json")&&m.optLong("size") in 1..12_582_912

fun MainActivity.reactTo(s:J,m:J,emoji:String){
    val choice=if(emoji=="Remove"||m.sub("reactions").str(s.str("id"))==emoji)J.NULL else emoji
    engine.task({api.react(s,m.getLong("seq"),"react",choice);db.get("rooms",s.str("rid"))?.let{engine.sync(it)}})
}
fun MainActivity.replyTo(m:J){
    reply=obj("seq" to m.getLong("seq"),"sender" to m.str("sender"))
    quoted?.apply{text="↪  "+safe(m.preview())+"     ×";visibility=View.VISIBLE}
    editor?.let{field->
        field.requestFocus()
        field.post{if(field===editor)getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(field,0)}
    }
}

fun MainActivity.footer(card:LinearLayout,m:J,mine:Boolean,read:Boolean,stamp:String,muted:Int,wide:Int){
    val seq=m.optLong("seq")
    val tint=if(mine)0xE2F1EBFF.toInt() else sub
    val bar=row()
    fun icon(k:String,title:String,fn:()->Unit){
        bar.addView(action(k,title,c=tint,fn=fn).apply{pad(10)},dp(38),dp(38))
    }
    if(seq>0)icon("Info","Message details"){messageMenu(session,m)}
    val state=stamp+if(seq>0&&mine){if(read)" · Read" else " · Sent"}else ""
    val time=label(stamp,11,false,if(m.has("failed")&&!mine)rose else muted).apply{
        pad(2,1)
        if(seq>0&&mine){
            setCompoundDrawables(null,null,symbol(if(read)"CheckCheck" else "Check",17,if(read)"#62ECFF".color() else muted),null)
            compoundDrawablePadding=dp(3)
        }
        if(seq==0L)tag=m.str("mid")
        contentDescription=state
    }
    if(wide>0)bar.addView(Space(this),LinearLayout.LayoutParams(0,1,1f))
    bar.addView(time)
    if(seq>0){
        icon(if(m.optBoolean("star"))"BookmarkCheck" else "Bookmark",if(m.optBoolean("star"))"Remove bookmark" else "Save message"){bookmark(session,m)}
        if(session.ready()&&!m.optBoolean("serverRemoved"))icon("Reply","Reply"){replyTo(m)}
    }
    bar.contentDescription=state
    card.addView(bar,LinearLayout.LayoutParams(if(wide>0)wide else WRAP,WRAP).apply{gravity=Gravity.END})
}
private fun whenAt(s:String):String=runCatching{
    Instant.parse(s).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss"))
}.getOrDefault("")

fun MainActivity.messageSheet(s:J,m:J,actions:List<Pair<String,()->Unit>>){
    if(isFinishing||isDestroyed||locked)return
    val dialog=Dialog(this,android.R.style.Theme_Material_Dialog_NoActionBar)
    val box=col().pad(17,10).apply{background=shape(if(light)0xfff5f5fc.toInt() else 0xff131930.toInt(),26,true)}
    val scroll=ScrollView(this).apply{addView(box,MATCH,WRAP);overScrollMode=View.OVER_SCROLL_NEVER}
    dialog.setContentView(scroll)
    val base=if(light)Color.WHITE else blend(surface,Color.WHITE,.035f)
    box.addView(View(this).apply{background=shape(blend(base,sub,.45f),3)},LinearLayout.LayoutParams(dp(40),dp(4)).apply{gravity=Gravity.CENTER_HORIZONTAL})
    box.gap(12)
    box.addView(row().pad(10,5).apply{
        background=shape(base,17)
        addView(label(safe(m.preview()).ifBlank{"Message"},16).apply{maxLines=3;ellipsize=TextUtils.TruncateAt.END}.flex())
        addView(action("X","Close"){dialog.dismiss()})
    })
    val shortcuts=row()
    val names=setOf("Reply","Save message","Remove from Saved","React","Copy","Message info")
    for((name,fn) in actions)if(name in names&&name !in listOf("Copy","React","Message info")){
        if(shortcuts.childCount>0)shortcuts.addView(Space(this),dp(9),1)
        val isReply=name=="Reply"
        shortcuts.addView(tile(if(isReply)"Reply" else if(name=="Save message")"Bookmark" else "BookmarkCheck",
            if(isReply)"Reply" else if(name=="Save message")"Save" else "Unsave",ink,base,true){dialog.dismiss();fn()}.flex())
    }
    box.gap(10);box.addView(shortcuts,MATCH,WRAP)
    if(s.ready()&&!m.optBoolean("serverRemoved")){
        box.gap(10)
        box.addView(row().pad(2,4).apply{
            background=shape(base,18)
            for(emoji in listOf("👍","❤️","😂","👏","😮","😢")){
                addView(label(emoji,23).apply{
                    gravity=Gravity.CENTER;pad(0,6);minHeight=dp(46);isFocusable=true
                    val selected=m.sub("reactions").str(s.str("id"))==emoji
                    if(selected)background=shape(blend(base,accent,.46f),15)
                    contentDescription=if(selected)"Remove $emoji" else "React $emoji"
                    setOnClickListener{dialog.dismiss();reactTo(s,m,emoji)}
                }.flex())
            }
        },MATCH,WRAP)
        if(m.sub("reactions").has(s.str("id")))box.addView(button("Remove reaction"){dialog.dismiss();reactTo(s,m,"Remove")},MATCH,WRAP)
    }
    box.gap(10)
    val copyTitle=if(m.has("file"))"Copy file name" else "Copy message"
    box.addView(row().apply{
        gravity=Gravity.CENTER;minimumHeight=dp(48);isFocusable=true
        filterTouchesWhenObscured=true
        background=RippleDrawable(ColorStateList.valueOf(0x27aaaaee),shape(base,16),null)
        addView(artIcon("Copy",19,ink))
        addView(label(copyTitle,15,true,ink).pad(9,5))
        setOnClickListener{dialog.dismiss();copy(safe(m.str("text",m.str("name"))))}
    },MATCH,WRAP)
    box.gap(12)
    val own=s.str("id")==m.str("sender")
    box.addView(label(if(own)"You" else s.nameOf(m.str("sender")),16,true).pad(5,2))
    box.addView(label("Sent · "+whenAt(m.str("sent")),13,false,sub).pad(5,3))
    val receipts=col()
    box.addView(receipts)
    fun showReaders(list:List<J>){
        receipts.removeAllViews()
        for(r in list){
            val seen=r.optBoolean("seen")
            val at=whenAt(r.str("read_at"))
            receipts.addView(View(this).apply{setBackgroundColor(blend(base,sub,.18f))},MATCH,dp(1))
            receipts.addView(row().pad(4,8).apply{
                addView(artIcon(if(seen)"CheckCheck" else "Check",21,if(seen)if(light)0xff007b95.toInt() else 0xff62eaff.toInt() else sub))
                addView(col().pad(10,0).apply{
                    addView(label(s.nameOf(r.str("id")),15,true).pad(0,1))
                    addView(label(if(at!="")"Read · $at" else if(seen)"Read" else "No read receipt",13,false,sub).pad(0,2))
                }.flex())
            })
        }
    }
    if(own&&s.ready()&&!m.optBoolean("serverRemoved")){
        val seq=m.getLong("seq")
        showReaders(s.arr("people").rows().filter{it.str("id")!=s.str("id")}.map{obj("id" to it.str("id"),"seen" to (it.optLong("seen")>=seq))})
        if(s.ready())engine.receipts(s,seq){readers->if(activeSheet===dialog&&dialog.isShowing&&readers!=null)showReaders(readers)}
    }
    box.gap(8)
    for((name,fn) in actions)if(name !in names){
        val k=when(name){"Edit"->"Pencil";"Pin","Unpin"->"Pin";"Forward"->"Forward";"Save attachment"->"Download";else->"Trash2"}
        entry(box,k,name,tint=if(k=="Trash2")rose else highlight){dialog.dismiss();fn()}
    }
    dialog.window?.apply{
        addFlags(WindowManager.LayoutParams.FLAG_SECURE);setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.BOTTOM);setDimAmount(.54f);setWindowAnimations(0)
    }
    dialog.setOnDismissListener{if(activeSheet===dialog)activeSheet=null}
    activeSheet?.dismiss();activeSheet=dialog;dialog.show()
    dialog.window?.setLayout(minOf(dm.widthPixels-dp(12),dp(510)),WRAP)
}
