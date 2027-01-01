package chat.kox.nativeapp

import android.app.NotificationManager
import android.app.job.JobScheduler
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.os.Looper
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @Test fun renderNativeScreens(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val a=controller.get()
        fun render(tag:String,v:View=a.root){
            val width=a.dp(390)
            val height=a.dp(795)
            fun exact(n:Int)=View.MeasureSpec.makeMeasureSpec(n,View.MeasureSpec.EXACTLY)
            v.alpha=1f;v.measure(exact(width),exact(height));v.layout(0,0,width,height)
            val image=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
            v.draw(Canvas(image))
            if(v===a.root)assertTrue(a.root.childCount>=2)
            val output=File("build/screens/$tag.png")
            output.parentFile!!.mkdirs()
            output.outputStream().use{image.compress(Bitmap.CompressFormat.PNG,100,it)}
        }
        try{
            a.prefs.put("motion",false)
            a.listBox!!.removeAllViews();a.emptyInbox(a.listBox!!,false,"","All")
            render("chats")
            a.donatePage();render("donate")
            a.settingsPage();render("settings")
            a.alertsPage();render("alerts")
            a.powerPage();render("power")
            a.security();render("security")
            a.appearance();render("appearance")
            a.startRoom(false);render("profile")
            a.profile=obj("name" to "Example")
            a.startRoom(true);render("join")
            val local=Store(a.applicationContext,javax.crypto.spec.SecretKeySpec(Keys.bytes(32),"AES"))
            a.engine.enabled=false
            val testEngine=Engine(a.applicationContext,local)
            a.engine=testEngine
            testEngine.visible=true
            testEngine.event={k,d->a.event(k,d)}
            val peer=uuid()
            val me=uuid()
            val key=uuid()
            val room=obj("rid" to key,"id" to me,"raw" to Keys.bytes(32).b64(),"code" to "AB12345","state" to "host","host" to true,
                "updated" to now(),"title" to "Mira","names" to obj(peer to "Mira"),"people" to A(listOf(obj("id" to peer,"online" to true,"seen" to 7),obj("id" to me,"state" to "host"))))
            local.save(room)
            for((i,t) in listOf("Are we still meeting after class?","Yes! I just finished the slides.","Can you send me the notes too?","Sure, sending them now.","Thanks!","When should we meet?").withIndex()){
                val m=obj("rid" to key,"seq" to i+1,"sender" to if(i%2==0)peer else me,"text" to t,"sent" to java.time.Instant.parse("2026-12-29T10:1"+i+":00Z").toString())
                if(i==5)m.put("poll",A(listOf("4 pm","5 pm")))
                local.message(key,m)
            }
            a.room(room)
            fun finishRead(){
                val latch=java.util.concurrent.CountDownLatch(1)
                testEngine.read({latch.countDown()}){}
                assertTrue(latch.await(5,java.util.concurrent.TimeUnit.SECONDS))
                Shadows.shadowOf(Looper.getMainLooper()).idle()
            }
            finishRead()
            assertEquals("Chat",a.screen)
            assertTrue(a.timeline!!.childCount>6)
            render("conversation")
            val row=a.timeline!!.getChildAt(2) as android.view.ViewGroup
            val bubble=row.getChildAt(0) as android.view.ViewGroup
            val first=bubble.getChildAt(0) as android.widget.TextView
            assertEquals("Are we still meeting after class?",first.text.toString())
            assertTrue("Conversation text clipped",first.width>a.dp(135))
            assertEquals(0,bubble.left)
            val own=a.timeline!!.getChildAt(4) as android.view.ViewGroup
            assertEquals(own.width,own.getChildAt(0).right)
            val card=own.getChildAt(0) as android.view.ViewGroup
            assertTrue(card.getChildAt(card.childCount-1).contentDescription.endsWith("Read"))
            a.editor!!.setText("An unsent draft")
            val composer=a.editor
            val keep=local.get("rooms",key)!!
            keep.arr("people").getJSONObject(0).put("typing",true)
            local.save(keep)
            a.refreshChat();finishRead()
            assertSame("typing should not recreate a row",row,a.timeline!!.getChildAt(2))
            assertSame(composer,a.editor)
            assertEquals("An unsent draft",a.editor!!.text.toString())
            assertTrue(a.caption!!.text.contains("typing"))
            a.editor!!.setText("")
            keep.arr("people").getJSONObject(0).put("typing",false)
            local.save(keep)
            val sample=obj("rid" to key,"sender" to me,"seq" to 7,"name" to "Lecture notes.pdf","file" to uuid(),"size" to 400000,"sent" to "2026-12-29T10:17:00Z")
            local.message(key,sample)
            a.refreshChat();finishRead()
            render("file");a.log!!.scrollTo(0,a.timeline!!.height);render("file")
            assertSame(row,a.timeline!!.getChildAt(2))
            val thumb=android.graphics.BitmapFactory.decodeResource(a.resources,R.drawable.welcome)
            val scaled=Bitmap.createScaledBitmap(thumb,168,118,true)
            val jpg=java.io.ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.PNG,95,jpg)
            sample.put("thumb","data:image/png;base64,"+jpg.toByteArray().b64())
                .put("name","Weekend plans.png").put("reactions",obj(peer to "❤️"))
            local.message(key,sample)
            a.refreshChat();finishRead()
            render("photo")
            val scroller=a.log!!
            scroller.scrollTo(0,0)
            assertEquals(View.VISIBLE,a.unreadJump!!.visibility)
            a.unreadJump!!.performClick()
            render("photo")
            assertEquals(a.timeline!!.height-scroller.height,scroller.scrollY)
            assertEquals(View.GONE,a.unreadJump!!.visibility)
            a.messageMenu(room,local.get(key,"2")!!)
            val content=a.activeSheet!!.window!!.decorView.findViewById<android.view.ViewGroup>(android.R.id.content)
            render("actions",content.getChildAt(0))
            a.activeSheet!!.dismiss()
            testEngine.saved.save(room,local.get(key,"2")!!)
            val file=sample.str("file")
            val dir=testEngine.media.parts(file);dir.mkdirs()
            dir.resolve("0").writeBytes(Keys.crypt(room.str("raw").un64(),"file:$file:0",jpg.toByteArray(),true))
            dir.resolve("done").createNewFile()
            testEngine.saved.save(room,sample.put("size",jpg.size()))
            a.home("Saved");finishRead();render("saved")
            val savedRow=a.listBox!!.getChildAt(0)
            a.refreshList();finishRead()
            assertSame(savedRow,a.listBox!!.getChildAt(0))
            a.openPreview(J(),testEngine.saved.entries().first{it.has("size")},true);finishRead()
            assertEquals("Saved preview",a.screen)
            a.onBackPressed();finishRead()
            a.room(room);finishRead()
            a.infoPage();render("room")
            a.home();finishRead();render("list")
            testEngine.close();local.reset();local.close()
            a.engine=a.shared
            a.prefs.put("light",true);a.applyLook();a.settingsPage();render("light")
            a.sharePage();render("share")
            a.featureGuide();render("guide")
            a.storage();render("storage")
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun notificationPrivacyAndRouting(){
        val p=obj("notify" to true)
        assertEquals("New encrypted message",alertContent(p,"messages","Room","hello")!!.second)
        p.put("preview",true)
        assertEquals("hello",alertContent(p,"messages","Room","hello")!!.second)
        p.put("lock",true)
        assertEquals("KOX Chat",alertContent(p,"messages","Room","hello")!!.first)
        assertFalse(alertContent(p,"messages","Room","hello")!!.second.contains("hello"))
        p.put("files",false)
        assertNull(alertContent(p,"files","Room","file"))
        val app=RuntimeEnvironment.getApplication()
        val a=uuid();val b=uuid()
        assertNotEquals(app.openRoom(a),app.openRoom(b))
        assertEquals(a,Shadows.shadowOf(app.openRoom(a)).savedIntent.data!!.lastPathSegment)
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        app.setupAlerts(true)
        assertNull(app.getSystemService(JobScheduler::class.java).getPendingJob(260))
        app.alert(p,"messages",a,"Name","secret")
        assertTrue(app.getSystemService(NotificationManager::class.java).activeNotifications.any{it.tag==a})
        app.setupAlerts(false)
        assertNull(app.getSystemService(JobScheduler::class.java).getPendingJob(260))
    }
    @Test fun stableRowsAndGrantLifecycle(){
        val context=RuntimeEnvironment.getApplication()
        val host=android.widget.LinearLayout(context)
        var builds=0
        fun draw(revision:Int){
            val rows=Rows(host)
            for(i in 1..100)rows.put("line-$i",if(i==57)revision else 0){
                builds++
                View(context)
            }
            rows.finish()
        }
        draw(0);val original=host.getChildAt(34)
        repeat(15){draw(0)}
        assertEquals(100,builds)
        draw(1);assertEquals(101,builds)
        assertSame(original,host.getChildAt(34))
        val s=obj("rid" to uuid())
        val m=obj("seq" to 7,"file" to uuid(),"name" to "report.pdf","size" to 80)
        val grant=AttachmentProvider.grant(s,m)
        val uri=grant.data!!
        assertTrue(uri.scheme=="content"&&!uri.toString().contains(s.str("rid")))
        assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,grant.flags)
        val provider=AttachmentProvider()
        assertEquals("application/pdf",provider.getType(uri))
        assertTrue(runCatching{provider.openFile(uri,"w")}.isFailure)
        AttachmentProvider.clear(s.str("rid"))
        assertNull(provider.getType(uri))
        m.put("name","app.apk")
        assertTrue(runCatching{AttachmentProvider.grant(s,m)}.isFailure)
    }
    @Test fun motionDoesNotMoveNavigation(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val a=controller.get()
        try{
            a.prefs.put("motion",true)
            for(dest in listOf("Chats","Settings","History","Saved","Chats")){
                if(dest=="Settings")a.settingsPage() else a.home(dest)
                assertEquals(0f,a.root.translationY,0f)
                assertEquals(1f,a.root.alpha,0f)
                val nav=a.root.getChildAt(a.root.childCount-1) as android.view.ViewGroup
                for(i in 0 until nav.childCount){
                    val tab=nav.getChildAt(i) as android.view.ViewGroup
                    assertEquals(1f,tab.getChildAt(0).scaleX,0f)
                    assertEquals(1f,tab.getChildAt(0).scaleY,0f)
                }
            }
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun appLock(){
        val salt=Keys.bytes(16).b64()
        assertArrayEquals(pinDigest("314159",salt),pinDigest("314159",salt))
        assertFalse(pinDigest("614159",salt).contentEquals(pinDigest("314159",salt)))
    }
}
