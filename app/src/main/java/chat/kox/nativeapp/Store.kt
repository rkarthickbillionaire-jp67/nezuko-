package chat.kox.nativeapp

import android.content.*
import android.database.sqlite.*
import android.security.keystore.*
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

/** The OS keeps the master key. No user data or bearer tokens in plaintext preferences. */
class Store(context:Context, private val testKey:SecretKey?=null):SQLiteOpenHelper(context,"kox.db",null,1){
    init { setWriteAheadLoggingEnabled(true) }
    private val recent=object:android.util.LruCache<String,Pair<ByteArray,String>>(2048*1024){
        override fun sizeOf(key:String,value:Pair<ByteArray,String>)=value.first.size+value.second.length*2
    }
    private val changes=java.util.concurrent.atomic.AtomicLong()
    @Volatile private var roomSnapshot:Pair<Long,List<J>>?=null
    private fun modified(bucket:String){
        if(bucket=="rooms"){changes.incrementAndGet();roomSnapshot=null}
    }
    fun roomsForPolling():List<J>{
        val rev=changes.get()
        roomSnapshot?.takeIf{it.first==rev}?.let{return it.second}
        val rooms=list("rooms",Int.MAX_VALUE).filter{it.ready()||it.str("state")=="pending"}
        if(changes.get()==rev)roomSnapshot=rev to rooms
        return rooms
    }
    fun dropCache(){roomSnapshot=null;recent.evictAll()}
    fun commitSent(rid:String,mid:String,d:J){
        val sql=writableDatabase
        sql.beginTransactionNonExclusive()
        try{
            if(get("out",mid)?.str("rid")==rid){
                if(get(rid,d.getLong("seq").toString())==null)message(rid,d)
                remove("out",mid)
            }
            sql.setTransactionSuccessful()
        }finally{sql.endTransaction()}
    }
    private val master by lazy {
        testKey ?: run {
            val alias="kox.device.v1"
            val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
            (ks.getKey(alias,null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply{
                init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            }.generateKey()
        }
    }
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE records (bucket TEXT, k TEXT, stamp INTEGER, body BLOB NOT NULL, PRIMARY KEY(bucket,k))")
        db.execSQL("CREATE INDEX recent ON records(bucket,stamp)")
    }
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int){}
    private fun cipher()=Cipher.getInstance("AES/GCM/NoPadding")
    fun put(bucket:String,k:String,v:J,stamp:Long=now()){
        val c=cipher()
        c.init(Cipher.ENCRYPT_MODE,master);c.updateAAD("$bucket/$k".bytes())
        val plain=v.toString()
        val payload=c.iv+c.doFinal(plain.bytes())
        writableDatabase.execSQL("INSERT OR REPLACE INTO records VALUES (?,?,?,?)",arrayOf(bucket,k,stamp,payload))
        modified(bucket)
        if(bucket!="local"&&payload.size<260000)recent.put("$bucket/$k",payload to plain)
    }
    private fun read(bucket:String,k:String,b:ByteArray):J{
        val key="$bucket/$k"
        recent.get(key)?.let{if(it.first.contentEquals(b))return J(it.second)}
        val c=cipher()
        c.init(Cipher.DECRYPT_MODE,master,GCMParameterSpec(128,b.copyOfRange(0,12)))
        c.updateAAD("$bucket/$k".bytes())
        val plain=String(c.doFinal(b,12,b.size-12),Charsets.UTF_8)
        if(bucket!="local"&&b.size<260000)recent.put(key,b to plain)
        return J(plain)
    }
    fun get(bucket:String,k:String):J?=readableDatabase.rawQuery("SELECT body FROM records WHERE bucket=? AND k=?",arrayOf(bucket,k)).use{
        if(it.moveToFirst())read(bucket,k,it.getBlob(0)) else null
    }
    fun list(bucket:String,n:Int=2000):List<J> = readableDatabase.rawQuery("SELECT k,body FROM records WHERE bucket=? ORDER BY stamp DESC,rowid DESC LIMIT ?",arrayOf(bucket,n.toString())).use{
        val out=mutableListOf<J>()
        while(it.moveToNext())out.add(read(bucket,it.getString(0),it.getBlob(1)))
        out
    }
    fun remove(bucket:String,k:String){recent.remove("$bucket/$k");writableDatabase.delete("records","bucket=? AND k=?",arrayOf(bucket,k));modified(bucket)}
    fun clear(bucket:String){modified(bucket);dropCache();writableDatabase.delete("records","bucket=?",arrayOf(bucket))}
    fun reset(){modified("rooms");dropCache();writableDatabase.delete("records",null,null)}
    fun device()=get("local","device")?:obj("token" to Keys.bytes(32).hex(),"key" to Keys.bytes(32).b64()).also{put("local","device",it)}
    fun sessions()=A(list("rooms").map{it.str("token")})
    fun save(s:J){put("rooms",s.getString("rid"),s,s.optLong("updated"))}
    fun message(rid:String,m:J){
        val seq=m.getLong("seq")
        put(rid,seq.toString(),m,seq)

    }
}
