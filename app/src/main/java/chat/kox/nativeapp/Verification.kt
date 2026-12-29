@file:Suppress("DEPRECATION")
package chat.kox.nativeapp

import android.hardware.biometrics.BiometricPrompt
import android.hardware.biometrics.BiometricManager
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.*
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import android.view.*
import android.widget.*

private const val alias="kox.saved.bio.v1"

private fun vaultKeys()=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
fun removeBioKey(){runCatching{vaultKeys().deleteEntry(alias)}}

private fun cryptoFor(iv:String?):Cipher{
    val c=Cipher.getInstance("AES/GCM/NoPadding")
    if(iv==null){
        val spec=KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true)
        if(Build.VERSION.SDK_INT>=30)spec.setUserAuthenticationParameters(0,KeyProperties.AUTH_BIOMETRIC_STRONG)
        else spec.setUserAuthenticationValidityDurationSeconds(-1)
        val key=KeyGenerator.getInstance("AES","AndroidKeyStore").apply{init(spec.build())}.generateKey()
        c.init(Cipher.ENCRYPT_MODE,key)
    }else{
        c.init(Cipher.DECRYPT_MODE,vaultKeys().getKey(alias,null),GCMParameterSpec(128,iv.un64()))
    }
    return c
}

// On supported phones the system prompt is attached to the activity.
// Saved authorizes one Keystore operation per successful biometric match.
fun MainActivity.verifyInside(title:String,cipher:Cipher?=null,success:(Cipher?)->Unit){
    if(Build.VERSION.SDK_INT<28){toast("Use your PIN on this Android version");return}
    if(promptSignal!=null)return
    val token=CancellationSignal()
    val page=screen
    val forApp=locked
    val executor=mainExecutor
    val callback=object:BiometricPrompt.AuthenticationCallback(){
        override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
            if(promptSignal!==token)return
            promptSignal=null
            if(isDestroyed||isFinishing||screen!=page||locked!=forApp||!engine.visible)return
            runCatching{success(result.cryptoObject?.cipher)}.onFailure{toast("Verification unavailable. Use your PIN.")}
        }
        override fun onAuthenticationError(code:Int,reason:CharSequence){
            if(promptSignal!==token)return
            promptSignal=null
            if(!isDestroyed&&code!=BiometricPrompt.BIOMETRIC_ERROR_CANCELED&&code!=BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED)toast(reason.toString())
        }
    }
    promptSignal=token
    runCatching{
        val b=BiometricPrompt.Builder(this).setTitle(title).setSubtitle("KOX Chat · Verify on this device")
        if(cipher==null&&Build.VERSION.SDK_INT>=30)b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else if(cipher==null&&Build.VERSION.SDK_INT==29)b.setDeviceCredentialAllowed(true)
        else{
            if(Build.VERSION.SDK_INT>=30)b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            b.setNegativeButton("Cancel",executor){_,_->if(promptSignal===token)promptSignal=null}
        }
        if(cipher!=null)b.build().authenticate(BiometricPrompt.CryptoObject(cipher),token,executor,callback)
        else b.build().authenticate(token,executor,callback)
    }.onFailure{promptSignal=null;toast("Use your PIN or enable biometrics on this phone.")}
}

fun MainActivity.savedBiometric(setup:Boolean,done:()->Unit){
    val box=engine.saved
    val config=box.bio()
    if(setup&&config!=null){
        confirm("Remove biometric unlock?","Your Saved PIN or password will still work.","Remove"){
            if(!box.locked()){box.disableBio();home("Saved")}
        };return
    }
    if(!setup&&config==null)return
    val page=screen
    val wasLocked=locked
    engine.read({runCatching{cryptoFor(config?.getString("iv"))}.getOrNull()}){c->
        if(locked!=wasLocked||!engine.visible||screen!=page||isDestroyed)return@read
        if(c==null){toast("Use your PIN. Check fingerprint or face enrollment in Android.");return@read}
        verifyInside(if(setup)"Enable biometric unlock" else "Unlock Saved",c){verified->
            check(verified===c)
            if(setup)box.enableBio(c) else box.unlockBio(c,config!!)
            done()
        }
    }
}

fun MainActivity.savedGate(){
    val body=content()
    body.gravity=Gravity.CENTER
    body.addView(artIcon("LockKeyhole",64,highlight));body.gap(20)
    body.addView(label("Saved is locked",24,true))
    body.addView(label("Only you can open this collection.",14,false,sub))
    body.gap(24)
    if(engine.saved.bio()!=null&&Build.VERSION.SDK_INT>=28){
        body.addView(button("Use biometrics",true){savedBiometric(false){home("Saved")}}.apply{
            setCompoundDrawables(symbol("Fingerprint",22,android.graphics.Color.WHITE),null,null,null)
        },MATCH,WRAP)
        body.gap()
    }
    body.addView(button("Use PIN or password",engine.saved.bio()==null){passwordPrompt{home("Saved")}},MATCH,WRAP)
    tabs()
}
