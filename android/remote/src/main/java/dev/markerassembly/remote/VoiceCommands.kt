package dev.markerassembly.remote

import dev.markerassembly.HandsetScene
import dev.markerassembly.InspectionAction

internal fun spokenInspection(phrase: String): InspectionAction? {
    val words = phrase.lowercase().filter { it.isLetterOrDigit() }
    if (listOf("길이", "치수", "측정선", "몇밀리", "몇미리", "몇mm", "사이즈", "크기").any { it in words }) {
        return when {
            listOf("숨", "꺼", "끄", "지워", "지우", "제거", "해제", "없애", "그만", "취소", "종료", "닫").any { it in words } -> InspectionAction.OFF
            listOf("전체", "완성품", "폰의길이", "폰길이", "본체").any { it in words } -> InspectionAction.ALL
            else -> InspectionAction.PART
        }
    }
    if ("원래" in words || "돌아가" in words) return null
    val turn = listOf("회전", "돌려", "돌리", "90도", "구십도", "아흔도").any { it in words }
    return when {
        "반시계" in words || "역시계" in words || ("시계" in words && "반대" in words) ||
            "좌회전" in words || turn && ("왼" in words || "좌측" in words || "좌로" in words) -> InspectionAction.COUNTERCLOCKWISE
        "시계방향" in words || "우회전" in words || turn -> InspectionAction.CLOCKWISE
        else -> null
    }
}

private val stepNames=listOf(
    listOf("1단계","일단계","첫단계","첫번째","처음","프레임"),
    listOf("2단계","이단계","두번째","둘째","메인보드","기판"),
    listOf("3단계","삼단계","세번째","셋째","카메라"),
    listOf("4단계","사단계","네번째","넷째"),
    listOf("5단계","오단계","다섯번째","마지막","디스플레이","완성")
)

internal fun spokenScene(phrase:String,step:Int,arm:Boolean=false):HandsetScene? {
    val words=phrase.lowercase().filter { it.isLetterOrDigit() }
    val robot="로봇" in words || "로보트" in words
    val phone="폰" in words || "휴대전화" in words
    val armContext=robot || (arm && !phone)
    val steps=if(armContext) HandsetScene.armSteps else HandsetScene.steps
    val part=stepNames.indexOfFirst { names -> names.any { it in words } }
    return when {
        "불사조" in words || "피닉스" in words -> HandsetScene.PHOENIX
        "독수리" in words || "이글" in words -> HandsetScene.EAGLE
        "도쿄" in words || "동경" in words || "tokyo" in words -> HandsetScene.TOKYO
        "고래" in words || "모시" in words || "모씨" in words || "상어" in words -> HandsetScene.MOSI
        "줄무늬" in words || "물고기" in words || "수족관" in words || "헤엄" in words -> HandsetScene.FISH
        "분해" in words || "펼쳐" in words -> if(armContext) HandsetScene.ARM_OPEN else HandsetScene.EXPLODED
        "다음" in words -> steps[(step+1).coerceAtMost(4)]
        "이전" in words || "뒤로" in words -> steps[(step-1).coerceAtLeast(0)]
        armContext && ("집어" in words || "집게" in words || "그리퍼" in words || "손목" in words) -> HandsetScene.GRIPPER
        armContext && "어깨" in words -> HandsetScene.SHOULDER
        armContext && "위팔" in words -> HandsetScene.UPPER
        armContext && "아래팔" in words -> HandsetScene.FOREARM
        armContext && "받침" in words -> HandsetScene.BASE
        "디스플레이" in words || "카메라" in words || "프레임" in words || "기판" in words || "메인보드" in words ->
            HandsetScene.steps[part]
        "단면" in words -> HandsetScene.SECTION
        "조립완료" in words || "완성품" in words -> if(armContext) HandsetScene.GRIPPER else HandsetScene.ASSEMBLED
        ("배터리" in words || "밧데리" in words) && "단계" !in words -> HandsetScene.BATTERY
        part>=0 -> steps[part]
        robot -> HandsetScene.BASE
        phone -> HandsetScene.FRAME
        "조립" in words || "원래" in words -> steps[step]
        else -> null
    }
}

internal enum class DemoAction { HIGHER, LOWER, PHOTO, JOINT_LEFT, JOINT_RIGHT, ORDER, GALLERY, HELP, REPLAY, RESET_TURN, SELECT_PHONE }

internal data class VoiceCommand(val scene:HandsetScene?=null,val inspection:InspectionAction?=null,val action:DemoAction?=null)

internal fun demoCommand(text:String,step:Int,arm:Boolean):VoiceCommand? {
    val words=text.lowercase().filter { it.isLetterOrDigit() }
    if(words.isEmpty()) return null
    val action=when {
        "기본방향" in words || "회전초기화" in words || "세로로" in words || "원래방향" in words -> DemoAction.RESET_TURN
        "사진" in words || "캡처" in words || "캡쳐" in words || "촬영" in words -> DemoAction.PHOTO
        "순서" in words -> DemoAction.ORDER
        "도움말" in words || "명령어" in words || "사용법" in words || "기능알려" in words -> DemoAction.HELP
        "갤러리" in words && spokenScene(words,step,arm)==null -> DemoAction.GALLERY
        "다시재생" in words || "처음부터" in words -> DemoAction.REPLAY
        "45도" in words || "사십오도" in words || "마흔다섯도" in words || "관절" in words -> when(spokenInspection(words)) {
            InspectionAction.CLOCKWISE -> DemoAction.JOINT_RIGHT
            InspectionAction.COUNTERCLOCKWISE -> DemoAction.JOINT_LEFT
            else -> null
        }
        "올려" in words || "높여" in words || "높게" in words || "위로" in words -> DemoAction.HIGHER
        "내려" in words || "낮춰" in words || "낮게" in words || "아래로" in words -> DemoAction.LOWER
        else -> null
    }
    if(action!=null) return VoiceCommand(action=action)
    val inspect=spokenInspection(words)
    val scene=spokenScene(words,step,arm)
    // "폰 전체 길이" measures the current phone step. An explicit model name
    // can also select a gallery model and turn it in the same utterance.
    if(inspect!=null) return VoiceCommand(scene=scene,inspection=inspect)
    if(scene==HandsetScene.FRAME && ("폰" in words || "휴대전화" in words) && "단계" !in words && "프레임" !in words)
        return VoiceCommand(scene=scene,action=DemoAction.SELECT_PHONE)
    return scene?.let { VoiceCommand(scene=it) }
}
