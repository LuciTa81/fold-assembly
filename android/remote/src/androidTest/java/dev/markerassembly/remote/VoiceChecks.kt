package dev.markerassembly.remote

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import dev.markerassembly.HandsetScene
import dev.markerassembly.InspectionCode

class VoiceChecks:Instrumentation() {
    override fun onCreate(arguments:Bundle?) { super.onCreate(arguments); start() }
    private fun children(v:View):Sequence<View> = sequence {
        yield(v)
        if(v is ViewGroup) for(i in 0 until v.childCount) yieldAll(children(v.getChildAt(i)))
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
                    for((phrase,expected) in listOf("사진 한 장" to DemoAction.PHOTO,"조립 순서" to DemoAction.ORDER,
                        "관절 왼쪽으로 45도 돌려" to DemoAction.JOINT_LEFT,"관절 오른쪽으로 45도 돌려" to DemoAction.JOINT_RIGHT,
                        "갤러리 열어" to DemoAction.GALLERY,"조립 처음부터" to DemoAction.REPLAY)) {
                        check(demoCommand(phrase,0,false)?.action==expected) { phrase }
                    }
                } catch(e:Throwable){failure=e} finally {app.finish()}
            }
            failure?.let { throw it }
            result.putString("stream","PASS: Korean recognition results, duplicate suppression, model selection, turns, portrait return, steps, dimensions, height, photo and joint intents")
            finish(Activity.RESULT_OK,result)
        } catch(e:Throwable) {
            result.putString("stream",android.util.Log.getStackTraceString(e)); finish(Activity.RESULT_CANCELED,result)
        }
    }
}
