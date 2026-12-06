package dev.markerassembly.glasses

import androidx.camera.core.ImageProxy
import android.os.SystemClock
import dev.markerassembly.HandsetScene
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.objdetect.ArucoDetector
import org.opencv.objdetect.DetectorParameters
import org.opencv.objdetect.Objdetect
import org.opencv.video.Video
import kotlin.math.*

data class Pose(val r: DoubleArray, val t: DoubleArray, val tags: Int, val bank: Int, val control: Int? = null) {
    var inspection: Int? = null
}

/** A single decoded tag may update translation briefly after a multi-tag observation. */
internal fun singleBoardTag(last: Pose, age: Long, width: Int, height: Int, focal: Double,
                          obj: List<Point3>, pixels: List<Point>): Pose? {
    if(age !in 0..1100 || last.tags<2 || obj.size!=4 || pixels.size!=4 || !focal.isFinite() || focal<=0) return null
    val edge=pixels.indices.sumOf { i ->
        val next=pixels[(i+1)%4]; hypot(next.x-pixels[i].x,next.y-pixels[i].y)
    }/4
    if(edge<8) return null
    val pose=fitTranslation(last,width,height,focal,obj,pixels,1,(edge*.06).coerceIn(1.8,3.0),3.0) ?: return null
    val motion=age/1000.0
    return pose.takeIf {
        abs(it.t[2]-last.t[2])<=last.t[2]*(.12+.25*motion) &&
        hypot(it.t[0]-last.t[0],it.t[1]-last.t[1])<=last.t[2]*(.08+.23*motion)
    }
}

/** Keep the last tilt only while that rotation still explains the observed image corners. */
private fun fitTranslation(last:Pose,width:Int,height:Int,focal:Double,obj:List<Point3>,pixels:List<Point>,
                           tags:Int,maxError:Double,rmsLimit:Double):Pose? {
    val r=last.r
    val size=obj.size
    val u=DoubleArray(size); val v=DoubleArray(size); val a=DoubleArray(size); val b=DoubleArray(size)
    for(i in obj.indices) {
        val x=obj[i].x; val y=obj[i].y
        u[i]=(pixels[i].x-(width-1)*.5)/focal
        v[i]=(pixels[i].y-(height-1)*.5)/focal
        val rz=r[6]*x+r[7]*y
        a[i]=u[i]*rz-(r[0]*x+r[1]*y)
        b[i]=v[i]*rz-(r[3]*x+r[4]*y)
    }
    // tx = a + u*tz and ty = b + v*tz. Centering eliminates both offsets.
    val mu=u.average(); val mv=v.average()
    var covariance=0.0; var variance=0.0
    for(i in obj.indices) {
        covariance+=(u[i]-mu)*a[i]+(v[i]-mv)*b[i]
        variance+=(u[i]-mu)*(u[i]-mu)+(v[i]-mv)*(v[i]-mv)
    }
    if(variance<1e-10) return null
    val z=-covariance/variance
    val x=a.average()+mu*z; val y=b.average()+mv*z
    if(!x.isFinite() || !y.isFinite() || !z.isFinite() || z<=.2) return null
    var errorSq=0.0
    for(i in obj.indices) {
        val p=obj[i]
        val d=r[6]*p.x+r[7]*p.y+z
        if(d<=.05) return null
        val du=(r[0]*p.x+r[1]*p.y+x)/d-u[i]
        val dv=(r[3]*p.x+r[4]*p.y+y)/d-v[i]
        val e=(du*du+dv*dv)*focal*focal
        if(e>maxError*maxError) return null
        errorSq+=e
    }
    return if(errorSq<=size*rmsLimit*rmsLimit) Pose(r,doubleArrayOf(x,y,z),tags,last.bank) else null
}

class BoardTracker {
    private val detector = ArucoDetector(Objdetect.getPredefinedDictionary(Objdetect.DICT_4X4_250),
        DetectorParameters().apply {
            set_minMarkerDistanceRate(.05)
            set_adaptiveThreshConstant(13.0)
            set_cornerRefinementMethod(Objdetect.CORNER_REFINE_SUBPIX)
            set_cornerRefinementWinSize(3)
            set_cornerRefinementMinAccuracy(.025)
        })
    private val cx = doubleArrayOf(-.345, .345, .345, -.345)
    private val cy = doubleArrayOf(-.15375, -.15375, .15375, .15375)
    private val cornerX = intArrayOf(-1, 1, 1, -1)
    private val cornerY = intArrayOf(-1, -1, 1, 1)
    private var luma=ByteArray(0)
    private var rowBuffer=ByteArray(0)
    private val reference = Mat()
    private var referencePixels = emptyList<Point>()
    private var referenceObject = emptyList<Point3>()
    private var referenceBank = -1
    private var referenceTime = 0L
    private var referenceFocal = 0.0
    private var referencePose: Pose? = null
    // Pixel positions at the last physical move. Never slide this reference forward
    // while holding: a slow real movement must eventually cross the noise floor.
    private var stillPose:Pose?=null
    private val stillCorners=mutableMapOf<Int,List<Point>>()
    private val meanCorners=mutableMapOf<Int,List<Point>>()
    private var fullSamples=0
    private var uncertainSince:Long?=null
    private val armBanks = (HandsetScene.armSteps + HandsetScene.ARM_OPEN).map { it.bank }

    private fun bankOf(id: Int): Int? = when (id) {
        in 224..247 -> armBanks[(id-224)/4]
        in 48..51 -> HandsetScene.FRAME.bank
        in 0..3 -> 0
        else -> HandsetScene.forBank(id/4)?.bank
    }

    fun close() { reference.release() }

    fun track(frame: ImageProxy, focalPixels: Double): Pose? {
        val w = frame.width
        val h = frame.height
        val plane = frame.planes[0]
        val buffer = plane.buffer.duplicate()
        val start = buffer.position()
        val stride = plane.pixelStride
        if(luma.size!=w*h) luma=ByteArray(w*h)
        val data=luma
        if(stride>1 && rowBuffer.size!=(w-1)*stride+1) rowBuffer=ByteArray((w-1)*stride+1)
        if (stride==1 && plane.rowStride==w) buffer.get(data) else for (i in 0 until h) {
            buffer.position(start + i * plane.rowStride)
            if (stride == 1) buffer.get(data, i*w, w) else {
                buffer.get(rowBuffer)
                for (j in 0 until w) data[i*w+j] = rowBuffer[j*stride]
            }
        }
        val gray = Mat(h,w,CvType.CV_8UC1)
        val upright = Mat()
        try {
            gray.put(0,0,data)
            val rotation = when (frame.imageInfo.rotationDegrees) {
                90 -> Core.ROTATE_90_CLOCKWISE
                180 -> Core.ROTATE_180
                270 -> Core.ROTATE_90_COUNTERCLOCKWISE
                else -> return estimate(gray,focalPixels)
            }
            Core.rotate(gray,upright,rotation)
            return estimate(upright,focalPixels)
        } finally { gray.release(); upright.release() }
    }

    fun estimate(image: Mat, focal: Double, now:Long=SystemClock.elapsedRealtime()): Pose? {
        val corners = mutableListOf<Mat>()
        val ids = Mat()
        try {
            detector.detectMarkers(image,corners,ids)
            val boardIds = (0 until ids.rows()).map { ids.get(it,0)[0].toInt() }
            val banks=boardIds.distinct().groupBy(::bankOf).filterKeys { it!=null }
            val bank=banks.maxWithOrNull(compareBy<Map.Entry<Int?,List<Int>>> { it.value.size }
                .thenBy { it.key==referenceBank })?.key ?: return followCorners(image,focal,now)
            val phone=bank>0
            val seen = mutableSetOf<Int>()
            val obj = mutableListOf<Point3>()
            val points = mutableListOf<Point>()
            for (i in 0 until ids.rows()) {
                val marker = boardIds[i]
                if (bankOf(marker)!=bank || !seen.add(marker)) continue
                val side = marker in 224..247 || marker in 48..51
                val id = marker % 4
                val x = if (side) .365*cornerX[id] else if (phone) .34*cornerX[id] else cx[id]
                val y = if (side) .12*cornerY[id] else if (phone) .34*cornerY[id] else cy[id]
                val half = if (side) .071 else if (phone) .102 else .06
                for (j in 0..3) {
                    val uv = corners[i].get(0,j)
                    points += Point(uv[0],uv[1])
                    obj += Point3(x+half*cornerX[j],y+half*cornerY[j],0.0)
                }
            }
            if (seen.size < 2) {
                if(bank!=referenceBank || bank==0 || focal!=referenceFocal ||
                    image.cols()!=reference.cols() || image.rows()!=reference.rows()) return followCorners(image,focal,now)
                if(banks.size>1 && now-referenceTime>220) return null
                return singleBoardTag(referencePose ?: return null,now-referenceTime,image.cols(),image.rows(),focal,obj,points)
            }
            val nearby=referencePose?.takeIf { bank==referenceBank && now-referenceTime in 0..450 &&
                focal==referenceFocal && image.size()==reference.size() }
            val held=if(nearby!=null && stillPose?.bank==bank &&
                sameImagePosition(seen,points,now)) stillPose?.copy(tags=seen.size) else null
            var pose=held ?: solve(image,focal,obj,points,seen.size,bank,nearby)
                ?: return if(bank==referenceBank) followCorners(image,focal,now) else null
            if(held==null) {
                stillPose=pose; stillCorners.clear(); meanCorners.clear(); fullSamples=0; uncertainSince=null
            }
            if(seen.any { it !in stillCorners }) { meanCorners.clear(); fullSamples=0 }
            seen.forEachIndexed { n,id -> stillCorners.getOrPut(id) { points.subList(n*4,n*4+4).toList() } }
            // The first decoded frame can have a systematic tilt error. Refine once
            // from several observations of the whole board, while keeping motion gates fixed.
            if(seen.size==stillCorners.size && seen.size>=4 && fullSamples<6) {
                fullSamples++
                seen.forEachIndexed { n,id ->
                    meanCorners[id]=List(4) { k ->
                        val cur=points[n*4+k]; val prev=meanCorners[id]?.get(k) ?: cur
                        Point(prev.x+(cur.x-prev.x)/fullSamples,prev.y+(cur.y-prev.y)/fullSamples)
                    }
                }
                if(fullSamples==6) {
                    val averaged=seen.flatMap { meanCorners.getValue(it) }
                    solve(image,focal,obj,averaged,seen.size,bank,null)?.let {
                        pose=it; stillPose=it; stillCorners.putAll(meanCorners)
                    }
                }
            }
            val r=pose.r; val t=pose.t
            image.copyTo(reference)
            referencePixels=points; referenceObject=obj; referenceBank=bank
            referenceTime=now; referenceFocal=focal; referencePose=pose
            // Control tags belong at the top or bottom centre of this board.
            val control = boardIds.indices.filter { i ->
                if(!phone || boardIds[i] !in 20..37) return@filter false
                val x=(0..3).sumOf { corners[i].get(0,it)[0] } / 4
                val y=(0..3).sumOf { corners[i].get(0,it)[1] } / 4
                listOf(-.32,.32).any { cy ->
                    val d=t[2]+r[7]*cy
                    val px=(image.cols()-1)*.5+focal*(t[0]+r[1]*cy)/d
                    val py=(image.rows()-1)*.5+focal*(t[1]+r[4]*cy)/d
                    d>0 && hypot(x-px,y-py) < max(5.0,.08*focal/d)
                }
            }.map { boardIds[it] }.distinct().singleOrNull()
            // Offline controls are deliberately duplicated in two slots on the board.
            // Repeated sightings of one stray marker must never change an inspection.
            fun inSlot(i:Int,bx:Double,by:Double):Boolean {
                val d=t[2]+r[6]*bx+r[7]*by
                if(d<=0) return false
                val px=(image.cols()-1)*.5+focal*(t[0]+r[0]*bx+r[1]*by)/d
                val py=(image.rows()-1)*.5+focal*(t[1]+r[3]*bx+r[4]*by)/d
                val x=(0..3).sumOf { corners[i].get(0,it)[0] }*.25
                val y=(0..3).sumOf { corners[i].get(0,it)[1] }*.25
                return hypot(px-x,py-y)<max(4.0,.065*focal/d)
            }
            val candidates=boardIds.indices.filter { boardIds[it] in dev.markerassembly.InspectionCode.FIRST..dev.markerassembly.InspectionCode.LAST }
            val inspection=if(phone && candidates.size>=2) candidates.groupBy { boardIds[it] }.entries.singleOrNull { (_,hits) ->
                fun pair(x:Double,y:Double)=hits.any { inSlot(it,-x,y) } && hits.any { inSlot(it,x,y) }
                hits.size>=2 && (pair(.365,-.105) || pair(.176,-.34))
            }?.key else null
            return pose.copy(control=control).also { it.inspection=inspection }
        } finally {
            corners.forEach { it.release() }
            ids.release()
        }
    }

    private fun sameImagePosition(ids:Set<Int>,points:List<Point>,now:Long):Boolean {
        var count=0; var good=0
        var dxTotal=0.0; var dyTotal=0.0; var largestShift=0.0
        ids.forEachIndexed { n,id ->
            val old=stillCorners[id] ?: return@forEachIndexed
            var cx=0.0; var cy=0.0; var squared=0.0
            for(i in 0..3) {
                val p=points[n*4+i]
                val dx=p.x-old[i].x; val dy=p.y-old[i].y
                squared+=dx*dx+dy*dy; cx+=dx; cy+=dy
            }
            count++
            largestShift=max(largestShift,hypot(cx,cy)*.25)
            if(squared<4*2.25*2.25 && hypot(cx,cy)<4*2.0) {
                good++; dxTotal+=cx*.25; dyTotal+=cy*.25
            }
        }
        if(good>=2 && good*2>=ids.size && good>=count-count/4 && hypot(dxTotal,dyTotal)<good*1.40) {
            uncertainSince=null
            return true
        }
        // Require a second observation for borderline displacements. A clear
        // movement or a different set of uncorroborated tags is accepted at once.
        if(count<2 || count*2<ids.size || largestShift>3.0) return false
        val since=uncertainSince
        if(since==null) uncertainSince=now
        return since==null || now-since<45
    }

    private fun followCorners(image:Mat, focal:Double, now:Long):Pose? {
        if(referenceBank<0 || now-referenceTime !in 0..220 || focal!=referenceFocal ||
            image.rows()!=reference.rows() || image.cols()!=reference.cols()) return null
        val before=MatOfPoint2f(); val after=MatOfPoint2f(); val back=MatOfPoint2f()
        val forwardStatus=MatOfByte(); val backStatus=MatOfByte()
        val errors=MatOfFloat(); val backErrors=MatOfFloat()
        try {
            before.fromList(referencePixels)
            val window=Size(15.0,15.0)
            Video.calcOpticalFlowPyrLK(reference,image,before,after,forwardStatus,errors,window,2)
            Video.calcOpticalFlowPyrLK(image,reference,after,back,backStatus,backErrors,window,2)
            val valid=forwardStatus.toArray(); val returned=backStatus.toArray()
            val err=errors.toArray(); val next=after.toArray(); val reverse=back.toArray()
            val keep=referencePixels.indices.filter { i ->
                val a=referencePixels[i]; val b=next[i]
                valid[i].toInt()!=0 && returned[i].toInt()!=0 && err[i]<18 &&
                    b.x>=0 && b.x<image.cols() && b.y>=0 && b.y<image.rows() &&
                    hypot(reverse[i].x-a.x,reverse[i].y-a.y)<1.2
            }
            if(keep.size<6 || keep.groupBy { it/4 }.count { it.value.size>=2 }<2) return null
            // A tracked image never renews the reference or issues an optical command.
            return solve(image,focal,keep.map { referenceObject[it] },keep.map { next[it] },0,referenceBank,referencePose)
        } finally { listOf(before,after,back,forwardStatus,backStatus,errors,backErrors).forEach { it.release() } }
    }

    private fun solve(image:Mat,focal:Double,obj:List<Point3>,points:List<Point>,tags:Int,bank:Int,prior:Pose?):Pose? {
        if(prior!=null) {
            val sparse=tags<=2
            val constrained=fitTranslation(prior,image.cols(),image.rows(),focal,obj,points,tags,
                if(sparse) 2.5 else 1.85,if(sparse) 1.15 else .85)
            if(constrained!=null) return constrained
        }
        val camera=Mat.eye(3,3,CvType.CV_64F); val distortion=MatOfDouble()
        val objectPts=MatOfPoint3f(); val imagePts=MatOfPoint2f()
        val rotation=Mat(); val translation=Mat(); val matrix=Mat(); val projected=MatOfPoint2f()
        try {
            camera.put(0,0,focal); camera.put(1,1,focal)
            camera.put(0,2,(image.cols()-1)*.5); camera.put(1,2,(image.rows()-1)*.5)
            objectPts.fromList(obj); imagePts.fromList(points)
            // Coplanar corners can admit two similar tilts. Start nearby solves on
            // the last measured branch; a large real move gets a fresh initialization.
            val usePrior=prior!=null && obj.indices.all { i ->
                val a=obj[i]; val r=prior.r; val t=prior.t
                val d=t[2]+r[6]*a.x+r[7]*a.y
                d>.15 && hypot((image.cols()-1)*.5+focal*(r[0]*a.x+r[1]*a.y+t[0])/d-points[i].x,
                    (image.rows()-1)*.5+focal*(r[3]*a.x+r[4]*a.y+t[1])/d-points[i].y)<16.0
            }
            if(usePrior) {
                matrix.create(3,3,CvType.CV_64F); matrix.put(0,0,*prior.r)
                Calib3d.Rodrigues(matrix,rotation)
                translation.create(3,1,CvType.CV_64F); translation.put(0,0,*prior.t)
            }
            if(!Calib3d.solvePnP(objectPts,imagePts,camera,distortion,rotation,translation,usePrior)) return null
            val t=DoubleArray(3); translation.get(0,0,t)
            if(t[2]<=.2 || !t.all(Double::isFinite)) return null
            Calib3d.projectPoints(objectPts,rotation,translation,camera,distortion,projected)
            val error=Core.norm(imagePts,projected,Core.NORM_L2)/sqrt(points.size.toDouble())
            if(!error.isFinite() || error>max(3.0,image.cols()*.009)) return null
            Calib3d.Rodrigues(rotation,matrix)
            val r=DoubleArray(9); matrix.get(0,0,r)
            return if(r.all(Double::isFinite)) Pose(r,t,tags,bank) else null
        } finally {
            listOf(camera,distortion,objectPts,imagePts,rotation,translation,matrix,projected).forEach { it.release() }
        }
    }
}
