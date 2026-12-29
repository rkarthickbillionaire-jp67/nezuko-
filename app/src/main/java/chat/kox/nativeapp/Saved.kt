@file:Suppress("DEPRECATION")
package chat.kox.nativeapp

import android.content.Intent
import android.view.*
import android.widget.*
import android.text.InputType
import java.io.*
import java.util.zip.*

/** Only the independent snapshot is kept here. No room tokens or room keys. */
class SavedBox(val db:Store,val media:Media){
    private val base=File(media.ctx.filesDir,"saved-v1")
    @Volatile private var secret:ByteArray?=null
    fun protected()=db.get("local","saved-key")?.has("salt")==true
    fun locked()=secret==null&&protected()
    fun lock(){secret=null}
    @Synchronized private fun key():ByteArray{
        secret?.let{return it}
        val record=db.get("local","saved-key")
        check(record==null||record.has("raw")){"Unlock Saved first"}
        val key=record?.str("raw")?.un64()?:Keys.bytes(32).also{db.put("local","saved-key",obj("raw" to it.b64()))}
        secret=key
        return key
    }
    fun bio()=db.get("local","saved-key")?.optJSONObject("bio")
    @Synchronized fun disableBio(){
        val cfg=db.get("local","saved-key")?:return
        check(!locked());cfg.remove("bio");db.put("local","saved-key",cfg);removeBioKey()
    }
    @Synchronized fun enableBio(c:javax.crypto.Cipher){
        val cfg=db.get("local","saved-key")!!
        check(cfg.has("salt")&&!locked())
        c.updateAAD("KOX Saved v1".bytes())
        cfg.put("bio",obj("iv" to c.iv.b64(),"wrapped" to c.doFinal(key()).b64()))
        db.put("local","saved-key",cfg)
    }
    @Synchronized fun unlockBio(c:javax.crypto.Cipher,cfg:J){
        check(bio()?.str("wrapped")==cfg.str("wrapped"))
        c.updateAAD("KOX Saved v1".bytes())
        secret=c.doFinal(cfg.str("wrapped").un64()).also{check(it.size==32)}
        db.remove("local","saved-attempts")
    }
    fun paused()=(db.get("local","saved-attempts")?.optLong("until")?:0L)>now()
    @Synchronized fun unlock(password:String){
        val c=db.get("local","saved-key")?:error("Not protected")
        check(!paused())
        val salt=c.getString("salt")
        val pass=pinDigest(password,salt,c.optInt("iterations",210000))
        try{
            secret=(Keys.open(pass,"saved master",c.getString("wrapped")) as String).un64()
            db.remove("local","saved-attempts")
        }catch(e:Exception){
            val count=(db.get("local","saved-attempts")?.optInt("count")?:0)+1
            db.put("local","saved-attempts",obj("count" to count,"until" to if(count>=5)now()+30000L else 0L))
            throw e
        }finally{pass.fill(0)}
    }
    @Synchronized fun password(password:String){
        require(validSaved(password))
        val salt=Keys.bytes(24).b64()
        val pass=pinDigest(password,salt,600000)
        try{
            db.put("local","saved-key",obj("salt" to salt,"iterations" to 600000,"pin" to password.all{it in '0'..'9'},
                "wrapped" to Keys.seal(pass,"saved master",key().b64())))
            db.remove("local","saved-attempts");removeBioKey();lock()
        }finally{pass.fill(0)}
    }
    fun clear(){lock();removeBioKey();base.deleteRecursively()}
    fun ref(m:J)=id(m.getString("rid"))+"/"+m.getLong("seq")
    fun contains(m:J)=db.get("kept",ref(m))!=null||db.get("stars",ref(m))!=null
    @Synchronized fun save(s:J,m:J,legacy:Boolean=false){
        val key=key()
        val ref=ref(m)
        val copy=obj("ref" to ref,"title" to s.title(),"sent" to m.str("sent"),"text" to m.str("text"),
            "from" to s.nameOf(m.str("sender")),"poll" to m.arr("poll"),"name" to m.str("name"),"saved" to now())
        if(m.has("file")&&(!legacy||media.full(m))&&s.has("raw")){
            val file=id(m.str("file"))
            if(!media.full(m))media.transfer(s,m,false){}
            media.checkLocal(s,m)
            val len=m.getLong("size")
            require(len in 1..MAX_FILE)
            val dest=File(base,ref)
            dest.mkdirs()
            for(i in 0 until ((len+BLOCK-1)/BLOCK).toInt()){
                val buf=Keys.crypt(s.str("raw").un64(),"file:$file:$i",media.parts(file).resolve("$i").readBytes(),false)
                File(dest,"$i").writeBytes(Keys.crypt(key,"saved:$ref:$i",buf,true))
            }
            copy.put("size",len)
        }
        db.put("kept",ref,obj("ref" to ref,"box" to Keys.seal(key,"saved:$ref",copy)))
        db.remove("stars",ref)
    }
    @Synchronized fun migrate(){
        for(m in db.list("stars",Int.MAX_VALUE)){
            val s=db.get("rooms",m.str("rid"))?:J()
            save(s,m,true)
        }
    }
    fun entries():List<J>{
        migrate()
        val key=key()
        return db.list("kept",Int.MAX_VALUE).map{Keys.open(key,"saved:"+it.str("ref"),it.str("box")) as J}
    }
    fun remove(ref:String){
        check(!locked())
        require(ref.matches(Regex("[0-9a-f-]{36}/[0-9]+")))
        db.remove("kept",ref);db.remove("stars",ref);File(base,ref).deleteRecursively()
        val (rid,seq)=ref.split("/")
        db.get(rid,seq)?.let{it.remove("star");db.message(rid,it)}
    }
    fun export(out:OutputStream,only:String?=null){
        val key=key()
        val list=entries().filter{only==null||it.str("ref")==only}
        require(list.isNotEmpty())
        ZipOutputStream(BufferedOutputStream(out)).use{zip->
            val index=A()
            for((n,m) in list.withIndex()){
                val ref=m.str("ref")
                m.remove("ref")
                if(m.has("size")){
                    val name="files/"+(n+1)+"-"+fileName(m.str("name"))
                    m.put("path",name)
                    zip.putNextEntry(ZipEntry(name))
                    val count=((m.getLong("size")+BLOCK-1)/BLOCK).toInt()
                    for(i in 0 until count)zip.write(Keys.crypt(key,"saved:$ref:$i",File(base,"$ref/$i").readBytes(),false))
                    zip.closeEntry()
                }
                index.put(m)
            }
            zip.putNextEntry(ZipEntry("Saved messages.json"));zip.write(index.toString(2).bytes());zip.closeEntry()
        }
    }
}

fun validSaved(value:String)=value.matches(Regex("[0-9]{4,128}"))||value.length in 8..128
fun MainActivity.withSaved(done:()->Unit){
    val box=engine.saved
    if(!box.locked()){done();return}
    if(box.bio()!=null&&android.os.Build.VERSION.SDK_INT>=28){
        options("Unlock Saved",listOf("Use biometrics" to {savedBiometric(false,done)},"Use PIN or password" to {passwordPrompt(done)}))
    }else passwordPrompt(done)
}
fun MainActivity.passwordPrompt(done:()->Unit){
    val box=engine.saved
    if(box.paused()){toast("Too many tries. Wait 30 seconds.");return}
    val input=secretField("Saved PIN or password")
    if(box.db.get("local","saved-key")?.optBoolean("pin")==true)input.inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
    val page=screen
    KoxForm(this).setTitle("Unlock Saved").setView(input).setPositiveButton("Unlock"){_,_->
        val value=input.text.toString()
        engine.read({runCatching{box.unlock(value)}.isSuccess}){ok->
            if(!engine.visible||locked||screen!=page)box.lock() else if(ok)done() else toast(if(box.paused())"Wait 30 seconds before trying again" else "Incorrect PIN or password")
        }
    }.show().protectDialog()
}
fun MainActivity.secretField(t:String)=field(t,"",128).apply{
    inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
}
fun MainActivity.savedPassword(){
    val a=secretField("4 or more digits")
    val b=secretField("Repeat PIN")
    val body=col().apply{
        fun mode(password:Boolean){
            for(field in listOf(a,b)){
                field.setText("")
                field.inputType=if(password)InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                   else InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            }
            a.hint=if(password)"8 or more characters" else "4 or more digits"
            b.hint=if(password)"Repeat password" else "Repeat PIN"
        }
        mode(false)
        addView(toggle("Use a password instead",false){mode(it)});gap()
        addView(a);gap();addView(b)
        hint(this,"Choose at least 4 digits or an 8-character password. Longer is safer. Changing this lock turns off biometric unlock. There is no online recovery.")
    }
    KoxForm(this).setTitle("Saved lock").setView(body).setPositiveButton("Save"){_,_->
        val text=a.text.toString()
        if(!validSaved(text)||text!=b.text.toString())toast("Enter matching PINs or passwords")
        else engine.read({engine.saved.migrate();engine.saved.password(text)}){
            if(screen=="Saved")home("Saved")
        }
    }.show().protectDialog()
}
fun MainActivity.savedExport(ref:String?=null){
    confirm("Export to ZIP?","The ZIP contains readable messages and saved files. Anyone with the ZIP can open it. Choose a private folder.","Choose folder"){
        exportRef=ref
        auth=true
        runCatching{startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/zip")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"KOX-Saved.zip"),74)}
            .onFailure{auth=false;toast("Enable the Files app to export")}
    }
}
fun MainActivity.savedControls(){
    val store=engine.saved
    if(store.locked())return savedGate()
    val actions=row().pad(15,4)
    actions.addView(button("Export ZIP",true){savedExport()}.apply{
        setCompoundDrawables(symbol("Download",18,android.graphics.Color.WHITE),null,null,null);compoundDrawablePadding=dp(7)
    }.flex())
    actions.addView(Space(this),dp(8),1)
    actions.addView(button(if(store.protected())"Change lock" else "Set PIN"){savedPassword()}.flex())
    if(store.protected())actions.addView(action("Lock","Lock Saved"){store.lock();home("Saved")})
    root.addView(actions)
    if(store.protected()&&android.os.Build.VERSION.SDK_INT>=28){
        root.addView(col().pad(15,2).apply{
            addView(button(if(store.bio()==null)"Enable biometrics" else "Remove biometrics"){savedBiometric(true){home("Saved")}}.apply{
                setCompoundDrawables(symbol("Fingerprint",22,highlight),null,null,null)
            },MATCH,WRAP)
        })
    }
    root.addView(label("Only on this device  ·  Kept when chats are deleted",13,false,sub).pad(20,8))
}
fun MainActivity.savedItem(box:LinearLayout,m:J){
    val ref=m.str("ref")
    val text=safe(m.str("text").ifBlank{m.str("name")})
    val title=safe(m.str("title"))
    val file=m.str("name").isNotBlank()
    val card=panel(box)
    card.addView(row().pad(9,2).apply{
        addView(artIcon(if(file)"FileText" else "Bookmark",22,highlight))
        addView(label(title,14,true,highlight).pad(9,3).apply{maxLines=1}.flex())
        addView(action("Ellipsis","Saved message options"){
            val choices=mutableListOf<Pair<String,()->Unit>>()
            choices.add("Copy" to {copy(text)})
            choices.add("Export ZIP" to {savedExport(ref)})
            db.get("rooms",ref.substringBefore('/'))?.let{s->choices.add("Open chat" to {jump=ref.substringAfter('/').toLong();room(s)})}
            choices.add("Remove from Saved" to {confirm("Remove from Saved?","Your chat will be unchanged.","Remove"){engine.read({engine.saved.remove(ref)}){refreshList()}}})
            options("Saved message",choices)
        })
    })
    card.addView(label(text,16).pad(12,4).apply{setTextIsSelectable(true)})
    for(i in 0 until m.arr("poll").length())card.addView(label("• "+m.arr("poll").optString(i),14).pad(12,2))
    if(file)hint(card,if(m.has("size"))"File included in ZIP" else "File was unavailable when saved")
    card.addView(label(m.str("from")+"  ·  "+m.str("sent").take(16).replace("T"," "),12,false,sub).pad(12,9))
    box.gap()
}
