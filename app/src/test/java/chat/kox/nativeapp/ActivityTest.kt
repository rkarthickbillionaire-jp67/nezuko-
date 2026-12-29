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
            assertEquals("hello",db.list("stars").single().str("text"))
            db.message(rid,m.put("star",false))
            assertTrue(db.list("stars").isEmpty())
            db.reset()
            assertTrue(db.list(rid).isEmpty())
            assertNull(db.get("rooms",rid))
        }
    }
    @Test fun dateAndPrivacy(){
        val today=LocalDate.of(2026,12,29)
        assertEquals(23,ageOf("2002-12-30",today))
        assertNull(ageOf("2001-02-29",today))
        assertNull(ageOf("2027-01-01",today))
        val card=Api().card(obj("name" to "Test","dob" to "2000-01-01","photo" to "hidden"))
        assertFalse(card.has("dob"))
        assertEquals("",card.str("photo"))
    }
}
