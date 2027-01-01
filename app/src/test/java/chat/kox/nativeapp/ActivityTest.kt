package chat.kox.nativeapp

import android.view.*
import android.widget.TextView
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import java.time.LocalDate
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ActivityTest {
    private fun View.findLabel(t:String):View?{
        if(this is TextView&&text.toString()==t)return this
        if(this is ViewGroup)for(i in 0 until childCount)getChildAt(i).findLabel(t)?.let{return it}
        return null
    }
    @Test fun nativeNavigationAndJoin(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val app=controller.get()
        try{
            assertEquals("Chats",app.screen)
            for(t in listOf("Saved","History","Settings","Chats")){
                val nav=app.root.getChildAt(app.root.childCount-1)
                (nav.findLabel(t)!!.parent as View).performClick()
                assertEquals(t,app.screen)
            }
            app.startRoom(true)
            assertEquals("Profile",app.screen)
            assertNotNull(app.root.findLabel("Save profile"))
            app.profile=obj("name" to "Test")
            app.startRoom(true)
            assertNotNull(app.root.findLabel("Check room code"))
            app.startRoom(false)
            assertNotNull(app.root.findLabel("Create room"))
            app.room(obj("rid" to uuid(),"id" to uuid(),"state" to "host","code" to "AB12345"))
            assertNotNull(app.editor)
            app.onBackPressed()
            assertEquals("Chats",app.screen)
            app.lock()
            assertEquals("Locked",app.screen)
            assertNotNull(app.root.findLabel("Unlock"))
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun encryptedHistoryAndBookmarks(){
        Store(RuntimeEnvironment.getApplication(),SecretKeySpec(Keys.bytes(32),"AES")).use{db->
            val rid=uuid()
            val s=obj("rid" to rid,"token" to "private-session-token","updated" to now())
            db.save(s)
            assertEquals(s.str("token"),db.get("rooms",rid)!!.str("token"))
            db.readableDatabase.rawQuery("SELECT body FROM records WHERE bucket='rooms'",null).use{
                assertTrue(it.moveToFirst())
                assertFalse(String(it.getBlob(0)).contains("private-session-token"))
            }
            val m=obj("rid" to rid,"seq" to 1,"text" to "hello","star" to true)
            db.message(rid,m)
            val engine=Engine(RuntimeEnvironment.getApplication(),db)
            val box=engine.saved
            box.save(s,m)
            box.password("my password")
            assertTrue(box.locked())
            assertTrue(runCatching{box.unlock("not mine")}.isFailure)
            engine.forget(rid)
            box.unlock("my password")
            assertEquals("hello",box.entries().single().str("text"))
            val zip=java.io.ByteArrayOutputStream()
            box.export(zip)
            java.util.zip.ZipInputStream(zip.toByteArray().inputStream()).use{input->
                assertEquals("Saved messages.json",input.nextEntry.name)
                assertTrue(String(input.readBytes()).contains("hello"))
            }
            box.remove(box.ref(m));assertTrue(box.entries().isEmpty());engine.close()
            db.reset()
            assertTrue(db.list(rid).isEmpty())
            assertNull(db.get("rooms",rid))
        }
    }
    @Test fun pinUpgradeAndCooldown(){
        val ctx=RuntimeEnvironment.getApplication()
        Store(ctx,SecretKeySpec(Keys.bytes(32),"AES")).use{db->
            val engine=Engine(ctx,db)
            try{
                db.reset()
                val key=Keys.bytes(32)
                val salt=Keys.bytes(24).b64()
                db.put("local","saved-key",obj("salt" to salt,"wrapped" to Keys.seal(pinDigest("old password",salt),"saved master",key.b64())))
                val box=engine.saved
                box.unlock("old password")
                val room=uuid()
                box.save(obj("rid" to room),obj("rid" to room,"seq" to 1,"text" to "preserved"))
                assertFalse(validSaved("123"))
                assertFalse(validSaved("abcd"))
                box.password("0042")
                assertTrue(box.locked())
                box.unlock("0042")
                assertEquals("preserved",box.entries().first().str("text"))
                box.lock()
                db.put("local","saved-attempts",obj("count" to 4))
                assertTrue(runCatching{box.unlock("0000")}.isFailure)
                assertTrue(box.paused())
                assertTrue(runCatching{box.unlock("0042")}.isFailure)
                assertTrue(box.locked())
            }finally{engine.close();db.reset()}
        }
    }
    @Test fun donationGuard(){
        for(n in listOf(0,9,10,10000,10001))assertTrue(runCatching{donationLink("upi://pay?pa=untrusted",n)}.isFailure)
        assertTrue(runCatching{donationLink("https://example.org",100)}.isFailure)
    }
    @Test fun dateAndPrivacy(){
        val today=LocalDate.of(2026,12,29)
        assertEquals(23,ageOf("2002-12-30",today))
        assertNull(ageOf("2001-02-29",today))
        assertNull(ageOf("2027-01-01",today))
        val hidden=alertContent(obj("notify" to true,"lock" to true),"messages","Real name","Private text")!!
        assertEquals("KOX Chat",hidden.first)
        assertEquals("New encrypted message",hidden.second)
    }
    @Test fun saveEncryptedFileToProvider(){
        val context=RuntimeEnvironment.getApplication()
        val media=Media(context,Api())
        val key=Keys.bytes(32)
        val file=uuid()
        val data="Save me exactly".bytes()
        val s=obj("raw" to key.b64())
        val m=obj("file" to file,"name" to "notes.txt","size" to data.size)
        val dir=media.parts(file)
        try{
            dir.mkdirs()
            dir.resolve("0").writeBytes(Keys.crypt(key,"file:$file:0",data,true))
            dir.resolve("done").createNewFile()
            val uri=android.net.Uri.parse("content://provider/exported")
            val out=java.io.ByteArrayOutputStream()
            Shadows.shadowOf(context.contentResolver).registerOutputStream(uri,out)
            media.export(s,m,uri)
            assertArrayEquals(data,out.toByteArray())
            assertArrayEquals(data,media.preview(s,m))
            Store(context,SecretKeySpec(Keys.bytes(32),"AES")).use{db->
                val rid=uuid()
                val box=SavedBox(db,media)
                box.save(s,m.put("seq",12).put("rid",rid))
                val outZip=java.io.ByteArrayOutputStream()
                box.password("private password");box.unlock("private password")
                box.export(outZip)
                java.util.zip.ZipInputStream(outZip.toByteArray().inputStream()).use{z->
                    assertEquals("files/1-notes.txt",z.nextEntry.name)
                    assertArrayEquals(data,z.readBytes())
                }
                box.clear();db.reset()
            }
            dir.resolve("0").writeBytes(Keys.bytes(40))
            assertTrue(runCatching{media.export(s,m,uri)}.isFailure)
        }finally{dir.deleteRecursively();media.close()}
    }
    @Test fun serverPairingChecksNonceAndExpiry(){
        val nonce=Keys.bytes(32).hex()
        val pending=obj("nonce" to nonce,"until" to now()+15000)
        val sub=obj("endpoint" to "https://fcm.googleapis.com/example","keys" to obj("auth" to "a".repeat(22),"p256dh" to "b".repeat(87)))
        assertNotNull(validSubscription(nonce,pending,sub.toString()))
        assertNull(validSubscription("0",pending,sub.toString()))
        assertNull(validSubscription(nonce,pending.put("until",0),sub.toString()))
        assertNull(validSubscription(null,null,sub.toString()))
    }
    @Test fun foregroundQueueAndPowerMode(){
        val context=RuntimeEnvironment.getApplication()
        val db=Store(context,SecretKeySpec(Keys.bytes(32),"AES"))
        val sent=java.util.concurrent.CopyOnWriteArrayList<String>()
        val api=object:Api("http://127.0.0.1:1"){
            override fun send(s:J,d:J):J{
                sent.add(d.str("text"))
                return obj("seq" to sent.size,"sent" to java.time.Instant.now().toString())
            }
        }
        val room=obj("rid" to uuid(),"id" to uuid(),"state" to "host")
        val engine=Engine(context,db,api)
        try{
            db.save(room)
            engine.power=true
            for(i in 1..5)engine.enqueue(room,obj("text" to i.toString()))
            assertEquals(0,sent.size)
            engine.enabled=true
            val end=now()+5000
            while(db.list("out").isNotEmpty()&&now()<end)Thread.sleep(15)
            assertEquals(listOf("1","2","3","4","5"),sent.toList())
            assertEquals(5,db.list(room.str("rid")).size)
            assertEquals(0,db.list("out").size)
            engine.enabled=false
            assertTrue(api.paused)
            engine.enqueue(room,obj("text" to "6"))
            assertEquals(1,db.list("out").size)
        }finally{engine.close();db.close()}
    }
    @Test fun serverRemovalKeepsLocalHistoryAndFiles(){
        val context=RuntimeEnvironment.getApplication()
        val master=SecretKeySpec(Keys.bytes(32),"AES")
        val rid=uuid();val file=uuid();val key=Keys.bytes(32);val me=uuid()
        val s=obj("rid" to rid,"id" to me,"raw" to key.b64(),"state" to "host","code" to "AB12345")
        val data="Encrypted note".bytes()
        val note=obj("rid" to rid,"seq" to 1,"sender" to me,"text" to "Local only")
        val attachment=obj("rid" to rid,"seq" to 2,"sender" to uuid(),"file" to file,"name" to "notes.txt","size" to data.size)
        Store(context,master).use{db->
            val e=Engine(context,db)
            db.save(s);db.message(rid,note);db.message(rid,attachment)
            assertEquals(1,db.roomsForPolling().size)
            assertSame(db.roomsForPolling(),db.roomsForPolling())
            val dir=e.media.parts(file);dir.mkdirs()
            dir.resolve("0").writeBytes(Keys.crypt(key,"file:$file:0",data,true))
            dir.resolve("done").createNewFile()
            e.applyChange(s,obj("kind" to "delete","seq" to 2))
            assertTrue(db.get(rid,"2")!!.optBoolean("serverRemoved"))
            e.archive(s)
            assertTrue(db.roomsForPolling().isEmpty())
            e.close()
        }
        Store(context,master).use{db->
            val e=Engine(context,db)
            val local=db.get("rooms",rid)!!
            assertEquals("closed",local.str("state"))
            assertEquals("Local only",db.get(rid,"1")!!.str("text"))
            assertArrayEquals(data,e.media.preview(local,db.get(rid,"2")!!))
            e.hideMessage(rid,2);assertNull(db.get(rid,"2"));assertFalse(e.media.full(attachment))
            assertNotNull(db.get(rid,"1"))
            e.forget(rid);assertTrue(db.list(rid).isEmpty())
            e.close()
        }
    }
    @Test fun privateAlertChecksHonorPowerAndDedupe(){
        val app=RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val p=obj("notify" to true)
        val s=obj("state" to "accepted","rid" to uuid(),"after" to 2,"token" to "token","raw" to "secret")
        val r=obj("rid" to s.str("rid"),"messages" to 5,"files" to 6)
        assertFalse(alertBatch(listOf(s)).toString().contains("secret"))
        assertEquals("files",freshAlert(s,r,J(),p)?.first)
        assertEquals("messages",freshAlert(s,r,J(),p.put("files",false))?.first)
        assertNull(freshAlert(s,r,obj("messages" to 5),p))
        assertNull(freshAlert(s,r.put("linked",true),J(),p))
        r.put("linked",false)
        assertNull(freshAlert(s.put("muted",true),r,J(),p))
        s.put("muted",false)
        val jobs=app.getSystemService(android.app.job.JobScheduler::class.java)
        app.configureChecks(p)
        assertNotNull(jobs.getPendingJob(ALERT_JOB))
        app.configureChecks(p.put("power",true))
        assertNull(jobs.getPendingJob(ALERT_JOB))
        assertNull(freshAlert(s,r,J(),p))
        app.configureChecks(p.put("power",false).put("backgroundAlerts",false))
        assertNull(jobs.getPendingJob(ALERT_JOB))
    }
    @Test fun privateOneTapCopiesSurviveRoomDeletion(){
        val ctx=RuntimeEnvironment.getApplication()
        val key=Keys.bytes(32);val rid=uuid();val file=uuid()
        val s=obj("rid" to rid,"raw" to key.b64(),"id" to uuid(),"code" to "AB12345")
        val data="Offline note".bytes()
        val m=obj("rid" to rid,"seq" to 1,"file" to file,"name" to "notes.txt","size" to data.size)
        Store(ctx,SecretKeySpec(Keys.bytes(32),"AES")).use{db->
            val media=Media(ctx,Api());val box=SavedBox(db,media)
            val dir=media.parts(file);dir.mkdirs()
            dir.resolve("0").writeBytes(Keys.crypt(key,"file:$file:0",data,true))
            dir.resolve("done").createNewFile()
            box.password("0420")
            assertFalse(box.requiresUnlock())
            box.save(s,m)
            assertTrue(box.locked())
            assertTrue(runCatching{box.entries()}.isFailure)
            dir.deleteRecursively()
            box.unlock("0420")
            val item=box.entries().single()
            assertArrayEquals(data,box.preview(item))
            val share=AttachmentProvider.savedIntent(box,item,true)
            assertEquals(android.content.Intent.ACTION_SEND,share.action)
            assertEquals("content",share.clipData!!.getItemAt(0).uri.scheme)
            assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,share.flags)
            box.requireForSave(true);box.lock()
            assertTrue(runCatching{box.save(s,obj("rid" to rid,"seq" to 3,"text" to "test"))}.isFailure)
            box.unlock("0420");box.removeLock()
            assertFalse(box.protected())
            assertArrayEquals(data,box.preview(box.entries().single()))
            val out=java.io.ByteArrayOutputStream()
            box.export(out)
            assertTrue(out.size()>data.size)
            box.remove(item.str("ref"));assertTrue(box.entries().isEmpty())
        }
    }
    @Test fun privateSessionIsOptInAndStops(){
        val app=RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val ctrl=Robolectric.buildService(LiveAlerts::class.java).create()
        val service=ctrl.get()
        try{
            org.robolectric.util.ReflectionHelpers.setField(app.shared.db,"testKey",SecretKeySpec(Keys.bytes(32),"AES"))
            app.shared.db.put("local","prefs",obj("notify" to true))
            assertFalse(LiveAlerts.active)
            assertEquals(android.app.Service.START_NOT_STICKY,service.onStartCommand(android.content.Intent(),0,1))
            assertTrue(LiveAlerts.active)
            service.onStartCommand(android.content.Intent("stop"),0,2)
            assertTrue(Shadows.shadowOf(service).isStoppedBySelf)
        }finally{ctrl.destroy()}
        assertFalse(LiveAlerts.active)
    }
}
