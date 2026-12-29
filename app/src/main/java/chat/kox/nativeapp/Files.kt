package chat.kox.nativeapp

import android.content.*
import android.net.Uri
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.provider.OpenableColumns
import java.io.*
import java.util.concurrent.*
import java.util.zip.ZipInputStream

const val BLOCK=2097152
const val MAX_FILE=1073741824L
fun category(name:String)=when(name.substringAfterLast('.').lowercase()){
    "gif"->128
    "jpg","jpeg","png","webp","bmp","heic","avif","svg","heif","tiff"->16
    "mp4","mov","mkv","webm","m4v","avi","3gp"->32
    "mp3","oga","ogg","flac","m4a","wav","aac","opus","amr"->64
    else->2
}
fun fileName(raw:String):String{
    val n=raw.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[\\p{Cc}\\p{Cf}]"),"").trim().trimEnd(' ','.')
    require(n.length in 1..220&&!Regex("""(?i)\.(apk|exe)(?:$|:)""").containsMatchIn(n)){"Unsupported file. APK and EXE files are blocked."}
    return n
}
class Media(val ctx:Context,val api:Api){
    private val cr=ctx.contentResolver
    private val workers=Executors.newFixedThreadPool(3)
    fun close(){workers.shutdownNow()}
    fun parts(file:String)=File(ctx.filesDir,"parts/"+id(file))
    fun full(d:J)=parts(d.str("file")).resolve("done").isFile
    private fun sealPart(s:J,file:String,i:Int,b:ByteArray,encrypt:Boolean)=Keys.crypt(s.str("raw").un64(),"file:$file:$i",b,encrypt)
    private fun validate(input:InputStream){
        val stream=BufferedInputStream(input)
        stream.mark(8)
        val a=stream.read();val b=stream.read();stream.reset()
        require(!(a==77&&b==90)){"Executable files are blocked"}
        if(a==80&&b==75){
            val zip=ZipInputStream(stream)
            var expanded=0L;var count=0
            val bytes=ByteArray(65536)
            while(true){
                val e=zip.nextEntry?:break
                require(e.name!="AndroidManifest.xml"){"Android packages are blocked"}
                require(++count<=20000){"This archive cannot be checked"}
                while(true){
                    val n=zip.read(bytes);if(n<0)break
                    expanded+=n;require(expanded<=MAX_FILE*2){"This archive cannot be checked"}
                }
            }
        }
    }
    fun prepare(s:J,uri:Uri,progress:(String)->Unit):J{
        val name=cr.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{
            if(it.moveToFirst())it.getString(0) else null
        } ?: "document.bin"
        val safe=fileName(name)
        require(cr.getType(uri) !in listOf("application/vnd.android.package-archive","application/x-msdownload","application/x-dosexec")){"Unsupported file"}
        val file=uuid();val dir=parts(file)
        progress("Checking $safe")
        val size=cr.openAssetFileDescriptor(uri,"r")?.use{it.length}?:-1
        require(size<=MAX_FILE){"Maximum file size is 1 GB"}
        cr.openInputStream(uri)!!.use(::validate)
        dir.mkdirs()
        try{
            var total=0L
            cr.openInputStream(uri)!!.use{input->
                val buf=ByteArray(BLOCK)
                var i=0
                while(true){
                    if(api.paused)throw IOException("Power mode paused this transfer")
                    var at=0
                    while(at<BLOCK){
                        val n=input.read(buf,at,BLOCK-at)
                        if(n<=0)break
                        at+=n
                    }
                    if(at==0)break
                    total+=at;require(total<=MAX_FILE){"Maximum file size is 1 GB"}
                    dir.resolve(i.toString()).writeBytes(sealPart(s,file,i,buf.copyOf(at),true))
                    i++;progress("Encrypting $safe · "+(total/1024)+" KB")
                }
            }
            require(total>0){"Empty file"}
            dir.resolve("done").createNewFile()
            val result=obj("file" to file,"mid" to file,"name" to safe,"size" to total,"category" to category(safe))
            if(category(safe) in listOf(16,128))runCatching{
                val o=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                cr.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,o)}
                if(o.outWidth>0&&o.outHeight>0){
                    o.inJustDecodeBounds=false;o.inSampleSize=1
                    while(maxOf(o.outWidth,o.outHeight)/o.inSampleSize>205)o.inSampleSize*=2
                    val b=cr.openInputStream(uri)?.use{BitmapFactory.decodeStream(it,null,o)}
                    if(b!=null){
                        val stream=ByteArrayOutputStream();b.compress(Bitmap.CompressFormat.JPEG,66,stream)
                        if(stream.size()<=15500)result.put("thumb","data:image/jpeg;base64,"+stream.toByteArray().b64())
                    }
                }
            }
            return result
        }catch(t:Exception){dir.deleteRecursively();throw t}
    }
    private fun batch(n:Int,fn:(Int)->Unit){
        for(i in 0 until n step 3){
            val futures=(i until minOf(i+3,n)).map{j->workers.submit(Callable{fn(j)})}
            futures.forEach{it.get()}
        }
    }
    fun transfer(s:J,d:J,upload:Boolean,progress:(Int)->Unit) {
        val file=id(d.getString("file"));val dir=parts(file)
        val bytes=d.getLong("size");require(bytes in 1..MAX_FILE)
        val name=fileName(d.str("name"))
        val n=((bytes+BLOCK-1)/BLOCK).toInt()
        if(!upload&&full(d))return
        val received=mutableSetOf<Int>()
        if(upload){
            val up=api.call("start",obj("file" to file,"bytes" to bytes,"ext" to name.substringAfterLast('.'),"category" to d.optInt("category",2)),s)
            if(up.optBoolean("complete"))return
            val parts=up.arr("received")
            for(i in 0 until parts.length())received.add(parts.getInt(i))
        }
        dir.mkdirs()
        var done=0
        batch(n){i->
            val part=dir.resolve(i.toString())
            if(upload){
                if(i !in received)api.upload(s,file,i,part.readBytes())
            }else{
                val saved=if(part.isFile)runCatching{part.readBytes().also{sealPart(s,file,i,it,false)}}.getOrNull() else null
                val b=saved?:api.download(s,file,i)
                require(sealPart(s,file,i,b,false).size.toLong()==minOf(bytes-i.toLong()*BLOCK,BLOCK.toLong()))
                if(saved==null)part.writeBytes(b)
            }
            synchronized(dir){progress(++done*100/n)}
        }
        dir.resolve("done").createNewFile()
    }
    fun preview(s:J,d:J):ByteArray{
        val file=id(d.str("file"));val len=d.getLong("size")
        require(full(d)&&len in 1..12_582_912)
        val stream=ByteArrayOutputStream(len.toInt())
        for(i in 0 until ((len+BLOCK-1)/BLOCK).toInt()){
            val bytes=sealPart(s,file,i,parts(file).resolve(i.toString()).readBytes(),false)
            require(bytes.size.toLong()==minOf(BLOCK.toLong(),len-i.toLong()*BLOCK))
            stream.write(bytes)
        }
        return stream.toByteArray()
    }
    private fun plainInput(s:J,d:J):InputStream{
        fileName(d.getString("name"))
        val file=id(d.getString("file"));require(full(d))
        val dir=parts(file)
        val len=d.getLong("size");require(len in 1..MAX_FILE)
        val n=((len+BLOCK-1)/BLOCK).toInt()
        fun input()=object:InputStream(){
            var i=0
            var current:ByteArrayInputStream?=null
            private fun part():ByteArrayInputStream?{
                if(current?.available()==0)current=null
                if(current==null&&i<n){
                    val index=i++
                    val b=sealPart(s,file,index,dir.resolve(index.toString()).readBytes(),false)
                    require(b.size.toLong()==minOf(len-index.toLong()*BLOCK,BLOCK.toLong()))
                    current=b.inputStream()
                }
                return current
            }
            override fun read():Int=part()?.read()?:-1
            override fun read(b:ByteArray,off:Int,size:Int):Int=if(size==0)0 else part()?.read(b,off,size)?:-1
        }
        return input()
    }
    fun checkLocal(s:J,d:J){plainInput(s,d).use(::validate)}
    fun export(s:J,d:J,to:Uri){
        val len=d.getLong("size")
        checkLocal(s,d)
        val stream=cr.openOutputStream(to,"w")?:error("Storage provider unavailable")
        stream.use{out->plainInput(s,d).use{require(it.copyTo(out,65536)==len)};out.flush()}
    }
}
