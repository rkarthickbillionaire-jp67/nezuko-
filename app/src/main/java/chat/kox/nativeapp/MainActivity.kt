@file:Suppress("DEPRECATION")
package chat.kox.nativeapp

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.*
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

const val MATCH=-1
const val WRAP=-2
fun Context.dp(n:Int)=(n*resources.displayMetrics.density).toInt()
fun String.color()=Color.parseColor(this)
val ink="#F5F5FF".color()
val sub="#AFB5CF".color()
val surface="#1B2038".color()
val rose="#FF889D".color()

class MainActivity:Activity(){
    lateinit var engine:Engine
    val db get()=engine.db
    val api get()=engine.api
    val media get()=engine.media
    lateinit var root:LinearLayout
    var prefs=J()
    var profile=J()
    var screen="Chats"
    var accent="#7264ED".color()
    var session=J()
    var query=""
    var filter="All"
    var listBox:LinearLayout?=null
    var editor:EditText?=null
    var timeline:LinearLayout?=null
    var log:ScrollView?=null
    var caption:TextView?=null
    var notice:TextView?=null
    var quoted:TextView?=null
    var requests:LinearLayout?=null
    var reply:J?=null
    var pendingFile:J?=null
    var fileRoom:J?=null
    var imageAction:((String)->Unit)?=null
    var locked=false
    var count=60
    var latest=""
    var lastUri:Uri?=null
    var auth=false
    var changed=0
    val drafts=mutableMapOf<String,String>()
    val rid get()=session.str("rid")
    val dm get()=resources.displayMetrics
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if(Build.VERSION.SDK_INT>=30)window.setDecorFitsSystemWindows(false)
        root=col()
        root.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf("#1C2147".color(),"#0E1120".color(),"#16142C".color()))
        if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener{v,wi->
            val bars=wi.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);wi
        }
        setContentView(root)
        engine=Engine(applicationContext)
        engine.event={key,data->if(!isDestroyed)event(key,data)}
        prefs=db.get("local","prefs")?:J()
        profile=db.get("local","profile")?:J()
        accent=prefs.optInt("accent",accent)
        engine.start()
        if(prefs.optBoolean("lock"))lock() else home()
    }
    override fun onResume(){super.onResume();if(::engine.isInitialized)engine.enabled=!locked}
    override fun onPause(){engine.enabled=false;super.onPause()}
    override fun onStop(){
        if(prefs.optBoolean("lock")&&!locked&&!auth&&!isFinishing)lock()
        super.onStop()
    }
    override fun onActivityResult(code:Int,result:Int,data:Intent?){super.onActivityResult(code,result,data);handleResult(code,result,data)}
    override fun onDestroy(){engine.close();super.onDestroy()}
    override fun onBackPressed(){
        when{
            locked->finish()
            screen=="Chat"->home()
            screen=="Info"->room(session)
            screen=="Profile"->settingsPage()
            screen!="Chats"->home()
            else->super.onBackPressed()
        }
    }
    fun lock(){
        locked=true;busy=false;engine.enabled=false;clear("Locked")
        root.gravity=Gravity.CENTER
        root.addView(logo(78));root.addView(label("KOX Chat is locked",23,true))
        root.addView(button("Unlock",true){
            val intent=getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent("Unlock KOX Chat",null)
            if(intent!=null){auth=true;startActivityForResult(intent,70)}else toast("Set a device screen lock first")
        })
    }
    fun event(key:String,data:String){
        if(locked)return
        when(key){
            "error"->{busy=false;toast(data)}
            "notice"->{val n=J(data);notify(n.str("title"),n.str("text"),n.str("rid"))}
            "request"->if(rid!=data||screen!="Chat")notify("Chat request","Someone is waiting for approval",data)
            "file"->{
                val uri=Uri.parse(data)
                options("File saved",listOf("Open with…" to {launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri,contentResolver.getType(uri)?:"*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))},"Done" to {}))
            }
            "approved"->if(screen=="Chats"||screen=="History"||(screen=="Chat"&&rid==data))db.get("rooms",data)?.let{room(it)}
            "transfer"->if(rid==data){
                notice?.text=engine.progress.values.firstOrNull{!it.startsWith("Sending")}.orEmpty()
                for((id,status) in engine.progress)timeline?.findViewWithTag<TextView>(id)?.text=status
            }
            "update"->when{
                screen=="Chat"&&rid==data->refreshChat()
                screen=="Info"&&rid==data->db.get("rooms",data)?.let{session=it}
                listBox!=null->refreshList()
            }
        }
    }
    fun notify(title:String,text:String,id:String){
        if(!prefs.optBoolean("notify"))return
        val n=getSystemService(NotificationManager::class.java)
        n.createNotificationChannel(NotificationChannel("chat","Chats",NotificationManager.IMPORTANCE_DEFAULT))
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE)
        runCatching{n.notify(id.hashCode(),Notification.Builder(this,"chat").setSmallIcon(R.drawable.mark).setContentTitle(title).setContentText(text).setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build())}
    }
    fun toast(msg:String){Toast.makeText(this,msg.take(230),Toast.LENGTH_SHORT).show()}
    fun col()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    fun row()=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
    fun <T:View> T.pad(x:Int,y:Int=x)=apply{setPadding(dp(x),dp(y),dp(x),dp(y))}
    fun shape(color:Int=surface,r:Int=18,stroke:Boolean=false)=GradientDrawable().apply{
        setColor(color);cornerRadius=dp(r).toFloat();if(stroke)setStroke(dp(1),0x19FFFFFF)
    }
    fun View.flex()=apply{layoutParams=LinearLayout.LayoutParams(0,WRAP,1f)}
    fun LinearLayout.gap(h:Int=10){addView(Space(this@MainActivity),MATCH,dp(h))}
    fun LinearLayout.fill(v:View){addView(v,LinearLayout.LayoutParams(MATCH,0,1f))}
    fun label(t:String,size:Int=15,bold:Boolean=false,color:Int=ink)=TextView(this).apply{
        text=t;textSize=size.toFloat();setTextColor(color);if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        includeFontPadding=false;setLineSpacing(dp(2).toFloat(),1f);pad(4,5)
    }
    fun button(t:String,primary:Boolean=false,action:()->Unit)=label(t,15,true).apply{
        gravity=Gravity.CENTER;pad(14,11);minHeight=dp(48)
        background=RippleDrawable(android.content.res.ColorStateList.valueOf(0x36FFFFFF),shape(if(primary)accent else surface,17,true),null)
        isFocusable=true;setOnClickListener{action()}
    }
    fun field(h:String,v:String="",lim:Int=120)=EditText(this).apply{
        hint=h;setText(v);setTextColor(ink);setHintTextColor(sub);textSize=16f;isSingleLine=true
        filters=arrayOf(InputFilter.LengthFilter(lim));background=shape(surface,17,true);minHeight=dp(52);pad(15,11)
    }
    fun TextView.watch(fn:(String)->Unit){
        addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,a:Int,c:Int,d:Int){}
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){fn(s.toString())}
            override fun afterTextChanged(s:Editable?){}
        })
    }
    fun logo(n:Int)=ImageView(this).apply{setImageResource(R.drawable.mark);layoutParams=LinearLayout.LayoutParams(dp(n),dp(n))}
    fun avatar(name:String,photo:String="",n:Int=48):View{
        val image=photo.takeIf{it.startsWith("data:image/")&&it.length<150000}?.let{runCatching{
            val b=it.substringAfter(',').un64()
            val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(b,0,b.size,opts)
            if(opts.outWidth in 1..900&&opts.outHeight in 1..900)BitmapFactory.decodeByteArray(b,0,b.size) else null
        }.getOrNull()}
        val view=if(image!=null) ImageView(this).apply{setImageBitmap(image);scaleType=ImageView.ScaleType.CENTER_CROP;background=shape(accent,60);clipToOutline=true}
        else label(name.firstOrNull()?.uppercase()?:"K",20,true).apply{
            gravity=Gravity.CENTER;background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(accent,"#BF5CA1".color())).apply{shape=GradientDrawable.OVAL}
        }
        view.layoutParams=LinearLayout.LayoutParams(dp(n),dp(n))
        return view
    }
    fun clear(dest:String){
        if(editor!=null&&rid.isNotBlank())drafts[rid]=editor!!.text.toString()
        currentFocus?.let{getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken,0)}
        screen=dest;changed++;engine.focus="";engine.typing=0L
        root.removeAllViews();root.gravity=Gravity.TOP
        listBox=null;editor=null;timeline=null;log=null;notice=null;caption=null;requests=null;quoted=null;reply=null
    }
    fun head(title:String,back:Boolean=true,extra:View?=null){
        root.addView(row().apply{
            pad(16,10)
            addView(if(back)button("‹"){onBackPressed()}.apply{textSize=23f;contentDescription="Back"} else logo(44))
            addView(label(title,23,true).pad(12,5).flex())
            extra?.let{addView(it)}
        })
    }
    fun content():LinearLayout{
        val box=col().pad(18,10)
        root.fill(ScrollView(this).apply{addView(box,MATCH,WRAP);isFillViewport=true})
        return box
    }
    fun tabs(){
        val nav=row().pad(6,7).apply{setBackgroundColor("#121528".color())}
        listOf("Chats","Saved","History","Settings").forEachIndexed{i,t->
            val tab=col().apply{
                gravity=Gravity.CENTER;pad(1,6);background=shape(if(t==screen)0x374F56F7 else 0,16)
                val color=if(t==screen)"#C5BFFF".color() else sub
                addView(TabIcon(this@MainActivity,i,color),dp(24),dp(24))
                addView(label(t,12,true,color).pad(0,3))
                isFocusable=true;isSelected=t==screen
                setOnClickListener{if(t=="Settings")settingsPage() else home(t)}
            }
            nav.addView(tab.flex())
        }
        root.addView(nav)
    }
    fun options(title:String,items:List<Pair<String,()->Unit>>){
        if(isFinishing||isDestroyed)return
        AlertDialog.Builder(this).setTitle(title).setItems(items.map{it.first}.toTypedArray()){_,i->items[i].second()}.setNegativeButton("Close",null).show()
    }
    fun confirm(title:String,desc:String,ok:String,fn:()->Unit){
        AlertDialog.Builder(this).setTitle(title).setMessage(desc).setNegativeButton("Cancel",null).setPositiveButton(ok){_,_->fn()}.show()
    }
    fun prompt(title:String,initial:String="",hint:String="",max:Int=512,fn:(String)->Unit){
        val input=field(hint,initial,max)
        AlertDialog.Builder(this).setTitle(title).setView(input).setNegativeButton("Cancel",null).setPositiveButton("Continue"){_,_->fn(input.text.toString().trim())}.show()
    }
    fun copy(v:String){getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("KOX",v));toast("Copied")}
    fun launch(i:Intent){runCatching{startActivity(i)}.onFailure{toast("No compatible app found")}}
    fun share(v:String)=launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,v),"Share"))
    fun home(tab:String="Chats"){
        clear(tab);query="";filter="All"
        head(if(tab=="Chats")"KOX Chat" else tab,false,button("+",true){startMenu()}.apply{contentDescription="Start or join a chat";textSize=21f})
        val search=field(if(tab=="Saved")"Search saved messages" else "Search chats or room codes")
        root.addView(col().pad(16,6).apply{addView(search)})
        search.watch{query=it;refreshList()}
        if(tab=="Chats"){
            val filters=row().pad(16,6)
            fun paint(){
                filters.removeAllViews()
                for(t in listOf("All","Unread","Direct","Groups")){
                    filters.addView(button(t,t==filter){filter=t;paint();refreshList()}.apply{
                        textSize=13f;minHeight=dp(39);pad(6,8)
                    }.flex())
                }
            }
            paint();root.addView(filters)
        }
        listBox=content()
        tabs();refreshList()
    }
    fun startMenu()=options("Start a conversation",listOf("New chat" to {startRoom(false)},"Join chat" to {startRoom(true)}))
    fun refreshList(){
        val box=listBox?:return
        val saved=screen=="Saved";val q=query;val f=filter
        val ticket=++changed
        engine.task({
            if(saved)db.list("stars").filter{safe(it.preview()).contains(q,true)}
            else db.list("rooms").filter{
                (it.title()+" "+it.str("code")).contains(q,true)&&when(f){"Unread"->it.optInt("unread")>0;"Groups"->it.has("group");"Direct"->!it.has("group");else->true}
            }
        }){items->
            if(box!==listBox||changed!=ticket)return@task
            box.removeAllViews()
            if(items.isEmpty()){
                box.gravity=Gravity.CENTER
                if(!saved&&q.isEmpty()&&f=="All"){
                    box.addView(logo(92));box.gap(12)
                    box.addView(label("Your private chats",24,true))
                    box.addView(label("Start a room or join with a code.",15,false,sub))
                    box.gap(18)
                    box.addView(button("New chat",true){startRoom(false)},MATCH,WRAP);box.gap()
                    box.addView(button("Join chat"){startRoom(true)},MATCH,WRAP)
                    box.gap(18);box.addView(label("End-to-end encrypted",13,false,sub))
                }else box.addView(label(if(saved)"No saved messages" else "No chats found",17,true))
                return@task
            }
            box.gravity=Gravity.TOP
            for(s in items){
                val title=if(saved)safe(s.preview()) else s.title()
                val unread=s.optInt("unread")
                val second=if(saved)"Saved message" else when(s.str("state")){
                    "pending"->"Waiting for approval";"rejected"->"Request declined";"closed"->"Chat closed"
                    else->if(s.arr("pending").length()>0)"Join request" else safe(s.str("last")).ifBlank{if(s.has("group"))"Group" else "Private chat"}
                }
                val peer=s.arr("people").rows().firstOrNull{it.str("id")!=s.str("id")}?.str("id")?:""
                box.addView(row().apply{
                    pad(10,14);background=shape(0x591E2442,18)
                    addView(avatar(title,s.sub("group").str("photo",s.sub("photos").str(peer))))
                    addView(col().pad(11,0).apply{
                        addView(label(title,17,true).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END})
                        addView(label(second,14,false,sub).apply{maxLines=1;ellipsize=TextUtils.TruncateAt.END})
                    }.flex())
                    if(unread>0)addView(label("$unread",13,true).apply{background=shape(accent);pad(9,5)})
                    setOnClickListener{db.get("rooms",s.str("rid"))?.let{room(it)}}
                    setOnLongClickListener{
                        if(saved){engine.task({db.message(s.str("rid"),s.put("star",false))}){refreshList()}}
                        else if(!s.ready()&&s.str("state")!="pending")confirm("Remove local history?","This cannot be undone.","Remove"){engine.task({engine.forget(s.str("rid"))})}
                        else copy(s.str("code"))
                        true
                    }
                });box.gap(6)
            }
        }
    }
    fun startRoom(join:Boolean){
        if(profile.str("name").isBlank()){profilePage{startRoom(join)};return}
        clear("Start")
        head(if(join)"Join chat" else "New chat")
        val box=content()
        box.addView(avatar(profile.str("name"),profile.str("photo"),66))
        box.addView(label(profile.str("name"),22,true))
        box.addView(label(if(join)"The owner sees your name and birth date when you request access." else "Anyone with your room code can see your name and optional photo. You approve each member.",15,false,sub))
        box.gap(18)
        val p=profile.copyJson()
        fun finish(s:J){if(screen=="Start"){session=s;room(s)}}
        if(!join){
            box.addView(button("Create room",true){
                if(!begin("Creating room…"))return@button
                engine.task({
                    api.create(p,db.device()).apply{put("publish",p.optBoolean("share"));db.save(this)}
                }){busy=false;finish(it)}
            },MATCH,WRAP)
        }else{
            val code=field("Room code · AB12345","",12)
            code.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            box.addView(code);box.gap()
            val preview=col()
            box.addView(button("Check room code",true){
                val text=code.text.toString().uppercase().filter{it.isLetterOrDigit()}
                if(!text.matches(Regex("[A-Z]{2}[0-9]{5}"))){toast("Use two letters and five numbers");return@button}
                val old=db.list("rooms").firstOrNull{it.str("code")==text&&it.str("state") !in listOf("closed","rejected")}
                if(old!=null){room(old);return@button}
                if(!begin("Checking code…"))return@button
                engine.task({api.lookup(text)}){r->
                    busy=false
                    if(screen!="Start"||code.text.toString().uppercase().filter{it.isLetterOrDigit()}!=text)return@task
                    val owner=r.sub("owner")
                    preview.removeAllViews();preview.gap(23)
                    preview.addView(avatar(owner.str("name"),owner.str("photo"),58))
                    preview.addView(label(owner.str("name","Owner profile unavailable"),21,true))
                    preview.addView(label("Room owner · $text",14,false,sub));preview.gap()
                    preview.addView(button("Request to join",true){
                        if(begin("Sending request…"))engine.task({
                            api.join(p,r,db.device()).apply{put("publish",p.optBoolean("share"));db.save(this)}
                        }){busy=false;finish(it)}
                    },MATCH,WRAP)
                }
            },MATCH,WRAP)
            code.watch{preview.removeAllViews()};box.addView(preview)
        }
    }
    var busy=false
    fun begin(t:String):Boolean{
        if(busy)return false
        busy=true;toast(t);return true
    }
}
