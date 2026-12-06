package dev.markerassembly.remote

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.RectF
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ScrollView
import dev.markerassembly.HandsetScene
import dev.markerassembly.InspectionCode

class VoiceChecks:Instrumentation() {
    override fun onCreate(arguments:Bundle?) { super.onCreate(arguments); start() }
    private fun children(v:View):Sequence<View> = sequence {
        yield(v)
        if(v is ViewGroup) for(i in 0 until v.childCount) yieldAll(children(v.getChildAt(i)))
    }
    private fun checkPanelLayout(board:PhoneBoard) {
        val frame=board.parent as FrameLayout
        val panel=children(frame).filterIsInstance<ScrollView>().first()
        val density=board.resources.displayMetrics.density
        for((width,height) in listOf(875 to 970,360 to 780,780 to 360)) {
            val w=(width*density).toInt(); val h=(height*density).toInt()
            repeat(3) {
                children(frame).forEach { it.forceLayout() }
                frame.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
                frame.layout(0,0,w,h)
            }
            val area=RectF(panel.left.toFloat(),panel.top.toFloat(),panel.right.toFloat(),panel.bottom.toFloat())
            check(area.width()>0 && area.height()>0 && area.left>=0 && area.right<=w && area.top>=0 && area.bottom<=h) {
                "panel bounds $area outside ${w}x$h for ${width}x$height"
            }
            val side=minOf(board.width,board.height)*1.03f
            val x=board.left+(board.width-side)/2; val y=board.top+(board.height-side)/2
            fun clear(cx:Float,cy:Float,half:Float) {
                val marker=RectF(x+(cx-half)*side,y+(cy-half)*side,x+(cx+half)*side,y+(cy+half)*side)
                check(!RectF.intersects(area,marker)) { "panel over marker at ${width}x$height: $area $marker" }
            }
            for(cx in listOf(.16f,.84f)) for(cy in listOf(.16f,.84f)) clear(cx,cy,.132f)
            for(cx in listOf(.135f,.865f)) for(cy in listOf(.38f,.62f)) clear(cx,cy,.095f)
            for(cy in listOf(.18f,.82f)) clear(.5f,cy,.12f)
            for(cx in listOf(.324f,.676f)) clear(cx,.16f,.055f)
            for(b in children(panel).filterIsInstance<Button>().filter { it.visibility==View.VISIBLE }) {
                check(b.width>=48*density-1 && b.height>=48*density-1) { "small target: ${b.text} ${b.width}x${b.height}" }
            }
        }
    }
    override fun onStart() {
        val result=Bundle()
        try {
            val app=startActivitySync(Intent(targetContext,RemoteActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            var failure:Throwable?=null
            runOnMainSync {
                try {
                    children(app.window.decorView).filterIsInstance<Button>().first { it.text=="폰 마커 보드 열기" }.performClick()
                    val board=children(app.window.decorView).filterIsInstance<PhoneBoard>().first()
                    val active=PhoneBoard::class.java.getDeclaredField("listening").also { it.isAccessible=true }
                    fun hear(vararg phrases:String) {
                        active.setBoolean(board,true)
                        val bundle=Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,ArrayList(phrases.toList())) }
                        board.onResults(bundle); board.onResults(bundle)
                    }
                    fun turns()=InspectionCode.turns(board.inspectionCode)
                    check(board.scene==HandsetScene.FRAME && turns()==0)
                    hear("전체 길이");hear("시계 방향 90도");hear("로봇팔");hear("스마트폰")
                    check(board.dimension=="off" && turns()==0) { "smartphone retained rotated dimensions on re-entry" }
                    hear("전체 길이");hear("시계 방향 90도");hear("스마트폰 보여줘")
                    check(board.dimension=="off" && turns()==0) { "explicit smartphone selection did not reset inspection" }
                    hear("오른쪽으로 구십 도 돌려"); check(turns()==1)
                    hear("다음 단계"); check(board.scene==HandsetScene.BOARD && turns()==1)
                    hear("전체 길이를 알려줘"); check(board.dimension=="all")
                    hear("치수 숨겨"); check(board.dimension=="off")
                    for((name,scene) in listOf("독수리" to HandsetScene.EAGLE,"불사조" to HandsetScene.PHOENIX,
                        "고래상어" to HandsetScene.MOSI,"리틀 도쿄" to HandsetScene.TOKYO,"줄무늬 물고기" to HandsetScene.FISH,"로봇팔" to HandsetScene.BASE)) {
                        hear("음",name+" 보여줘"); check(board.scene==scene && turns()==0)
                        hear("반시계 방향으로 90도 회전"); check(turns()==3)
                        hear("기본 방향"); check(turns()==0)
                    }
                    hear("로봇팔 3단계"); check(board.scene==HandsetScene.UPPER)
                    hear("분해도"); check(board.scene==HandsetScene.ARM_OPEN)
                    hear("스마트폰"); check(board.scene==HandsetScene.FRAME && turns()==0)
                    val height=PhoneBoard::class.java.getDeclaredField("heightStep").also { it.isAccessible=true }
                    val saved=height.getInt(board)
                    if(saved==9){hear("높이 내려");check(height.getInt(board)==8);hear("높이 올려")}
                    else {hear("높이 올려");check(height.getInt(board)==saved+1);hear("높이 내려")}
                    check(height.getInt(board)==saved)
                    check(children(app.window.decorView).filterIsInstance<Button>().none { it.text=="물고기" })
                    checkPanelLayout(board)
                    for((phrase,expected) in listOf("사진 한 장" to DemoAction.PHOTO,"조립 순서" to DemoAction.ORDER,
                        "관절 왼쪽으로 45도 돌려" to DemoAction.JOINT_LEFT,"관절 오른쪽으로 45도 돌려" to DemoAction.JOINT_RIGHT,
                        "갤러리 열어" to DemoAction.GALLERY,"조립 처음부터" to DemoAction.REPLAY)) {
                        check(demoCommand(phrase,0,false)?.action==expected) { phrase }
                    }
                } catch(e:Throwable){failure=e} finally {app.finish()}
            }
            failure?.let { throw it }
            result.putString("stream","PASS: Korean voice controls, model selection and turns, folded/unfolded/landscape marker clearance and 48dp touch targets")
            finish(Activity.RESULT_OK,result)
        } catch(e:Throwable) {
            result.putString("stream",android.util.Log.getStackTraceString(e)); finish(Activity.RESULT_CANCELED,result)
        }
    }
}
