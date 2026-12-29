package chat.kox.nativeapp
import android.content.Context
import android.view.View
import android.graphics.*

class TabIcon(c:Context,private val index:Int,tint:Int):View(c){
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{
        style=Paint.Style.STROKE;strokeJoin=Paint.Join.ROUND;strokeWidth=1.8f;strokeCap=Paint.Cap.ROUND;color=tint
    }
    override fun onDraw(canvas:Canvas)=with(canvas){
        scale(width/24f,height/24f)
        when(index){
            0->{
                drawPath(Path().apply{moveTo(7f,4f);lineTo(17f,4f);quadTo(21f,4f,21f,8f);lineTo(21f,13f);quadTo(21f,17f,17f,17f);lineTo(10f,17f);lineTo(4f,21f);lineTo(4f,8f);quadTo(4f,4f,7f,4f)},pen)
                drawLine(9f,10f,16f,10f,pen)
            }
            1->drawPath(Path().apply{moveTo(6f,4f);lineTo(18f,4f);lineTo(18f,21f);lineTo(12f,17f);lineTo(6f,21f);close()},pen)
            2->{drawCircle(12f,12f,8.5f,pen);drawLine(12f,7f,12f,12f,pen);drawLine(12f,12f,16f,14f,pen)}
            else->{
                drawCircle(12f,12f,7.2f,pen);drawCircle(12f,12f,2.7f,pen)
                repeat(8){drawLine(12f,2f,12f,4.6f,pen);rotate(45f,12f,12f)}
            }
        }
    }
}
