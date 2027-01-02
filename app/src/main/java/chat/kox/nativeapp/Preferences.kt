@file:Suppress("DEPRECATION")
package chat.kox.nativeapp
import android.app.*
import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.*
import android.text.InputType
import android.view.*
import android.widget.*
import java.security.MessageDigest
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import java.net.*
import java.io.File

const val SITE="https://kox-chat.vercel.app/"
fun MainActivity.page(name:String,back:()->Unit={settingsPage()}):LinearLayout{
    val offset=if(screen==name)(root.getChildAt(1) as? ScrollView)?.scrollY?:0 else 0
    clear(name);backAction=back;head(name)
    return content().also{box->if(offset>0)box.post{(box.parent as? ScrollView)?.scrollTo(0,offset)}}
}
fun MainActivity.hint(box:LinearLayout,t:String){box.addView(label(t,13,false,sub).pad(6,9))}
fun MainActivity.option(box:LinearLayout,t:String,k:String,default:Boolean=false,extra:(Boolean)->Unit={}){
    box.addView(toggle(t,prefs.optBoolean(k,default)){
        prefs.put(k,it);savePrefs();extra(it)
    });box.gap(5)
}
fun MainActivity.settingsPage(){
    clear("Settings")
    head("Settings",false,row().apply{
        addView(action("Menu","Explore features"){featureGuide()})
        addView(action("RefreshCw","Refresh chats"){engine.ping();toast("Checking for messages")})
    })
    val box=content()
    box.addView(row().apply{
        background=glass(blend(surface,accent,.15f),24);pad(16,17)
        addView(avatar(profile.str("name"),profile.str("photo"),60))
        addView(col().pad(12,0).apply{
            addView(label(profile.str("name","My profile"),19,true).pad(0,1).apply{maxLines=1})
            addView(label(profile.str("bio").ifBlank{"Edit name, photo and bio"},13,false,sub).pad(0,2).apply{maxLines=2})
        }.flex())
        addView(artIcon("Pencil",19,highlight));setOnClickListener{profilePage()}
    })
    val teal=if(light)"#107B74".color() else "#48D6BF".color()
    val blue=if(light)"#2963AC".color() else "#76B8FF".color()
    section(box,"Preferences")
    val first=panel(box)
    entry(first,"Palette","Appearance","Theme, chat wallpaper and text size"){appearance()}
    entry(first,"ShieldCheck","Privacy & security","Chat lock, typing and previews",teal){security()}
    entry(first,"Bell","Notifications","Categories, sounds and server alerts",blue){alertsPage()}
    entry(first,"Zap","Power mode",if(prefs.optBoolean("power"))"On · foreground only" else "Off · manage background activity",teal){powerPage()}
    entry(first,"Send","KOX Transfer","Move chats and files to another device",teal){transferPage()}
    entry(first,"HardDrive","Files & storage","Downloads and local media",rose){storage()}
    entry(first,"Bookmark","Saved messages","View files, messages and ZIP exports"){home("Saved")}
    entry(first,"LockKeyhole","Saved settings","PIN, biometrics and one-tap saving"){withSaved{savedOptions()}}
    section(box,"KOX Chat")
    val second=panel(box)
    entry(second,"Heart","Donate","Support KOX Chat with UPI",rose){donatePage()}
    entry(second,"LogIn","Rejoin an earlier room","Use a code from your previous app"){confirm("Rejoin by code","Copy a room code from your earlier device and get the owner’s approval. This cannot restore old private keys, owner rights or local files.","Enter code"){startRoom(true)}}
    entry(second,"QrCode","Share KOX Chat",tint=teal){sharePage()}
    entry(second,"Menu","Explore features","Find tools and shortcuts"){featureGuide()}
    entry(second,"Info","About, privacy and terms",tint=blue){about()}
    entry(second,"Database","Data controls",tint=rose){dataPage()}
    box.gap(12);hint(box,"KOX Chat 2.9.0   ·   Native Android");box.gap(12)
    tabs()
}
fun MainActivity.appearance(){
    val box=page("Appearance")
    val example=col().pad(16).apply{background=glass(surface)}
    example.addView(label("How does this look?",prefs.optInt("size",16)).apply{background=shape(blend(surface,sub,.13f));pad(14,9)})
    example.gap(7)
    example.addView(label("Just right",prefs.optInt("size",16),false,Color.WHITE).apply{background=glass(accent);pad(14,9)},LinearLayout.LayoutParams(WRAP,WRAP).apply{gravity=Gravity.END})
    box.addView(example)
    section(box,"Accent colour")
    val colors=row()
    for(c in listOf("#6756DC","#2367BE","#13766C","#B53863","#AB3A30","#8050B1")){
        val v=c.color()
        colors.addView(button(if(v==accent)"✓" else ""){prefs.put("accent",v);savePrefs();applyLook();appearance()}.apply{
            contentDescription="Accent $c";setTextColor(Color.WHITE);background=shape(v,28);minHeight=dp(40);pad(0,5)
        },LinearLayout.LayoutParams(0,dp(40),1f).apply{setMargins(dp(3),0,dp(3),0)})
    }
    box.addView(colors);box.gap(12)
    entry(box,"Palette","Custom colour","Enter a dark colour in hex"){prompt("Accent colour","#%06X".format(accent and 0xffffff),"#6756DC",7){
        val c=runCatching{it.color()}.getOrNull()
        if(c==null||!it.matches(Regex("#[a-fA-F0-9]{6}"))||Color.luminance(c)>.20f)toast("Use a darker six-digit colour for readable text")
        else{prefs.put("accent",c);savePrefs();applyLook();appearance()}
    }}
    option(box,"Light theme","light"){applyLook();appearance()}
    option(box,"Chat wallpaper","wallpaper",true)
    option(box,"Screen animations","motion",true)
    entry(box,"SlidersHorizontal","Message text size",prefs.optInt("size",16).toString()+" sp"){
        options("Message text size",listOf(14,16,18,20,22).map{n->"$n sp" to {prefs.put("size",n);savePrefs();appearance()}})
    }
}
fun pinDigest(code:String,salt:String,iterations:Int=210000)=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
    .generateSecret(PBEKeySpec(code.toCharArray(),salt.un64(),iterations,256)).encoded
fun MainActivity.pinInput()=field("4 to 10 digits","",10).apply{
    inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
}
fun MainActivity.unlockNow(){
    prefs.remove("failures");prefs.remove("until");if(prefs.has("pinHash"))savePrefs()
    locked=false;screenProtection();engine.enabled=true;home();showOpening()
}
fun MainActivity.unlockControls(){
    if(prefs.has("pinHash")){
        val code=pinInput()
        root.addView(code,dp(235),WRAP);root.gap()
        root.addView(button("Unlock",true){
            if(now()<prefs.optLong("until"))return@button toast("Please wait before trying again")
            if(asking)return@button
            asking=true
            val digits=code.text.toString();val salt=prefs.str("salt")
            engine.unlock({pinDigest(digits,salt)}){value->
                asking=false
                if(locked){
                    if(MessageDigest.isEqual(value,prefs.str("pinHash").un64()))unlockNow()
                    else{
                        val n=prefs.optInt("failures")+1
                        prefs.put("failures",n)
                        if(n>=5)prefs.put("until",now()+30_000L)
                        savePrefs();code.setText("");toast(if(n>=5)"Locked for 30 seconds" else "Incorrect PIN")
                    }
                }
            }
        },dp(235),WRAP);root.gap()
    }
    if(prefs.optBoolean("lock")||!prefs.has("pinHash"))root.addView(button(if(prefs.has("pinHash"))"Verify on this device" else "Unlock",true){
        if(Build.VERSION.SDK_INT>=28){verifyInside("Unlock KOX Chat"){unlockNow()};return@button}
        legacyUnlock()
    })
    if(Build.VERSION.SDK_INT==28&&prefs.optBoolean("lock")&&!prefs.has("pinHash"))root.addView(button("Use device PIN"){legacyUnlock()})
}
private fun MainActivity.legacyUnlock(){
        val i=getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent("Unlock KOX Chat",null)
        if(i==null)toast("Restore your device lock to unlock KOX")else{auth=true;startActivityForResult(i,70)}
}
fun MainActivity.security(){
    val box=page("Privacy & security")
    section(box,"Chat lock")
    if(getSystemService(KeyguardManager::class.java).isDeviceSecure||prefs.optBoolean("lock"))option(box,"Biometrics or device lock","lock"){security()}
    entry(box,"KeyRound",if(prefs.has("pinHash"))"Change app PIN" else "Set app PIN","4 to 10 digits"){
        val first=pinInput();val again=pinInput().apply{hint="Repeat PIN"}
        val form=col().pad(16).apply{addView(first);gap();addView(again)}
        KoxForm(this).setTitle("Set an app PIN").setView(form).setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->
            val pin=first.text.toString()
            if(!pin.matches(Regex("[0-9]{4,10}"))||pin!=again.text.toString())toast("Enter two matching PINs")
            else{
                val salt=Keys.bytes(16).b64()
                engine.read({pinDigest(pin,salt).b64()}){hash->
                    if(screen=="Privacy & security"){
                        prefs.put("salt",salt).put("pinHash",hash);savePrefs();security();toast("PIN saved")
                    }
                }
            }
        }.show().protectDialog()
    }
    if(prefs.has("pinHash"))entry(box,"LockKeyhole","Remove PIN"){confirm("Remove PIN?","This turns off PIN protection on this device.","Remove"){
        listOf("pinHash","salt","failures","until").forEach{prefs.remove(it)};savePrefs();security()
    }}
    if(prefs.protected()){
        entry(box,"Clock","Lock after leaving",if(prefs.optInt("delay")==0)"Immediately" else prefs.optInt("delay").toString()+" seconds"){
            options("Auto-lock",listOf(0,15,60,300).map{v->(if(v==0)"Immediately" else "$v seconds") to {prefs.put("delay",v);savePrefs();security()}})
        }
        box.addView(button("Lock now",true){lock()})
    }
    hint(box,"The PIN locks the app screen. Android Keystore protects local data. Keep your PIN safe. There is no PIN recovery by email.")
    section(box,"Privacy")
    option(box,"Hide chat list previews","hide")
    option(box,"Share typing status","typing",true)
    option(box,"Prevent screenshots","secure",true){screenProtection()}
    entry(box,"ShieldAlert","Blocked links",prefs.sub("blocked").length().toString()+" blocked"){
        val blocked=prefs.sub("blocked")
        if(blocked.length()==0)toast("No blocked links") else options("Unblock link",blocked.keys().asSequence().map{u->u to {blocked.remove(u);savePrefs();security()}}.toList())
    }
}
fun MainActivity.screenProtection(){
    if(locked||prefs.optBoolean("secure",true))window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
}
fun MainActivity.powerPage(){
    val box=page("Power mode")
    val hero=panel(box)
    hero.addView(artIcon("Zap",54,highlight).apply{pad(10)})
    hero.addView(label("Use less battery",21,true).pad(14,2))
    hero.addView(label("Check every 3 seconds while open. Stop network checks and pause unfinished uploads when you leave.",15,false,sub).pad(14,12))
    box.gap()
    val power=prefs.optBoolean("power")
    val info=label("",14,false,sub).pad(6,12)
    fun explain(v:Boolean){
        info.text=if(v)"On · No background sync. Stay online until server alerts are disconnected. Messages arrive when you reopen KOX." else "Off · Live updates while open. Manage private background checks and faster browser alerts in Notifications."
    }
    explain(power)
    box.addView(toggle("Power mode",power){v->
        engine.power=v;prefs.put("power",v);savePrefs();configureChecks(prefs)
        if(v){manager.cancelAll();db.remove("local","pair")}
        engine.rebind();explain(v)
    })
    box.addView(info)
    entry(box,"Bell","Notifications"){alertsPage()}
    hint(box,"Files are downloaded only when you choose to download, preview or save them.")
}
fun MainActivity.alertsPage(){
    val box=page("Notifications")
    val on=allowed()&&prefs.optBoolean("notify")
    val blocked=manager.notificationChannels.filter{it.importance==NotificationManager.IMPORTANCE_NONE}
    val card=panel(box)
    card.addView(row().pad(11,10).apply{
        val tone=if(on)highlight else sub
        addView(artIcon(if(on)"BellRing" else "BellOff",46,tone).apply{pad(10);background=shape((tone and 0xffffff) or 0x24000000,23)})
        addView(col().pad(12,0).apply{
            addView(label(if(on)"Notifications on" else "Notifications off",18,true).pad(0,2))
            addView(label(when{
                !on->"Allow alerts to hear about new chats."
                prefs.optBoolean("power")->"Power mode · While open only"
                LiveAlerts.active->"Live alerts · Private background checks"
                db.get("local","push")!=null->"Browser paired · Private alerts"
                prefs.checkAlerts()->"Android checks for missed messages"
                else->"While KOX is open"
            },13,false,sub).pad(0,3))
        }.flex())
    })
    card.addView(toggle("Allow notifications",on){v->
        if(v&&!allowed()){
            if(Build.VERSION.SDK_INT>=33&&(!prefs.optBoolean("askedAlerts")||shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS))){
                prefs.put("askedAlerts",true);savePrefs()
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),12)
            }
            else launch(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName))
        }else{
            prefs.put("notify",v);savePrefs();setupAlerts(v);configureChecks(prefs);engine.rebind();alertsPage()
        }
    })
    for(ch in blocked)entry(box,"BellOff",ch.name.toString()+" blocked","Change this channel in Android settings",rose){
        launch(Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName)
            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,ch.id))
    }
    section(box,"When KOX is closed")
    val linked=db.get("local","push")!=null
    if(prefs.optBoolean("power"))entry(box,"Zap","Paused by Power mode","Checks run only while KOX is open"){powerPage()}
    else if(!on)hint(box,"Allow notifications to set up delivery.")
    else{
        option(box,"Check for missed alerts","backgroundAlerts",true){configureChecks(prefs);alertsPage()}
        if(prefs.checkAlerts()){
            entry(box,"Zap",if(LiveAlerts.active)"Stop live alerts" else "Live alerts for 1 hour","Checks every 10s while away · Uses more battery",highlight){
                val i=Intent(this,LiveAlerts::class.java)
                if(LiveAlerts.active)stopService(i) else runCatching{startForegroundService(i)}.onFailure{toast("Android could not start live alerts")}
                root.postDelayed({if(engine.visible&&screen=="Notifications")alertsPage()},350)
            }
        }
        hint(box,"Android schedules private checks about every 15 minutes or later. No files are downloaded. For faster alerts, pair your browser once and allow notifications there.")
        entry(box,"BellRing",if(linked)"Browser linked · pair again" else "Connect server alerts","Opens a one-time browser setup"){
            val n=Keys.bytes(32).hex()
            db.put("local","pair",obj("nonce" to n,"until" to now()+300000))
            launch(Intent(Intent.ACTION_VIEW,Uri.parse(SITE+"mobile/pair.html#"+n)))
        }
        if(linked)entry(box,"BellOff","Disconnect browser"){db.remove("local","push");engine.rebind();alertsPage()}
    }
    if(on){
        section(box,"Notify me about")
        for((k,t) in listOf("messages" to "Messages","files" to "Files and photos","requests" to "Requests and approvals","online" to "Online status","sounds" to "Notification sounds"))option(box,t,k,true){engine.rebind()}
        option(box,"App message previews","preview")
        hint(box,"Locking KOX hides previews. You can mute individual rooms in chat settings.")
        box.addView(button("Send test notification"){
            if(!alert(prefs,"messages","","KOX Chat","Test notification received"))toast("Enable Messages and its Android notification channel")
        })
    }
    entry(box,"Bell","Android notification settings"){launch(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName))}
}
fun MainActivity.storage(){
    val box=page("Files & storage")
    val usage=label("Checking storage…",18,true);box.addView(usage)
    engine.read({File(filesDir,"parts").walkTopDown().filter{it.isFile}.sumOf{it.length()}}){usage.text=android.text.format.Formatter.formatFileSize(this,it)+" of cached media"}
    hint(box,"Server content clears after everyone saves their copy, or after 48 hours. Local history stays here.")
    entry(box,"HardDriveDownload","Manual downloads","Only files you choose are downloaded"){manageData()}
    hint(box,"Files up to 1 GB each. APK and EXE files are blocked. Save a file to open it with another Android app.")
    entry(box,"Database","Manage local history"){manageData()}
}
fun MainActivity.manageData(){
    val box=page("Local history"){storage()}
    hint(box,"Saved messages stay on your phone. Exported files, membership and server copies stay intact.")
    val list=db.list("rooms")
    if(list.isEmpty())hint(box,"No conversations stored yet.")
    for(s in list){
        val key=s.str("rid")
        entry(box,"MessageCircle",s.title()){
            val labels=arrayOf("Downloaded media","Local chat history and media")
            val selected=BooleanArray(2)
            KoxForm(this).setTitle(s.title()).setMultiChoiceItems(labels,selected){_,i,v->selected[i]=v}
                .setNegativeButton("Cancel",null).setPositiveButton("Next"){_,_->
                    if(selected.any{it})confirm("Remove selected items?","This cannot be undone. Expired files cannot be downloaded again.","Remove"){
                        engine.task({engine.cleanRoom(key,booleanArrayOf(false,selected[0],selected[1]))}){if(screen=="Local history"){toast("Local data removed");manageData()}}
                    }
                }.show().protectDialog()
        }
    }
}
fun MainActivity.sharePage(){
    val box=page("Share KOX Chat"){home()}
    box.gravity=Gravity.CENTER
    box.addView(ImageView(this).apply{setImageResource(R.drawable.website);background=shape(Color.WHITE,24);clipToOutline=true;contentDescription="KOX website QR code"},dp(232),dp(232))
    box.gap(16);box.addView(label("Scan to open KOX Chat",20,true));box.gap(18)
    box.addView(button("Share link",true){share(SITE)},MATCH,WRAP);box.gap();box.addView(button("Copy link"){copy(SITE)},MATCH,WRAP)
}
fun MainActivity.about(){
    val box=page("About KOX Chat")
    box.addView(logo(70));box.addView(label("KOX Chat 2.9.0",22,true))
    hint(box,"Native Android edition. Share a code to start an approval-only private chat or a group of up to 200 people.")
    section(box,"Privacy policy")
    hint(box,"Your phone encrypts messages and files before upload. Members can save content. The service handles routing information, room membership and timestamps. Room codes do not reveal your name or photo. Approved members can see your chat profile. Join requests share your name and birth date with the owner.")
    hint(box,"A device key protects the local database. Reset in Data controls before uninstalling to remove server data. Uninstalling alone loses your keys. Exported files and other members’ copies can remain.")
    section(box,"Terms & conditions")
    hint(box,"Use KOX lawfully. Only share material you have permission to share. Do not impersonate people, distribute malware or send abusive content. Keep backup copies of important files. Delivery and storage are not guaranteed.")
    entry(box,"RefreshCw","Builds and updates"){launch(Intent(Intent.ACTION_VIEW,Uri.parse("https://kox-chat.vercel.app/#android")))}
    for(n in listOf("manrope","lucide"))entry(box,"FileText",n.replaceFirstChar{it.uppercase()}+" license"){
        confirm("License",assets.open("$n-license.txt").bufferedReader().use{it.readText()},"Done"){}
    }
}
