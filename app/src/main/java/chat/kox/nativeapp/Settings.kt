@file:Suppress("DEPRECATION")
package chat.kox.nativeapp

import android.app.*
import android.content.*
import android.graphics.*
import android.os.Build
import android.widget.*
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.Period

fun MainActivity.savePrefs(){db.put("local","prefs",prefs)}
fun MainActivity.toggle(title:String,checked:Boolean,fn:(Boolean)->Unit)=Switch(this).apply{
    text=title;textSize=16f;setTextColor(ink);minHeight=dp(56);background=shape(surface,14)
    pad(16,11);isChecked=checked;switchPadding=dp(10)
    setOnCheckedChangeListener{_,value->fn(value)}
}
fun MainActivity.photo(fn:(String)->Unit){
    imageAction=fn
    auth=true
    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),23)
}
fun MainActivity.handleResult(code:Int,result:Int,data:Intent?){
    auth=false
    if(result!=Activity.RESULT_OK)return
    if(code==70){locked=false;engine.enabled=true;home();return}
    val s=fileRoom
    val uri=data?.data
    when(code){
        21->if(s!=null){
            val clip=data?.clipData
            val items=if(clip!=null)(0 until clip.itemCount).mapNotNull{clip.getItemAt(it).uri} else listOfNotNull(uri)
            items.distinct().forEach{engine.attach(s,it)}
        }
        22->if(s!=null&&uri!=null)pendingFile?.let{engine.download(s,it,uri)}
        23->if(uri!=null){
            val done=imageAction
            imageAction=null
            engine.task({
                val o=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,o)}
                require(o.outWidth>0&&o.outHeight>0){"Choose a supported image"}
                o.inJustDecodeBounds=false
                while(maxOf(o.outWidth,o.outHeight)/o.inSampleSize.coerceAtLeast(1)>512)o.inSampleSize=o.inSampleSize.coerceAtLeast(1)*2
                val src=contentResolver.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,o)}?:error("Cannot open photo")
                val w=minOf(src.width,src.height)
                val square=Bitmap.createBitmap(src,(src.width-w)/2,(src.height-w)/2,w,w)
                val bytes=ByteArrayOutputStream()
                Bitmap.createScaledBitmap(square,112,112,true).compress(Bitmap.CompressFormat.JPEG,78,bytes)
                "data:image/jpeg;base64,"+bytes.toByteArray().b64()
            }){done?.invoke(it)}
        }
    }
    pendingFile=null;fileRoom=null
}
fun ageOf(input:String,today:LocalDate=LocalDate.now()):Int?=runCatching{
    val date=LocalDate.parse(input)
    require(date.year>=1900&&date<=today)
    Period.between(date,today).years
}.getOrNull()
fun MainActivity.profilePage(done:()->Unit={settingsPage()}){
    clear("Profile");head("My profile")
    val box=content()
    var pic=profile.str("photo")
    val thumbnail=row()
    fun draw(){thumbnail.removeAllViews();thumbnail.addView(avatar(profile.str("name"),pic,78))}
    draw()
    val name=field("Name",profile.str("name"),48)
    val dob=field("Date of birth · YYYY-MM-DD",profile.str("dob"),10)
    val age=label("",14,false,sub)
    fun updateAge(){age.text=ageOf(dob.text.toString())?.let{"Age · $it years"}?:"Choose your birth date"}
    dob.watch{updateAge()};updateAge()
    val bio=field("Bio",profile.str("bio"),160)
    val place=field("Location",profile.str("location"),100)
    var publish=profile.optBoolean("share")
    with(box){
        addView(thumbnail);gap()
        addView(button("Choose photo"){photo{pic=it;draw()}});gap()
        if(pic.isNotEmpty()){addView(button("Remove photo"){pic="";draw()});gap()}
        addView(name);gap();addView(dob);addView(age)
        addView(button("Select date"){
            val d=runCatching{LocalDate.parse(dob.text.toString())}.getOrDefault(LocalDate.now().minusYears(18))
            DatePickerDialog(this@profilePage,{_,y,m,n->dob.setText(LocalDate.of(y,m+1,n).toString())},d.year,d.monthValue-1,d.dayOfMonth).apply{
                datePicker.maxDate=now()
            }.show()
        });gap();addView(bio);gap();addView(place);gap()
        addView(toggle("Share photo with rooms",publish){publish=it})
        addView(label("KOX stores an encrypted profile. Only this installation holds its key. Your name and shared photo appear to people with your code. Existing members may keep previous details.",14,false,sub))
        gap()
        addView(button("Save profile",true){
            val p=obj("name" to name.text.toString().trim(),"dob" to dob.text.toString(),"photo" to pic,"bio" to bio.text.toString().trim(),"location" to place.text.toString().trim(),"share" to publish)
            if(p.str("name").isBlank()||ageOf(p.str("dob"))==null){toast("Enter a name and valid date");return@button}
            if(!begin("Saving…"))return@button
            engine.task({
                val dev=db.device()
                val body=Keys.seal(dev.str("key").un64(),"private-profile-v1",p)
                api.call("saveProfile",obj("payload" to body,"sessions" to db.sessions(),"card" to api.card(p)),dev)
                db.put("local","profile",p)
                db.list("rooms").filter{it.ready()}.forEach{db.save(it.put("publish",true))}
            }){busy=false;profile=p;if(screen=="Profile")done()}
        })
        gap(30)
    }
}
fun MainActivity.settingsPage(){
    clear("Settings");head("Settings",false,button("Refresh"){settingsPage()})
    val box=content()
    fun section(t:String){box.gap(16);box.addView(label(t,15,true,"#BAB8FF".color()));box.gap(4)}
    fun item(t:String,f:()->Unit){box.addView(button(t,false,f));box.gap(5)}
    fun pref(t:String,k:String,default:Boolean=true){
        box.addView(toggle(t,prefs.optBoolean(k,default)){
            if(k=="notify"&&it&&Build.VERSION.SDK_INT>=33)requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),12)
            prefs.put(k,it);savePrefs()
        });box.gap(4)
    }
    box.addView(row().apply{
        background=shape(surface,20,true);pad(16)
        addView(avatar(profile.str("name"),profile.str("photo"),58))
        addView(col().pad(10,0).apply{
            addView(label(profile.str("name","My profile"),19,true))
            addView(label("Edit name, photo and bio",13,false,sub))
        }.flex());addView(label("›",26))
        setOnClickListener{profilePage()}
    })
    section("Appearance")
    val colors=row()
    listOf("Iris" to "#7264ED","Blue" to "#266BCD","Jade" to "#147769","Rose" to "#B2426A").forEach{(name,c)->
        colors.addView(button(name){prefs.put("accent",c.color());savePrefs();accent=c.color();settingsPage()}.apply{
            background=shape(c.color(),15,accent==c.color());textSize=14f;pad(3,8)
        }.flex())
    };box.addView(colors)
    section("Privacy and storage")
    if(getSystemService(KeyguardManager::class.java).isDeviceSecure)pref("Require device unlock","lock",false)
    else box.addView(label("Set an Android screen lock to enable app lock.",14,false,sub))
    pref("Auto-download to private storage","auto",false)
    section("Notifications while KOX is open")
    pref("Allow alerts","notify",false);pref("Messages","messages");pref("Attachments","files");pref("Join requests","requests")
    pref("Preview messages when unlocked","preview",false)
    section("Device data")
    item("Restore encrypted profile"){
        engine.task({
            val d=db.device()
            val r=api.call("readProfile",J(),d)
            require(r.str("payload").isNotBlank()){"No profile for this device"}
            val p=Keys.open(d.str("key").un64(),"private-profile-v1",r.str("payload")) as J
            db.put("local","profile",p);p
        }){profile=it;if(screen=="Settings")settingsPage()}
    }
    item("Clear profile"){
        confirm("Clear profile?","Deletes your profile and owner cards. Messages, room names and chat history remain.","Clear"){
            engine.task({api.call("clearProfile",obj("sessions" to db.sessions()),db.device());db.remove("local","profile")}){profile=J();if(screen=="Settings")settingsPage()}
        }
    }
    item("Reset and delete my data"){
        confirm("Delete KOX data?","This ends rooms you own for everyone, removes your server profile and your memberships, and deletes this app's local history, keys and files. Other people's local copies and exported files remain.","Get confirmation code"){
            engine.task({
                val req=obj("nonce" to uuid(),"sessions" to db.sessions())
                req to api.call("challenge",req.copyJson(),db.device()).getString("code")
            }){(req,code)->
                if(screen=="Settings")prompt("Type $code to delete permanently","","Confirmation code",6){answer->
                    if(answer.uppercase()!=code)toast("Code did not match")
                    else if(begin("Deleting…"))engine.task({engine.reset(req.put("answer",answer))}){
                        busy=false;profile=J();session=J();prefs=J();drafts.clear();accent="#7264ED".color()
                        getSystemService(NotificationManager::class.java).cancelAll();home()
                    }
                }
            }
        }
    }
    section("About")
    item("Share KOX Chat"){share("https://kox-chat.vercel.app/")}
    box.addView(label("KOX Chat 2.5.0  ·  Native Android\nHistory stays on this device. Keep your installation to retain access to your rooms.",14,false,sub))
    box.gap(24);tabs()
}
