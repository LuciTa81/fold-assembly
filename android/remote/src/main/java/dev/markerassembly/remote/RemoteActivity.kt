package dev.markerassembly.remote

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import dev.markerassembly.HandsetScene
import dev.markerassembly.InspectionAction
import android.os.Bundle
import android.view.View
import android.view.KeyEvent
import android.widget.*
import com.rokid.cxr.Caps
import com.rokid.cxr.link.CXRLink
import com.rokid.cxr.link.callbacks.*
import com.rokid.cxr.link.utils.CxrDefs
import com.rokid.cxr.link.utils.GlassInfo
import com.rokid.sprite.aiapp.externalapp.auth.*
import java.io.File

class RemoteActivity : Activity() {
    private val target="dev.markerassembly.glasses"
    private var link:CXRLink?=null
    private var connected=false
    private var uploading=false
    private lateinit var state:TextView
    private lateinit var feedback:TextView
    private lateinit var install:Button
    private lateinit var menu:ScrollView
    private lateinit var board:PhoneBoard
    private lateinit var boardFrame:FrameLayout
    private lateinit var boardTools:LinearLayout
    private var inBoard=false
    private val controls=mutableListOf<Button>()
    private fun state(s:String) = runOnUiThread { state.text=s; android.util.Log.i("AssemblyRemote",s) }
    private fun feedback(s:String) = runOnUiThread {
        feedback.text=s; android.util.Log.i("AssemblyRemote",s)
        if (s.startsWith("안경 앱 연결") && inBoard && !board.legacy && !board.calibrating) syncBoard()
        if (inBoard && board.calibrating && s in listOf("착용 위치 저장됨","두 거리 보정 완료","네 점 정렬 완료","먼저 네 점 정렬을 완료하세요","정렬점이 겹치거나 오차가 큽니다. 다시 시작하세요")) {
            board.depthMode = false; board.calibrating = false
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
        }
    }
    private fun enable(ready:Boolean) = runOnUiThread {
        connected=ready; controls.forEach { it.isEnabled=ready }; install.isEnabled=ready && !uploading
    }
    private val callback=object:IGlassAppCbk {
        override fun onInstallAppResult(success:Boolean) {
            runOnUiThread { uploading=false; install.isEnabled=connected }
            state(if(success) "안경에 설치 완료" else "안경에서 설치 실패를 반환했습니다")
            if(success) runOnUiThread { openGlass() }
        }
        override fun onOpenAppResult(success:Boolean) { state(if(success) "안경 앱 열기 성공" else "안경 앱 열기 실패") }
        override fun onGlassAppResume(resumed:Boolean) { if(resumed) state("안경 앱 실행 중") }
        override fun onQueryAppResult(installed:Boolean) { state(if(installed) "연결됨 · 안경 앱 설치됨" else "연결됨 · 안경에 앱을 설치하세요") }
        override fun onUnInstallAppResult(success:Boolean) {}
        override fun onStopAppResult(success:Boolean) {}
    }
    private val linkCallback=object:ICXRLinkCbk {
        override fun onCXRLConnected(value:Boolean) {
            enable(value); state(if(value) "Rokid 연결됨" else "Rokid 연결 끊김")
            if(value) runOnUiThread { link?.appIsInstalled(callback) }
        }
        override fun onGlassBtConnected(value:Boolean) { if(!value) { enable(false); state("안경 Bluetooth 연결을 확인하세요") } }
        override fun onGlassAiAssistStart() {}
        override fun onGlassAiAssistStop() {}
        override fun onGlassAiInterrupt(value:Boolean) {}
        override fun onGlassDeviceInfo(info:GlassInfo) {}
        override fun onGlassWearingStatus(value:Boolean) {}
    }
    override fun onCreate(saved:Bundle?) {
        super.onCreate(saved)
        val body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(32,64,32,48) }
        fun label(s:String,sp:Float)=TextView(this).also { it.text=s; it.textSize=sp; it.setTextColor(Color.rgb(30,42,44)); it.setPadding(4,12,4,12); body.addView(it) }
        fun button(s:String,needsLink:Boolean=true,run:()->Unit)=Button(this).also {
            it.text=s; body.addView(it); it.setOnClickListener { runCatching(run).onFailure { e -> state("요청 실패 · ${e.javaClass.simpleName}") } }
            if(needsLink) { controls+=it; it.isEnabled=false }
        }
        label("Fold 조립 데모",27f)
        board=PhoneBoard(this) { if(connected) command("save") }
        boardFrame=FrameLayout(this).apply { addView(board) }
        createBoardTools()
        board.onCalibrationChanged={ active -> boardTools.visibility=if(active || board.legacy) View.GONE else View.VISIBLE }
        button("폰 마커 보드 열기",false) { openBoard(false) }
        label("로봇팔은 이전·다음으로 조립합니다. 고래상어를 누르면 Mosi가 폰 위를 헤엄칩니다.",15f)
        state=label("Hi Rokid에 연결하세요",17f)
        button("Hi Rokid 연결",false) {
            AuthorizationHelper.requestAuthorization(this,emptyArray<GlassPermission>(),71)?.let { authorize(it.first,it.second) }
        }
        install=button("안경에 설치") { upload() }
        button("안경에서 열기") { openGlass() }
        feedback=label("안경에서 오는 상태가 여기에 표시됩니다.",16f)
        button("조립 다시 재생") { command("play") }
        button("정렬 시작") { command("align"); openBoard(true) }
        button("두 거리 보정",false) { openBoard(true); board.startDepth() }
        button("착용 위치 맞춤",false) { openBoard(true); board.startDepth(true) }
        button("정렬점 저장") { command("save") }
        button("정렬 취소") { command("cancel") }
        button("AIUI 정렬용 십자 보드",false) { openBoard(true) }
        button("AIUI 네 장면 보드",false) { openBoard(false,true) }
        label("Mosi · DigitalLife3D, Johnson Martin, Aaron Olsen · CC BY-NC 4.0. 원본 유영을 경량화하고 단색으로 변환했습니다. 로봇팔 · ROBOTIS OpenMANIPULATOR-X.",14f)
        label("불사조 · NORBERTO-3D   독수리 · AnimalMesh 3D   리틀 도쿄 · Glen Fox / Sketchfab. 출처와 라이선스는 모델 크레딧에 있습니다.",14f)
        label("안경 속 십자와 폰 중앙을 겹쳐 정렬하세요. 뒤로 가기로 설정에 돌아옵니다.",15f)
        val scroll=ScrollView(this); menu=scroll; scroll.addView(body); setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { v,ins -> val bars=ins.getInsets(android.view.WindowInsets.Type.systemBars()); v.setPadding(bars.left,bars.top,bars.right,bars.bottom); ins }
    }
    private fun createBoardTools() {
        fun dp(v:Int)=(resources.displayMetrics.density*v+.5f).toInt()
        boardTools=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER }
        boardFrame.addView(boardTools,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))
        val title=TextView(this).apply {
            textSize=17f; setTextColor(Color.WHITE); gravity=Gravity.CENTER
            typeface=android.graphics.Typeface.create("sans-serif-medium",0)
            setPadding(0,0,0,dp(4)); accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        boardTools.addView(title)
        fun row()=LinearLayout(this).also { it.gravity=Gravity.CENTER; boardTools.addView(it) }
        fun action(row:LinearLayout,label:String,run:()->Unit)=Button(this).apply {
            text=label; textSize=15f; isAllCaps=false; minWidth=dp(56); minimumWidth=dp(56)
            setPadding(dp(12),0,dp(12),0); setTextColor(Color.WHITE)
            background=GradientDrawable().apply { cornerRadius=dp(7).toFloat(); setColor(Color.rgb(58,62,62)) }
            row.addView(this,LinearLayout.LayoutParams(-2,dp(50)).apply { setMargins(dp(2),dp(3),dp(2),0) })
            setOnClickListener { run() }
        }
        val models=row()
        val robot=action(models,"로봇팔") { board.openAssembly(true) }
        val whale=action(models,"고래상어") { board.choose(HandsetScene.MOSI) }
        val phone=action(models,"스마트폰") { board.openAssembly(false) }
        lateinit var animals:Button
        animals=action(models,"갤러리 ▾") {
            PopupMenu(this,animals).apply {
                for(s in listOf(HandsetScene.MOSI,HandsetScene.PHOENIX,HandsetScene.EAGLE,HandsetScene.TOKYO,HandsetScene.FISH))
                    menu.add(s.title).setOnMenuItemClickListener { board.choose(s); true }
                show()
            }
        }
        val navigation=row()
        val prev=action(navigation,"이전") { board.advance(-1) }
        val assembly=action(navigation,"조립") { board.resumeAssembly() }
        val next=action(navigation,"다음") { board.advance(1) }
        val modes=row()
        val exploded=action(modes,"분해도") { board.explode() }
        val mic=action(modes,"음성") { board.listen() }
        board.onListeningChanged={ active -> mic.text=if(active) "듣는 중" else "음성" }
        action(modes,"사진 한 장") { board.takePhoto() }
        val inspection=row()
        action(inspection,"↶ 90°") { board.inspect(InspectionAction.COUNTERCLOCKWISE) }
        val measure=action(inspection,"치수") { board.inspect(if(board.dimension=="part") InspectionAction.OFF else InspectionAction.PART) }
        val fullMeasure=action(inspection,"전체 길이") { board.inspect(if(board.dimension=="all") InspectionAction.OFF else InspectionAction.ALL) }
        action(inspection,"90° ↷") { board.inspect(InspectionAction.CLOCKWISE) }
        val armTurns=row()
        board.turnJoint={ right ->
            val ok=connected && board.scene.modelKey=="arm" && board.scene!=HandsetScene.BASE
            if(ok) command(if(right) "arm/cw" else "arm/ccw")
            ok
        }
        board.openGallery={ animals.performClick() }
        action(armTurns,"팔 ↶ 45°") { board.turnJoint(false) }
        action(armTurns,"팔 45° ↷") { board.turnJoint(true) }
        board.onInspectionChanged={ code -> if(connected) command("inspect/${board.scene.bank}/$code") }
        board.onChoice={ if(connected && inBoard && !board.legacy && !board.calibrating) syncBoard() }
        board.onSceneChanged={
            title.text=board.caption
            armTurns.visibility=if(board.scene.key.startsWith("arm") && board.scene!=HandsetScene.BASE && !board.legacy && connected) View.VISIBLE else View.GONE
            inspection.visibility=if(!board.legacy) View.VISIBLE else View.GONE
            measure.visibility=if(board.inspectingPhone) View.VISIBLE else View.GONE
            fullMeasure.visibility=measure.visibility
            measure.text=if(board.dimension=="part") "치수 끄기" else "치수"
            val stepping=board.scene in board.steps
            val open=board.scene==HandsetScene.EXPLODED || board.scene==HandsetScene.ARM_OPEN
            prev.isEnabled=board.step>0; next.isEnabled=board.step<4
            prev.alpha=if(prev.isEnabled) 1f else .38f; next.alpha=if(next.isEnabled) 1f else .38f
            for((v,selected) in listOf(robot to (board.armMode && (stepping || open)),whale to (board.scene==HandsetScene.MOSI),
                phone to (!board.armMode && (stepping || open)),assembly to stepping,exploded to open)) {
                v.isSelected=selected
                (v.background as GradientDrawable).setColor(if(selected) Color.rgb(43,100,86) else Color.rgb(58,62,62))
            }
            android.util.Log.i("AssemblyRemote","보드 ${board.scene.key}")
        }
        board.onSceneChanged()
    }
    private fun command(s:String) { link?.sendCustomCmd("rk_custom_client",Caps().apply { write("rk_custom_key"); write(s) }) }
    private fun syncBoard() {
        command(board.scene.key); command("inspect/${board.scene.bank}/${board.inspectionCode}")
    }
    override fun dispatchKeyEvent(event:KeyEvent):Boolean {
        if (inBoard && !board.calibrating &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0)
                board.adjustHeight(if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1)
            return true
        }
        return super.dispatchKeyEvent(event)
    }
    private fun openGlass() { state("안경 앱 여는 중"); link?.appStart("$target.AssemblyActivity",callback) }
    private fun upload() {
        if(uploading) return
        uploading=true; install.isEnabled=false; state("안경 앱 전송 중")
        Thread {
            runCatching {
                val dir=File(filesDir,"install"); dir.mkdirs()
                val apk=File(dir,"cxrL.apk")
                assets.open("assembly.apk").use { input -> apk.outputStream().use { input.copyTo(it) } }
                runOnUiThread {
                    runCatching { requireNotNull(link).appUploadAndInstall(apk.absolutePath,callback) }
                        .onFailure { uploading=false; install.isEnabled=connected; state("전송 실패 · ${it.javaClass.simpleName}") }
                }
            }.onFailure { runOnUiThread { uploading=false; install.isEnabled=connected; state("APK 읽기 실패") } }
        }.start()
    }
    private fun authorize(result:Int,data:Intent?) {
        val auth=AuthorizationHelper.parseAuthorizationResult(result,data)
        if(auth !is AuthResult.AuthSuccess || auth.token.isBlank()) { state("Hi Rokid 인증을 완료해 주세요"); return }
        link?.disconnect()
        val client=CXRLink(applicationContext); link=client
        client.configCXRSession(CxrDefs.CXRSession(CxrDefs.CXRSessionType.CUSTOMAPP,target))
        client.setCXRLinkCbk(linkCallback)
        client.setCXRCustomCmdCbk(object:ICustomCmdCbk {
            override fun onCustomCmdResult(key:String?,payload:ByteArray?) {
                if(key=="rk_custom_key" && payload!=null) runCatching { feedback(Caps.fromBytes(payload).at(0).string) }
            }
        })
        state("Rokid 연결 중"); client.connect(auth.token)
    }
    override fun onActivityResult(req:Int,result:Int,data:Intent?) {
        super.onActivityResult(req,result,data); if(req==71) authorize(result,data)
    }
    private fun openBoard(align:Boolean,legacy:Boolean=false) {
        val wasLegacy=board.legacy
        board.legacy=legacy
        if(legacy) board.choose(HandsetScene.ASSEMBLED) else if(wasLegacy) board.resumeAssembly()
        inBoard=true; board.depthMode=false; board.calibrating=align
        if(connected && !align && !legacy) syncBoard()
        setContentView(boardFrame)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.insetsController?.apply {
            systemBarsBehavior=android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(android.view.WindowInsets.Type.systemBars())
        }
    }
    @Deprecated("Legacy activity fallback")
    override fun onBackPressed(){
        if(!inBoard) { super.onBackPressed(); return }
        if(board.calibrating && connected) command("cancel")
        inBoard=false; board.pause(); setContentView(menu)
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.insetsController?.show(android.view.WindowInsets.Type.systemBars())
    }
    override fun onRequestPermissionsResult(req:Int,p:Array<String>,r:IntArray) {
        super.onRequestPermissionsResult(req,p,r)
        if(req==91 && inBoard) {
            if(r.firstOrNull()==android.content.pm.PackageManager.PERMISSION_GRANTED) board.listen()
            else Toast.makeText(this,"음성 명령에는 폰 마이크 권한이 필요합니다.",Toast.LENGTH_SHORT).show()
        }
    }
    override fun onStop(){ if(::board.isInitialized) board.pause(); super.onStop() }
    override fun onDestroy() { if(::board.isInitialized) board.release(); link?.disconnect(); super.onDestroy() }
}
