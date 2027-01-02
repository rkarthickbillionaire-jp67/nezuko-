package chat.kox.nativeapp

import org.json.*
import java.io.*
import java.net.*
import java.security.*
import java.security.interfaces.ECPublicKey
import java.security.spec.*
import java.math.BigInteger
import java.util.*
import javax.crypto.*
import javax.crypto.spec.*

typealias J = JSONObject
typealias A = JSONArray
fun obj(vararg fields:Pair<String,Any?>)=J().apply{fields.forEach{put(it.first,it.second?:J.NULL)}}
fun J.str(k:String, fallback:String="")=if(isNull(k))fallback else optString(k,fallback)
fun J.arr(k:String)=optJSONArray(k)?:A()
fun J.sub(k:String)=optJSONObject(k)?:J()
fun J.copyJson()=J(toString())
fun A.rows()=(0 until length()).mapNotNull { optJSONObject(it) }
fun String.bytes()=toByteArray(Charsets.UTF_8)
fun ByteArray.b64()=Base64.getEncoder().encodeToString(this)
fun String.un64():ByteArray=Base64.getDecoder().decode(this)
fun ByteArray.hex()=joinToString(""){"%02x".format(it)}
fun uuid()=UUID.randomUUID().toString()
fun id(v:String)=UUID.fromString(v).toString().also{require(it==v)}
fun now()=System.currentTimeMillis()
class ApiError(val status:Int,message:String):IOException(message)

// Web Crypto interoperability. The IV precedes ciphertext and the GCM authentication tag.
object Keys {
    private val random=SecureRandom()
    fun bytes(n:Int)=ByteArray(n).also(random::nextBytes)
    fun identity():J {
        val p=KeyPairGenerator.getInstance("EC").apply{initialize(ECGenParameterSpec("secp256r1"))}.generateKeyPair()
        val point=(p.public as ECPublicKey).w
        fun fixed(n:BigInteger)=(ByteArray(32)+n.toByteArray()).takeLast(32).toByteArray()
        return obj("pub" to (byteArrayOf(4)+fixed(point.affineX)+fixed(point.affineY)).b64(),
            "priv" to p.private.encoded.b64(),"token" to bytes(32).hex())
    }
    private fun mac(key:ByteArray,msg:ByteArray)=Mac.getInstance("HmacSHA256").run{
        init(SecretKeySpec(key,"HmacSHA256"));doFinal(msg)
    }
    fun pair(s:J,pub:String):ByteArray {
        val factory=KeyFactory.getInstance("EC")
        val priv=factory.generatePrivate(PKCS8EncodedKeySpec(s.getString("priv").un64()))
        val params=AlgorithmParameters.getInstance("EC").apply{init(ECGenParameterSpec("secp256r1"))}.getParameterSpec(ECParameterSpec::class.java)
        val b=pub.un64()
        require(b.size==65&&b[0].toInt()==4)
        val pt=ECPoint(BigInteger(1,b.copyOfRange(1,33)),BigInteger(1,b.copyOfRange(33,65)))
        val pk=factory.generatePublic(ECPublicKeySpec(pt,params))
        val secret=KeyAgreement.getInstance("ECDH").run{init(priv);doPhase(pk,true);generateSecret()}
        return mac(mac(s.getString("rid").bytes(),secret),"KOX invite v1".bytes()+byteArrayOf(1))
    }
    fun dayKey(key:ByteArray,header:String)=mac(key,("KOX message key/"+header).bytes())
    fun crypt(key:ByteArray,aad:String,b:ByteArray,encrypt:Boolean):ByteArray{
        require(key.size==32)
        val iv=if(encrypt)bytes(12) else b.copyOfRange(0,12)
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(if(encrypt)Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,SecretKeySpec(key,"AES"),GCMParameterSpec(128,iv))
        c.updateAAD(aad.bytes())
        if(!encrypt)return c.doFinal(b,12,b.size-12)
        val result=ByteArray(12+c.getOutputSize(b.size))
        iv.copyInto(result)
        val size=12+c.doFinal(b,0,b.size,result,12)
        return if(size==result.size)result else result.copyOf(size)
    }
    fun seal(key:ByteArray,purpose:String,v:Any)=crypt(key,purpose,(if(v is String)J.quote(v) else v.toString()).bytes(),true).b64()
    fun open(key:ByteArray,purpose:String,v:String):Any{
        val daily=purpose.startsWith("msg:")&&v.startsWith("KOXdayV1")&&v.length>=56&&v.substring(8,16).all{it in '0'..'9'}
        val plain=if(daily)crypt(dayKey(key,v.take(16)),purpose,v.drop(16).un64(),false) else crypt(key,purpose,v.un64(),false)
        return JSONTokener(String(plain,Charsets.UTF_8)).nextValue()
    }
    fun fingerprint(s:J)=MessageDigest.getInstance("SHA-256").digest(s.getString("raw").un64()).hex().take(24).uppercase().chunked(4).joinToString(" ")
}

open class Api(private val endpoint:String="https://kox-chat.vercel.app/api/chat"){
    private val calls=java.util.concurrent.ConcurrentHashMap.newKeySet<HttpURLConnection>()
    @Volatile var paused=false
    fun pause(){
        paused=true
        val inFlight=calls.toList()
        if(inFlight.isNotEmpty())Thread{inFlight.forEach{runCatching{it.disconnect()}}}.start()
    }
    private fun post(action:String,data:J,token:String,binary:ByteArray?=null):ByteArray {
        val u=URL(endpoint)
        require(u.protocol=="https"||u.host=="127.0.0.1")
        val c=u.openConnection() as HttpURLConnection
        calls.add(c)
        var completed=false
        try{
            if(paused)throw java.io.IOException("Paused by Power mode")
            c.connectTimeout=8000
            c.readTimeout=if(action=="download"||action=="part")60000 else 18000
            c.requestMethod="POST"; c.doOutput=true;c.useCaches=false;c.instanceFollowRedirects=false
            if(binary==null)c.setRequestProperty("Content-Type","application/json")
            else{
                c.setRequestProperty("Content-Type","application/octet-stream")
                c.setRequestProperty("X-File",id(data.getString("file")))
                c.setRequestProperty("X-Index",data.getInt("index").toString())
            }
            if(token.isNotEmpty())c.setRequestProperty("Authorization","Bearer "+token)
            val body=binary?:data.put("action",action).toString().bytes()
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use{it.write(body)}
            val status=c.responseCode
            if(status !in 200..299){
                val err=runCatching{J(c.errorStream.bufferedReader().use{it.readText()}).str("error")}.getOrDefault("")
                throw ApiError(status,err.ifBlank{"Connection interrupted ($status)"})
            }
            return c.inputStream.use{it.readBytes()}.also{completed=true}
        }finally{calls.remove(c);if(!completed)c.disconnect()}
    }
    fun call(action:String,data:J=J(),s:J=J())=J(String(post(action,data,s.str("token")),Charsets.UTF_8))
    fun lookup(code:String)=call("lookup",obj("code" to code)).put("code",code)
    fun create(p:J,device:J):J{
        val s=Keys.identity()
        val raw=Keys.bytes(32)
        val q=obj("pub" to s.str("pub"),"token" to s.str("token"),"proof" to Keys.seal(raw,"proof",s.str("pub")),
            "label" to Keys.seal(raw,"name",p.str("name")))
        val r=call("create",q,device)
        return s.put("id",r.getString("id")).put("code",r.getString("code")).put("rid",r.getString("rid"))
            .put("raw",raw.b64()).put("host",true).put("hostPub",s.str("pub")).put("state","host").put("updated",now())
    }
    fun join(p:J,room:J,device:J):J{
        val s=Keys.identity().put("rid",room.getString("rid")).put("hostPub",room.getString("pub")).put("code",room.getString("code"))
        val profile=Keys.seal(Keys.pair(s,s.str("hostPub")),"profile",obj("name" to p.str("name"),"dob" to p.str("dob")))
        val q=obj("pub" to s.str("pub"),"token" to s.str("token"),"code" to s.str("code"),"rid" to s.str("rid"),"profile" to profile)
        val r=call("join",q,device)
        return s.put("id",r.getString("id")).put("state","pending").put("title","Private room").put("updated",now())
    }
    fun applicant(s:J,p:J)=Keys.open(Keys.pair(s,p.getString("pub")),"profile",p.getString("profile")) as J
    fun decide(s:J,p:J,yes:Boolean){
        val q=obj("id" to p.getString("id"),"pub" to p.str("pub"),"accept" to yes)
        if(yes){
            val name=applicant(s,p).getString("name")
            require(name.isNotBlank()&&name.length<=48)
            q.put("envelope",Keys.seal(Keys.pair(s,p.str("pub")),"room:"+p.str("id"),s.getString("raw")))
            q.put("label",Keys.seal(s.str("raw").un64(),"name",name))
        }
        call("decide",q,s)
    }
    fun sync(s:J,active:Boolean,typing:Boolean):J{
        val q=obj("daily" to true,"compact" to true,"roster" to s.str("roster"),"active" to active,"typing" to typing,"after" to s.optLong("after"),"activity" to s.optLong("activity"),
            "seen" to if(active&&s.optBoolean("reads",true))s.optLong("after") else 0,
            "hasRoomKey" to s.has("raw"),"hasGroup" to s.has("group"),"groupRev" to s.optInt("groupRev",-1))
        val v=call("sync",q,s)
        require(v.getString("pub")==s.str("hostPub")){"Owner key changed. Access paused."}
        s.put("daily",v.optBoolean("daily")).put("state",v.str("state"))
        if(v.str("state") !in listOf("host","accepted"))return v
        val raw=if(s.has("raw"))s.str("raw") else Keys.open(Keys.pair(s,v.str("pub")),"room:"+s.str("id"),v.getString("envelope")) as String
        val k=raw.un64()
        require(Keys.open(k,"proof",v.str("proof"))==s.str("hostPub")){"Invalid room key"}
        s.put("raw",raw)
        if(!s.optBoolean("host"))s.remove("priv")
        if(v.str("group").isNotBlank())s.put("group",Keys.open(k,"group:"+s.str("rid"),v.str("group")) as J)
        s.put("roster",v.str("roster"))
        val people=if(v.isNull("people"))s.arr("people").rows() else v.arr("people").rows()
        val names=s.sub("names")
        if(!v.isNull("people"))for(p in people)names.put(p.str("id"),runCatching{(Keys.open(k,"name",p.str("label")) as String).take(48)}.getOrDefault("Member"))
        s.put("names",names).put("title",s.sub("group").str("name").ifBlank{people.firstOrNull{it.str("id")!=s.str("id")}?.let{names.str(it.str("id"))}?:""})
        s.put("code",v.str("code")).put("reads",v.optBoolean("shareReads",true))
        for(f in listOf("groupRev","policy","defaults","rights","slow","announcements","muted","onlineAlerts","pinned","people","pending"))if(f !in listOf("people","pending")||!v.isNull(f))s.put(f,v.opt(f))
        return v
    }
    fun decode(s:J,m:J):J{
        val tag="msg:"+s.str("rid")+":"+m.str("sender")+":"+m.str("attachment")
        val d=Keys.open(s.getString("raw").un64(),tag,m.getString("payload")) as J
        require(!d.has("mid")||d.str("mid")==m.str("client_id")){"Message ID mismatch"}
        return d
    }
    fun flags(t:String)=(if(Regex("""(?i)(https?://|www\.|[\w-]+\.[a-z]{2,})""").containsMatchIn(t))4 else 0) or
        (if(t.any{it.isHighSurrogate()||it.code in 0x2600..0x27bf})8 else 0)
    fun encode(s:J,data:J,file:String=""):String{
        val raw=s.getString("raw").un64()
        val header=if(s.optBoolean("daily"))"KOXdayV1"+(now()/86400000).toString().padStart(8,'0') else ""
        return header+Keys.seal(if(header.isEmpty())raw else Keys.dayKey(raw,header),"msg:"+s.str("rid")+":"+s.str("id")+":"+file,data)
    }
    open fun send(s:J,d:J):J{
        val file=d.str("file")
        val q=obj("payload" to encode(s,d,file),"clientId" to d.getString("mid"),"poll" to d.has("poll"),
            "direct" to !s.has("group"),"flags" to flags(d.str("text")+d.str("poll")),"category" to d.optInt("category",2))
        if(file.isNotBlank())q.put("file",file)
        return call("send",q,s)
    }
    fun react(s:J,seq:Long,kind:String,value:Any){
        val purpose=kind+":"+s.str("rid")+":"+seq+":"+s.str("id")
        call(kind,obj("seq" to seq,"payload" to Keys.seal(s.str("raw").un64(),purpose,obj("value" to value))),s)
    }
    fun change(s:J,c:J):Any{
        val purpose=c.str("kind")+":"+s.str("rid")+":"+c.optLong("seq")+":"+c.str("member")
        return (Keys.open(s.str("raw").un64(),purpose,c.str("payload")) as J).get("value")
    }
    fun upload(s:J,file:String,index:Int,bytes:ByteArray){
        post("part",obj("file" to file,"index" to index),s.getString("token"),bytes)
    }
    fun download(s:J,file:String,index:Int)=post("download",obj("file" to file,"index" to index,"binary" to true),s.str("token"))
}
