package dev.markerassembly

enum class HandsetScene(val bank:Int,val key:String,val title:String) {
    ASSEMBLED(1,"assembled","조립 완료"),
    EXPLODED(2,"exploded","분해도"),
    BATTERY(3,"battery","배터리 상세"),
    SECTION(4,"section","단면"),
    FRAME(14,"step1","프레임"),
    BOARD(16,"step2","메인보드"),
    CAMERA(17,"step3","카메라 모듈"),
    CELL(18,"step4","배터리"),
    GLASS(19,"step5","디스플레이"),
    FISH(21,"fish","줄무늬 물고기"),
    BASE(25,"arm1","회전 받침"),
    SHOULDER(30,"arm2","어깨 구동부"),
    UPPER(31,"arm3","위팔"),
    FOREARM(32,"arm4","아래팔"),
    GRIPPER(33,"arm5","손목·그리퍼"),
    ARM_OPEN(35,"arm-open","로봇팔 분해도"),
    MOSI(36,"mosi","고래상어 · Mosi"),
    PHOENIX(38,"phoenix","불사조"), EAGLE(39,"eagle","독수리"), TOKYO(37,"tokyo","리틀 도쿄");

    val modelKey:String get()=when {
        key.startsWith("arm") -> "arm"
        this==FISH || this==MOSI || this==PHOENIX || this==EAGLE || this==TOKYO -> key
        else -> "handset"
    }
    companion object {
        val steps=listOf(FRAME,BOARD,CAMERA,CELL,GLASS)
        val armSteps=listOf(BASE,SHOULDER,UPPER,FOREARM,GRIPPER)
        fun forBank(bank:Int)=entries.find { it.bank==bank }
    }
}
