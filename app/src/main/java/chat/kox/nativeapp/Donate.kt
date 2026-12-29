package chat.kox.nativeapp

import android.content.Intent
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal fun donationLink(base:String,amount:Int):Uri{
    require(amount in 10..10000)
    require(MessageDigest.getInstance("SHA-256").digest(base.bytes()).hex()=="2f7076b2cd0e15c8258c7507d19e98a13275f544ce8d1330e0b869d1ccdd4dae")
    val uri=Uri.parse(base)
    require(uri.scheme=="upi"&&uri.host=="pay"&&uri.getQueryParameter("pa")!=null)
    return uri.buildUpon().appendQueryParameter("am","$amount.00").appendQueryParameter("cu","INR").build()
}
private fun recipient():String{
    val c=URL(SITE+"api/donate").openConnection() as HttpURLConnection
    try{
        c.requestMethod="POST";c.doOutput=true;c.useCaches=false;c.instanceFollowRedirects=false
        c.connectTimeout=7000;c.readTimeout=8000
        c.setRequestProperty("Content-Type","application/json")
        c.outputStream.use{it.write("{}".bytes())}
        require(c.responseCode==200)
        return J(c.inputStream.bufferedReader().use{it.readText()}).getString("uri")
    }finally{c.disconnect()}
}
fun MainActivity.donatePage(){
    val from=screen
    val body=page("Donate"){if(from=="Settings")settingsPage() else home()}
    body.gap(14)
    val card=panel(body)
    card.gravity=Gravity.CENTER
    card.pad(18,24)
    card.addView(artIcon("HeartHandshake",55,rose));card.gap(14)
    card.addView(label("Support KOX Chat",23,true).apply{gravity=Gravity.CENTER})
    card.addView(label("Choose an amount or enter your own.",14,false,sub).apply{gravity=Gravity.CENTER})
    card.gap(18)
    val amount=field("₹10 – ₹10,000","100",5).apply{
        inputType=InputType.TYPE_CLASS_NUMBER;gravity=Gravity.CENTER;textSize=27f
    }
    card.addView(label("Donation amount  ·  ₹10 to ₹10,000",13,true,highlight))
    card.addView(amount,MATCH,WRAP);card.gap()
    val chips=row()
    for(v in listOf(50,100,250)){
        if(chips.childCount>0)chips.addView(android.widget.Space(this),dp(6),1)
        chips.addView(button("₹$v"){amount.setText(v.toString());amount.setSelection(amount.length())}.flex())
    }
    card.addView(chips,MATCH,WRAP)
    card.gap(18)
    lateinit var pay:android.widget.TextView
    pay=button("Open UPI app",true){
        val n=amount.text.toString().toIntOrNull()
        if(n==null||n !in 10..10000){amount.error="Enter ₹10 to ₹10,000";return@button}
        pay.isEnabled=false;pay.text="Opening…"
        engine.read({runCatching{donationLink(recipient(),n)}.getOrNull()}){link->
            pay.isEnabled=true;pay.text="Open UPI app"
            if(!pay.isAttachedToWindow||screen!="Donate"||locked||!engine.visible)return@read
            if(link==null)toast("Unable to open UPI. Check your connection and try again.")
            else launch(Intent(Intent.ACTION_VIEW,link))
        }
    }
    card.addView(pay,MATCH,WRAP)
    hint(body,"Optional donation · Check the recipient and amount in your UPI app before paying. KOX never asks for your UPI PIN.")
}
