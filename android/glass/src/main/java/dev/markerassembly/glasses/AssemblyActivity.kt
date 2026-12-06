package dev.markerassembly.glasses

import android.Manifest
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Matrix
import android.provider.MediaStore
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.os.Bundle
import android.os.SystemClock
import android.util.Size
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import com.rokid.cxr.CXRServiceBridge
import com.rokid.cxr.Caps
import org.opencv.android.OpenCVLoader
import java.util.concurrent.Executors
import kotlin.math.max

class AssemblyActivity : ComponentActivity() {
    private lateinit var overlay: AssemblyView
    private val executor = Executors.newSingleThreadExecutor()
    private val writer = Executors.newSingleThreadExecutor()
    private var lastPhotoControl: Int? = null
    private var candidatePhoto: Int? = null
    private var candidateAt = 0L
    private var lastShotAt = -3000L
    private var bridge: CXRServiceBridge? = null
    private var running = false
    private var boardTracker: BoardTracker? = null
    private lateinit var hands: HandRotationTracker
    private var lastTurnReport = -3000L
    private var armWindow = 0L
    private var armFrames = 0
    private var armSingles = 0
    private var armPoses = 0
    private fun monitorArm(p:Pose?,at:Long) {
        if (dev.markerassembly.HandsetScene.forBank(lastBank)?.key?.startsWith("arm")!=true) {
            armWindow=0; return
        }
        if(armWindow==0L) {
            armWindow=at; armFrames=0; armSingles=0; armPoses=0; overlay.takeArmHideCount()
        }
        armFrames++
        if(p!=null) {armPoses++; if(p.tags==1) armSingles++}
        if(at-armWindow>=10000) {
            report("팔 추적 · 위치 $armPoses/$armFrames · 단일 $armSingles · 표시 중단 ${overlay.takeArmHideCount()}회",true)
            armWindow=at; armFrames=0; armSingles=0; armPoses=0
        }
    }
    private var previous = ""
    private var lastBank = -1
    private var requestedBank = -1
    private var requestedAt = 0L
    private var commandInspectionBank=-1
    private var lastOpticalControl: Int? = null
    private var opticalDepth = false
    private var statusTime = 0L
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else message("카메라 권한을 허용해 주세요")
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        overlay=AssemblyView(this); setContentView(overlay)
        hands=HandRotationTracker(this,{ bank,delta -> runOnUiThread {
            if(!isDestroyed && overlay.turnArm(bank,delta) && SystemClock.elapsedRealtime()-lastTurnReport>2000) {
                lastTurnReport=SystemClock.elapsedRealtime()
                report(if(delta>0) "손 회전 · 시계 방향" else "손 회전 · 반시계 방향",true)
            }
        } },{ error -> runOnUiThread { if(!isDestroyed) report(error,true) } },
        { runOnUiThread { if(!isDestroyed) report("손 추적 준비됨",true) } },
        { hint -> runOnUiThread { if(!isDestroyed && overlay.isRobotScene) overlay.handHint=hint } },
        { stats -> runOnUiThread { if(!isDestroyed && overlay.isRobotScene) report(stats,true) } })
        overlay.onSceneSelected = { key ->
            val robot = dev.markerassembly.HandsetScene.entries.firstOrNull { it.key==key && key.startsWith("arm") }
            hands.selectScene(robot?.bank)
        }
        runCatching {
            bridge = CXRServiceBridge().apply {
                setStatusListener(object:CXRServiceBridge.StatusListener {
                    override fun onConnected(a:String?,b:String?,c:Int) { runOnUiThread {
                        val version=packageManager.getPackageInfo(packageName,0).versionName
                        report("안경 앱 연결 · $version",true)
                    } }
                    override fun onConnecting(a:String?,b:String?,c:Int) {}
                    override fun onDisconnected() { runOnUiThread { commandInspectionBank=-1 } }
                    override fun onARTCStatus(a:Float,b:Boolean) {}
                    override fun onAudioNoise(a:Float) {}
                    override fun onRokidAccountChanged(a:String?) {}
                })
                subscribe("rk_custom_client",object:CXRServiceBridge.MsgCallback {
                    override fun onReceive(key:String?,args:Caps?,data:ByteArray?) {
                        val cmd = args?.let { if(it.size()>=2) it.at(1).string else null } ?: return
                        runOnUiThread {
                            if (cmd.startsWith("inspect/")) {
                                val fields=cmd.split('/')
                                val bank=when(fields.size) {
                                    2 -> lastBank.takeIf { it>0 } ?: 1
                                    3 -> fields[1].toIntOrNull() ?: return@runOnUiThread
                                    else -> return@runOnUiThread
                                }
                                val code=fields.last().toIntOrNull() ?: return@runOnUiThread
                                if(code in dev.markerassembly.InspectionCode.FIRST..dev.markerassembly.InspectionCode.LAST) {
                                    commandInspectionBank=bank
                                    overlay.inspectBoard(bank,code); report("모델 설정 · $bank/$code",true)
                                }
                                return@runOnUiThread
                            }
                            if(cmd.startsWith("height/")) {
                                val step=cmd.substringAfter('/').toIntOrNull() ?: return@runOnUiThread
                                if(step in 0..9) { opticalDepth=false; report(overlay.setHeight(step),true) }
                                return@runOnUiThread
                            }
                            val reply = when(cmd) {
                                "arm/cw","arm/ccw" -> if(overlay.stepArm(cmd=="arm/cw")) {
                                    if(cmd=="arm/cw") "버튼 회전 · 시계 45°" else "버튼 회전 · 반시계 45°"
                                } else return@runOnUiThread
                                "align" -> overlay.begin()
                                "alignDepth" -> overlay.beginDepth()
                                "save" -> overlay.capture()
                                "cancel" -> overlay.cancel()
                                in dev.markerassembly.HandsetScene.entries.map { it.key }, "play" -> {
                                    val scene=if(cmd=="play") "assembled" else cmd
                                    requestedBank=dev.markerassembly.HandsetScene.entries.first { it.key==scene }.bank
                                    requestedAt=SystemClock.elapsedRealtime()
                                    overlay.setScene(scene)
                                    "scene/$scene"
                                }
                                else -> return@runOnUiThread
                            }
                            report(reply,true)
                        }
                    }
                })
            }
        }
        if (!OpenCVLoader.initLocal()) { message("영상 분석기 시작 실패"); return }
        if (checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) startCamera()
        else permission.launch(Manifest.permission.CAMERA)
    }
    private fun report(s:String,force:Boolean=false) {
        val now=SystemClock.elapsedRealtime()
        if (!force && now-statusTime<(if(s==previous) 3000 else 750)) return
        previous=s; statusTime=now
        android.util.Log.i("AssemblyTracking",s)
        runCatching { bridge?.sendMessage("rk_custom_key",Caps().apply { write(s) }) }
    }
    private fun message(s:String) { overlay.hint=s; report(s,true) }

    private fun savePhoto(bitmap:Bitmap) {
        val name="Fold-AR-${System.currentTimeMillis()}.jpg"
        writer.execute {
            try {
                val meta=ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME,name)
                    put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/FoldAssembly")
                    put(MediaStore.Images.Media.IS_PENDING,1)
                }
                val uri=requireNotNull(contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,meta))
                try {
                    requireNotNull(contentResolver.openOutputStream(uri)).use {
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG,95,it))
                    }
                    meta.clear(); meta.put(MediaStore.Images.Media.IS_PENDING,0)
                    check(contentResolver.update(uri,meta,null,null)==1)
                } catch (e:Exception) { contentResolver.delete(uri,null,null); throw e }
                runOnUiThread { if(!isDestroyed) {
                    report("사진 저장 · $name",true)
                    android.widget.Toast.makeText(this,"사진 한 장 저장됨",android.widget.Toast.LENGTH_SHORT).show()
                } }
            } catch(e:Exception) {
                runOnUiThread { if(!isDestroyed) report("사진 저장 실패 · ${e.javaClass.simpleName}",true) }
            } finally { bitmap.recycle() }
        }
    }

    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private fun startCamera() {
        if(running) return
        running=true
        val future=ProcessCameraProvider.getInstance(this)
        future.addListener({
            if(isDestroyed) return@addListener
            try {
                val provider=future.get()
                val analysis=ImageAnalysis.Builder().setTargetResolution(Size(640,480))
                    .setTargetRotation(windowManager.defaultDisplay.rotation)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                val selector=if(provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA
                    else CameraSelector.Builder().build()
                val camera=provider.bindToLifecycle(this,selector,analysis)
                val info=Camera2CameraInfo.from(camera.cameraInfo)
                val mm=info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
                val sensor=info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                val tracker=BoardTracker().also { boardTracker=it }
                analysis.setAnalyzer(executor) { frame ->
                    val at=SystemClock.elapsedRealtime()
                    try {
                        val f = if (mm!=null && sensor!=null && sensor.width>0 && sensor.height>0)
                            mm*max(frame.width/sensor.width,frame.height/sensor.height).toDouble()
                            else max(frame.width,frame.height)*.85
                        val pose=tracker.track(frame,f)
                        hands.offer(frame,pose,f,at)
                        val control=pose?.control
                        val shutter=control==33 || control==34
                        val takePhoto=shutter && candidatePhoto==control && at-candidateAt in 1..250 &&
                            control!=lastPhotoControl && at-lastShotAt>2500
                        if(shutter) {
                            candidatePhoto=control; candidateAt=at
                            if(takePhoto) { lastPhotoControl=control; lastShotAt=at }
                        } else if(control!=null) {
                            candidatePhoto=null
                            if(at-lastShotAt>2500) lastPhotoControl=null
                        }
                        val still=if(takePhoto) {
                            val raw=frame.toBitmap()
                            val angle=frame.imageInfo.rotationDegrees
                            if(angle==0) raw else Bitmap.createBitmap(raw,0,0,raw.width,raw.height,
                                Matrix().apply { postRotate(angle.toFloat()) },false).also { if(it!==raw) raw.recycle() }
                        } else null
                        runOnUiThread {
                            if(isDestroyed) { still?.recycle(); return@runOnUiThread }
                            // A queued exposure can still show the previous board just after
                            // a phone selection. Do not restart the old scene's animation.
                            if(pose!=null && requestedBank>=0 && pose.bank!=requestedBank && at-requestedAt<450L) {
                                still?.recycle(); return@runOnUiThread
                            }
                            overlay.update(pose,at)
                            if (pose != null && pose.bank > 0) pose.control?.let { code ->
                                if (code != lastOpticalControl) {
                                    lastOpticalControl = code
                                    when (code) {
                                        in 20..29 -> {
                                            if (opticalDepth) overlay.cancel()
                                            opticalDepth = false
                                            report(overlay.setHeight(code-20), true)
                                        }
                                        30 -> { opticalDepth = true; report(overlay.beginDepth(), true) }
                                        35 -> { opticalDepth = true; report(overlay.beginEye(),true) }
                                        36,37 -> if(opticalDepth) {
                                            val result=overlay.saveEye()
                                            if(result=="착용 위치 저장됨") opticalDepth=false
                                            report(result,true)
                                        }
                                        31, 32 -> if (opticalDepth) {
                                            val result = overlay.capture()
                                            if (result == "두 거리 보정 완료") opticalDepth = false
                                            report(result, true)
                                        }
                                    }
                                }
                            }
                            if(pose!=null && pose.tags>=2 && pose.bank!=lastBank) {
                                lastBank=pose.bank
                                dev.markerassembly.HandsetScene.forBank(lastBank)?.key?.let {
                                    overlay.setScene(it); report("scene/$it",true)
                                }
                            }
                            pose?.inspection?.let {
                                if(pose.bank!=commandInspectionBank) overlay.inspectBoard(pose.bank,it)
                            }
                            if(still!=null && pose!=null) {
                                try { savePhoto(overlay.photo(still,pose,f,at)) }
                                catch(e:Exception) { report("사진 합성 실패 · ${e.javaClass.simpleName}",true) }
                                finally { still.recycle() }
                            }
                            overlay.hint="마커 두 개 이상을 보세요"
                            monitorArm(pose,at)
                            report(when {
                                pose==null -> "카메라 작동 · 마커 찾는 중"
                                pose.tags==0 -> "모서리 이동 추적 중"
                                pose.tags==1 -> "마커 한 개 · 모형 위치 추적 중"
                                else -> "마커 ${pose.tags}개 · 모형 표시 중"
                            })
                        }
                    } catch (e:Exception) { runOnUiThread { overlay.update(null,at); overlay.hint="영상 분석 오류"; report("영상 분석 오류 · ${e.javaClass.simpleName}") } }
                    finally { frame.close() }
                }
            } catch (e:Exception) { running=false; message("카메라 시작 실패 · ${e.javaClass.simpleName}") }
        },mainExecutor)
    }
    override fun onKeyUp(keyCode:Int,event:KeyEvent?):Boolean {
        if(keyCode==KeyEvent.KEYCODE_DPAD_CENTER || keyCode==KeyEvent.KEYCODE_ENTER) {
            if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.CAMERA)
            else overlay.setScene("assembled")
            return true
        }
        return super.onKeyUp(keyCode,event)
    }
    override fun onDestroy() {
        executor.execute { boardTracker?.close(); hands.close() }
        executor.shutdown(); writer.shutdown(); super.onDestroy()
    }
}
