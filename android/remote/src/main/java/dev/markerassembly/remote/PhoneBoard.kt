package dev.markerassembly.remote

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.os.Bundle
import android.speech.*
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.MotionEvent
import android.widget.Toast
import dev.markerassembly.HandsetScene
import dev.markerassembly.HandsetMeasurements
import dev.markerassembly.InspectionAction
import dev.markerassembly.InspectionCode
import java.util.Locale
import kotlin.math.min

class PhoneBoard(val host:Activity, val alignTap:()->Unit) : View(host), RecognitionListener {
    private val images=mapOf(
        HandsetScene.ASSEMBLED to R.drawable.board_assembled, HandsetScene.EXPLODED to R.drawable.board_exploded,
        HandsetScene.BATTERY to R.drawable.board_battery, HandsetScene.SECTION to R.drawable.board_section,
        HandsetScene.FRAME to R.drawable.board_step1, HandsetScene.BOARD to R.drawable.board_step2,
        HandsetScene.CAMERA to R.drawable.board_step3, HandsetScene.CELL to R.drawable.board_step4,
        HandsetScene.GLASS to R.drawable.board_step5, HandsetScene.FISH to R.drawable.board_fish,
        HandsetScene.BASE to R.drawable.board_arm1, HandsetScene.SHOULDER to R.drawable.board_arm2,
        HandsetScene.UPPER to R.drawable.board_arm3, HandsetScene.FOREARM to R.drawable.board_arm4,
        HandsetScene.GRIPPER to R.drawable.board_arm5, HandsetScene.ARM_OPEN to R.drawable.board_arm_open,
        HandsetScene.MOSI to R.drawable.board_mosi, HandsetScene.PHOENIX to R.drawable.board_phoenix,
        HandsetScene.EAGLE to R.drawable.board_eagle, HandsetScene.TOKYO to R.drawable.board_tokyo
    ).mapValues { (_,res) -> lazy { BitmapFactory.decodeResource(resources,res,BitmapFactory.Options().apply { inPreferredConfig=Bitmap.Config.RGB_565 }) } }
    var scene=HandsetScene.FRAME
        private set
    var armMode=false
        private set
    private var armStep=0
    private var phoneStep=0
    val step get()=if(armMode) armStep else phoneStep
    val steps get()=if(armMode) HandsetScene.armSteps else HandsetScene.steps
    var onSceneChanged:()->Unit={}
    var onChoice:(HandsetScene)->Unit={}
    var legacy=false
    private val originalScenes=listOf(HandsetScene.ASSEMBLED,HandsetScene.EXPLODED,HandsetScene.BATTERY,HandsetScene.SECTION)
    var onListeningChanged:(Boolean)->Unit={}
    val caption get()=if(scene in steps) "${step+1} / 5   ${scene.title}" else scene.title
    private val controlMarkers = BitmapFactory.decodeResource(resources,R.drawable.control_markers)
    private val settings = host.getSharedPreferences("board",Activity.MODE_PRIVATE)
    private val inspectionTiles=BitmapFactory.decodeResource(resources,R.drawable.inspection_markers)
    private val measurements by lazy { HandsetMeasurements(context.assets) }
    val inspectingPhone get()=scene in HandsetScene.steps || scene in originalScenes
    private val modelTurns=mutableMapOf<String,Int>()
    private val turns get()=modelTurns[scene.modelKey] ?: 0
    var dimension="off"
        private set
    val inspectionCode get()=InspectionCode.encode(turns,if(inspectingPhone) dimension else "off",if(inspectingPhone) phoneStep else 0)
    var onInspectionChanged:(Int)->Unit={}
    var linked=false
        set(value) { field=value; invalidate() }
    private var showInspectionUntil=0L
    private var showHeightUntil=0L
    private fun signalInspection() {
        showInspectionUntil=android.os.SystemClock.elapsedRealtime()+2500
        invalidate()
    }
    fun inspect(action:InspectionAction):String {
        val turn=action==InspectionAction.CLOCKWISE || action==InspectionAction.COUNTERCLOCKWISE
        if (!turn && !inspectingPhone) return "치수는 스마트폰 모델에서 볼 수 있어요."
        when(action) {
            InspectionAction.CLOCKWISE, InspectionAction.COUNTERCLOCKWISE ->
                modelTurns[scene.modelKey]=Math.floorMod(turns+(if(action==InspectionAction.CLOCKWISE) 1 else -1),4)
            InspectionAction.PART -> dimension="part"
            InspectionAction.ALL -> dimension="all"
            InspectionAction.OFF -> dimension="off"
        }
        signalInspection(); onInspectionChanged(inspectionCode); onSceneChanged()
        val reply=when(action) {
            InspectionAction.CLOCKWISE -> "시계 방향 90도"
            InspectionAction.COUNTERCLOCKWISE -> "반시계 방향 90도"
            InspectionAction.OFF -> "치수 숨김"
            else -> measurements.reply(if(scene==HandsetScene.BATTERY) 3 else phoneStep,if(scene==HandsetScene.SECTION) "all" else dimension)
        }
        note(reply); return reply
    }
    var heightStep = settings.getInt("heightStep",6).coerceIn(0,9)
        private set
    var onHeightChanged:(Int)->Unit={}
    var depthMode = false
    private var depthCode = 30
    var onCalibrationChanged: (Boolean)->Unit = {}
    var turnJoint:(Boolean)->Boolean={false}
    var openGallery:()->Unit={}
    private var photoCode: Int? = null
    private var nextPhoto = 33
    private val releaseShutter = Runnable { photoCode=null; invalidate() }
    private var startY = 0f
    private var startX = 0f
    private var swiping = false
    private val ink=Paint().apply { isFilterBitmap=false; color=Color.LTGRAY; strokeWidth=2f }
    var calibrating=false
        set(value){field=value; onCalibrationChanged(value); invalidate()}
    private var recognizer:SpeechRecognizer?=null
    private var usingDeviceRecognizer=false
    private var useDefaultRecognizer=false
    private var speaker:TextToSpeech?=null
    private var listening=false
    init {
        contentDescription="폰 마커 보드. 탭하면 다음 장면, 길게 누르면 한국어 명령."
        setOnClickListener {
            if (depthMode) {
                val first=if(depthCode>=35) 36 else 31
                depthCode = if (depthCode == first) first+1 else first; invalidate()
            }
            else if(calibrating) alignTap()
            else if(legacy) choose(originalScenes[(originalScenes.indexOf(scene)+1)%originalScenes.size])
            else advance(1)
        }
        setOnLongClickListener { if(depthMode) { depthMode=false; calibrating=false } else if(!calibrating) listen(); true }
    }
    fun startDepth(eye:Boolean=false) { depthCode = if(eye) 35 else 30; depthMode = true; calibrating = true }
    fun takePhoto() {
        if (calibrating || photoCode!=null) return
        photoCode=nextPhoto; nextPhoto=if(nextPhoto==33) 34 else 33
        invalidate(); postDelayed(releaseShutter,2500)
    }
    override fun onDetachedFromWindow() {
        removeCallbacks(releaseShutter); photoCode=null
        super.onDetachedFromWindow()
    }
    fun adjustHeight(delta: Int) {
        heightStep = (heightStep+delta).coerceIn(0,9)
        settings.edit().putInt("heightStep",heightStep).apply()
        showHeightUntil=android.os.SystemClock.elapsedRealtime()+2500
        onHeightChanged(heightStep)
        note("모형 높이 ${heightStep}/9"); invalidate()
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!calibrating) when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { startY = event.y; startX = event.x; swiping = false }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val dy = event.y-startY
                if (!swiping && kotlin.math.abs(dy) > min(width,height)*.05 &&
                    kotlin.math.abs(dy) > kotlin.math.abs(event.x-startX)) {
                    swiping = true; cancelLongPress(); isPressed=false
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.onTouchEvent(cancel); cancel.recycle()
                    adjustHeight(if(dy<0) 1 else -1)
                }
                if (swiping) return true
            }
        }
        return super.onTouchEvent(event)
    }
    fun choose(next:HandsetScene) {
        if(scene.modelKey!="handset" && next.modelKey=="handset") resetHandset()
        scene=next
        if(next in HandsetScene.armSteps || next==HandsetScene.ARM_OPEN) armMode=true
        if(next in HandsetScene.steps || next in originalScenes) armMode=false
        val position=steps.indexOf(next)
        if(position>=0) { if(armMode) armStep=position else phoneStep=position }
        if(turns!=0 || inspectingPhone && dimension!="off") signalInspection()
        invalidate(); onSceneChanged(); onChoice(next)
    }
    fun resetHandset() {
        signalInspection()
        modelTurns["handset"]=0; dimension="off"
    }
    fun openAssembly(arm:Boolean) {
        if(!arm) resetHandset()
        choose(if(arm) HandsetScene.armSteps[armStep] else HandsetScene.steps[phoneStep])
    }
    fun resumeAssembly()=choose(steps[step])
    fun advance(delta:Int)=choose(steps[(step+delta).coerceIn(0,4)])
    fun explode()=choose(if(armMode) HandsetScene.ARM_OPEN else HandsetScene.EXPLODED)
    override fun onDraw(c:Canvas){
        c.drawColor(Color.rgb(40,40,40))
        // A centred 3% enlargement retains the quiet zones within the short screen edge.
        val size=min(width,height)*1.03f
        val x=(width-size)/2; val y=(height-size)/2
        val boardScene=if(calibrating) HandsetScene.ASSEMBLED else scene
        c.drawBitmap(images.getValue(boardScene).value,null,RectF(x,y,x+size,y+size),ink)
        val now=android.os.SystemClock.elapsedRealtime()
        if(!legacy && !calibrating && !linked && now<showInspectionUntil) {
            val n=inspectionCode-InspectionCode.FIRST
            val cell=inspectionTiles.width/10
            val l=n%10*cell; val t=n/10*cell
            val src=Rect(l,t,l+cell,t+cell)
            val half=.085f; val cy=.395f
            for(cx in floatArrayOf(.135f,.865f)) {
                c.drawBitmap(inspectionTiles,src,RectF(x+(cx-half)*size,y+(cy-half)*size,x+(cx+half)*size,y+(cy+half)*size),ink)
            }
            postInvalidateDelayed(showInspectionUntil-now+1)
        }
        val code = when {
            depthMode -> depthCode
            calibrating -> null
            photoCode!=null -> photoCode
            !linked && now<showHeightUntil -> 20+heightStep
            else -> null
        }
        if (code != null) {
            val cell = controlMarkers.height
            val left = (code-20)*cell
            val src = Rect(left,0,left+cell,cell)
            for (cy in (if(depthMode) floatArrayOf(.18f,.82f) else floatArrayOf(.18f)))
                c.drawBitmap(controlMarkers,src,RectF(x+.38f*size,y+(cy-.12f)*size,x+.62f*size,y+(cy+.12f)*size),ink)
            if(code in 20..29) postInvalidateDelayed(showHeightUntil-now+1)
        }
        if(calibrating) {
            c.drawLine(width*.5f-12,height*.5f,width*.5f+12,height*.5f,ink)
            c.drawLine(width*.5f,height*.5f-12,width*.5f,height*.5f+12,ink)
        }
    }
    private fun note(s:String){ Toast.makeText(host,s,Toast.LENGTH_SHORT).show() }
    fun listen() {
        if(listening) return
        if(host.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
            host.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),91); return
        }
        if(!SpeechRecognizer.isRecognitionAvailable(host) && !SpeechRecognizer.isOnDeviceRecognitionAvailable(host)) {
            note("사용할 수 있는 음성 인식 서비스가 없습니다."); return
        }
        try {
        if(recognizer==null) {
            usingDeviceRecognizer=!useDefaultRecognizer && SpeechRecognizer.isOnDeviceRecognitionAvailable(host)
            recognizer=if(usingDeviceRecognizer) SpeechRecognizer.createOnDeviceSpeechRecognizer(host)
                       else SpeechRecognizer.createSpeechRecognizer(host)
            recognizer?.setRecognitionListener(this)
        }
        if(speaker==null) speaker=TextToSpeech(host) { if(it==TextToSpeech.SUCCESS) speaker?.language=Locale.KOREAN }
        speaker?.stop(); listening=true; onListeningChanged(true)
        recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE,"ko-KR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,5)
        })
        } catch(e:RuntimeException) {
            listening=false; onListeningChanged(false); recognizer?.destroy(); recognizer=null
            note("음성 인식을 시작하지 못했어요. 음성을 다시 눌러 주세요.")
        }
    }
    override fun onResults(results:Bundle?) {
        if(!listening) return
        listening=false; onListeningChanged(false)
        if(!isShown || calibrating) return
        val choices=results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
        val cmd=choices.firstNotNullOfOrNull { demoCommand(it,step,armMode && !legacy) }
        val reply=if(cmd==null) "명령을 알아듣지 못했어요. 음성을 누르고 다시 말씀해 주세요." else applySpoken(cmd)
        android.util.Log.i("AssemblyRemote","음성 명령 · $reply")
        note(reply)
        speaker?.speak(reply,TextToSpeech.QUEUE_FLUSH,null,"scene")
    }
    internal fun applySpoken(cmd:VoiceCommand):String {
        var next=cmd.scene
        if(cmd.action==DemoAction.SELECT_PHONE && !legacy) resetHandset()
        if(legacy && next in HandsetScene.steps) next=HandsetScene.ASSEMBLED
        val sameAssembly=cmd.inspection!=null && next?.modelKey==scene.modelKey &&
            (next==HandsetScene.FRAME || next==HandsetScene.BASE)
        if(next!=null && !sameAssembly && (!legacy || next in originalScenes)) choose(next)
        if(!legacy) cmd.inspection?.let { return inspect(it) }
        return when(cmd.action) {
            DemoAction.HIGHER,DemoAction.LOWER -> { adjustHeight(if(cmd.action==DemoAction.HIGHER) 1 else -1); "높이 ${heightStep}단계" }
            DemoAction.PHOTO -> { takePhoto(); "폰 마커를 보면 사진 한 장을 촬영합니다." }
            DemoAction.ORDER -> steps.joinToString(", ") { it.title }+" 순서예요."
            DemoAction.GALLERY -> { if(!legacy) openGallery(); "고래상어, 불사조, 독수리, 리틀 도쿄, 줄무늬 물고기" }
            DemoAction.HELP -> "모델 이름, 다음 단계, 분해도, 오른쪽 90도 회전, 높이 올려, 사진 한 장이라고 말해 보세요."
            DemoAction.REPLAY -> { choose(if(legacy) HandsetScene.ASSEMBLED else steps.first()); "조립 처음 단계" }
            DemoAction.RESET_TURN -> {
                modelTurns.remove(scene.modelKey); signalInspection(); onInspectionChanged(inspectionCode)
                "모델 기본 방향 0도"
            }
            DemoAction.JOINT_LEFT,DemoAction.JOINT_RIGHT -> {
                val right=cmd.action==DemoAction.JOINT_RIGHT
                if(turnJoint(right)) (if(right) "관절 오른쪽" else "관절 왼쪽")+" 45도"
                else "연결된 로봇팔의 2단계 이상이나 분해도에서 관절을 돌릴 수 있어요."
            }
            DemoAction.SELECT_PHONE,null -> if(next!=null && scene==next) caption else "이 보드에서 사용할 수 없는 명령이에요."
        }
    }
    override fun onError(error:Int){
        val active=listening; listening=false; onListeningChanged(false)
        if(active && isShown && usingDeviceRecognizer &&
            (error==SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error==SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)) {
            useDefaultRecognizer=true; recognizer?.destroy(); recognizer=null
            post { if(isShown && !calibrating) listen() }; return
        }
        if(active && isShown) note(if(error==SpeechRecognizer.ERROR_NO_MATCH || error==SpeechRecognizer.ERROR_SPEECH_TIMEOUT) "음성을 다시 눌러 말씀해 주세요." else "음성 인식 오류 $error")
    }
    fun pause(){ listening=false; onListeningChanged(false); recognizer?.cancel(); speaker?.stop() }
    fun release(){ pause(); recognizer?.destroy(); speaker?.shutdown() }
    override fun onReadyForSpeech(params:Bundle?) { if(listening) android.util.Log.i("AssemblyRemote","한국어 음성 입력 준비") }
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB:Float) {}
    override fun onBufferReceived(buffer:ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(partialResults:Bundle?) {}
    override fun onEvent(eventType:Int,params:Bundle?) {}
}
