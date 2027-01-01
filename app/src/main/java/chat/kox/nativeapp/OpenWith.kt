package chat.kox.nativeapp

import android.content.*
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.*
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import android.webkit.MimeTypeMap
import java.io.FileNotFoundException

fun attachmentMime(name:String):String{
    val ext=name.substringAfterLast('.').lowercase()
    return when(ext){
        "pdf"->"application/pdf"
        "jpg","jpeg"->"image/jpeg"
        "png","webp","gif","bmp"->"image/$ext"
        "txt","log"->"text/plain"
        else->MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?:"application/octet-stream"
    }
}

// A chooser receives a temporary read grant for one file. No plaintext temp file,
// directory, decryption key or room identifier is shared with the viewer.
class AttachmentProvider:ContentProvider(){
    private data class Grant(val room:String,val seq:Long,val file:String,val name:String,val size:Long,val expires:Long,val savedKey:ByteArray?=null){
        val type get()=attachmentMime(name)
    }
    companion object{
        private val grants=java.util.concurrent.ConcurrentHashMap<String,Grant>()
        private val worker by lazy{Handler(HandlerThread("Attachment viewer").apply{start()}.looper)}
        fun clear(room:String?=null){
            for((key,g) in grants)if(room==null||room==g.room)if(grants.remove(key,g))g.savedKey?.fill(0)
        }
        fun revoke(ref:String){
            for((token,g) in grants)if(g.savedKey!=null&&g.file==ref&&grants.remove(token,g))g.savedKey.fill(0)
        }
        fun savedIntent(box:SavedBox,m:J,send:Boolean):Intent{
            val ref=m.getString("ref")
            val g=Grant("",0,ref,fileName(m.getString("name")),m.getLong("size"),SystemClock.elapsedRealtime()+600000,box.fileKey(ref))
            val i=issue(uuid(),g)
            if(send){
                val uri=i.data!!
                i.action=Intent.ACTION_SEND;i.type=g.type;i.putExtra(Intent.EXTRA_STREAM,uri)
            }
            return i
        }
        fun grant(s:J,m:J):Intent{
            val token=uuid()
            val g=Grant(id(s.str("rid")),m.getLong("seq"),id(m.str("file")),fileName(m.str("name")),m.getLong("size"),SystemClock.elapsedRealtime()+600000)
            return issue(token,g)
        }
        private fun issue(token:String,g:Grant):Intent{
            grants[token]=g
            worker.postDelayed({grants.remove(token)?.savedKey?.fill(0)},600000)
            val uri=Uri.Builder().scheme("content").authority("chat.kox.mobile.attachments").appendPath(token).appendPath(g.name).build()
            return Intent(Intent.ACTION_VIEW).setDataAndType(uri,g.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply{clipData=ClipData.newRawUri("KOX attachment",uri)}
        }
    }
    private fun lookup(uri:Uri):Grant{
        val paths=uri.pathSegments
        val g=if(paths.size==2)grants[paths.first()] else null
        if(g==null||paths.last()!=g.name||SystemClock.elapsedRealtime()>=g.expires)throw FileNotFoundException()
        return g
    }
    override fun onCreate()=true
    override fun getType(uri:Uri)=runCatching{lookup(uri).type}.getOrNull()
    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,args:Array<out String>?,sort:String?):Cursor{
        val g=lookup(uri)
        val cols=projection?.toList()?:listOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        return MatrixCursor(cols.toTypedArray()).apply{
            addRow(cols.map{when(it){OpenableColumns.DISPLAY_NAME->g.name;OpenableColumns.SIZE->g.size;else->null}})
        }
    }
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor{
        if(mode!="r")throw FileNotFoundException()
        val g=lookup(uri)
        val ctx=context!!
        val db=ctx.shared.db
        val key=if(g.savedKey!=null){
            if(db.get("kept",g.file)==null)throw FileNotFoundException()
            g.savedKey.clone()
        }else{
            val room=db.get("rooms",g.room)?:throw FileNotFoundException()
            val m=db.get(g.room,g.seq.toString())?:throw FileNotFoundException()
            if(m.str("file")!=g.file||!ctx.shared.media.full(m))throw FileNotFoundException()
            room.str("raw").un64()
        }
        return ctx.getSystemService(StorageManager::class.java).openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,object:ProxyFileDescriptorCallback(){
                private var index=-1
                private var block=ByteArray(0)
                override fun onGetSize()=g.size
                override fun onRead(offset:Long,size:Int,data:ByteArray):Int{
                    if(offset>=g.size)return 0
                    try{
                        check(lookup(uri)==g)
                        val part=(offset/BLOCK).toInt()
                        if(index!=part){
                            val bytes=if(g.savedKey!=null)ctx.shared.saved.part(g.file,part,key)
                            else Keys.crypt(key,"file:${g.file}:$part",ctx.shared.media.parts(g.file).resolve(part.toString()).readBytes(),false)
                            require(bytes.size.toLong()==minOf(BLOCK.toLong(),g.size-part.toLong()*BLOCK))
                            block.fill(0);block=bytes;index=part
                        }
                        val start=(offset%BLOCK).toInt()
                        val count=minOf(size,block.size-start)
                        block.copyInto(data,0,start,start+count)
                        return count
                    }catch(_:Exception){throw ErrnoException("read",OsConstants.EIO)}
                }
                override fun onRelease(){block.fill(0);key.fill(0)}
            },worker)
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun delete(uri:Uri,selection:String?,args:Array<out String>?)=0
    override fun update(uri:Uri,values:ContentValues?,selection:String?,args:Array<out String>?)=0
}

fun MainActivity.openWith(s:J,m:J){
    if(!media.full(m)){engine.download(s,m,external=true);return}
    val roomId=s.str("rid")
    engine.read({runCatching{media.checkLocal(s,m)}.isSuccess}){ok->
        if(screen!="Chat"||rid!=roomId||locked||!engine.visible)return@read
        if(!ok)toast("Could not verify this file")
        else launch(Intent.createChooser(AttachmentProvider.grant(s,m),"Open with"))
    }
}
