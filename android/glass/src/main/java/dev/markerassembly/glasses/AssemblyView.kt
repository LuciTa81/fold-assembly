package dev.markerassembly.glasses

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import dev.markerassembly.HandsetScene
import dev.markerassembly.InspectionCode
import org.opencv.core.*
import kotlin.math.*

class AssemblyView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.GREEN }
    private val prefs = context.getSharedPreferences("display",Context.MODE_PRIVATE)
    private val targets = arrayOf(.37 to .36,.63 to .36,.63 to .64,.37 to .64)
    private val samples = mutableListOf<Pair<Double,Double>>()
    private var alignment = prefs.getString("affine",null)?.split(",")?.mapNotNull { it.toDoubleOrNull() }
        ?.takeIf { it.size == 6 && it.all(Double::isFinite) }
    private var aligning = false
    private var depthAligning = false
    private var eyeAligning = false
    private var eyeMessage = ""
    private var eyeSavedAt = -10000L
    private var eyeX = prefs.getFloat("eyeX",0f).toDouble()
    private var eyeY = prefs.getFloat("eyeY",0f).toDouble()
    private var nearSample: CentreSample? = null
    private var depthHint = ""
    private var depthAlignment = DepthAlignment.decode(prefs.getString("depthAlignment", null))
    private var heightStep = prefs.getInt("heightStep", 6).coerceIn(0, 9)
    private var liftStart = 0.0
    private var liftEnd = heightStep * .08
    private var liftAt: Long? = null
    private var capturedAt = 0L
    private var pose: Pose? = null
    private var observed: Pose? = null
    private var outlier: Pose? = null
    private var outlierAt = 0L
    private var armWasVisible = false
    private var armHideCount = 0
    fun takeArmHideCount():Int = armHideCount.also { armHideCount=0 }
    private var lastAccepted: Pose? = null
    private var panUntil=0L
    private var tiltUntil=0L
    private var zoomUntil=0L
    private var renderFrom:Pose?=null
    private var transitionAt=0L
    private var transitionMs=0L
    private var pickupFrom:Pose?=null
    private var pickupAt=0L
    private val outline = Path()
    private val expirePose = Runnable { invalidate() }
    private val facePool=ArrayList<Face>()
    private val drawOrder=ArrayList<Face>()
    private val boxPoints=arrayOfNulls<PointF>(8)
    private val boxDepth=DoubleArray(8)
    private val farthestFirst=Comparator<Face> { a,b -> b.depth.compareTo(a.depth) }
    private val erase = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    private var scene = "assembled"
    var onSceneSelected: ((String)->Unit)? = null
    val isRobotScene get() = scene.startsWith("arm")
    var handHint = ""
        set(value) { if (value != field) { field=value; invalidate() } }
    private val showcase=Showcase(context.assets)
    private val specimens=Specimens(context.assets)
    private val gallery=GalleryModels(context.assets)
    private var inspectionCode = -1
    private val modelSettings=mutableMapOf<String,Int>()
    private var modelKey="handset"
    fun inspect(code:Int) {
        if (code !in InspectionCode.FIRST..InspectionCode.LAST || inspectionCode==code) return
        modelSettings[modelKey]=code
        inspectionCode=code
        showcase.setInspection(InspectionCode.turns(code),InspectionCode.mode(code),InspectionCode.step(code)); invalidate()
    }
    fun inspectBoard(bank:Int,code:Int) {
        val group=HandsetScene.forBank(bank)?.modelKey ?: return
        if(code !in InspectionCode.FIRST..InspectionCode.LAST) return
        if(group==modelKey) inspect(code) else modelSettings[group]=code
    }
    fun turnArm(bank:Int,delta:Double):Boolean {
        if(!scene.startsWith("arm") || dev.markerassembly.HandsetScene.forBank(bank)?.key != scene) return false
        specimens.rotateArm(delta); invalidate(); return true
    }
    fun stepArm(clockwise:Boolean):Boolean {
        if (!scene.startsWith("arm") || scene=="arm1") return false
        specimens.rotateArm(if(clockwise) PI/4 else -PI/4)
        invalidate()
        return true
    }
    private var changedAt = 0L
    private var startHeights = doubleArrayOf(.014,.034,.054)
    private var endHeights = startHeights.copyOf()
    private var motionDuration = 1L
    var hint = "폰의 마커 두 개 이상을 보세요"
        set(value) { if (field != value) { field = value; invalidate() } }
    init { setScene("step1") }

    fun update(value: Pose?, time: Long) {
        observed = value?.takeIf { it.tags>=2 }
        if (value == null) {
            if(time-outlierAt>320) outlier=null
            return
        }
        if (value.bank > 0 && liftAt == null) liftAt = time
        val previous = pose
        val dt=time-capturedAt
        val continuous=previous!=null && (previous.bank==0)==(value.bank==0) && dt in 0..320
        if (continuous && largeJump(lastAccepted ?: previous,value)) {
            val candidate=outlier
            if (candidate==null || time-outlierAt>320 || largeJump(candidate,value)) {
                outlier=value; outlierAt=time; observed=null; return
            }
        }
        outlier=null
        val now=SystemClock.elapsedRealtime()
        if(!continuous) {
            pickupFrom=if(value.bank>0) presentedPose(now) ?: previewPose() else null
            pickupAt=now
        }
        renderFrom=if(continuous) sampleTarget(now) else null
        transitionAt=now
        transitionMs=if(continuous) dt.coerceIn(16,55) else 0
        pose = if (continuous) stabilize(previous,value,time,dt.coerceIn(1,100)) else {
            panUntil=0; tiltUntil=0; zoomUntil=0
            value
        }
        lastAccepted=value
        capturedAt=time
        invalidate()
    }
    private fun largeJump(a: Pose,b: Pose) =
        (0..2).any { abs(a.t[it]-b.t[it]) > .35 } || (0..8).any { abs(a.r[it]-b.r[it]) > .55 }

    private fun rotationGap(a:DoubleArray,b:DoubleArray) =
        sqrt(a.indices.sumOf { (a[it]-b[it])*(a[it]-b[it]) }*.5)

    private fun stabilize(a:Pose,b:Pose,at:Long,dt:Long):Pose {
        // Panning, depth and tilt have different uncertainties on a planar marker.
        // A noisy two-tag tilt must not make the size or screen centre jump as well.
        val za=a.t[2]; val zb=b.t[2]
        val ux=a.t[0]/za; val uy=a.t[1]/za
        val du=b.t[0]/zb-ux; val dv=b.t[1]/zb-uy
        val pan=hypot(du,dv)*za
        val zoom=ln(zb/za)
        val tilt=rotationGap(a.r,b.r)
        val weak=b.tags<=2
        if(pan>.035) panUntil=at+145
        if(abs(zoom)>(if(weak) .044 else .026)) zoomUntil=at+145
        val last=lastAccepted
        if(b.tags!=1 && tilt>(if(weak) .105 else .070) && last!=null &&
            rotationGap(last.r,b.r)<tilt*.65+.022) tiltUntil=at+145
        fun gain(active:Boolean, quiet:Double, moving:Double)=1-exp(-dt/(if(active) moving else quiet))
        val xyGain=gain(at<panUntil, if(weak) 255.0 else 205.0, 39.0)
        val zGain=gain(at<zoomUntil, if(weak) 480.0 else 330.0, 56.0)
        val rGain=gain(at<tiltUntil, if(weak) 610.0 else 390.0, 50.0)
        val z=za*exp(zoom*zGain)
        return Pose(mixRotation(a.r,b.r,rGain),doubleArrayOf((ux+du*xyGain)*z,(uy+dv*xyGain)*z,z),b.tags,b.bank)
    }

    private fun mixRotation(a:DoubleArray,b:DoubleArray,gain:Double):DoubleArray {
        val r=DoubleArray(9) { a[it]+gain*(b[it]-a[it]) }
        fun normalize(off:Int) {
            val norm=sqrt((0..2).sumOf { r[off+it]*r[off+it] }).coerceAtLeast(1e-8)
            for(k in 0..2) r[off+k]/=norm
        }
        normalize(0)
        val dot=(0..2).sumOf { r[it]*r[3+it] }
        for(k in 0..2) r[3+k]-=dot*r[k]
        normalize(3)
        for(k in 0..2) r[6+k]=r[(k+1)%3]*r[3+(k+2)%3]-r[(k+2)%3]*r[3+(k+1)%3]
        return r
    }

    private fun blend(start:Pose,end:Pose,w:Double)=Pose(mixRotation(start.r,end.r,w),
        DoubleArray(3) { start.t[it]+w*(end.t[it]-start.t[it]) },end.tags,end.bank)
    private fun sampleTarget(now:Long):Pose? {
        val end=pose ?: return null
        val start=renderFrom ?: return end
        if(transitionMs<=0 || now-transitionAt>=transitionMs) return end
        val w=((now-transitionAt).toDouble()/transitionMs).coerceIn(0.0,1.0)
        return blend(start,end,w)
    }
    private fun presentedPose(now:Long):Pose? {
        val target=sampleTarget(now) ?: return null
        val start=pickupFrom ?: return target
        val w=((now-pickupAt)/420.0).coerceIn(0.0,1.0)
        if(w>=1.0) { pickupFrom=null; return target }
        return blend(start,target,w*w*(3-2*w)).copy(tags=0)
    }
    // A presentation pose never becomes a camera observation or a calibration sample.
    private fun previewPose():Pose {
        val z=4.2
        val m=alignment
        var u=0.0; var v=0.0
        if(m!=null) {
            val fit=depthAlignment
            val k=fit?.weight(z) ?: 0.0
            val dx=.5-m[4]-eyeX-(fit?.dx(k) ?: 0.0)
            val dy=.50-m[5]-eyeY-(fit?.dy(k) ?: 0.0)
            val det=m[0]*m[3]-m[1]*m[2]
            if(abs(det)>.001) { u=(dx*m[3]-m[2]*dy)/det; v=(m[0]*dy-m[1]*dx)/det }
        }
        val c=cos(.38); val s=sin(.38)
        return Pose(doubleArrayOf(1.0,0.0,0.0,0.0,c,-s,0.0,s,c),doubleArrayOf(u*z,v*z,z),0,
            HandsetScene.entries.first { it.key==scene }.bank)
    }

    fun setScene(next:String) {
        if(next==scene) return
        val now=SystemClock.elapsedRealtime()
        startHeights=heights(now)
        endHeights=when(next){
            "exploded" -> doubleArrayOf(.105,.223,.345)
            "battery" -> doubleArrayOf(startHeights[0],.32,startHeights[2])
            "section","assembled","step1","step2","step3","step4","step5","fish" -> doubleArrayOf(.014,.034,.054)
            "arm1","arm2","arm3","arm4","arm5","arm-open","mosi","phoenix","eagle","tokyo" -> doubleArrayOf(.014,.034,.054)
            else -> return
        }
        showcase.select(next,now)
        val nextModel=HandsetScene.entries.first { it.key==next }.modelKey
        if(nextModel=="handset" && modelKey!=nextModel) modelSettings.remove("handset")
        modelKey=nextModel
        val settings=modelSettings[modelKey] ?: InspectionCode.FIRST
        if(settings!=inspectionCode) inspect(settings)
        specimens.select(next,now)
        gallery.resetEntry()
        if(!next.startsWith("arm")) { armWasVisible=false; handHint="" }
        scene=next; changedAt=now; motionDuration=1150; invalidate()
        onSceneSelected?.invoke(next)
    }
    private fun heights(now:Long)=DoubleArray(3) { i ->
        val offset=if(scene=="exploded") (2-i)*.12 else if(scene=="assembled") i*.10 else 0.0
        val t=((now-changedAt).toDouble()/motionDuration-offset).coerceIn(0.0,1.0)
        startHeights[i]+(endHeights[i]-startHeights[i])*t*t*(3-2*t)
    }
    private fun lift(now: Long): Double {
        val start = liftAt ?: return 0.0
        val t = ((now - start) / 650.0).coerceIn(0.0, 1.0)
        return liftStart + (liftEnd - liftStart) * t * t * (3 - 2 * t)
    }

    fun setHeight(step: Int): String {
        if(liftAt!=null && step==heightStep) return "모형 높이 $heightStep/9"
        val now = SystemClock.elapsedRealtime()
        liftStart = lift(now)
        heightStep = step.coerceIn(0, 9)
        liftEnd = heightStep * .08
        liftAt = now
        prefs.edit().putInt("heightStep", heightStep).apply()
        invalidate()
        return "모형 높이 ${heightStep}/9"
    }

    fun begin(): String { eyeAligning=false; depthAligning=false; samples.clear(); aligning=true; invalidate(); return "정렬 1/4 · 안경 십자를 폰 중앙 십자에 맞추고 폰을 탭하세요" }
    fun beginEye(): String {
        if (alignment==null) return "먼저 네 점 정렬을 완료하세요"
        eyeAligning=true; aligning=false; depthAligning=false
        eyeMessage="폰 십자를 녹색 십자에 겹치고 탭"
        invalidate(); return eyeMessage
    }
    fun saveEye(): String {
        if (!eyeAligning) return "먼저 착용 위치 맞춤을 여세요"
        val p=observed
        if (p==null || p.bank==0 || SystemClock.elapsedRealtime()-capturedAt !in 0..250) {
            eyeMessage="폰을 잠깐 멈추고 다시 탭"; invalidate(); return eyeMessage
        }
        val measured=project(p,0.0,0.0,0.0) ?: return "폰 마커를 다시 보세요"
        val center=pose?.let { project(it,0.0,0.0,0.0) } ?: measured
        if (abs(measured.x-center.x)>width*.035 || abs(measured.y-center.y)>height*.035) {
            eyeMessage="폰을 잠깐 멈추고 다시 탭"; invalidate(); return eyeMessage
        }
        val x=eyeX+.5-center.x/width; val y=eyeY+.5-center.y/height
        if (abs(x)>.6 || abs(y)>.6) { eyeMessage="폰 중앙 십자를 다시 맞추고 탭"; invalidate(); return eyeMessage }
        eyeX=x; eyeY=y
        prefs.edit().putFloat("eyeX",x.toFloat()).putFloat("eyeY",y.toFloat()).apply()
        eyeAligning=false; eyeSavedAt=SystemClock.elapsedRealtime(); invalidate()
        return "착용 위치 저장됨"
    }
    fun beginDepth(): String {
        if (alignment == null) return "먼저 네 점 정렬을 완료하세요"
        eyeAligning=false; aligning = false; depthAligning = true; nearSample = null
        return depthMessage("가까이 · 십자 겹치고 폰 탭")
    }
    private fun depthMessage(text: String): String { depthHint = text; invalidate(); return text }
    private fun captureDepth(): String {
        val p = observed
        val m = alignment ?: return cancel()
        if (p == null || p.bank == 0 || SystemClock.elapsedRealtime()-capturedAt !in 0..250)
            return depthMessage("폰 마커를 보며 잠깐 멈춘 뒤 탭")
        val z = p.t[2]
        val u = p.t[0]/z; val v = p.t[1]/z
        val sample = CentreSample(z, .5 - (u*m[0]+v*m[2]+m[4]), .5 - (u*m[1]+v*m[3]+m[5]))
        if (!sample.valid()) return depthMessage("중앙 십자를 다시 맞추고 탭")
        val near = nearSample
        if (near == null) {
            nearSample = sample
            return depthMessage("멀리 · 십자 겹치고 폰 탭")
        }
        val fit = DepthAlignment.fit(near, sample) ?: return depthMessage("조금 더 멀리 옮긴 뒤 탭")
        depthAlignment = fit
        eyeX=0.0; eyeY=0.0
        prefs.edit().putString("depthAlignment", fit.encode()).remove("eyeX").remove("eyeY").apply()
        depthAligning = false; nearSample = null; invalidate()
        return "두 거리 보정 완료"
    }
    fun cancel(): String { eyeAligning=false; aligning = false; depthAligning = false; nearSample = null; invalidate(); return "정렬 종료" }
    fun capture(): String {
        if (depthAligning) return captureDepth()
        if (!aligning) return "먼저 정렬 시작을 누르세요"
        val p = observed
        if (p == null || SystemClock.elapsedRealtime()-capturedAt !in 0..250) return "마커가 두 개 이상 보일 때 저장하세요"
        samples += p.t[0]/p.t[2] to p.t[1]/p.t[2]
        if (samples.size < 4) { invalidate(); return "정렬 ${samples.size+1}/4 · 다음 십자를 맞춰 주세요" }
        val a = Mat(4,3,CvType.CV_64F)
        val b = Mat(4,2,CvType.CV_64F)
        val m = Mat()
        try {
            samples.forEachIndexed { i,s -> a.put(i,0,s.first,s.second,1.0); b.put(i,0,targets[i].first,targets[i].second) }
            val valid = Core.solve(a,b,m,Core.DECOMP_SVD)
            val fit = DoubleArray(6)
            if (valid) m.get(0,0,fit)
            val det = fit[0]*fit[3] - fit[1]*fit[2]
            val good = valid && abs(det) in .15..100.0 && fit.all { it.isFinite() && abs(it) < 20 } &&
                samples.indices.all { i ->
                    val (x,y) = samples[i]
                    hypot(x*fit[0]+y*fit[2]+fit[4]-targets[i].first,
                          x*fit[1]+y*fit[3]+fit[5]-targets[i].second) < .035
                }
            if (good) {
                alignment = fit.toList(); depthAlignment = null; eyeX=0.0; eyeY=0.0
                prefs.edit().putString("affine",fit.joinToString(",")).remove("depthAlignment").remove("eyeX").remove("eyeY").apply()
            }
            aligning = false; invalidate()
            return if (good) "네 점 정렬 완료" else "정렬점이 겹치거나 오차가 큽니다. 다시 시작하세요"
        } finally { a.release(); b.release(); m.release() }
    }

    private fun hasArmPose() = pose?.bank?.let { dev.markerassembly.HandsetScene.forBank(it)?.key?.startsWith("arm") } == true
    private fun depth(p:Pose,x:Double,y:Double,z:Double) =
        p.r[6]*x+p.r[7]*y+p.r[8]*z+p.t[2]
    private fun project(p: Pose, x: Double, y: Double, z: Double): PointF? {
        return project(p,x,y,z,0.0)
    }
    private fun project(p: Pose, x: Double, y: Double, z: Double, toward: Double, pivotZ:Double=0.0) =
        project(p,x,y,z,toward,pivotZ,0.0)

    private fun project(p: Pose, x: Double, y: Double, z: Double, toward: Double, pivotZ:Double, extraZ:Double): PointF? {
        val d=depth(p,x,y,z)-toward
        if (d<=.05) return null
        val pivotDepth=p.t[2]+p.r[8]*pivotZ
        if (pivotDepth<=.05) return null
        val pull=toward/pivotDepth
        val baseU=(p.r[0]*x+p.r[1]*y+p.r[2]*z+p.t[0]-(p.t[0]+p.r[2]*pivotZ)*pull)/d
        val baseV=(p.r[3]*x+p.r[4]*y+p.r[5]*z+p.t[1]-(p.t[1]+p.r[5]*pivotZ)*pull)/d
        // Axonometric spacing along the board normal keeps the open lid at drawing scale.
        val u=baseU+extraZ*(p.r[2]-baseU*p.r[8])/d
        val v=baseV+extraZ*(p.r[5]-baseV*p.r[8])/d
        val m = alignment
        if (m != null) {
            var sx = u*m[0]+v*m[2]+m[4]; var sy = u*m[1]+v*m[3]+m[5]
            val fit = depthAlignment
            if (p.bank > 0 && fit != null) {
                // Both calibration samples were measured on the physical phone centre.
                val weight = fit.weight(p.t[2])
                sx += fit.dx(weight); sy += fit.dy(weight)
            }
            if(p.bank>0) { sx+=eyeX; sy+=eyeY }
            return PointF((sx*width).toFloat(), (sy*height).toFloat())
        }
        val f = hypot(width.toDouble(),height.toDouble())/(2*tan(Math.toRadians(15.0)))
        return PointF((width*.5+u*f).toFloat(),(height*.5+v*f).toFloat())
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(Color.BLACK)
        paint.color = Color.GREEN; paint.strokeWidth = max(1.5f,width*.004f)
        if (aligning || depthAligning || eyeAligning) {
            val (u,v) = if (depthAligning || eyeAligning) .5 to .5 else targets[samples.size.coerceAtMost(3)]
            val x=(u*width).toFloat(); val y=(v*height).toFloat(); val s=width*.028f
            c.drawLine(x-s,y,x+s,y,paint); c.drawLine(x,y-s,x,y+s,paint)
            label(c,if (eyeAligning) eyeMessage else if (depthAligning) depthHint else "정렬 ${samples.size.coerceAtMost(3)+1}/4"); return
        }
        val drawTime=SystemClock.elapsedRealtime()
        val p = presentedPose(drawTime) ?: previewPose()
        if (p.bank==0 && drawTime-capturedAt>=320) {
            if (armWasVisible) { armHideCount++; armWasVisible=false }
            label(c,hint); return
        }
        val age=(drawTime-capturedAt).coerceAtLeast(0L)
        val arm=scene.startsWith("arm") && hasArmPose()
        armWasVisible=arm
        val layer=c.save()
        if(p.bank>0) {
            // Keep the model pivot in the lens while the wearer looks past the board.
            val z=when { isRobotScene -> -.18; scene=="tokyo" -> -.16; else -> -lift(drawTime) }
            project(p,0.0,0.0,z)?.let { pivot ->
                c.translate(pivot.x.coerceIn(width*.2f,width*.8f)-pivot.x,
                    pivot.y.coerceIn(height*.2f,height*.8f)-pivot.y)
            }
        }
        drawModel(c,p,drawTime,null)
        c.restoreToCount(layer)
        if(pose==null && hint!="마커 두 개 이상을 보세요" && hint!="폰의 마커 두 개 이상을 보세요") label(c,hint)
        if(arm && scene!="arm1" && handHint.isNotEmpty() && age<1450) {
            paint.style=Paint.Style.FILL; paint.color=Color.rgb(0,185,0)
            paint.textAlign=Paint.Align.CENTER; paint.textSize=width*.034f
            c.drawText("$handHint  ${specimens.armDegrees}°",width*.5f,height*.89f,paint)
        }
        if (SystemClock.elapsedRealtime()-eyeSavedAt < 3500) {
            paint.color=Color.GREEN; paint.style=Paint.Style.STROKE
            project(p,0.0,0.0,0.0)?.let { c.drawCircle(it.x,it.y,width*.015f,paint) }
            paint.style=Paint.Style.FILL; label(c,"착용 위치 저장됨")
        }
        removeCallbacks(expirePose)
        val now=SystemClock.elapsedRealtime()
        if(p.bank==0) postDelayed(expirePose,(capturedAt+320-now).coerceAtLeast(1L))
        if(pickupFrom!=null || now-transitionAt<transitionMs || now-changedAt<motionDuration*1.3 ||
                now-(liftAt ?: 0L)<650 || now-eyeSavedAt in 0..3500)
            postInvalidateOnAnimation()
        else if(scene=="arm5") postInvalidateDelayed(50)
        else if(scene=="tokyo") postInvalidateDelayed(66)
        else if(scene=="fish" || scene=="mosi" || scene=="phoenix" || scene=="eagle") postInvalidateDelayed(33)
    }

    fun photo(frame: Bitmap, p: Pose, focal: Double, at: Long): Bitmap {
        val layer=Bitmap.createBitmap(frame.width,frame.height,Bitmap.Config.ARGB_8888)
        val result=frame.copy(Bitmap.Config.ARGB_8888,true)
        try {
            drawModel(Canvas(layer),p,at,focal)
            Canvas(result).drawBitmap(layer,0f,0f,null)
        } finally { layer.recycle() }
        return result
    }

    private fun drawModel(c:Canvas,boardPose:Pose,now:Long,photoFocal:Double?) {
        val turns=if(inspectionCode>=InspectionCode.FIRST) InspectionCode.turns(inspectionCode) else 0
        // Rotate only the model coordinate axes. Tracking, viewing calibration and
        // an animal's initial facing direction always use the physical board pose.
        val p=if(modelKey!="handset" && turns!=0) {
            val spin=showcase.rotation
            val r=boardPose.r.copyOf()
            for(i in 0..2) {
                val j=i*3; val a=r[j]; val b=r[j+1]
                r[j]=spin.inverseX(a,b); r[j+1]=spin.inverseY(a,b)
            }
            boardPose.copy(r=r)
        } else boardPose
        val heightFactor = when(scene) { "phoenix","eagle" -> .73; "tokyo" -> .16; else -> 1.0 }
        val elevation = if (p.bank > 0) lift(now)*heightFactor else 0.0
        val swimLift = if (scene == "mosi" && p.bank > 0) .14 else 0.0
        val flightClearance = if(scene=="phoenix" || scene=="eagle") .16 else 0.0
        val pivotZ = -elevation - swimLift - flightClearance
        val toward = (elevation * 1.15).coerceAtMost(p.t[2] * .31)
        val modelScale = if (p.bank > 0) 1.4 else 1.0
        fun point(x:Double,y:Double,z:Double,toward:Double=0.0,extraZ:Double=0.0): PointF? {
            if(photoFocal==null) return project(p,x,y,z,toward,pivotZ,extraZ)
            val d=depth(p,x,y,z)-toward
            if(d<=.05) return null
            val pivotDepth=p.t[2]+p.r[8]*pivotZ
            if(pivotDepth<=.05) return null
            val pull=toward/pivotDepth
            val baseU=(p.r[0]*x+p.r[1]*y+p.r[2]*z+p.t[0]-(p.t[0]+p.r[2]*pivotZ)*pull)/d
            val baseV=(p.r[3]*x+p.r[4]*y+p.r[5]*z+p.t[1]-(p.t[1]+p.r[5]*pivotZ)*pull)/d
            val u=baseU+extraZ*(p.r[2]-baseU*p.r[8])/d
            val v=baseV+extraZ*(p.r[5]-baseV*p.r[8])/d
            return PointF(((c.width-1)*.5+photoFocal*u).toFloat(),((c.height-1)*.5+photoFocal*v).toFloat())
        }
        val robot=scene.startsWith("arm")
        val isGallery=scene=="phoenix" || scene=="eagle" || scene=="tokyo"
        if(robot || isGallery || scene=="mosi") {
            val projection=meshProjection(p,c.width,c.height,if(robot) 1.0 else modelScale,
                if(robot) 0.0 else pivotZ,pivotZ,if(robot) 0.0 else toward,photoFocal,alignment,depthAlignment,eyeX,eyeY)
            if(isGallery) gallery.draw(c,scene,(now-changedAt).coerceAtLeast(0),photoFocal!=null,p,
                -liftEnd*heightFactor-flightClearance,projection,boardPose)
            else specimens.draw(c,scene,now,photoFocal!=null,p,if(p.bank>0) -liftEnd-swimLift else 0.0,projection,boardPose)
            return
        }
        paint.strokeWidth=max(1.5f,c.width*.0035f)
        val heights=heights(now)
        // Corner marks sit on the glass of the Fold. Two short leaders show the gap.
        if (elevation > .005 && scene!="fish") {
            paint.color = Color.rgb(0,128,0)
            for (ix in listOf(-1,1)) for (iy in listOf(-1,1)) {
                val x = ix*.175*modelScale; val y = iy*.276*modelScale
                val a = point(x,y,0.0) ?: continue
                val horizontal = point(x+ix*.035,y,0.0)
                val vertical = point(x,y+iy*.035,0.0)
                if (horizontal != null) c.drawLine(a.x,a.y,horizontal.x,horizontal.y,paint)
                if (vertical != null) c.drawLine(a.x,a.y,vertical.x,vertical.y,paint)
                if (iy == 1) {
                    val b = point(x,y,-elevation,toward) ?: continue
                    c.drawLine(a.x,a.y,b.x,b.y,paint)
                }
            }
        }
        if(scene!="section") {
            showcase.draw(c,scene,now,photoFocal!=null,p.r) { x,y,z,gap ->
                point(x*modelScale,y*modelScale,pivotZ-z*modelScale,toward,-gap*modelScale)
            }
            return
        }
        val pivotDepth=p.t[2]+p.r[8]*pivotZ
        if(pivotDepth<=.05) return
        val pull=toward/pivotDepth
        val tx=p.t[0]-(p.t[0]+p.r[2]*pivotZ)*pull
        val ty=p.t[1]-(p.t[1]+p.r[5]*pivotZ)*pull
        val tz=p.t[2]-toward
        fun cameraAxis(i:Int)=-(p.r[i]*tx+p.r[3+i]*ty+p.r[6+i]*tz)
        val spin=showcase.rotation
        val camX=spin.inverseX(cameraAxis(0),cameraAxis(1)); val camY=spin.inverseY(cameraAxis(0),cameraAxis(1)); val camZ=cameraAxis(2)
        drawOrder.clear()
        fun box(x0:Double,x1:Double,y0:Double,y1:Double,bottom:Double,top:Double,lum:Int) {
            val low = -elevation-bottom*modelScale; val high = -elevation-top*modelScale
            val left=x0*modelScale; val rightEdge=x1*modelScale
            val back=y0*modelScale; val front=y1*modelScale
            for (i in 0..7) {
                val x=if(i%4 in 1..2) rightEdge else left
                val y=if(i%4>=2) front else back
                val z=if(i>=4) high else low
                val rx=spin.x(x,y); val ry=spin.y(x,y)
                boxPoints[i]=point(rx,ry,z,toward)
                boxDepth[i]=depth(p,rx,ry,z)
            }
            for ((index,indices) in boxFaces.withIndex()) {
                val visible=when(index) {
                    0 -> camZ>=low; 1 -> camZ<=high; 2 -> camY<=back
                    3 -> camX>=rightEdge; 4 -> camY>=front; else -> camX<=left
                }
                if(!visible || indices.any { boxPoints[it]==null }) continue
                val n=drawOrder.size
                if(n==facePool.size) facePool.add(Face())
                val face=facePool[n]
                face.light=if(index==1) lum else (lum*.72).toInt()
                face.depth=0.0
                for(j in 0..3){
                    val vertex=indices[j]; val pt=boxPoints[vertex]!!
                    face.xy[2*j]=pt.x; face.xy[2*j+1]=pt.y
                    face.depth+=boxDepth[vertex]
                }
                drawOrder.add(face)
            }
        }
        val cut=scene=="section"
        val right=if(cut) .055 else .175
        val light=if(scene=="battery") 104 else 193
        box(-.175,right,-.276,.276,0.0,.009,light)
        box(-.175,-.163,-.276,.276,.009,.051,light)
        box(-.163,right,-.276,-.263,.009,.051,light)
        box(-.163,right,.263,.276,.009,.051,light)
        if(!cut) box(.163,.175,-.263,.263,.009,.051,light)
        val board=heights[0]
        box(-.145,if(cut) .055 else .145,-.232,.22,board,board+.006,light)
        box(-.12,-.056,-.185,-.12,board+.006,board+.018,light)
        box(-.04,.024,-.175,-.122,board+.006,board+.014,light)
        box(-.115,-.052,.136,.175,board+.006,board+.018,light)
        val battery=heights[1]
        val batteryLight=if(scene=="battery") 255 else 206
        box(-.106,if(cut) .055 else .106,-.095,.129,battery,battery+.016,batteryLight)
        box(-.027,.006,-.111,-.095,battery+.002,battery+.01,batteryLight)
        // The raised plus and minus identify the battery even in monochrome.
        box(-.076,-.048,-.061,-.055,battery+.016,battery+.018,batteryLight)
        box(-.065,-.059,-.072,-.044,battery+.016,battery+.018,batteryLight)
        box(.029,.05,-.061,-.055,battery+.016,battery+.018,batteryLight)
        val display=heights[2]
        // Fade the lid in battery inspection so it cannot obscure the selected part.
        if(scene!="battery") {
            box(-.163,if(cut) .055 else .163,-.263,.263,display,display+.009,light)
            box(-.135,if(cut) .054 else .135,-.227,.222,display+.009,display+.010,light)
            box(-.028,.028,-.248,-.243,display+.009,display+.012,light)
        }
        drawOrder.sortWith(farthestFirst)
        for(face in drawOrder) {
            outline.rewind()
            outline.moveTo(face.xy[0],face.xy[1])
            for(i in 1..3) outline.lineTo(face.xy[2*i],face.xy[2*i+1])
            outline.close()
            paint.style=Paint.Style.FILL; paint.color=Color.BLACK
            paint.xfermode=if(photoFocal!=null) erase else null
            c.drawPath(outline,paint)
            paint.xfermode=null; paint.style=Paint.Style.STROKE; paint.color=Color.rgb(0,face.light,0); c.drawPath(outline,paint)
        }
        paint.style=Paint.Style.FILL
        showcase.drawSectionDimension(c) { x,y,z,_ ->
            point(spin.x(x,y)*modelScale,spin.y(x,y)*modelScale,pivotZ-z*modelScale,toward)
        }
    }
    private class Face { val xy=FloatArray(8); var light=0; var depth=0.0 }
    private val boxFaces=listOf(listOf(0,1,2,3),listOf(4,5,6,7),listOf(0,1,5,4),
        listOf(1,2,6,5),listOf(2,3,7,6),listOf(3,0,4,7))
    private fun label(c: Canvas, message: String) {
        paint.alpha=255; paint.textAlign=Paint.Align.CENTER; paint.textSize=width*.047f
        c.drawText(message,width*.5f,height*.76f,paint)
    }
}

