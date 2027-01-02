package chat.kox.nativeapp
import org.junit.Test
import org.junit.Assert.*

class ProtocolTest {
    @Test fun webCompatiblePair(){
        val rid=uuid()
        val a=Keys.identity().put("rid",rid)
        val b=Keys.identity().put("rid",rid)
        val ab=Keys.pair(a,b.str("pub"))
        val ba=Keys.pair(b,a.str("pub"))
        assertArrayEquals(ab,ba)
        val text="Welcome · வணக்கம்"
        val enc=Keys.seal(ab,"profile",obj("name" to text))
        assertEquals(text,(Keys.open(ba,"profile",enc) as J).str("name"))
        assertTrue(runCatching{ Keys.open(ba,"name",enc) }.isFailure)
    }
    @Test fun fileChunks(){
        val k=Keys.bytes(32)
        val data=Keys.bytes(2097152)
        val b=Keys.crypt(k,"file:id:0",data,true)
        assertArrayEquals(data,Keys.crypt(k,"file:id:0",b,false))
        assertTrue(runCatching{Keys.crypt(k,"file:id:1",b,false)}.isFailure)
        assertTrue(runCatching{fileName("run.EXE ")}.isFailure)
        assertTrue(runCatching{fileName("photo.apk")}.isFailure)
        assertEquals("hello.txt",fileName("../hello.txt"))
    }
    @Test fun verifiesMessage(){
        val s=obj("id" to uuid(),"rid" to uuid(),"raw" to Keys.bytes(32).b64())
        val d=obj("mid" to uuid(),"text" to "Hi")
        val m=obj("payload" to Api().encode(s,d),"sender" to s.str("id"),"client_id" to d.str("mid"))
        assertEquals("Hi",Api().decode(s,m).str("text"))
        m.put("client_id",uuid())
        assertTrue(runCatching{Api().decode(s,m)}.isFailure)
    }
    @Test fun transferAndDailyKeys(){
        val a=Keys.identity();val b=Keys.identity()
        val ktc=transferCode(a.str("pub"));val mcc=transferCode(b.str("pub"))
        assertEquals(10,ktc.length)
        val one=transferKey(a,b.str("pub"),ktc,mcc)
        val two=transferKey(b,a.str("pub"),ktc,mcc)
        assertArrayEquals(one,two)
        val wire=Keys.crypt(one,"s0","test".bytes(),true)
        assertArrayEquals("test".bytes(),Keys.crypt(two,"s0",wire,false))
        assertTrue(runCatching{Keys.crypt(two,"r0",wire,false)}.isFailure)
        val s=obj("id" to uuid(),"rid" to uuid(),"raw" to Keys.bytes(32).b64(),"daily" to true)
        val body=Api().encode(s,obj("text" to "test"))
        assertTrue(body.startsWith("KOXdayV1"))
        val m=obj("sender" to s.str("id"),"payload" to body)
        assertEquals("test",Api().decode(s,m).str("text"))
        assertTrue(runCatching{Api().decode(s,m.put("payload","KOXdayV100000001"+body.drop(16)))}.isFailure)
    }
}
