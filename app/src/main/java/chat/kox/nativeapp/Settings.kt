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
    text=title;typeface=art.regular;textSize=15f;setTextColor(ink);minHeight=dp(56);background=glass(surface,15)
    thumbTintList=android.content.res.ColorStateList.valueOf(Color.WHITE);trackTintList=android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked),intArrayOf()),intArrayOf(accent,0xff626881.toInt()));pad(16,11);isChecked=checked;switchPadding=dp(10)
    setOnCheckedChangeListener{_,value->fn(value)}
}
fun MainActivity.photo(fn:(String)->Unit){
    imageAction=fn
    auth=true
    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE),23)
}
fun MainActivity.handleResult(code:Int,result:Int,data:Intent?){
    auth=false
    if(!locked)api.paused=false
    val export=if(code==22)db.get("local","export").also{db.remove("local","export")} else null
    if(code==75){
        val item=savedDownload;savedDownload=null
        val uri=data?.data
        if(result!=Activity.RESULT_OK||item==null||uri==null||uri.scheme!="content"||uri.authority==packageName+".attachments"||locked)return
        withSaved{
            engine.saveWork({runCatching{
                val output=contentResolver.openOutputStream(uri,"w")?:error("Storage unavailable")
                output.use{engine.saved.writeFile(item,it)}
            }.isSuccess}){ok->
                toast(if(ok)"Downloaded to device" else "Download failed. Check available space.")
                if(screen=="Saved"&&engine.saved.protected())home("Saved")
            }
        }
        return
    }
    if(result!=Activity.RESULT_OK){fileRoom=null;pendingFile=null;return}
    if(code==70){unlockNow();return}
    if(code==74){
        val uri=data?.data?:return
        val ref=exportRef;exportRef=null
        if(uri.scheme!="content"||locked)return
        withSaved{
            toast("Preparing ZIP…")
            engine.read({runCatching{
                val out=contentResolver.openOutputStream(uri,"w")?:error("Choose another folder")
                out.use{engine.saved.export(it,ref)}
            }.isSuccess.also{engine.saved.lock()}}){
                if(screen=="Saved"&&!locked&&engine.saved.locked())home("Saved")
                toast(if(it)"ZIP saved" else "Export failed. Check Saved and available storage.")
            }
        }
        return
    }
    val s=fileRoom
    val uri=data?.data
    when(code){
        21->if(s!=null){
            val clip=data?.clipData
            val items=if(clip!=null)(0 until clip.itemCount).mapNotNull{clip.getItemAt(it).uri} else listOfNotNull(uri)
            items.distinct().forEach{engine.attach(s,it)}
        }
        22->if(uri?.scheme=="content"&&export!=null){
            val rid=export.str("rid")
            val room=db.get("rooms",rid)
            val message=db.get(rid,export.optLong("seq").toString())
            if(room!=null&&message!=null&&media.full(message))engine.download(room,message,uri)
            else toast("The file is no longer available on this device.")
        }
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
    val thumbnail=row().apply{gravity=android.view.Gravity.CENTER}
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
        addView(thumbnail);gap(2)
        addView(button("Change photo"){
            options("Profile photo",listOf("Choose photo" to {photo{pic=it;draw()}},"Remove photo" to {pic="";draw()}))
        }.apply{setTextColor(highlight);background=shape(0);minHeight=dp(40);pad(8,7)})
        gap(10)
        addView(name);gap()
        val dates=row()
        dates.addView(dob.flex())
        dates.addView(action("CalendarDays","Select date",false,highlight){
            val d=runCatching{LocalDate.parse(dob.text.toString())}.getOrDefault(LocalDate.now().minusYears(18))
            DatePickerDialog(this@profilePage,{_,y,m,n->dob.setText(LocalDate.of(y,m+1,n).toString())},d.year,d.monthValue-1,d.dayOfMonth).apply{
                datePicker.maxDate=now()
            }.apply{show();protectDialog()}
        });addView(dates);addView(age);gap();addView(bio);gap();addView(place);gap()
        addView(toggle("Share photo with rooms",publish){publish=it})
        addView(label("KOX stores an encrypted profile. Only this installation holds its key. Only approved members see your name and shared photo. Existing members may keep previous details.",14,false,sub))
        gap()
        addView(button("Save profile",true){
            val p=obj("name" to name.text.toString().trim(),"dob" to dob.text.toString(),"photo" to pic,"bio" to bio.text.toString().trim(),"location" to place.text.toString().trim(),"share" to publish)
            if(p.str("name").isBlank()||ageOf(p.str("dob"))==null){toast("Enter a name and valid date");return@button}
            if(!begin("Saving…"))return@button
            engine.task({
                val dev=db.device()
                val body=Keys.seal(dev.str("key").un64(),"private-profile-v1",p)
                api.call("saveProfile",obj("payload" to body,"sessions" to db.sessions()),dev)
                db.put("local","profile",p)
                db.list("rooms").filter{it.ready()}.forEach{db.save(it.put("publish",true))}
            }){busy=false;profile=p;if(screen=="Profile")done()}
        })
        gap(30)
    }
}
fun MainActivity.dataPage(){
    val box=page("Data controls")
    fun item(t:String,f:()->Unit){entry(box,if(t.startsWith("Restore"))"CloudUpload" else "Trash2",t,tint=if(t.startsWith("Restore"))highlight else rose,fn=f)}
    entry(box,"HardDrive","Manage local history","Choose a conversation and what to remove"){manageData()}
    item("Restore encrypted profile"){
        engine.task({
            val d=db.device()
            val r=api.call("readProfile",J(),d)
            require(r.str("payload").isNotBlank()){"No profile for this device"}
            val p=Keys.open(d.str("key").un64(),"private-profile-v1",r.str("payload")) as J
            db.put("local","profile",p);p
        }){profile=it;if(screen=="Data controls")settingsPage()}
    }
    item("Clear profile"){
        confirm("Clear profile?","Deletes your profile and owner cards. Messages, room names and chat history remain.","Clear"){
            engine.task({api.call("clearProfile",obj("sessions" to db.sessions()),db.device());db.remove("local","profile")}){profile=J();if(screen=="Data controls")settingsPage()}
        }
    }
    item("Reset and delete my data"){
        confirm("Delete KOX data?","This ends rooms you own for everyone, removes your server profile and your memberships, and deletes this app's Saved collection, local history, keys and files. Other people's local copies and exported files remain.","Get confirmation code"){
            engine.task({
                val req=obj("nonce" to uuid(),"sessions" to db.sessions())
                req to api.call("challenge",req.copyJson(),db.device()).getString("code")
            }){(req,code)->
                if(screen=="Data controls")prompt("Type $code to delete permanently","","Confirmation code",6){answer->
                    if(answer.uppercase()!=code)toast("Code did not match")
                    else if(begin("Deleting…"))engine.task({engine.reset(req.put("answer",answer))}){
                        busy=false;profile=J();session=J();prefs=J();drafts.clear();accent="#7264ED".color()
                        setupAlerts(false);applyLook();locked=false;screenProtection();home()
                    }
                }
            }
        }
    }
}
