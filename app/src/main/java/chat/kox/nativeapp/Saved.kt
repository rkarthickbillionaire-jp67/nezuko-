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
    @Volatile private var results:List<J>?=null
    fun lock(){secret=null;results=null}
    // Only a public key is needed to add an item while locked. Each new sealed
    // item carries an ephemeral public key, never the collection secret.
    private fun provision(cfg:J,k:ByteArray):J{
        if(!cfg.has("deposit")){
            val pair=Keys.identity()
            cfg.put("deposit",pair.str("pub")).put("reader",Keys.seal(k,"saved reader v2",pair.str("priv")))
        }
        return cfg
    }
    private fun upgrade(){
        val cfg=db.get("local","saved-key")?:return
        if(!cfg.has("deposit"))db.put("local","saved-key",provision(cfg,key()))
    }
    fun requiresUnlock()=db.get("local","saved-key")?.let{
        it.has("salt")&&(it.optBoolean("verifySave")||!it.has("deposit"))
    }?:false
    @Synchronized fun requireForSave(value:Boolean){
        check(!locked()&&protected())
        val cfg=db.get("local","saved-key")!!
        db.put("local","saved-key",cfg.put("verifySave",value))
    }
    @Synchronized fun removeLock(){
        check(protected()&&!locked())
        val cfg=db.get("local","saved-key")!!
        for(field in listOf("pin","salt","wrapped","iterations","bio","verifySave"))cfg.remove(field)
        db.put("local","saved-key",cfg.put("raw",key().b64()))
        db.remove("local","saved-attempts")
        removeBioKey();lock()
    }
    private fun itemKey(row:J,master:ByteArray):ByteArray{
        if(!row.has("ephemeral"))return master
        val cfg=db.get("local","saved-key")!!
        val priv=Keys.open(master,"saved reader v2",cfg.getString("reader")) as String
        return Keys.pair(obj("rid" to "saved-v2/"+row.str("ref"),"priv" to priv),row.getString("ephemeral"))
    }
    fun fileKey(ref:String):ByteArray{
        require(ref.matches(Regex("[0-9a-f-]{36}/[0-9]+")))
        val record=db.get("kept",ref)?:error("No saved copy")
        return itemKey(record,key()).clone()
    }
    fun part(ref:String,i:Int,k:ByteArray):ByteArray{
        require(ref.matches(Regex("[0-9a-f-]{36}/[0-9]+"))&&i>=0)
        return Keys.crypt(k,"saved:$ref:$i",File(base,"$ref/$i").readBytes(),false)
    }
    fun writeFile(m:J,out:OutputStream){
        val ref=m.getString("ref")
        val k=fileKey(ref)
        val size=m.getLong("size")
        require(size in 1..MAX_FILE)
        try{
            for(i in 0 until ((size+BLOCK-1)/BLOCK).toInt()){
                val bytes=part(ref,i,k)
                require(bytes.size.toLong()==minOf(BLOCK.toLong(),size-i.toLong()*BLOCK))
                out.write(bytes)
            }
        }finally{k.fill(0)}
    }
    fun preview(m:J):ByteArray{
        require(previewable(m))
        return ByteArrayOutputStream().apply{writeFile(m,this)}.toByteArray()
    }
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
        secret=c.doFinal(cfg.str("wrapped").un64()).also{check(it.size==32)};upgrade()
        db.remove("local","saved-attempts")
    }
    fun paused()=(db.get("local","saved-attempts")?.optLong("until")?:0L)>now()
    @Synchronized fun unlock(password:String){
        val c=db.get("local","saved-key")?:error("Not protected")
        check(!paused())
        val salt=c.getString("salt")
        val pass=pinDigest(password,salt,c.optInt("iterations",210000))
        try{
            secret=(Keys.open(pass,"saved master",c.getString("wrapped")) as String).un64();upgrade()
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
            val master=key()
            val cfg=provision(db.get("local","saved-key")!!,master)
            cfg.remove("raw");cfg.remove("bio")
            cfg.put("salt",salt).put("iterations",600000).put("pin",password.all{it in '0'..'9'})
                .put("wrapped",Keys.seal(pass,"saved master",master.b64()))
            db.put("local","saved-key",cfg)
            db.remove("local","saved-attempts");removeBioKey();lock()
        }finally{pass.fill(0)}
    }
    fun clear(){lock();removeBioKey();base.deleteRecursively()}
    fun ref(m:J)=id(m.getString("rid"))+"/"+m.getLong("seq")
    fun contains(m:J)=db.get("kept",ref(m))!=null||db.get("stars",ref(m))!=null
    @Synchronized fun save(s:J,m:J,legacy:Boolean=false){
        val ref=ref(m)
        if(db.get("kept",ref)!=null){db.remove("stars",ref);return}
        val record=obj("ref" to ref)
        val key=if(locked()){
            val cfg=db.get("local","saved-key")!!
            check(!cfg.optBoolean("verifySave")&&cfg.has("deposit"))
            val pair=Keys.identity().put("rid","saved-v2/"+ref)
            record.put("ephemeral",pair.str("pub"))
            Keys.pair(pair,cfg.getString("deposit"))
        }else key()
        val copy=obj("ref" to ref,"title" to s.title(),"sent" to m.str("sent"),"text" to m.str("text"),
            "from" to s.nameOf(m.str("sender")),"poll" to m.arr("poll"),"name" to m.str("name"),"saved" to now())
        if(m.has("file")&&(!legacy||media.full(m))&&s.has("raw")){
            fileName(m.str("name"))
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
        db.put("kept",ref,record.put("box",Keys.seal(key,"saved:$ref",copy)))
        results=null
        db.remove("stars",ref)
    }
    @Synchronized fun restore(m:J,read:(Int)->ByteArray){
        val ref=m.getString("ref")
        id(ref.substringBefore('/'));require(ref.matches(Regex("[0-9a-f-]{36}/[0-9]+")))
        check(!locked()&&db.get("kept",ref)==null)
        val master=key()
        if(m.has("size")){
            fileName(m.getString("name"))
            val size=m.getLong("size")
            require(size in 1..MAX_FILE)
            val dir=File(base,ref);dir.mkdirs()
            for(i in 0 until ((size+BLOCK-1)/BLOCK).toInt()){
                val b=read(i)
                check(b.size.toLong()==minOf(BLOCK.toLong(),size-i.toLong()*BLOCK))
                if(i==0)check(!(b.size>1&&b[0]==77.toByte()&&b[1]==90.toByte()))
                File(dir,"$i").writeBytes(Keys.crypt(master,"saved:$ref:$i",b,true))
                check(part(ref,i,master).contentEquals(b))
            }
        }
        db.put("kept",ref,obj("ref" to ref,"box" to Keys.seal(master,"saved:$ref",m)))
        results=null
        check(db.get("kept",ref)!=null)
    }
    @Synchronized fun migrate(){
        for(m in db.list("stars",Int.MAX_VALUE)){
            val s=db.get("rooms",m.str("rid"))?:J()
            save(s,m,true)
        }
    }
    @Synchronized fun entries():List<J>{
        val master=key()
        val existing=results
        if(existing!=null)return existing
        migrate()
        val list=db.list("kept",Int.MAX_VALUE).map{Keys.open(itemKey(it,master),"saved:"+it.str("ref"),it.str("box")) as J}
        if(secret===master)results=list
        return list
    }
    @Synchronized fun remove(ref:String){
        check(!locked())
        require(ref.matches(Regex("[0-9a-f-]{36}/[0-9]+")))
        results=null;AttachmentProvider.revoke(ref)
        db.remove("kept",ref);db.remove("stars",ref);File(base,ref).deleteRecursively()
        val (rid,seq)=ref.split("/")
        db.get(rid,seq)?.let{it.remove("star");db.message(rid,it)}
    }
    fun export(out:OutputStream,only:String?=null){
        val list=entries().filter{only==null||it.str("ref")==only}.map{it.copyJson()}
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
                    writeFile(m.copyJson().put("ref",ref),zip)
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
    root.addView(col().pad(15,0).apply{
        entry(this,"Settings2","Saved settings",if(store.protected())if(store.requiresUnlock())"Unlock to save and view" else "One-tap saving · Unlock to view" else "One-tap saving · No lock"){savedOptions()}
    })
    root.addView(label("Private copies  ·  Kept when chats are deleted",13,false,sub).pad(20,8))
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
    if(file&&m.has("size")){
        hint(card,android.text.format.Formatter.formatShortFileSize(this,m.getLong("size"))+"  ·  In KOX only")
        savedFileActions(card,m,true)
    }else if(file)hint(card,"File was unavailable when saved")
    card.addView(label(m.str("from")+"  ·  "+m.str("sent").take(16).replace("T"," "),12,false,sub).pad(12,9))
    box.gap()
}

fun MainActivity.savedOptions(){
    val store=engine.saved
    if(store.locked())return home("Saved")
    val fromSaved=screen=="Saved"
    // Keep Saved as the security boundary while switching to the controls.
    clear("Saved");head("Saved settings")
    backAction={if(fromSaved)home("Saved") else settingsPage()}
    val box=content()
    val first=panel(box)
    entry(first,"KeyRound",if(store.protected())"Change PIN or password" else "Set a lock","4+ digits or an 8-character password"){savedPassword()}
    if(store.protected()){
        if(android.os.Build.VERSION.SDK_INT>=28)entry(first,"Fingerprint",if(store.bio()==null)"Enable biometrics" else "Disable biometrics","Use the Android verification prompt"){savedBiometric(true){home("Saved")}}
        entry(first,"Trash2","Remove lock","Keep all saved copies",rose){
            confirm("Remove Saved lock?","Anyone with access to KOX on this device can open Saved. All items stay in the app.","Remove lock"){
                if(!store.locked()){store.removeLock();home("Saved")}
            }
        }
        section(box,"When saving")
        box.addView(toggle("Require unlock to save",store.requiresUnlock()){if(!store.locked())store.requireForSave(it)})
        hint(box,"Turn off to bookmark messages and files without opening your collection. Viewing and removing still require verification.")
    }else hint(box,"Set a separate lock to protect Saved. You can still add messages with a single tap.")
    section(box,"Private storage")
    hint(box,"Saved files remain in KOX until you choose Download. Opening or sharing sends a read-only copy to the app you choose. That app can keep a copy.")
}
fun MainActivity.downloadSaved(m:J){
    if(engine.saved.locked()||locked)return
    val name=fileName(m.str("name"))
    savedDownload=m;auth=true
    runCatching{startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        .setType(attachmentMime(name)).putExtra(Intent.EXTRA_TITLE,name),75)}
        .onFailure{savedDownload=null;auth=false;toast("No file picker available")}
}
fun MainActivity.savedFileActions(box:LinearLayout,m:J,preview:Boolean){
    fun send(share:Boolean){
        if(locked||engine.saved.locked())return
        val source=screen
        engine.read({AttachmentProvider.savedIntent(engine.saved,m,share)}){i->
            if(engine.visible&&screen==source&&!locked&&!engine.saved.locked())
                launch(Intent.createChooser(i,if(share)"Share file" else "Open with"))
        }
    }
    val strip=row().pad(2,5)
    fun item(icon:String,name:String,fn:()->Unit){
        strip.addView(label(name,12,true,highlight).apply{
            gravity=Gravity.CENTER;minHeight=dp(58);pad(1,6)
            setCompoundDrawables(null,symbol(icon,20,highlight),null,null);compoundDrawablePadding=dp(4)
            background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x30aaaaff),shape(blend(surface,accent,.12f),14),null)
            isFocusable=true;filterTouchesWhenObscured=true;setOnClickListener{fn()}
        },LinearLayout.LayoutParams(0,WRAP,1f).apply{setMargins(dp(2),0,dp(2),0)})
    }
    if(preview&&previewable(m))item("Eye","Preview"){openPreview(J(),m,true)}
    item("Share2","Share"){send(true)}
    item("FolderOpen","Open with"){send(false)}
    item("Download","Download"){downloadSaved(m)}
    box.addView(strip,MATCH,WRAP)
}
