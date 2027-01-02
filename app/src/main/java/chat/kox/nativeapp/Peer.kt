package chat.kox.nativeapp

import org.webrtc.*
import java.nio.ByteBuffer
import java.io.ByteArrayOutputStream
import java.util.concurrent.*
import java.security.MessageDigest
import android.content.Context

fun transferCode(pub:String)=MessageDigest.getInstance("SHA-256").digest(pub.bytes()).hex().take(10).uppercase()
fun transferKey(local:J,remote:String,ktc:String,mcc:String)=Keys.pair(local.copyJson().put("rid","KTC/$ktc/$mcc"),remote)

// Reliable ordered SCTP. The SDP is authenticated with the two user-checked
// public key fingerprints. The channel additionally authenticates record order.
class Peer(private val ctx:Context,private val sender:Boolean,private val key:ByteArray){
    companion object{
        @Volatile private var factory:PeerConnectionFactory?=null
        @Synchronized private fun init(c:Context):PeerConnectionFactory{
            factory?.let{return it}
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(c.applicationContext).createInitializationOptions())
            return PeerConnectionFactory.builder().createPeerConnectionFactory().also{factory=it}
        }
    }
    private val frames=LinkedBlockingQueue<ByteArray>(900)
    private val opened=CountDownLatch(1)
    private val gathered=CountDownLatch(1)
    private lateinit var pc:PeerConnection
    @Volatile private var channel:DataChannel?=null
    @Volatile var dead=false
    private var incoming=0
    private var outgoing=0
    private fun bind(c:DataChannel){
        channel=c
        c.registerObserver(object:DataChannel.Observer{
            override fun onBufferedAmountChange(n:Long){}
            override fun onStateChange(){
                when(c.state()){
                    DataChannel.State.OPEN->opened.countDown()
                    DataChannel.State.CLOSED->{dead=true;opened.countDown()}
                    else->{}
                }
            }
            override fun onMessage(b:DataChannel.Buffer){
                if(b.data.remaining() !in 2..12289){dead=true;return}
                val part=ByteArray(b.data.remaining());b.data.get(part)
                if(!frames.offer(part))dead=true
            }
        })
        if(c.state()==DataChannel.State.OPEN)opened.countDown()
    }
    fun create(){
        val config=PeerConnection.RTCConfiguration(listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()))
        config.sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN
        pc=init(ctx).createPeerConnection(config,object:PeerConnection.Observer{
            override fun onSignalingChange(s:PeerConnection.SignalingState){}
            override fun onIceConnectionChange(s:PeerConnection.IceConnectionState){if(s==PeerConnection.IceConnectionState.FAILED)dead=true}
            override fun onIceConnectionReceivingChange(v:Boolean){}
            override fun onIceGatheringChange(s:PeerConnection.IceGatheringState){if(s==PeerConnection.IceGatheringState.COMPLETE)gathered.countDown()}
            override fun onIceCandidate(c:IceCandidate){}
            override fun onIceCandidatesRemoved(c:Array<out IceCandidate>){}
            override fun onAddStream(s:MediaStream){}
            override fun onRemoveStream(s:MediaStream){}
            override fun onDataChannel(c:DataChannel){if(!sender&&c.label()=="kox"&&channel==null)bind(c)}
            override fun onRenegotiationNeeded(){}
        })?:error("WebRTC unavailable")
        if(sender)bind(pc.createDataChannel("kox",DataChannel.Init()))
    }
    private class Observer:SdpObserver{
        val result=CompletableFuture<SessionDescription?>()
        override fun onCreateSuccess(s:SessionDescription){result.complete(s)}
        override fun onSetSuccess(){result.complete(null)}
        override fun onCreateFailure(s:String){result.completeExceptionally(Exception("Negotiation failed"))}
        override fun onSetFailure(s:String){onCreateFailure(s)}
        fun await()=result.get(15,TimeUnit.SECONDS)
    }
    fun local():String{
        val o=Observer()
        if(sender)pc.createOffer(o,MediaConstraints()) else pc.createAnswer(o,MediaConstraints())
        val d=o.await()!!
        val set=Observer();pc.setLocalDescription(set,d);set.await()
        gathered.await(7,TimeUnit.SECONDS)
        return Keys.seal(key,if(sender)"offer" else "answer",pc.localDescription.description)
    }
    fun remote(signal:String){
        val d=Keys.open(key,if(sender)"answer" else "offer",signal) as String
        val o=Observer()
        pc.setRemoteDescription(o,SessionDescription(if(sender)SessionDescription.Type.ANSWER else SessionDescription.Type.OFFER,d));o.await()
    }
    fun connected(){check(opened.await(35,TimeUnit.SECONDS)&&!dead)}
    fun send(j:J){
        val c=channel!!
        val data=Keys.crypt(key,(if(sender)"s" else "r")+outgoing++,j.toString().bytes(),true)
        var i=0
        while(i<data.size){
            while(!dead&&c.bufferedAmount()>512000)Thread.sleep(6)
            check(!dead)
            val n=minOf(12288,data.size-i)
            val b=ByteBuffer.allocate(n+1)
            b.put((if(i+n==data.size)1 else 0).toByte());b.put(data,i,n);b.flip()
            check(c.send(DataChannel.Buffer(b,true)));i+=n
        }
    }
    fun read():J{
        val out=ByteArrayOutputStream()
        while(true){
            val b=frames.poll(if(incoming==0)190L else 45L,TimeUnit.SECONDS)?:error("Connection timed out")
            check(out.size()+b.size<=5000000)
            out.write(b,1,b.size-1)
            if(b[0]==1.toByte())break
        }
        return J(String(Keys.crypt(key,(if(sender)"r" else "s")+incoming++,out.toByteArray(),false),Charsets.UTF_8))
    }
    fun close(){
        dead=true;key.fill(0)
        if(::pc.isInitialized){channel?.unregisterObserver();channel?.close();pc.dispose()}
    }
}
