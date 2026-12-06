import com.google.gson.JsonParser
import dev.markerassembly.HandsetMeasurements
import dev.markerassembly.HandsetRotation
import dev.markerassembly.InspectionAction
import dev.markerassembly.remote.spokenInspection
import java.io.File

/** Host check. Run with the Gradle distribution's Kotlin compiler, gson and the Android SDK jar. */
fun main() {
    val input = File("glass/src/main/assets/handset.json").reader().use { JsonParser.parseReader(it) }
    val vertices = input.asJsonObject["vertices"].asJsonArray.map { row ->
        DoubleArray(4) { row.asJsonArray[it].asDouble }
    }.toTypedArray()
    val model = HandsetMeasurements(vertices)
    val expected = listOf("150.0", "120.7", "40.5", "82.7", "147.3")
    for ((step, value) in expected.withIndex()) {
        val length = model.lengths[step]
        for (p in listOf(length.start, length.end)) check(vertices.any {
            it[0].toInt() == step && it[1] == p.x && it[2] == p.y && it[3] == p.z
        })
        check(model.label(step, "part").endsWith("$value mm"))
        check("${value}밀리미터" in model.reply(step, "part"))
        check(model.label(step, "all") == "전체 150.0 mm")
        check("150.0밀리미터" in model.reply(step, "all"))
    }
    check(model.lengths[3].start.y == -.101) // The flexible connector extends past the battery cell.

    for (turns in -4..4) {
        val rotation = HandsetRotation(turns)
        val x = rotation.x(2.0, 3.0); val y = rotation.y(2.0, 3.0)
        check(x to y == listOf(2.0 to 3.0, -3.0 to 2.0, -2.0 to -3.0, 3.0 to -2.0)[Math.floorMod(turns, 4)])
        check(rotation.inverseX(x,y) == 2.0 && rotation.inverseY(x,y) == 3.0)
    }

    for ((phrase, expectedAction) in mapOf(
        "이 부품의 길이가 얼마야?" to InspectionAction.PART, "치수를 알려 줘" to InspectionAction.PART,
        "전체 길이를 알려 줘" to InspectionAction.ALL, "휴대폰 길이 보여 줘" to InspectionAction.ALL,
        "전체 치수를 꺼 줘" to InspectionAction.OFF, "길이 표시 숨겨" to InspectionAction.OFF,
        "시계 방향으로 90도 회전" to InspectionAction.CLOCKWISE, "구십 도 돌려 줘" to InspectionAction.CLOCKWISE,
        "오른쪽으로 돌려" to InspectionAction.CLOCKWISE, "반 시계 방향으로 90도 회전" to InspectionAction.COUNTERCLOCKWISE,
        "시계 방향의 반대로 돌려 줘" to InspectionAction.COUNTERCLOCKWISE, "왼쪽으로 돌려" to InspectionAction.COUNTERCLOCKWISE,
        "다음 단계" to null, "원래대로 돌려줘" to null, "물고기" to null
    )) check(spokenInspection(phrase) == expectedAction) { phrase }
    println("PASS: five actual mesh lengths, flex endpoint, full length, exact rotations, Korean inspection commands")
}
