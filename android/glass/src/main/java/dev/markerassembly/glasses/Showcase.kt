package dev.markerassembly.glasses

import android.content.res.AssetManager
import android.graphics.*
import dev.markerassembly.HandsetLength
import dev.markerassembly.HandsetMeasurements
import dev.markerassembly.HandsetPoint
import dev.markerassembly.HandsetRotation
import org.json.JSONObject
import kotlin.math.*

private class Surface(val fill:Int, val stroke:Int, val closed:Boolean, val indices:IntArray) {
    var depth=0.0
}

private class Artwork(assets:AssetManager, name:String) {
    val vertices:Array<DoubleArray>
    val faces:Array<Surface>
    val projected:Array<PointF?>
    val depth:DoubleArray
    init {
        val data=assets.open(name).bufferedReader().use { JSONObject(it.readText()) }
        vertices=HandsetMeasurements.readVertices(data)
        val paths=data.getJSONArray("paths")
        faces=Array(paths.length()) { i ->
            val f=paths.getJSONArray(i); val ids=f.getJSONArray(3)
            Surface(f.getInt(0),f.getInt(1),f.getInt(2)==1,IntArray(ids.length()) { ids.getInt(it) })
        }
        projected=arrayOfNulls(vertices.size)
        depth=DoubleArray(vertices.size)
    }
}

class Showcase(assets:AssetManager) {
    private val phone=Artwork(assets,"handset.json")
    private val fish=Artwork(assets,"reef-fish.json")
    private val measurements=HandsetMeasurements(phone.vertices)
    private val dimensionInk=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign=Paint.Align.CENTER; typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    }
    private var dimension="off"
    private var inspectedStep=4
    var rotation=HandsetRotation(0)
        private set
    private val path=Path()
    private val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin=Paint.Join.ROUND; strokeCap=Paint.Cap.ROUND }
    private val replace=PorterDuffXfermode(PorterDuff.Mode.SRC)
    private val farFirst=compareByDescending<Surface> { it.depth }
    private val rackX=doubleArrayOf(-.09,-.07,-.145,.055,.20)
    private val rackY=doubleArrayOf(.14,.045,.018,.135,.115)
    private val spread=DoubleArray(5)
    private var lidCos=1.0
    private var lidSin=0.0
    private val visible=DoubleArray(5) { 1.0 }
    private var fromSpread=spread.copyOf()
    private var fromVisible=visible.copyOf()
    private var untilStep=5
    private var expanded=false
    private var focusCell=false
    private var since=-5000L

    fun setInspection(quarterTurns:Int,dimension:String,step:Int=inspectedStep) {
        rotation=HandsetRotation(quarterTurns)
        this.dimension=if(dimension=="part" || dimension=="all") dimension else "off"
        inspectedStep=step.coerceIn(0,4)
    }

    fun select(scene:String, now:Long) {
        sample(now)
        fromSpread=spread.copyOf(); fromVisible=visible.copyOf()
        untilStep=scene.removePrefix("step").toIntOrNull()?.coerceIn(1,5) ?: 5
        if(scene.startsWith("step")) inspectedStep=untilStep-1
        expanded=scene=="exploded"; focusCell=scene=="battery"; since=now
    }

    private fun projectPart(group:Int,x:Double,y:Double,z:Double,
                            project:(Double,Double,Double,Double)->PointF?):PointF? {
        val s=spread[group]
        val px=(if(group==4) x*lidCos else x)+s*rackX[group]
        val py=y+s*rackY[group]
        val pz=z+(if(group==4) x*lidSin else 0.0)+(1-visible[group])*.074
        return project(rotation.x(px,py),rotation.y(px,py),pz,s*group*.128)
    }
    private fun sample(now:Long) {
        for(i in 0..4) {
            val end=if(i<untilStep && !(focusCell && i==4)) 1.0 else 0.0
            val t=((now-since-i*35)/620.0).coerceIn(0.0,1.0)
            val smooth=t*t*(3-2*t)
            visible[i]=fromVisible[i]+(end-fromVisible[i])*smooth
            val gap=if(expanded || (focusCell && i==3)) 1.0 else 0.0
            spread[i]=fromSpread[i]+(gap-fromSpread[i])*smooth
        }
        lidCos=cos(.72*spread[4]); lidSin=sin(.72*spread[4])
    }

    fun draw(canvas:Canvas, scene:String, now:Long, photo:Boolean, r:DoubleArray,
             project:(Double,Double,Double,Double)->PointF?) {
        val swimming=scene=="fish"
        val mesh=if(swimming) fish else phone
        sample(now)
        val t=(now%120000L)/1000.0
        val yaw=.30*sin(t*2*PI/10); val cy=cos(yaw); val sy=sin(yaw)
        val driftX=.045*sin(t*2*PI/8); val driftY=.016*sin(t*2*PI/6)
        for(i in mesh.vertices.indices) {
            val v=mesh.vertices[i]; val group=v[0].toInt()
            var x=v[1]; var y=v[2]; var z=v[3]
            if(swimming) {
                val tail=((.23-x)/.52).coerceIn(0.0,1.0)
                z+=.070*tail*tail*sin(t*2*PI/1.2+8*x)
                val side=x*sy+z*cy
                x=x*cy-z*sy+driftX; z=side+.055; y+=driftY
                mesh.depth[i]=r[6]*x+r[7]*y-r[8]*z
                mesh.projected[i]=project(x,y,z,0.0)
            } else {
                mesh.projected[i]=if(visible[group]<.018) null else projectPart(group,x,y,z,project)
            }
        }
        if(swimming) {
            for(face in mesh.faces) {
                var sum=0.0
                for(index in face.indices) sum+=mesh.depth[index]
                face.depth=sum/face.indices.size
            }
            mesh.faces.sortWith(farFirst)
        }
        ink.strokeWidth=max(1f,canvas.width*.0028f)
        for(face in mesh.faces) {
            val pts=face.indices
            val first=mesh.projected[pts[0]] ?: continue
            path.rewind(); path.moveTo(first.x,first.y)
            var valid=true
            for(j in 1 until pts.size) {
                val p=mesh.projected[pts[j]]
                if(p==null) { valid=false; break }
                path.lineTo(p.x,p.y)
            }
            if(!valid) continue
            if(face.closed) path.close()
            val group=mesh.vertices[pts[0]][0].toInt()
            val opacity=if(swimming) 1.0 else visible[group]
            if(face.fill>=0) {
                ink.style=Paint.Style.FILL
                val shade=(face.fill*opacity).toInt()
                ink.color=if(photo) Color.argb(shade,0,255,0) else Color.rgb(0,shade,0)
                ink.xfermode=if(photo) replace else null
                canvas.drawPath(path,ink); ink.xfermode=null
            }
            if(face.stroke>0) {
                ink.style=Paint.Style.STROKE
                ink.color=Color.argb((255*opacity).toInt(),0,face.stroke,0)
                canvas.drawPath(path,ink)
            }
        }
        if(!swimming && dimension!="off") {
            val group=when {
                dimension=="all" -> 0
                scene=="battery" -> 3
                scene.startsWith("step") -> untilStep-1
                else -> inspectedStep
            }
            if(visible[group]>=.018) drawLength(canvas,measurements.lengths[group],measurements.label(group,dimension)) { x,y,z ->
                projectPart(group,x,y,z,project)
            }
        }
    }

    /** Section geometry has a cut at x=.055. Its two end walls retain the full frame length. */
    fun drawSectionDimension(canvas:Canvas,project:(Double,Double,Double,Double)->PointF?) {
        if(dimension=="off") return
        val length=measurements.lengths.first()
        val cut=HandsetLength(HandsetPoint(.055,length.start.y,.051),HandsetPoint(.055,length.end.y,.051),.055)
        drawLength(canvas,cut,measurements.label(0,"all")) { x,y,z -> project(x,y,z,0.0) }
    }

    private fun drawLength(canvas:Canvas,length:HandsetLength,label:String,point:(Double,Double,Double)->PointF?) {
        val start=point(length.start.x,length.start.y,length.start.z) ?: return
        val end=point(length.end.x,length.end.y,length.end.z) ?: return
        val rail=length.edgeX+.028
        val z=max(length.start.z,length.end.z)
        val a=point(rail,length.start.y,z) ?: return
        val b=point(rail,length.end.y,z) ?: return
        val dx=b.x-a.x; val dy=b.y-a.y
        val span=hypot(dx,dy)
        if(span<1f || max(a.x,b.x)<0 || min(a.x,b.x)>canvas.width ||
            max(a.y,b.y)<0 || min(a.y,b.y)>canvas.height) return
        var nx=dy/span; var ny=-dx/span
        if(nx*(a.x+b.x-start.x-end.x)+ny*(a.y+b.y-start.y-end.y)<0f) { nx=-nx; ny=-ny }
        val ink=dimensionInk
        val scale=min(canvas.width,canvas.height).toFloat()
        val tick=max(3f,scale*.009f)
        ink.color=Color.GREEN; ink.strokeWidth=max(1.5f,scale*.0045f)
        canvas.drawLine(start.x,start.y,a.x,a.y,ink); canvas.drawLine(end.x,end.y,b.x,b.y,ink)
        canvas.drawLine(a.x,a.y,b.x,b.y,ink)
        for(p in arrayOf(a,b)) canvas.drawLine(p.x-nx*tick,p.y-ny*tick,p.x+nx*tick,p.y+ny*tick,ink)
        canvas.drawCircle(start.x,start.y,ink.strokeWidth,ink); canvas.drawCircle(end.x,end.y,ink.strokeWidth,ink)

        ink.textSize=max(14f,scale*.041f)
        val halfWidth=ink.measureText(label)*.5f+tick
        val halfHeight=(ink.descent()-ink.ascent())*.5f+2f
        val padding=tick+abs(nx)*halfWidth+abs(ny)*halfHeight
        val cx=((a.x+b.x)*.5f+nx*padding).coerceIn(halfWidth,max(halfWidth,canvas.width-halfWidth))
        val cy=((a.y+b.y)*.5f+ny*padding).coerceIn(halfHeight,max(halfHeight,canvas.height-halfHeight))
        ink.color=Color.argb(215,0,0,0)
        canvas.drawRoundRect(cx-halfWidth,cy-halfHeight,cx+halfWidth,cy+halfHeight,tick,tick,ink)
        ink.color=Color.GREEN
        canvas.drawText(label,cx,cy-(ink.descent()+ink.ascent())*.5f,ink)
    }
}
