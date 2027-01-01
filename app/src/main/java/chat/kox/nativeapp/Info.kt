package chat.kox.nativeapp
import android.app.AlertDialog
import android.widget.ScrollView

fun MainActivity.infoPage(){
    val key=rid
    val s=db.get("rooms",key)?:return home()
    session=s;clear("Info");head("Chat settings")
    val box=content()
    val owner=s.optBoolean("host")
    val grouped=s.has("group")
    val group=s.sub("group")
    val rights=s.optInt("rights")
    val others=s.arr("people").rows()
    fun can(bit:Int)=rights and bit!=0
    fun act(a:String,d:J){
        engine.change(key,a,d){if(screen=="Info"&&rid==key)infoPage()}
    }
    fun section(t:String){box.gap(15);box.addView(label(t,15,true,highlight));box.gap(5)}
    fun item(t:String,f:()->Unit){
        val k=when{
            t.contains("Copy")->"Copy"
            t.contains("Share")->"Share2"
            t.contains("code")->"KeyRound"
            t.contains("group")->"Users"
            t.contains("permission")->"SlidersHorizontal"
            t.contains("Slow")->"Clock"
            t.contains("End")->"Trash2"
            else->"ShieldCheck"
        }
        entry(box,k,t,tint=if(k=="Trash2")rose else highlight,fn=f)
    }
    if(s.str("state")=="closed"){
        section("Saved on this device")
        hint(box,"This chat has ended. Messages and downloaded files stay here until you remove them.")
        entry(box,"Trash2","Remove local chat","This device only",rose){
            confirm("Remove this local chat?","Permanently remove messages and files from this device. Saved messages stay separate.","Remove"){
                engine.task({engine.forget(key)}){drafts.remove(key);home()}
            }
        }
        return
    }
    fun prefsRow(t:String,k:String,name:String){
        box.addView(toggle(t,s.optBoolean(k,k=="reads")){engine.change(key,"preferences",obj("name" to name,"enabled" to it))});box.gap(5)
    }
    val otherId=others.firstOrNull{it.str("id")!=s.str("id")}?.str("id")?:""
    val img=if(grouped)group.str("photo") else s.sub("photos").str(otherId)
    box.addView(row().pad(15,15).apply{
        background=glass(blend(surface,accent,.14f),24)
        addView(avatar(s.title(),img,56))
        addView(col().pad(12,0).apply{
            addView(label(s.title(),20,true))
            val desc=if(grouped)"Group · ${others.size} members" else "Private conversation"
            addView(label(group.str("bio").ifBlank{desc},13,false,sub).pad(0,3))
        }.flex())
    })
    box.gap(8)
    entry(box,"Bookmark","Saved messages","Your private collection"){home("Saved")}
    entry(box,"Files","Shared files","Find media and documents"){searchMessages(s,true)}
    if(!s.ready()){
        box.addView(label("Room status · "+s.str("state")))
        if(s.str("state")=="pending")item("Cancel join request"){engine.change(key,"cancel"){home()}}
        return
    }
    val code=s.str("code")
    if(code.isNotEmpty()){
        section("Room code")
        item("$code   ·   Copy"){copy(code)}
        item("Share invitation"){share("Join my KOX Chat with code $code\nhttps://kox-chat.vercel.app/")}
    }
    if(grouped&&can(8)){
        fun changeCode(mode:String){
            confirm("Change room access?","The old code will stop working and pending requests will be declined.","Continue"){act("invite",obj("mode" to mode))}
        }
        if(code.isNotEmpty())item("Disable code"){changeCode("disable")}
        item("Generate new code"){changeCode("rotate")}
    }
    section("Privacy")
    prefsRow("Read receipts","reads","reads");prefsRow("Mute notifications","muted","mute")
    prefsRow("Online alerts","onlineAlerts","online")
    box.addView(label("Compare this security code with the other members in person or on a trusted call.",14,false,sub))
    val fingerprint=Keys.fingerprint(s)
    item(fingerprint){copy(fingerprint)}
    if((owner&&!grouped)||(grouped&&(can(16)||s.optInt("policy") and 2048==0))){
        section("Group")
        item(if(grouped)"Edit group details" else "Convert to group"){
            val form=col().pad(18)
            val name=field("Group name",group.str("name"),48)
            val bio=field("Group bio",group.str("bio"),160)
            var pic=group.str("photo")
            form.addView(name);form.gap();form.addView(bio);form.gap()
            val imageButton=button("Choose group photo"){}.apply{
                setCompoundDrawables(symbol("Camera",21,highlight),null,null,null)
            }
            val portrait=row().apply{gravity=android.view.Gravity.CENTER;addView(avatar("Group",pic,72))}
            form.addView(portrait,0);form.addView(android.widget.Space(this),1,android.widget.LinearLayout.LayoutParams(MATCH,dp(14)))
            imageButton.setOnClickListener{photo{pic=it;imageButton.text="Change photo";portrait.removeAllViews();portrait.addView(avatar("Group",pic,72))}}
            form.addView(imageButton)
            KoxForm(this).setTitle(if(grouped)"Group details" else "Create group").setView(form)
                .setNegativeButton("Cancel",null).setPositiveButton(if(grouped)"Save" else "Create group"){_,_->
                    if(name.text.isBlank())toast("Enter a group name")
                    else{
                        val data=obj("name" to name.text.toString().trim(),"bio" to bio.text.toString().trim(),"photo" to pic)
                        act(if(grouped)"editGroup" else "convert",obj("group" to Keys.seal(s.str("raw").un64(),"group:"+key,data)))
                    }
                }.show().protectDialog()
        }
    }
    fun policy(person:J?=null){
        val labels=listOf("Text messages","Files","Links","Emoji","Photos","Videos","Audio","GIFs","Polls","Reactions","Pin messages","Edit group info","See code")
        var mask=person?.optInt("restricted")?:s.optInt("defaults",3072)
        val form=col().pad(16)
        if(person!=null)form.addView(label("Group restrictions still apply.",14,false,sub))
        for((i,name) in labels.withIndex()){
            val bit=1 shl i
            form.addView(toggle(name,mask and bit==0){mask=if(it)mask and bit.inv() else mask or bit})
        }
        KoxForm(this).setTitle("Allow members to use").setView(ScrollView(this).apply{addView(form)})
            .setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->
                val body=obj("mask" to mask,"slow" to s.optInt("slow"))
                if(person!=null)body.put("member",person.str("id"))
                act("policy",body)
            }.show().protectDialog()
    }
    if(grouped&&can(4)){
        section("Group permissions")
        item("Member permissions"){policy()}
        item("Slow mode · "+s.optInt("slow")+"s"){
            options("Interval between messages",listOf(0,5,10,30,60,300,900,3600).map{seconds->
                (if(seconds==0)"Off" else "$seconds seconds") to {act("policy",obj("mask" to s.optInt("defaults",3072),"slow" to seconds))}
            })
        }
        box.addView(toggle("Only admins can post",s.optBoolean("announcements")){act("broadcast",obj("enabled" to it))})
    }
    section("Members · "+others.size)
    for(person in others){
        val who=person.str("id")
        val name=s.nameOf(who)
        val level=person.optInt("admin_rights")
        val host=person.str("state")=="host"
        val role=if(host)"Owner" else if(level!=0)"Admin" else "Member"
        val status=if(person.optBoolean("online"))"Online" else "Offline"
        val actions=mutableListOf<Pair<String,()->Unit>>()
        if(grouped&&!host&&who!=s.str("id")){
            if(owner)actions.add("Manage admin rights" to {
                val names=arrayOf("Remove members","Delete messages","Manage permissions","Manage invite code","Edit group","Pin messages")
                val values=BooleanArray(6){level and (1 shl it)!=0}
                KoxForm(this).setTitle(name).setMultiChoiceItems(names,values){_,i,v->values[i]=v}
                    .setNegativeButton("Cancel",null).setPositiveButton("Save"){_,_->
                        val selected=values.indices.sumOf{if(values[it])1 shl it else 0}
                        act("role",obj("member" to who,"rights" to selected))
                    }.show().protectDialog()
            })
            if(can(4)&&(owner||level==0))actions.add("Member permissions" to {policy(person)})
            if(can(1)&&(owner||level==0))actions.add("Remove member" to {
                confirm("Remove $name?","Previously saved messages may remain on their device.","Remove"){act("remove",obj("member" to who))}
            })
        }
        box.addView(row().pad(10,8).apply{
            addView(avatar(name,s.sub("photos").str(who),44))
            addView(col().pad(7,0).apply{addView(label(name,16,true));addView(label("$role · $status",13,false,sub))}.flex())
            if(actions.isNotEmpty())addView(action("EllipsisVertical","Manage $name"){options(name,actions)})
        })
    }
    if(owner&&s.ready()){
        section("Room data")
        item("End chat on server"){
            confirm("End chat for everyone?","This ends access and deletes server history. Local messages and downloaded files stay on each device. Download any missing files first.","End chat"){
                engine.change(key,"end"){home()}
            }
        }
    }
    box.gap(30)
}
