package chat.kox.nativeapp

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.*
import android.view.*
import android.widget.*
import android.text.TextUtils

class Artwork(val ctx:Context){
    val regular=Typeface.createFromAsset(ctx.assets,"regular.ttf")
    val bold=Typeface.createFromAsset(ctx.assets,"bold.ttf")
    val wallpaper by lazy{BitmapFactory.decodeResource(ctx.resources,R.drawable.paper)}
    private val sheet=ctx.assets.open("icons.png").use{BitmapFactory.decodeStream(it)!!}
    private val keys=ctx.assets.open("icons.txt").bufferedReader().use{it.readLines()}
    private val icons=mutableMapOf<String,Bitmap>()
    fun glyph(key:String)=icons.getOrPut(key){
        val i=keys.indexOf(key).coerceAtLeast(0)
        Bitmap.createBitmap(sheet,(i%10)*72,(i/10)*72,72,72)
    }
}
fun MainActivity.artIcon(k:String,n:Int=22,c:Int=ink)=ImageView(this).apply{
    setImageBitmap(art.glyph(k));setColorFilter(c);layoutParams=LinearLayout.LayoutParams(dp(n),dp(n))
}
fun MainActivity.symbol(k:String,n:Int=20,c:Int=ink)=BitmapDrawable(resources,art.glyph(k)).apply{
    setTint(c);setBounds(0,0,dp(n),dp(n))
}
fun MainActivity.blend(a:Int,b:Int,amount:Float)=Color.rgb(
    (Color.red(a)*(1-amount)+Color.red(b)*amount).toInt(),
    (Color.green(a)*(1-amount)+Color.green(b)*amount).toInt(),
    (Color.blue(a)*(1-amount)+Color.blue(b)*amount).toInt())
fun MainActivity.glass(c:Int,r:Int=18)=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(blend(c,Color.WHITE,.058f),c)).apply{
    cornerRadius=dp(r).toFloat();setStroke(dp(1),if(light)0x11000000 else 0x13ffffff)
}
fun MainActivity.action(k:String,title:String,solid:Boolean=false,c:Int=ink,fn:()->Unit)=artIcon(k,46,if(solid)Color.WHITE else c).apply{
    pad(12);contentDescription=title;isFocusable=true
    background=RippleDrawable(ColorStateList.valueOf(0x33ffffff),if(solid)glass(accent,30) else shape(0,30),null)
    setOnClickListener{fn()}
}
fun MainActivity.applyLook(){
    light=prefs.optBoolean("light")
    accent=prefs.optInt("accent","#6756DC".color())
    ink=if(light)"#18213B".color() else "#F6F6FF".color()
    sub=if(light)"#55607C".color() else "#AAB0CC".color()
    surface=if(light)Color.WHITE else "#1B2140".color()
    rose=if(light)"#AA214A".color() else "#FF96AD".color()
    highlight=if(light)accent else blend(accent,Color.WHITE,.56f)
    val a=if(light)"#F5F6FE".color() else "#0C1025".color()
    root.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(
        blend(a,accent,if(light).095f else .21f),a,blend(a,accent,.086f)))
    window.statusBarColor=Color.TRANSPARENT
    window.navigationBarColor=a
    window.decorView.systemUiVisibility=if(light)View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
}
fun MainActivity.section(box:LinearLayout,title:String){
    box.gap(16);box.addView(label(title,14,true,highlight).pad(5,8))
}
fun MainActivity.panel(box:LinearLayout):LinearLayout{
    val group=col().pad(5,4).apply{background=glass(surface,22)}
    box.addView(group,MATCH,WRAP)
    return group
}
fun MainActivity.entry(box:LinearLayout,k:String,title:String,note:String="",tint:Int=highlight,fn:()->Unit){
    if(box.childCount!=0)box.addView(View(this).apply{setBackgroundColor(if(light)0x10000000 else 0x10ffffff)},
        LinearLayout.LayoutParams(MATCH,dp(1)).apply{marginStart=dp(59);marginEnd=dp(12)})
    box.addView(row().apply{
        pad(10,10);minimumHeight=dp(57);isFocusable=true
        background=RippleDrawable(ColorStateList.valueOf(0x1A9096FF),shape(0,14),null)
        addView(artIcon(k,36,tint).apply{pad(8);background=shape((tint and 0xffffff) or 0x20000000,12)})
        addView(col().pad(11,0).apply{
            addView(label(title,15,true,if(k=="Trash2")rose else ink).pad(0,1))
            if(note.isNotBlank())addView(label(note,12,false,sub).pad(0,1))
        }.flex())
        addView(artIcon("ChevronRight",17,sub));setOnClickListener{fn()}
    },MATCH,WRAP)
}
fun MainActivity.sheet(title:String,items:List<Pair<String,()->Unit>>){
    if(isFinishing||isDestroyed||locked)return
    val dialog=Dialog(this,android.R.style.Theme_Material_Dialog_NoActionBar)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val body=col().pad(18,12).apply{background=shape(surface,26,true)}
    val wrap=ScrollView(this).apply{addView(body,MATCH,WRAP)}
    dialog.setContentView(wrap)
    body.addView(row().apply{
        addView(label(title,19,true).apply{maxLines=3;ellipsize=TextUtils.TruncateAt.END}.flex())
        addView(action("X","Close"){dialog.dismiss()})
    })
    items.forEach{(name,fn)->
        val k=when{
            name.startsWith("New chat")->"MessageCirclePlus"
            name.startsWith("Join")->"LogIn"
            name.startsWith("Save message")->"Bookmark"
            name.startsWith("Download")->"Download"
            name.startsWith("Save to")->"FileDown"
            name.startsWith("Preview")->"Eye"
            name.startsWith("Photo")->"Images"
            name.startsWith("Files")->"File"
            name.startsWith("Poll")->"ChartNoAxesColumn"
            name.startsWith("Reply")->"Reply"
            name.startsWith("Edit")->"Pencil"
            name.startsWith("React")->"Heart"
            name.contains("ave message")->"Bookmark"
            name.contains("Copy")->"Copy"
            name.contains("Share")->"Share2"
            name.startsWith("Pin")->"Pin"
            name.startsWith("Forward")->"Forward"
            name.startsWith("Accept")->"Check"
            name.startsWith("Delete")||name.startsWith("Remove")||name.startsWith("Reject")->"Trash2"
            name.contains("info")->"Info"
            else->"ArrowRight"
        }
        entry(body,k,name,tint=if(k=="Trash2")rose else highlight){dialog.dismiss();fn()}
    }
    body.gap()
    dialog.window?.apply{
        addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.BOTTOM);setDimAmount(.54f);setWindowAnimations(0)
        setLayout(minOf(dm.widthPixels-dp(16),dp(520)),WRAP)
        attributes=attributes.apply{y=dp(9)}
    }
    dialog.setOnDismissListener{if(activeSheet===dialog)activeSheet=null}
    activeSheet?.dismiss();activeSheet=dialog;dialog.show()
}
fun MainActivity.homeHeader(tab:String){
    root.addView(row().apply{
        pad(14,8)
        if(tab=="Chats")addView(logo(38))
        addView(label(if(tab=="Chats")"KOX Chat" else tab,if(tab=="Chats")21 else 24,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END}.pad(if(tab=="Chats")10 else 3,4).flex())
        if(tab=="Chats"){
            if(resources.configuration.screenWidthDp>=360)addView(action("Heart","Donate",c=rose){donatePage()})
            if(resources.configuration.screenWidthDp>=384)addView(action(if(allowed()&&prefs.optBoolean("notify"))"Bell" else "BellOff","Notifications"){alertsPage()})
            addView(action("Menu","Explore features"){featureGuide()})
            addView(action("QrCode","Share KOX"){sharePage()})
        }

    })
}
fun MainActivity.emptyInbox(box:LinearLayout,saved:Boolean,q:String,f:String){
    box.gravity=Gravity.CENTER
    if(!saved&&q.isEmpty()&&f=="All"&&screen=="Chats"){
        box.addView(ImageView(this).apply{setImageResource(R.drawable.welcome);scaleType=ImageView.ScaleType.FIT_CENTER},
            MATCH,dp(if(resources.configuration.screenHeightDp<680)125 else 172))
        box.addView(label("Welcome to KOX Chat",23,true).apply{gravity=Gravity.CENTER})
        box.addView(label("Create a private chat or join with a code.",14,false,sub).apply{gravity=Gravity.CENTER})
        box.gap(18)
        box.addView(row().apply{
            addView(button("New chat",true){startRoom(false)}.apply{
                setCompoundDrawables(symbol("MessageCirclePlus",19,Color.WHITE),null,null,null);compoundDrawablePadding=dp(6);pad(if(resources.configuration.screenWidthDp>=375)23 else 8,9)
            }.flex())
            addView(Space(this@emptyInbox),dp(10),1)
            addView(button("Join chat"){startRoom(true)}.apply{
                setCompoundDrawables(symbol("LogIn"),null,null,null);compoundDrawablePadding=dp(6);pad(if(resources.configuration.screenWidthDp>=375)23 else 8,9)
            }.flex())
        },minOf(dm.widthPixels-dp(42),dp(370)),WRAP)
        box.gap(25)
        box.addView(label("End-to-end encrypted",12,false,sub).apply{
            setCompoundDrawables(symbol("LockKeyhole",15,sub),null,null,null);compoundDrawablePadding=dp(7)
        },WRAP,WRAP)
    }else{
        box.addView(artIcon(if(saved)"Bookmark" else "SearchX",50,highlight));box.gap(10)
        box.addView(label(if(q.isNotBlank())"No results" else if(saved)"No saved messages" else "No chats found",20,true))
        box.addView(label(if(q.isNotBlank())"Try a different search." else if(saved)"Hold a message, then tap Save message." else "Your conversations will appear here.",14,false,sub))
    }
}

/** Shared, theme-aware sheet for editing, confirmation, roles and polls. */
class KoxForm(private val host:MainActivity){
    private var caption=""
    private var body:View?=null
    private var note=""
    private var positive="Save"
    private var callback:(Dialog,Int)->Unit={_,_->}
    fun setTitle(t:String)=apply{caption=t}
    fun setView(v:View)=apply{body=v}
    fun setMessage(t:String)=apply{note=t}
    fun setNegativeButton(text:String,unused:Nothing?)=this
    fun setPositiveButton(t:String,action:(Dialog,Int)->Unit)=apply{positive=t;callback=action}
    fun setMultiChoiceItems(names:Array<String>,checked:BooleanArray,change:(Dialog?,Int,Boolean)->Unit)=apply{
        body=host.col().apply{for((i,name) in names.withIndex()){addView(host.toggle(name,checked[i]){change(null,i,it)});host.run{gap(6)}}}
    }
    fun show():Dialog=with(host){
        val dialog=Dialog(host,android.R.style.Theme_Material_Dialog_NoActionBar)
        val container=col().pad(18,12).apply{background=glass(surface,26)}
        container.addView(row().apply{
            addView(label(this@KoxForm.caption,20,true).pad(4,4).flex())
            addView(action("X","Close"){dialog.dismiss()})
        })
        container.gap(8)
        val section=col()
        if(note.isNotEmpty())section.addView(label(note,15,false,sub).pad(6,10))
        body?.let{v->
            if(v is ScrollView){val inner=v.getChildAt(0);v.removeAllViews();section.addView(inner)}
            else section.addView(v)
        }
        val scroll=ScrollView(host).apply{addView(section,MATCH,WRAP)}
        container.addView(scroll,LinearLayout.LayoutParams(MATCH,WRAP,1f))
        container.gap(12)
        container.addView(row().apply{
            addView(button("Cancel"){dialog.dismiss()}.flex())
            addView(Space(host),dp(10),dp(1))
            addView(button(positive,true){dialog.dismiss();callback(dialog,1)}.flex())
        })
        container.gap(10)
        dialog.setContentView(container)
        dialog.window?.apply{
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT));setGravity(Gravity.BOTTOM)
            setDimAmount(.54f);setWindowAnimations(0);setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        dialog.show()
        dialog.window?.setLayout(minOf(dm.widthPixels-dp(16),dp(540)),WRAP)
        if(prefs.optBoolean("motion",true)){
            container.alpha=.9f
            container.animate().alpha(1f).setDuration(95).start()
        }
        dialog
    }
}

fun MainActivity.featureGuide(){
    val box=page("Explore features"){home()}
    val input=field("Find a feature")
    box.addView(input)
    val results=col();box.addView(results)
    fun render(query:String){
        results.removeAllViews()
        fun item(icon:String,title:String,desc:String,fn:()->Unit){
            if((title+" "+desc).contains(query,true))entry(results,icon,title,desc,fn=fn)
        }
        item("Plus","New chat","Create a private room"){startRoom(false)}
        item("LogIn","Join chat","Use a room code"){startRoom(true)}
        item("Bookmark","Saved messages","PIN, biometrics and ZIP export"){home("Saved")}
        item("UserRound","Profile","Name, birth date, photo and bio"){profilePage()}
        item("Users","Groups & admins","Open a chat → gear → Convert to group or manage members"){home()}
        item("Paperclip","Attachments & polls","Tap + beside your message to send files, photos or a poll"){home()}
        item("Reply","Message tools","Hold a message to reply, react, save, forward or edit"){home()}
        item("History","History","Hidden chats and drafts"){home("History")}
        item("Bell","Notifications","Choose categories and connect alerts"){alertsPage()}
        item("Palette","Appearance","Theme, colours, wallpaper and text size"){appearance()}
        item("Zap","Power mode","Pause background checks"){powerPage()}
        item("ShieldCheck","Privacy & security","PIN, device lock, blocked links"){security()}
        item("HardDrive","Files & storage","Downloads and local history"){storage()}
        item("Database","Data controls","Profile and reset"){dataPage()}
        item("Heart","Donate","Open a UPI app"){donatePage()}
        item("QrCode","Share KOX","QR code and website link"){sharePage()}
    }
    render("");input.watch{render(it)}
}
