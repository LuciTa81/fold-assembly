package dev.markerassembly

/** An absolute state can be read repeatedly or after returning to the board. */
object InspectionCode {
    const val FIRST = 164
    const val LAST = 223
    val modes = listOf("off", "part", "all")
    fun encode(turns:Int, mode:String, step:Int) =
        FIRST + 15*Math.floorMod(turns,4) + 5*modes.indexOf(mode).coerceAtLeast(0) + step.coerceIn(0,4)
    fun turns(code:Int) = (code-FIRST)/15
    fun mode(code:Int) = modes[(code-FIRST)%15/5]
    fun step(code:Int) = (code-FIRST)%5
}
