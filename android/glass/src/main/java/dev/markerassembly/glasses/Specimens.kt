package dev.markerassembly.glasses

import android.content.res.AssetManager
import android.graphics.*
import java.nio.ByteBuffer
import java.util.Arrays
import kotlin.math.*

/** Indexed triangles, source UVs and sampled vertex poses. One draw call per model. */
private class Specimen(assets:AssetManager, name:String) {
    private val bytes=ByteBuffer.wrap(assets.open("$name.rkm").use { it.readBytes() })
    private val magic=bytes.int.also { require(it==0x524b4d31) }
    val count=bytes.int
    val triangles=bytes.int
    val frames=bytes.int
    val duration=bytes.float
    val group=ByteArray(count).also { bytes.get(it) }
    val uv=FloatArray(count*2)
    val indices=ShortArray(triangles*3)
    val positions:FloatArray
    val skin:Bitmap
    init {
        require(count in 3..32767 && triangles>0 && frames>0 && duration>0)
        for(i in uv.indices) uv[i]=bytes.float
        for(i in indices.indices) indices[i]=bytes.short
        positions=FloatArray(frames*3*count)
        bytes.asFloatBuffer().get(positions)
        skin=if(name=="mosi") assets.open("mosi-skin.png").use { BitmapFactory.decodeStream(it) }
             else Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        for(i in 0 until count) {
            uv[2*i]*=skin.width
            uv[2*i+1]=(1f-uv[2*i+1])*skin.height
        }
    }
    val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        shader=BitmapShader(skin,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT)
    }
    val xy=FloatArray(count*2)
    val coords=FloatArray(count*3)
    val depth=FloatArray(count)
    val normals=FloatArray(count*3)
    val shades=IntArray(count)
    val order=LongArray(triangles)
    val sorted=ShortArray(triangles*3)
}

internal fun entryView(p: Pose, restPivotZ: Double): DoubleArray {
    val r = p.r
    // Look at the elevated centre of the animal from the entry camera.
    val x = p.t[0] + r[2]*restPivotZ
    val y = p.t[1] + r[5]*restPivotZ
    val z = p.t[2] + r[8]*restPivotZ
    if (z <= .05) return r
    val yz = hypot(y,z)
    val range = hypot(x,yz)
    val forward = doubleArrayOf(x/range,y/range,z/range)
    val down = doubleArrayOf(0.0,z/yz,-y/yz)
    val right = doubleArrayOf(yz/range,-forward[0]*y/yz,-forward[0]*z/yz)
    val axes = arrayOf(right,down,forward)
    return DoubleArray(9) { i ->
        val axis = axes[i/3]
        val k = i%3
        axis[0]*r[k] + axis[1]*r[3+k] + axis[2]*r[6+k]
    }
}

class Specimens(private val assets:AssetManager) {
    private val armScale = 1.45
    private val armBaseHeight = .10 // Fraction of the phone marker board's side.
    private val arm by lazy { Specimen(assets,"robot") }
    private val shark by lazy { Specimen(assets,"mosi") }
    private val level=FloatArray(5)
    private val sourceLevel=FloatArray(5)
    private var rack=0f
    private var sourceRack=0f
    private var entered=0L
    private var step=1
    private var exploded=false
    private var robotActive=false
    private var armAngle=0.0
    val armDegrees get() = (Math.toDegrees(armAngle).roundToInt()%360+360)%360
    fun rotateArm(delta:Double) { if(delta.isFinite()) armAngle=(armAngle+delta)%(2*PI) }
    private var swimReference: DoubleArray? = null
    // Entry pose fitted to the silhouette in the wearer's Fold-AR reference still.
    private val swimRoll = Math.toRadians(30.0)-.46
    private val rollCos = cos(swimRoll)
    private val rollSin = sin(swimRoll)
    private val screenCos=cos(Math.toRadians(46.0))
    private val screenSin=sin(Math.toRadians(46.0))
    fun select(key:String,now:Long) {
        swimReference = null
        if(!key.startsWith("arm")) { robotActive=false; entered=now; return }
        if(robotActive) sample(now) else {
            level.fill(0f); rack=0f
        }
        level.copyInto(sourceLevel); sourceRack=rack; entered=now
        exploded=key=="arm-open"; step=key.last().digitToIntOrNull() ?: 5
        robotActive=true
    }
    private fun sample(now:Long) {
        val time=((now-entered)/720f).coerceIn(0f,1f)
        val smooth=time*time*(3-2*time)
        for(i in 0..4) {
            val end=if(i<step) 1f else 0f
            level[i]=sourceLevel[i]+(end-sourceLevel[i])*smooth
        }
        rack=sourceRack+((if(exploded) 1f else 0f)-sourceRack)*smooth
    }


    @JvmOverloads fun draw(c:Canvas,key:String,now:Long,photo:Boolean,p:Pose,restPivotZ:Double,project:MeshProjection,boardPose:Pose=p) {
        val r = p.r
        val cameraDistance = p.t[2]
        val fish=key=="mosi"
        val m=if(fish) shark else arm
        // Store one board-to-camera rotation on entry so the animal stays anchored
        // when the wearer subsequently moves. Optical-flow-only poses may draw but never set it.
        val basis = if (fish) swimReference ?: entryView(boardPose,restPivotZ) else r
        if (fish && swimReference == null && p.tags >= 2) { swimReference = basis.copyOf(); entered=now }
        sample(now)
        val age=(now-entered).coerceAtLeast(0L)/1000.0
        val time=if(fish) age+m.duration*.375 else if(step==5 && !exploded) (age-.8).coerceAtLeast(0.0) else 0.0
        val f=(time%m.duration)/m.duration*m.frames
        val f0=f.toInt(); val mix=(f-f0).toFloat()
        val ia=f0*m.count*3; val ib=((f0+1)%m.frames)*m.count*3
        val yaw=if(fish) Math.toRadians(28.0)+.07*sin(2*PI*age/13) else 0.0
        val co=cos(yaw); val si=sin(yaw)
        val drift=if(fish) .046*sin(2*PI*age/11) else 0.0
        val frontal=(1.0-hypot(r[2],r[5])/.76).coerceIn(0.0,1.0)
        val mountY = -armBaseHeight * .68 * frontal
        // Ease into a parallel projection for the exploded diagram. A face-on
        // view also uses it so perspective doesn't exaggerate the raised wrist.
        val remaining = 1.0 - rack
        val drafting = 1.0 - (1.0 - frontal) * remaining * remaining * remaining
        val mount = if (!fish && drafting > 0.0) project.map(0.0,mountY,armBaseHeight)?.let { PointF(it.x,it.y) } else null
        val diagramDepth = cameraDistance + r[7]*mountY - r[8]*armBaseHeight + .32*rack
        val xyz=m.coords
        val armCos=cos(armAngle); val armSin=sin(armAngle)
        for(i in 0 until m.count) {
            val g=m.group[i].toInt(); val j=i*3
            if(!fish && level[g]<.012f) {m.depth[i]=Float.NaN;continue}
            for(k in j..j+2) xyz[k]=m.positions[ia+k]+mix*(m.positions[ib+k]-m.positions[ia+k])
            var x=xyz[j].toDouble();var y=xyz[j+1].toDouble();var z=xyz[j+2].toDouble()
            if(fish) {
                val bodyDown = y * rollCos + z * rollSin
                val rolledZ = -y * rollSin + z * rollCos
                val bodyRight = x * co - rolledZ * si + drift
                val right = bodyRight * screenCos - bodyDown * screenSin
                val down = bodyRight * screenSin + bodyDown * screenCos
                val toward = x * si + rolledZ * co
                // Undo the entry camera rotation. Positive model Z points out of the board.
                x = basis[0]*right + basis[3]*down - basis[6]*toward
                y = basis[1]*right + basis[4]*down - basis[7]*toward
                z = -basis[2]*right - basis[5]*down + basis[8]*toward
                xyz[j] = x.toFloat(); xyz[j+1] = y.toFloat(); xyz[j+2] = z.toFloat()
            } else {
                if (g>0 && armAngle!=0.0) {
                    val jointX=(.012-.055)*2.45 // OpenMANIPULATOR-X joint1 in baked mesh coordinates.
                    val dx=x-jointX
                    x=jointX+dx*armCos-y*armSin
                    y=dx*armSin+y*armCos
                    xyz[j]=x.toFloat(); xyz[j+1]=y.toFloat()
                }
                x = x * armScale + rack*g*.067
                y = y * armScale - rack*g*.040
                z = armBaseHeight + (z + (1-level[g])*.080) * armScale + rack*g*.105
                // Also show the raised mounting point when looking straight down.
                y -= z * .68 * frontal
            }
            val pt=project.map(x,y,z)
            if(pt==null){m.depth[i]=Float.NaN;continue}
            m.depth[i]=(r[6]*x+r[7]*y-r[8]*z).toFloat()
            if (mount != null && diagramDepth > .05) {
                val blend = (1 + drafting * ((cameraDistance + m.depth[i])/diagramDepth - 1)).toFloat()
                m.xy[i*2] = mount.x + (pt.x - mount.x) * blend
                m.xy[i*2+1] = mount.y + (pt.y - mount.y) * blend
            } else {
                m.xy[i*2]=pt.x; m.xy[i*2+1]=pt.y
            }
        }
        Arrays.fill(m.normals,0f)
        var used=0
        for(tri in 0 until m.triangles) {
            val t=tri*3;val a=m.indices[t].toInt();val b=m.indices[t+1].toInt();val d=m.indices[t+2].toInt()
            val depth=m.depth[a]+m.depth[b]+m.depth[d]
            if(!depth.isFinite()) continue
            val pa=a*3;val pb=b*3;val pd=d*3
            val ax=xyz[pb]-xyz[pa];val ay=xyz[pb+1]-xyz[pa+1];val az=xyz[pb+2]-xyz[pa+2]
            val bx=xyz[pd]-xyz[pa];val by=xyz[pd+1]-xyz[pa+1];val bz=xyz[pd+2]-xyz[pa+2]
            val nx=ay*bz-az*by;val ny=az*bx-ax*bz;val nz=ax*by-ay*bx
            for(k in t..t+2) {
                val p=m.indices[k]*3
                m.normals[p]+=nx;m.normals[p+1]+=ny;m.normals[p+2]+=nz
            }
            m.order[used++]=((-depth*1_000_000).toLong() shl 32) or tri.toLong()
        }
        if(used==0) return
        Arrays.sort(m.order,0,used)
        for(i in 0 until used) {
            val t=m.order[i].toInt()*3
            for(k in 0..2) m.sorted[i*3+k]=m.indices[t+k]
        }
        // Light the animal from above-left in its starting view.
        val lightX = if (fish) -.36*basis[0] - .52*basis[3] - .77*basis[6] else -.36
        val lightY = if (fish) -.36*basis[1] - .52*basis[4] - .77*basis[7] else -.52
        val lightZ = if (fish)  .36*basis[2] + .52*basis[5] + .77*basis[8] else .77
        for(i in 0 until m.count) {
            if(!m.depth[i].isFinite()) continue
            val j=i*3;val nx=m.normals[j];val ny=m.normals[j+1];val nz=m.normals[j+2]
            val inv=1f/sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(1e-12f)
            val diffuse=((lightX*nx+lightY*ny+lightZ*nz)*inv).coerceIn(-1.0,1.0)
            val rim=1.0-abs((nx*r[6]+ny*r[7]-nz*r[8])*inv).coerceAtMost(1.0)
            val shade=if(fish) (197+35*diffuse+20*rim).toInt()
                else (90+91*diffuse+59*rim*rim).toInt().coerceIn(29,250)
            val opacity=if(fish) 1f else level[m.group[i].toInt()]
            m.shades[i]=Color.argb(if(photo) (opacity*235).toInt() else 255,0,(shade*opacity).toInt(),0)
        }
        c.drawVertices(Canvas.VertexMode.TRIANGLES,m.xy.size,m.xy,0,m.uv,0,m.shades,0,m.sorted,0,used*3,m.paint)
    }
}
