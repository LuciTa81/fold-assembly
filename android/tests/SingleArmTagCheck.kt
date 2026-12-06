import dev.markerassembly.glasses.Pose
import dev.markerassembly.glasses.singleBoardTag
import org.opencv.core.Point
import org.opencv.core.Point3
import kotlin.math.*

fun main() {
    val angle=.34; val c=cos(angle); val s=sin(angle)
    val last=Pose(doubleArrayOf(1.0,0.0,0.0,0.0,c,-s,0.0,s,c),doubleArrayOf(.04,-.09,3.0),4,25,33)
    last.inspection=177
    val focal=580.0
    for(side in listOf(false,true)) for(i in 0..3) {
        val h=if(side) .071 else .102
        val cx=(if(side) .365 else .34)*(if(i==0 || i==3) -1 else 1)
        val cy=(if(side) .12 else .34)*(if(i<2) -1 else 1)
        val obj=listOf(-h to -h,h to -h,h to h,-h to h).map { (x,y) -> Point3(cx+x,cy+y,0.0) }
        fun image(tx:Double,ty:Double,tz:Double)=obj.map { p ->
            val depth=tz+s*p.y
            Point(239.5+focal*(tx+p.x)/depth,319.5+focal*(ty+c*p.y)/depth)
        }
        val pixels=image(.13,-.12,2.89)
        fun fit(age:Long, pts:List<Point> = pixels, prior:Pose = last)=
            singleBoardTag(prior,age,480,640,focal,obj,pts)
        val fit=checkNotNull(fit(1100))
        check(fit.r.contentEquals(last.r) && fit.tags==1 && fit.bank==25 && fit.control==null && fit.inspection==null)
        for((actual,expected) in fit.t.zip(listOf(.13,-.12,2.89))) check(abs(actual-expected)<1e-9)
        val quantized=pixels.map { p -> Point(round(p.x),round(p.y)) }
        check(abs(checkNotNull(fit(310,quantized)).t[2]-2.89)<.09)
        check(fit(1101)==null && fit(-1)==null && fit(300,prior=fit)==null)
        check(fit(300,image(1.8,-.12,2.89))==null && fit(300,image(.13,-.12,1.5))==null)
        val warped=pixels.mapIndexed { j,p -> if(j==0) Point(p.x+9,p.y+12) else p }
        check(fit(300,warped)==null)
    }
    println("PASS: all eight arm tags, quantized corners, translation, fixed orientation, command suppression, original deadline and outliers")
}
