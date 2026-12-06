package dev.markerassembly.remote

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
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
    private lateinit var panelScroll:ScrollView
    private lateinit var ui:RemoteUi
    private var inBoard=false
    private var menuOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    private val controls=mutableListOf<Button>()
    private fun state(s:String) = runOnUiThread { state.text=s; android.util.Log.i("AssemblyRemote",s) }
    private fun feedback(s:String) = runOnUiThread {
        feedback.text=s; feedback.visibility=View.VISIBLE; android.util.Log.i("AssemblyRemote",s)
        if (s.startsWith("안경 앱 연결") && inBoard && !board.legacy && !board.calibrating) syncBoard()
        if (inBoard && board.calibrating && s in listOf("착용 위치 저장됨","두 거리 보정 완료","네 점 정렬 완료","먼저 네 점 정렬을 완료하세요","정렬점이 겹치거나 오차가 큽니다. 다시 시작하세요")) {
            board.depthMode = false; board.calibrating = false
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
        }
    }
    private fun enable(ready:Boolean) = runOnUiThread {
        connected=ready; board.linked=ready; controls.forEach { it.isEnabled=ready }; install.isEnabled=ready && !uploading
        if(inBoard) {
            board.onSceneChanged()
            if(ready && !board.calibrating && !board.legacy) syncBoard()
        }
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
        ui=RemoteUi(this)
        board=PhoneBoard(this) { if(connected) command("save") }
        boardFrame=FrameLayout(this).apply { setBackgroundColor(Color.rgb(40,40,40)); addView(board) }
        createBoardTools()
        board.onCalibrationChanged={ layoutBoard() }
        boardFrame.addOnLayoutChangeListener { _,l,t,r,b,ol,ot,or,ob ->
            if(r-l!=or-ol || b-t!=ob-ot) layoutBoard()
        }
        createMenu()
    }
    private fun dp(n:Int)=ui.dp(n)
    private fun column()=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun sectionTitle(container:LinearLayout,text:String,icon:Glyph) {
        val heading=ui.label(text,19f,ui.ink,700).apply {
            gravity=Gravity.CENTER_VERTICAL
            setCompoundDrawablesRelative(ui.glyph(icon,21,ui.muted),null,null,null)
            compoundDrawablePadding=dp(9)
        }
        container.addView(heading)
    }
    private fun createMenu() {
        val body=column().apply { setPadding(dp(16),dp(20),dp(16),dp(24)) }
        val shell=FrameLayout(this).apply { addView(body,FrameLayout.LayoutParams(-1,-2,Gravity.TOP or Gravity.CENTER_HORIZONTAL)) }
        menu=ScrollView(this).apply {
            setBackgroundColor(ui.page); isFillViewport=true; addView(shell)
            setOnApplyWindowInsetsListener { v,ins ->
                val bars=ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                v.setPadding(bars.left,bars.top,bars.right,bars.bottom); ins
            }
        }
        shell.addOnLayoutChangeListener { _,l,_,r,_,_,_,_,_ ->
            val params=body.layoutParams as FrameLayout.LayoutParams
            val width=(r-l).coerceAtMost(dp(600))
            if(width>0 && params.width!=width) { params.width=width; body.layoutParams=params }
        }
        fun card()=column().also {
            it.setPadding(dp(18),dp(17),dp(18),dp(15)); it.background=ui.surface(ui.paper,20,0xffdce3d8.toInt())
            body.addView(it,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
        }
        fun row(parent:LinearLayout)=LinearLayout(this).also { parent.addView(it) }
        fun button(parent:LinearLayout,s:String,tone:ButtonTone=ButtonTone.PAPER,needsLink:Boolean=true,
                   icon:Glyph?=null,run:()->Unit):Button {
            val key=ui.button(s,tone,icon) { runCatching(run).onFailure { e -> state("요청 실패 · ${e.javaClass.simpleName}") } }
            val across=parent.orientation==LinearLayout.HORIZONTAL
            val lp=if(across) LinearLayout.LayoutParams(0,-2,1f) else LinearLayout.LayoutParams(-1,-2)
            lp.topMargin=dp(9); if(across && parent.childCount>0) lp.marginStart=dp(7)
            parent.addView(key,lp)
            if(needsLink) { controls+=key; key.isEnabled=false }
            return key
        }
        val hero=FrameLayout(this).apply { background=ui.surface(ui.panel,24); clipToOutline=true }
        body.addView(hero)
        val preview=ImageView(this).apply {
            setImageResource(R.drawable.arm_preview); scaleType=ImageView.ScaleType.MATRIX
            // Bound the illustrated arm within its source frame.
            addOnLayoutChangeListener { _,l,t,r,b,_,_,_,_ ->
                imageMatrix=android.graphics.Matrix().apply {
                    setRectToRect(android.graphics.RectF(116f,4f,358f,361f),
                        android.graphics.RectF(0f,0f,(r-l).toFloat(),(b-t).toFloat()),android.graphics.Matrix.ScaleToFit.CENTER)
                }
            }
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val c=ui.panel
            colorFilter=ColorMatrixColorFilter(floatArrayOf(
                0f,.76f,0f,0f,Color.red(c).toFloat(),0f,.86f,0f,0f,Color.green(c).toFloat(),
                0f,.51f,0f,0f,Color.blue(c).toFloat(),0f,0f,0f,1f,0f))
        }
        hero.addView(preview,FrameLayout.LayoutParams(dp(100),dp(91),Gravity.TOP or Gravity.END).apply {
            marginEnd=dp(16); topMargin=dp(7)
        })
        val intro=column().apply { setPadding(dp(20),dp(22),dp(20),dp(18)) }
        hero.addView(intro)
        val introText=column().apply { setPadding(0,0,dp(90),0) }
        intro.addView(introText)
        introText.addView(ui.label("Fold Assembly",32f,ui.onDark,700))
        introText.addView(ui.label("Rokid 안경용 조립 리모컨",15f,0xffc1d2c3.toInt()).apply { setPadding(0,dp(6),0,dp(21)) })
        button(intro,"폰 마커 보드 열기",ButtonTone.ACCENT,false,Glyph.OPEN) { openBoard(false) }
        val device=card()
        sectionTitle(device,"안경 연결",Glyph.GLASSES)
        state=ui.label("Hi Rokid에 연결하세요",15f,ui.muted).apply { setPadding(0,dp(9),0,dp(2)) }
        device.addView(state)
        button(device,"Hi Rokid 연결",ButtonTone.INK,false) {
            AuthorizationHelper.requestAuthorization(this,emptyArray<GlassPermission>(),71)?.let { authorize(it.first,it.second) }
        }
        val installRow=row(device)
        install=button(installRow,"안경에 설치") { upload() }
        button(installRow,"안경에서 열기") { openGlass() }
        feedback=ui.label("",14f,ui.muted).apply { visibility=View.GONE; setPadding(0,dp(9),0,0) }
        device.addView(feedback)
        val calibration=card()
        sectionTitle(calibration,"위치 보정",Glyph.TARGET)
        calibration.addView(ui.label("안경 속 십자를 폰 중앙에 맞추세요.",14f,ui.muted).apply { setPadding(0,dp(8),0,0) })
        val fit=row(calibration)
        button(fit,"착용 위치 맞춤",needsLink=false) { openBoard(true); board.startDepth(true) }
        button(fit,"두 거리 보정",needsLink=false) { openBoard(true); board.startDepth() }
        val align=row(calibration)
        button(align,"정렬 시작") { command("align"); openBoard(true) }
        button(align,"정렬점 저장") { command("save") }
        button(align,"정렬 취소") { command("cancel") }
        val extra=card()
        val details=column().apply { visibility=View.GONE }
        lateinit var toggle:Button
        toggle=ui.button("추가 도구 및 모델 출처",ButtonTone.PAPER) {
            val expanded=details.visibility!=View.VISIBLE
            details.visibility=if(expanded) View.VISIBLE else View.GONE
            toggle.setCompoundDrawablesRelative(null,null,ui.glyph(if(expanded) Glyph.UP else Glyph.DOWN,16,ui.ink),null)
            toggle.stateDescription=if(expanded) "펼쳐짐" else "접힘"
        }
        toggle.setCompoundDrawablesRelative(null,null,ui.glyph(Glyph.DOWN,16,ui.ink),null)
        toggle.stateDescription="접힘"; extra.addView(toggle,LinearLayout.LayoutParams(-1,-2)); extra.addView(details)
        button(details,"조립 다시 재생") { command("play") }
        button(details,"AIUI 정렬용 십자 보드",needsLink=false) { openBoard(true) }
        button(details,"AIUI 네 장면 보드",needsLink=false) { openBoard(false,true) }
        details.addView(ui.label("Mosi · DigitalLife3D, Johnson Martin, Aaron Olsen (CC BY-NC 4.0)\nOpenMANIPULATOR-X · ROBOTIS\n불사조 · NORBERTO-3D　독수리 · AnimalMesh 3D\n리틀 도쿄 · Glen Fox / Sketchfab　물고기 · Quaternius",13f,ui.muted).apply {
            setPadding(0,dp(14),0,0); setLineSpacing(dp(3).toFloat(),1f)
        })
        setContentView(menu)
        systemBarIcons(true)
    }
    private fun systemBarIcons(lightBackground:Boolean) {
        val mask=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if(lightBackground) mask else 0,mask)
    }
    private fun createBoardTools() {
        boardTools=column().apply { setPadding(dp(12),dp(12),dp(12),dp(10)) }
        panelScroll=ScrollView(this).apply {
            background=ui.surface(ui.panel,20,ui.line); clipToOutline=true; elevation=dp(3).toFloat()
            isVerticalScrollBarEnabled=true; addView(boardTools)
        }
        boardFrame.addView(panelScroll,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))
        val header=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL; setPadding(dp(3),0,dp(3),dp(6)) }
        boardTools.addView(header)
        val title=ui.label("",20f,ui.onDark,700).apply { accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE }
        header.addView(title,LinearLayout.LayoutParams(0,-2,1f))
        val counter=ui.label("",13f,ui.accent,600).apply {
            typeface=Typeface.MONOSPACE; setPadding(dp(8),dp(4),dp(8),dp(4)); background=ui.surface(0xff334436.toInt(),7)
        }
        header.addView(counter)
        fun row()=LinearLayout(this).also {
            it.gravity=Gravity.CENTER_VERTICAL
            boardTools.addView(it,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(5) })
        }
        fun action(row:LinearLayout,label:String,tone:ButtonTone=ButtonTone.TOOL,icon:Glyph?=null,run:()->Unit):Button {
            val b=ui.button(label,tone,icon,run)
            row.addView(b,LinearLayout.LayoutParams(0,-2,1f).apply { if(row.childCount>0) marginStart=dp(4) })
            return b
        }
        val models=row().apply {
            background=ui.surface(0xff101c17.toInt(),12)
            setPadding(dp(3),dp(3),dp(3),dp(3))
        }
        val phone=action(models,"스마트폰",ButtonTone.TAB) { board.openAssembly(false) }
        val robot=action(models,"로봇팔",ButtonTone.TAB) { board.openAssembly(true) }
        val whale=action(models,"고래상어",ButtonTone.TAB) { board.choose(HandsetScene.MOSI) }
        lateinit var animals:Button
        animals=action(models,"갤러리 ▾",ButtonTone.TAB) {
            PopupMenu(android.view.ContextThemeWrapper(this,android.R.style.Theme_Material),animals).apply {
                for(s in listOf(HandsetScene.MOSI,HandsetScene.PHOENIX,HandsetScene.EAGLE,HandsetScene.TOKYO,HandsetScene.FISH))
                    menu.add(s.title).setOnMenuItemClickListener { board.choose(s); true }
                show()
            }
        }
        val navigation=row()
        val prev=action(navigation,"이전",icon=Glyph.LEFT) { board.advance(-1) }
        val assembly=action(navigation,"조립") { board.resumeAssembly() }
        val exploded=action(navigation,"분해도") { board.explode() }
        val next=action(navigation,"다음",icon=Glyph.RIGHT) { board.advance(1) }
        val inspection=row()
        val left=action(inspection,"↶ 90°") { board.inspect(InspectionAction.COUNTERCLOCKWISE) }
        left.contentDescription="모형 반시계 방향 90도 회전"
        val measure=action(inspection,"치수") { board.inspect(if(board.dimension=="part") InspectionAction.OFF else InspectionAction.PART) }
        val fullMeasure=action(inspection,"전체 길이") { board.inspect(if(board.dimension=="all") InspectionAction.OFF else InspectionAction.ALL) }
        board.turnJoint={ right ->
            val ok=connected && board.scene.modelKey=="arm" && board.scene!=HandsetScene.BASE
            if(ok) command(if(right) "arm/cw" else "arm/ccw")
            ok
        }
        board.openGallery={ animals.performClick() }
        val jointLeft=action(inspection,"팔 ↶ 45°") { board.turnJoint(false) }
        val jointRight=action(inspection,"팔 45° ↷") { board.turnJoint(true) }
        val right=action(inspection,"90° ↷") { board.inspect(InspectionAction.CLOCKWISE) }
        right.contentDescription="모형 시계 방향 90도 회전"
        val modes=row()
        val mic=action(modes,"음성",ButtonTone.ACCENT,Glyph.MIC) { board.listen() }
        mic.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        board.onListeningChanged={ active ->
            mic.text=if(active) "듣는 중" else "음성"
            mic.isActivated=active
            mic.stateDescription=if(active) "듣는 중" else null
        }
        action(modes,"사진 한 장",icon=Glyph.CAMERA) { board.takePhoto() }
        board.onInspectionChanged={ code -> if(connected) command("inspect/${board.scene.bank}/$code") }
        board.onHeightChanged={ step -> if(connected) command("height/$step") }
        board.onChoice={ if(connected && inBoard && !board.legacy && !board.calibrating) syncBoard() }
        board.onSceneChanged={
            title.text=board.scene.title
            val stepping=board.scene in board.steps
            counter.visibility=if(stepping) View.VISIBLE else View.GONE
            if(stepping) counter.text="${board.step+1} / 5"
            jointLeft.visibility=if(board.scene.modelKey=="arm" && board.scene!=HandsetScene.BASE && !board.legacy && connected) View.VISIBLE else View.GONE
            jointRight.visibility=jointLeft.visibility
            inspection.visibility=if(!board.legacy) View.VISIBLE else View.GONE
            measure.visibility=if(board.inspectingPhone) View.VISIBLE else View.GONE
            fullMeasure.visibility=measure.visibility
            measure.text=if(board.dimension=="part") "치수 끄기" else "치수"
            measure.isSelected=board.dimension=="part"; fullMeasure.isSelected=board.dimension=="all"
            val open=board.scene==HandsetScene.EXPLODED || board.scene==HandsetScene.ARM_OPEN
            prev.isEnabled=board.step>0; next.isEnabled=board.step<4
            robot.isSelected=board.scene.modelKey=="arm"; phone.isSelected=board.scene.modelKey=="handset"
            whale.isSelected=board.scene==HandsetScene.MOSI
            animals.isSelected=!robot.isSelected && !phone.isSelected && !whale.isSelected
            assembly.isSelected=stepping; exploded.isSelected=open
            if(inBoard) layoutBoard()
            android.util.Log.i("AssemblyRemote","보드 ${board.scene.key}")
        }
        board.onSceneChanged()
    }
    private fun layoutBoard() {
        val w=boardFrame.width; val h=boardFrame.height
        if(w<=0 || h<=0) return
        fun place(v:View,width:Int,height:Int,gravity:Int,side:Int=0,bottom:Int=0) {
            val p=v.layoutParams as FrameLayout.LayoutParams
            if(p.width==width && p.height==height && p.gravity==gravity && p.marginEnd==side && p.bottomMargin==bottom) return
            p.width=width; p.height=height; p.gravity=gravity; p.marginEnd=side; p.bottomMargin=bottom; v.layoutParams=p
        }
        val full=board.legacy || board.calibrating
        panelScroll.visibility=if(full) View.GONE else View.VISIBLE
        if(full) { place(board,-1,-1,Gravity.CENTER); return }
        val short=minOf(w,h)
        // Keep space for transient shutter, height and offline inspection codes.
        val safeW=(short*.51f).toInt(); val safeH=(short*.38f).toInt()
        val centered=safeW>=dp(330) && safeH>=dp(236)
        val landscape=w>h
        val pw=when {
            centered -> minOf(dp(386),safeW)
            landscape -> minOf(dp(360),w/2)-dp(12)
            else -> minOf(dp(386),w-dp(16))
        }.coerceAtLeast(1)
        boardTools.measure(View.MeasureSpec.makeMeasureSpec(pw,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
        val natural=boardTools.measuredHeight
        if(centered) {
            place(board,-1,-1,Gravity.CENTER)
            place(panelScroll,pw,minOf(natural,safeH),Gravity.CENTER)
        } else if(landscape) {
            place(board,(w-pw-dp(20)).coerceAtLeast(1),-1,Gravity.START or Gravity.CENTER_VERTICAL)
            place(panelScroll,pw,minOf(natural,(h-dp(16)).coerceAtLeast(1)),Gravity.END or Gravity.CENTER_VERTICAL,dp(8))
        } else {
            val panelH=minOf(natural,(h*.48f).toInt())
            place(board,-1,(h-panelH-dp(20)).coerceAtLeast(1),Gravity.TOP)
            place(panelScroll,pw,panelH,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,bottom=dp(8))
        }
    }
    private fun command(s:String) { link?.sendCustomCmd("rk_custom_client",Caps().apply { write("rk_custom_key"); write(s) }) }
    private fun syncBoard() {
        command(board.scene.key); command("inspect/${board.scene.bank}/${board.inspectionCode}")
        command("height/${board.heightStep}")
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
        if(!inBoard) menuOrientation=requestedOrientation
        requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val wasLegacy=board.legacy
        board.legacy=legacy
        if(!align && !legacy && board.scene.modelKey=="handset") board.resetHandset()
        if(legacy) board.choose(HandsetScene.ASSEMBLED) else if(wasLegacy) board.resumeAssembly()
        inBoard=true; board.depthMode=false; board.calibrating=align
        board.onSceneChanged()
        if(connected && !align && !legacy) syncBoard()
        setContentView(boardFrame)
        systemBarIcons(false)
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
        requestedOrientation=menuOrientation
        systemBarIcons(true)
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
