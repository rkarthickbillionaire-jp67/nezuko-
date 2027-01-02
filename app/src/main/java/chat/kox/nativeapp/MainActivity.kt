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
var ink="#F5F5FF".color()
var sub="#AFB5CF".color()
var surface="#1B2038".color()
var rose="#FF889D".color()

class MainActivity:Activity(){
    val art by lazy{Artwork(this)}
    var light=false
    var highlight=ink
    var activeSheet:Dialog?=null
    var screenDialog:Dialog?=null
    var opening=""
    var previousTab="Chats"
    var backAction:(()->Unit)?=null
    var lastLeave=0L
    var jump=0L
    var chatQuery=""
    var asking=false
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
    var transfer:Transfer?=null
    var query=""
    var filter="All"
    var listBox:LinearLayout?=null
    var editor:EditText?=null
    var timeline:LinearLayout?=null
    @Volatile var chatRead=0
    var chatIdentity:LinearLayout?=null
    var chatTitle:TextView?=null
    var unreadJump:View?=null
    private val imagePool=object:android.util.LruCache<String,Bitmap>(3*1024*1024){
        override fun sizeOf(key:String,value:Bitmap)=value.byteCount+key.length*2
    }
    var log:ScrollView?=null
    var caption:TextView?=null
    var notice:TextView?=null
    var quoted:TextView?=null
    var requests:LinearLayout?=null
    var reply:J?=null
    var exportRef:String?=null
    var savedDownload:J?=null
    var pendingFile:J?=null
    var fileRoom:J?=null
    var imageAction:((String)->Unit)?=null
    var locked=false
    var count=60
    var latest=""
    var lastUri:Uri?=null
    private var hasResumed=false
    var promptSignal:CancellationSignal?=null
    var auth=false
    @Volatile var changed=0
    val drafts=mutableMapOf<String,String>()
    fun rememberDraft(){
        val key=rid
        val input=editor?:return
        if(key.isBlank())return
        val value=input.text.toString()
        if(drafts[key].orEmpty()==value)return
        if(value.isBlank()){drafts.remove(key);db.remove("drafts",key)}
        else{drafts[key]=value;db.put("drafts",key,obj("rid" to key,"text" to value))}
    }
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
        engine=shared
        engine.event={key,data->if(!isDestroyed)event(key,data)}
        prefs=db.get("local","prefs")?:J()
        profile=db.get("local","profile")?:J()
        if(prefs.optBoolean("lock")&&!getSystemService(KeyguardManager::class.java).isDeviceSecure&&!prefs.has("pinHash")){
            // Keep the lock enabled. The lock screen links to Android security settings.
            toast("Set a device lock in Android settings to unlock KOX.")
        }
        engine.power=prefs.optBoolean("power")
        engine.read({db.list("drafts")}){all->
            all.forEach{if(it.str("rid")!=rid)drafts.putIfAbsent(it.str("rid"),it.str("text"))}
            if(all.isNotEmpty()&&listBox!=null)refreshList()
        }
        applyLook();screenProtection()
        setupAlerts(prefs.optBoolean("notify"))
        if(prefs.protected())lock() else home()
        goToAlert(intent)
    }
    override fun onNewIntent(value:Intent){super.onNewIntent(value);setIntent(value);goToAlert(value)}
    override fun onResume(){
        super.onResume()
        if(!::engine.isInitialized)return
        if(!locked&&lastLeave!=0L&&prefs.protected()&&!auth&&SystemClock.elapsedRealtime()-lastLeave>=prefs.optInt("delay")*1000L)lock()
        lastLeave=0
        engine.visible=true;engine.enabled=!locked
        configureChecks(prefs)
        if(hasResumed){
            if(screen=="Chat"){engine.focus=rid;refreshChat();manager.cancel(rid,261)}
            else if(screen=="Notifications")alertsPage()
            else if(listBox!=null)refreshList()
        }
        hasResumed=true

    }
    override fun onPause(){rememberDraft();engine.enabled=false;engine.visible=false;engine.typing=0;super.onPause()}
    override fun onStop(){
        if(transfer!=null&&!locked)settingsPage()
        imagePool.evictAll()
        promptSignal?.cancel();promptSignal=null
        if(engine.saved.protected()){
            engine.saved.lock()
            if(screen in listOf("Saved","Saved preview")&&!locked&&!isFinishing)home("Saved")
        }
        if(prefs.protected()&&!locked&&!auth&&!isFinishing){
            lastLeave=SystemClock.elapsedRealtime()
            if(prefs.optInt("delay")==0)lock()
        }
        super.onStop()
    }
    override fun onRequestPermissionsResult(code:Int,permissions:Array<out String>,results:IntArray){
        super.onRequestPermissionsResult(code,permissions,results)
        if(code==12){
            prefs.put("notify",allowed());savePrefs();setupAlerts(allowed());configureChecks(prefs);engine.rebind()
            if(!allowed())toast("Notifications are disabled in Android settings")
            if(screen=="Notifications")alertsPage()
        }
    }
    override fun onActivityResult(code:Int,result:Int,data:Intent?){super.onActivityResult(code,result,data);handleResult(code,result,data)}
    override fun onDestroy(){screenDialog?.dismiss();activeSheet?.dismiss();engine.event=null;super.onDestroy()}
    override fun onBackPressed(){
        when{
            locked->finish()
            backAction!=null->backAction?.invoke()
            screen=="Chat"->home(previousTab)
            screen=="Info"->room(session)
            screen=="Profile"->settingsPage()
            screen!="Chats"->home()
            else->super.onBackPressed()
        }
    }
    fun lock(){
        imagePool.evictAll();engine.saved.lock();locked=true;screenProtection();busy=false;engine.enabled=false;clear("Locked")
        root.gravity=Gravity.CENTER
        root.addView(logo(78));root.addView(label("KOX Chat is locked",23,true).apply{gravity=Gravity.CENTER});root.gap(15)
        unlockControls()
    }
    fun event(key:String,data:String){
        if(key=="unlockCancelled")asking=false
        if(locked)return
        when(key){
            "updateAvailable"->toast("A new KOX Chat version is available. Update when convenient.")
            "bindings"->if(screen=="Power mode"||screen=="Notifications")toast(data)
            "saveReady"->if(engine.visible){val m=J(data);db.get("rooms",m.str("rid"))?.let{saveAttachment(it,m)}}
            "error"->{busy=false;toast(data)}
            "external"->if(screen=="Chat"&&engine.visible)J(data).takeIf{it.str("rid")==rid}?.let{openWith(session,it)}
            "preview"->if(screen=="Chat")J(data).takeIf{it.str("rid")==rid}?.let{openPreview(session,it)}
            "file"->{
                val uri=Uri.parse(data)
                options("File saved",listOf("Open with…" to {launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri,contentResolver.getType(uri)?:"*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))},"Done" to {}))
            }
            "approved"->if(screen=="Chats"||screen=="History"||(screen=="Chat"&&rid==data))db.get("rooms",data)?.let{room(it)}
            "transfer"->if(rid==data){
                notice?.apply{
                    text=engine.progress.values.firstOrNull{!it.startsWith("Sending")}.orEmpty()
                    visibility=if(text.isEmpty())View.GONE else View.VISIBLE
                }
                for((id,status) in engine.progress){
                    timeline?.findViewWithTag<TextView>(id)?.text=status
                    status.substringAfterLast(' ').removeSuffix("%").toIntOrNull()?.let{
                        timeline?.findViewWithTag<ProgressBar>("bar:$id")?.setProgress(it,true)
                    }
                }
            }
            "update"->when{
                screen=="Chat"&&rid==data->refreshChat()
                screen=="Info"&&rid==data->db.get("rooms",data)?.let{session=it}
                listBox!=null&&screen!="Saved"->refreshList()
            }
        }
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
        text=t;textSize=size.toFloat();setTextColor(color);typeface=if(bold)art.bold else art.regular;letterSpacing=if(size>18)-.026f else 0f
        includeFontPadding=false;setLineSpacing(dp(2).toFloat(),1f);pad(4,5)
    }
    fun button(t:String,primary:Boolean=false,action:()->Unit)=label(t,15,true).apply{
        gravity=Gravity.CENTER;pad(13,11);minHeight=dp(50);if(primary)setTextColor(Color.WHITE)
        background=RippleDrawable(android.content.res.ColorStateList.valueOf(0x36FFFFFF),glass(if(primary)accent else surface,16),null)
        isFocusable=true;filterTouchesWhenObscured=true;setOnClickListener{action()}
    }
    fun field(h:String,v:String="",lim:Int=120)=EditText(this).apply{
        hint=h;typeface=art.regular;setText(v);setTextColor(ink);setHintTextColor(sub);textSize=16f;isSingleLine=true
        filters=arrayOf(InputFilter.LengthFilter(lim));background=glass(surface,16);minHeight=dp(52);pad(15,11)
    }
    fun TextView.watch(fn:(String)->Unit){
        addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,a:Int,c:Int,d:Int){}
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){fn(s.toString())}
            override fun afterTextChanged(s:Editable?){}
        })
    }
    fun logo(n:Int)=ImageView(this).apply{setImageResource(R.drawable.brand);background=shape(surface,14);clipToOutline=true;scaleX=1.08f;scaleY=1.08f;layoutParams=LinearLayout.LayoutParams(dp(n),dp(n))}
    fun avatar(name:String,photo:String="",n:Int=48):View{
        val image=imagePool.get(photo)?:photo.takeIf{it.startsWith("data:image/")&&it.length<150000}?.let{runCatching{
            val b=it.substringAfter(',').un64()
            val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(b,0,b.size,opts)
            if(opts.outWidth in 1..900&&opts.outHeight in 1..900)BitmapFactory.decodeByteArray(b,0,b.size) else null
        }.getOrNull()}
        if(image!=null&&imagePool.get(photo)==null)imagePool.put(photo,image)
        val view=if(image!=null) ImageView(this).apply{setImageBitmap(image);scaleType=ImageView.ScaleType.CENTER_CROP;background=shape(accent,60);clipToOutline=true}
        else label(name.firstOrNull()?.uppercase()?:"K",20,true,Color.WHITE).apply{
            gravity=Gravity.CENTER;background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(accent,"#BF5CA1".color())).apply{shape=GradientDrawable.OVAL}
        }
        view.layoutParams=LinearLayout.LayoutParams(dp(n),dp(n))
        return view
    }
    fun clear(dest:String){
        transfer?.stop();transfer=null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        rememberDraft()
        currentFocus?.let{getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken,0)}
        activeSheet?.dismiss();screenDialog?.dismiss();screenDialog=null;backAction=null
        promptSignal?.cancel();promptSignal=null
        if(screen in listOf("Saved","Saved preview")&&dest !in listOf("Saved","Saved preview"))engine.saved.lock()
        if(dest in listOf("Saved","History","Chats"))previousTab=dest
        chatRead++;chatIdentity=null;chatTitle=null;unreadJump=null
        screen=dest;changed++;engine.focus="";engine.typing=0L
        if(dest in listOf("Saved","Saved preview"))window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else screenProtection()
        root.removeAllViews();root.gravity=Gravity.TOP
        listBox=null;editor=null;timeline=null;log=null;notice=null;caption=null;requests=null;quoted=null;reply=null
    }
    fun head(title:String,back:Boolean=true,extra:View?=null){
        root.addView(row().apply{
            pad(16,10)
            addView(if(back)action("ArrowLeft","Back"){onBackPressed()} else logo(39))
            addView(label(title,23,true).pad(12,5).flex())
            extra?.let{addView(it)}
        })
    }
    fun content():LinearLayout{
        val box=col().pad(maxOf(18,(resources.configuration.screenWidthDp-600)/2),9)
        root.fill(ScrollView(this).apply{addView(box,MATCH,WRAP);isFillViewport=true})
        return box
    }
    fun tabs(){
        val nav=row().pad(6,7).apply{background=shape(if(light)Color.WHITE else "#12162C".color(),0,true)}
        listOf("Chats","Saved","History","Settings").forEachIndexed{i,t->
            val tab=col().apply{
                gravity=Gravity.CENTER;pad(1,6);background=shape(if(t==screen)(accent and 0xffffff) or 0x2F000000 else 0,16)
                val color=if(t==screen)highlight else sub
                addView(artIcon(listOf("MessagesSquare","Bookmark","History","Settings")[i],23,color))
                addView(label(t,12,true,color).pad(0,3).apply{gravity=Gravity.CENTER})
                isFocusable=true;isSelected=t==screen
                setOnClickListener{if(t!=screen){if(t=="Settings")settingsPage() else home(t)}}
            }
            nav.addView(tab.flex())
        }
        root.addView(nav)
    }
    fun options(title:String,items:List<Pair<String,()->Unit>>){
        sheet(title,items)
    }
    fun confirm(title:String,desc:String,ok:String,fn:()->Unit){
        if(locked)return
        KoxForm(this).setTitle(title).setMessage(desc).setNegativeButton("Cancel",null).setPositiveButton(ok){_,_->fn()}.show().protectDialog()
    }
    fun prompt(title:String,initial:String="",hint:String="",max:Int=512,fn:(String)->Unit){
        val input=field(hint,initial,max)
        KoxForm(this).setTitle(title).setView(input).setNegativeButton("Cancel",null).setPositiveButton("Continue"){_,_->fn(input.text.toString().trim())}.show().protectDialog()
    }
    fun copy(v:String){getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("KOX",v));toast("Copied")}
    fun launch(i:Intent){runCatching{startActivity(i)}.onFailure{toast("No compatible app found")}}
    fun share(v:String)=launch(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,v),"Share"))
    fun home(tab:String="Chats"){
        if(locked)return
        if(screen=="Saved"&&tab!="Saved")engine.saved.lock()
        clear(tab);query="";filter=if(tab=="History")"Recent" else "All"
        homeHeader(tab)
        if(tab=="Saved"){savedControls();if(engine.saved.locked())return}
        val search=field(if(tab=="Saved")"Search saved messages" else "Search chats or room codes").apply{
            setCompoundDrawables(symbol("Search",19,sub),null,null,null);compoundDrawablePadding=dp(10);textSize=15f
            minHeight=dp(47);pad(14,9);background=glass(surface,17)
        }
        root.addView(col().pad(16,6).apply{addView(search)})
        search.watch{query=it;refreshList()}
        if(tab=="Chats"||tab=="History"){
            val filters=row().pad(13,2)
            fun paint(){
                filters.removeAllViews()
                for(t in if(tab=="History")listOf("Recent","Drafts","Hidden") else listOf("All","Unread","Direct","Groups")){
                    filters.addView(button(t,t==filter){if(t!=filter){filter=t;paint();refreshList()}}.apply{
                        textSize=14f;minHeight=dp(44);pad(3,9);isSelected=t==filter
                        setTextColor(if(isSelected)highlight else sub)
                        val line=shape(if(isSelected)highlight else Color.TRANSPARENT,4)
                        line.setBounds(0,0,dp(31),dp(3))
                        setCompoundDrawables(null,null,null,line);compoundDrawablePadding=dp(7)
                        background=RippleDrawable(android.content.res.ColorStateList.valueOf(0x21AAAAFF),shape(0,18),null)
                        if(isSelected&&prefs.optBoolean("motion",true)&&filters.isAttachedToWindow){
                            alpha=.68f;animate().alpha(1f).setDuration(125).start()
                        }
                    }.flex())
                }
            }
            paint();root.addView(filters)
        }
        if(tab=="Chats"){
            val host=FrameLayout(this)
            listBox=col().pad(maxOf(14,(resources.configuration.screenWidthDp-600)/2),8)
            host.addView(ScrollView(this).apply{
                addView(listBox,MATCH,WRAP);isFillViewport=true;clipToPadding=false
                setPadding(0,0,0,dp(86))
            },MATCH,MATCH)
            val plus=action("Plus","Start or join a chat",true){startMenu()}.apply{
                pad(15);background=RippleDrawable(android.content.res.ColorStateList.valueOf(0x40ffffff),glass(accent,30),null);elevation=dp(8).toFloat()

            }
            host.addView(plus,FrameLayout.LayoutParams(dp(58),dp(58),Gravity.END or Gravity.BOTTOM).apply{
                marginEnd=dp(20);bottomMargin=dp(16)
            })
            root.fill(host)
        }else listBox=content()
        tabs();refreshList()
    }
    fun startMenu()=options("Start a conversation",listOf("New chat" to {startRoom(false)},"Join chat" to {startRoom(true)}))
    fun refreshList(){
        val box=listBox?:return
        val saved=screen=="Saved";val q=query;val f=filter
        val ticket=++changed
        val draftKeys=drafts.keys.toSet()
        val hiddenKeys=prefs.sub("hidden").keys().asSequence().toSet()
        engine.read({
            if(ticket!=changed)emptyList<J>() else if(saved)engine.saved.entries().filter{safe(it.preview()+" "+it.str("title")+" "+it.str("from")).contains(q,true)}
            else db.list("rooms").filter{
                (it.str("rid") in hiddenKeys)==(f=="Hidden")&&(it.title()+" "+it.str("code")).contains(q,true)&&when(f){"Drafts"->it.str("rid") in draftKeys;"Unread"->it.optInt("unread")>0;"Groups"->it.has("group");"Direct"->!it.has("group");else->true}
            }
        }){items->
            if(box!==listBox||changed!=ticket)return@read
            if(items.isEmpty())box.removeAllViews()
            if(items.isEmpty()){
                emptyInbox(box,saved,q,f)
                return@read
            }
            box.gravity=Gravity.TOP
            val rows=Rows(box)
            if(screen=="History")rows.put("history"){label("Hold a chat to hide it or restore it to your inbox.",13,false,sub).pad(6,9)}
            if(saved){
                if(engine.saved.locked())return@read
                for(m in items)rows.put(m.str("ref"),m.optLong("saved")){
                    col().apply{savedItem(this,m)}
                }
                rows.finish()
                return@read
            }
            for(s in items){
                val title=s.title()
                val unread=s.optInt("unread")
                val second=if(saved)"Saved message" else when(s.str("state")){
                    "pending"->"Waiting for approval";"rejected"->"Request declined";"closed"->"Local history · Read only"
                    else->when{
                        s.arr("pending").length()>0->"Join request"
                        s.arr("people").rows().any{it.str("id")!=s.str("id")&&it.optBoolean("typing")}->"Typing…"
                        prefs.optBoolean("hide")->"Encrypted message"
                        s.str("rid") in drafts->"Draft · "+safe(drafts[s.str("rid")].orEmpty().take(100))
                        else->safe(s.str("last")).ifBlank{if(s.has("group"))"Group" else "Private chat"}
                    }
                }
                val peer=s.arr("people").rows().firstOrNull{it.str("id")!=s.str("id")}?.str("id")?:""
                val photo=s.sub("group").str("photo",s.sub("photos").str(peer))
                val online=s.ready()&&!s.has("group")&&!s.optBoolean("offline")&&s.arr("people").rows().any{it.str("id")!=s.str("id")&&it.optBoolean("online")}
                rows.put(s.str("rid"),listOf(online,title,second,unread,photo,s.optLong("updated"),s.optBoolean("muted"),f,s.str("state"),s.str("code"),s.optLong("activity"),s.optLong("after"),s.optInt("rights"))){
                  row().apply{
                    layoutParams=LinearLayout.LayoutParams(MATCH,WRAP)
                    pad(4,8);background=RippleDrawable(android.content.res.ColorStateList.valueOf(0x22AAAAFF),shape(0,15),null)
                    addView(FrameLayout(this@MainActivity).apply{
                        addView(avatar(title,photo,51),dp(51),dp(51))
                        if(online)addView(View(this@MainActivity).apply{
                            contentDescription="Online"
                            background=shape(0xff42d7ad.toInt(),8).apply{setStroke(dp(2),surface)}
                        },FrameLayout.LayoutParams(dp(14),dp(14),Gravity.END or Gravity.BOTTOM))
                    })
                    addView(col().pad(11,0).apply{
                        addView(label(title,17,true).apply{pad(4,3);maxLines=1;ellipsize=TextUtils.TruncateAt.END})
                        addView(label(second,14,false,if(second=="Typing…")highlight else sub).apply{pad(4,3);maxLines=1;ellipsize=TextUtils.TruncateAt.END})
                    }.flex())
                    addView(col().apply{
                        gravity=Gravity.END
                        if(s.optLong("updated")>0){
                            val time=Instant.ofEpochMilli(s.optLong("updated")).atZone(ZoneId.systemDefault())
                            addView(label(time.format(DateTimeFormatter.ofPattern(if(time.toLocalDate()==LocalDate.now())"HH:mm" else "d MMM")),12,false,if(unread>0)highlight else sub))
                        }
                        if(unread>0)addView(label("$unread",12,true,Color.WHITE).apply{background=shape(accent);pad(8,3)})
                        else if(s.optBoolean("muted"))addView(artIcon("BellOff",15,sub))
                    })
                    setOnClickListener{room(s)}
                    setOnLongClickListener{
                        if(!s.ready()&&s.str("state")!="pending")confirm("Remove local history?","This cannot be undone.","Remove"){engine.task({engine.forget(s.str("rid"))})}
                        else{
                            val actions=mutableListOf<Pair<String,()->Unit>>()
                            val key=s.str("rid")
                            if(s.str("code").isNotEmpty())actions.add("Copy room code" to {copy(s.str("code"))})
                            actions.add((if(f=="Hidden")"Restore chat" else "Hide chat") to {
                                val h=prefs.sub("hidden")
                                if(f=="Hidden")h.remove(key) else h.put(key,true)
                                prefs.put("hidden",h);savePrefs();refreshList()
                            })
                            if(key in drafts)actions.add("Remove draft" to {drafts.remove(key);db.remove("drafts",key);refreshList()})
                            options(s.title(),actions)
                        }
                        true
                    }
                  }
                }
            }
            rows.finish()
        }
    }
    fun startRoom(join:Boolean){
        if(profile.str("name").isBlank()){profilePage{startRoom(join)};return}
        clear("Start")
        head(if(join)"Join chat" else "New chat")
        val box=content()
        box.addView(row().apply{
            background=glass(surface,22);pad(15,14)
            addView(avatar(profile.str("name"),profile.str("photo"),52))
            addView(col().pad(10,0).apply{
                addView(label(if(join)"Joining as" else "Room owner",12,false,sub).pad(2,0))
                addView(label(profile.str("name"),19,true).pad(2,1))
            }.flex())
            addView(action("Pencil","Edit profile"){profilePage{startRoom(join)}})
        })
        box.gap(11)
        box.addView(label(if(join)"The owner sees your name and birth date when you request access." else "Only approved members see your name and shared photo. You decide who joins.",15,false,sub))
        box.gap(18)
        val p=profile.copyJson()
        fun finish(s:J){engine.rebind();if(screen=="Start"){session=s;room(s)}}
        if(!join){
            box.addView(button("Create room",true){
                if(!begin("Creating room…"))return@button
                engine.task({
                    api.create(p,db.device()).apply{put("publish",p.optBoolean("share"));db.save(this)}
                }){busy=false;finish(it)}
            },MATCH,WRAP)
        }else{
            box.addView(label("Room code",14,true,highlight));box.gap(4)
            val code=field("AB12345","",12).apply{letterSpacing=.18f;textSize=21f;typeface=art.bold}
            code.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            box.addView(row().apply{
                addView(code.flex())
                addView(action("ClipboardPaste","Paste room code"){
                    val text=getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    code.setText(Regex("[A-Z]{2} ?[0-9]{5}").find(text.uppercase())?.value?:text.take(12))
                })
            });box.gap()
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
                    preview.removeAllViews();preview.gap(23)
                    preview.addView(row().apply{
                        background=glass(surface,20);pad(14)
                        addView(artIcon("ShieldCheck",42,highlight))
                        addView(col().pad(10,0).apply{
                            addView(label("Private room · $text",18,true))
                            addView(label("Approval required",14,false,sub))
                        }.flex())
                    });preview.gap()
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

fun Dialog.protectDialog(){
    window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    var c=context
    while(c is ContextWrapper&&c !is MainActivity)c=c.baseContext
    (c as? MainActivity)?.screenDialog=this
}
