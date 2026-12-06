package dev.markerassembly.glasses

import android.graphics.PointF
import kotlin.math.*

/** The returned point is scratch storage. Mesh renderers copy it into their vertex buffers. */
fun interface MeshProjection {
    fun map(x:Double,y:Double,z:Double):PointF?
}

// Compose board, camera and calibrated display coordinates once per draw. Only the
// perspective division depends on vertex depth. This path also serves composite stills.
internal fun meshProjection(p:Pose,width:Int,height:Int,scale:Double,baseZ:Double,pivotZ:Double,
                            toward:Double,photoFocal:Double?,alignment:List<Double>?,
                            fit:DepthAlignment?,eyeX:Double,eyeY:Double):MeshProjection {
    val r=p.r; val t=p.t
    val pivotDepth=t[2]+r[8]*pivotZ
    if(pivotDepth<=.05) return MeshProjection { _,_,_ -> null }
    val pull=toward/pivotDepth
    val tx=t[0]+r[2]*baseZ-(t[0]+r[2]*pivotZ)*pull
    val ty=t[1]+r[5]*baseZ-(t[1]+r[5]*pivotZ)*pull
    val tz=t[2]+r[8]*baseZ-toward
    val optical=photoFocal==null && alignment!=null
    val focal=photoFocal ?: hypot(width.toDouble(),height.toDouble())/(2*tan(Math.toRadians(15.0)))
    val weight=if(optical && p.bank>0 && fit!=null) fit.weight(t[2]) else 0.0
    val xx=if(optical) width*alignment[0] else focal
    val xy=if(optical) width*alignment[2] else 0.0
    val yx=if(optical) height*alignment[1] else 0.0
    val yy=if(optical) height*alignment[3] else focal
    val cx=if(optical) width*(alignment[4]+(if(p.bank>0) eyeX+(fit?.dx(weight) ?: 0.0) else 0.0))
        else (width-(if(photoFocal!=null) 1 else 0))*.5
    val cy=if(optical) height*(alignment[5]+(if(p.bank>0) eyeY+(fit?.dy(weight) ?: 0.0) else 0.0))
        else (height-(if(photoFocal!=null) 1 else 0))*.5
    val ax=(xx*r[0]+xy*r[3])*scale; val bx=(xx*r[1]+xy*r[4])*scale
    val ex=-(xx*r[2]+xy*r[5])*scale; val ox=xx*tx+xy*ty
    val ay=(yx*r[0]+yy*r[3])*scale; val by=(yx*r[1]+yy*r[4])*scale
    val ey=-(yx*r[2]+yy*r[5])*scale; val oy=yx*tx+yy*ty
    val az=r[6]*scale; val bz=r[7]*scale; val ez=-r[8]*scale
    val point=PointF()
    return MeshProjection { x,y,z ->
        val d=az*x+bz*y+ez*z+tz
        if(d<=.05) null else {
            point.set((cx+(ax*x+bx*y+ex*z+ox)/d).toFloat(),(cy+(ay*x+by*y+ey*z+oy)/d).toFloat())
            point
        }
    }
}
