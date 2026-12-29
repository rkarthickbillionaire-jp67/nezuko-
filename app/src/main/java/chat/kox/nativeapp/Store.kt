package chat.kox.nativeapp

import android.content.*
import android.database.sqlite.*
import android.security.keystore.*
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

/** The OS keeps the master key. No user data or bearer tokens in plaintext preferences. */
class Store(context:Context, private val testKey:SecretKey?=null):SQLiteOpenHelper(context,"kox.db",null,1){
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
        val payload=c.iv+c.doFinal(v.toString().bytes())
        writableDatabase.execSQL("INSERT OR REPLACE INTO records VALUES (?,?,?,?)",arrayOf(bucket,k,stamp,payload))
    }
    private fun read(bucket:String,k:String,b:ByteArray):J{
        val c=cipher()
        c.init(Cipher.DECRYPT_MODE,master,GCMParameterSpec(128,b.copyOfRange(0,12)))
        c.updateAAD("$bucket/$k".bytes())
        return J(String(c.doFinal(b,12,b.size-12),Charsets.UTF_8))
    }
    fun get(bucket:String,k:String):J?=readableDatabase.rawQuery("SELECT body FROM records WHERE bucket=? AND k=?",arrayOf(bucket,k)).use{
        if(it.moveToFirst())read(bucket,k,it.getBlob(0)) else null
    }
    fun list(bucket:String,n:Int=2000):List<J> = readableDatabase.rawQuery("SELECT k,body FROM records WHERE bucket=? ORDER BY stamp DESC LIMIT ?",arrayOf(bucket,n.toString())).use{
        val out=mutableListOf<J>()
        while(it.moveToNext())out.add(read(bucket,it.getString(0),it.getBlob(1)))
        out
    }
    fun remove(bucket:String,k:String){writableDatabase.delete("records","bucket=? AND k=?",arrayOf(bucket,k))}
    fun clear(bucket:String){writableDatabase.delete("records","bucket=?",arrayOf(bucket))}
    fun reset(){writableDatabase.delete("records",null,null)}
    fun device()=get("local","device")?:obj("token" to Keys.bytes(32).hex(),"key" to Keys.bytes(32).b64()).also{put("local","device",it)}
    fun sessions()=A(list("rooms").map{it.str("token")})
    fun save(s:J){put("rooms",s.getString("rid"),s,s.optLong("updated"))}
    fun message(rid:String,m:J){
        val seq=m.getLong("seq")
        put(rid,seq.toString(),m,seq)
        if(m.optBoolean("star"))put("stars","$rid/$seq",m)
        else remove("stars","$rid/$seq")
    }
}
