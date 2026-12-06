package dev.markerassembly.remote

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.shapes.PathShape
import android.view.Gravity
import android.widget.Button
import android.widget.TextView
import androidx.core.graphics.PathParser
import kotlin.math.roundToInt

internal enum class ButtonTone { TOOL, TAB, ACCENT, PAPER, INK }

internal enum class Glyph(val data:String) {
    MIC("M9 5a3 3 0 0 1 6 0v6a3 3 0 0 1 -6 0z M5 10v1a7 7 0 0 0 14 0v-1 M12 18v3 M9 21h6"),
    CAMERA("M3 7h4l2 -3h6l2 3h4v13H3z M16 13a4 4 0 1 1 -8 0a4 4 0 1 1 8 0"),
    LEFT("M14 6l-6 6l6 6"), RIGHT("M9 6l6 6l-6 6"),
    OPEN("M5 5h6 M5 5v6 M19 19h-6 M19 19v-6 M7 17L17 7 M12 7h5v5"),
    GLASSES("M2 8h8v6a3 3 0 0 1 -3 3H5a3 3 0 0 1 -3 -3z M14 8h8v6a3 3 0 0 1 -3 3h-2a3 3 0 0 1 -3 -3z M10 11q2 -2 4 0"),
    TARGET("M12 2v4 M12 18v4 M2 12h4 M18 12h4 M19 12a7 7 0 1 1 -14 0a7 7 0 1 1 14 0"),
    DOWN("M6 9l6 6l6 -6"), UP("M6 15l6 -6l6 6")
}

internal class RemoteUi(private val context:Context) {
    val page=Color.rgb(242,245,239)
    val paper=Color.WHITE
    val ink=Color.rgb(24,42,34)
    val muted=Color.rgb(72,91,79)
    val panel=Color.rgb(25,38,33)
    val line=Color.rgb(66,85,74)
    val accent=Color.rgb(207,246,146)
    val onDark=Color.rgb(239,246,236)
    private val tool=Color.rgb(44,60,51)
    private val soft=Color.rgb(238,243,234)
    fun dp(value:Int)=(value*context.resources.displayMetrics.density).roundToInt()
    fun surface(color:Int,radius:Int,edge:Int?=null)=GradientDrawable().apply {
        setColor(color); cornerRadius=dp(radius).toFloat()
        if(edge!=null) setStroke(dp(1),edge)
    }
    fun label(value:String,size:Float,color:Int,weight:Int=400)=TextView(context).apply {
        text=value; textSize=size; setTextColor(color); includeFontPadding=false
        typeface=Typeface.create(Typeface.create("sans-serif",Typeface.NORMAL),weight,false)
    }
    fun glyph(symbol:Glyph,size:Int,color:Int):ShapeDrawable {
        val path=requireNotNull(PathParser.createPathFromPathData(symbol.data))
        return ShapeDrawable(PathShape(path,24f,24f)).apply {
            paint.apply { this.color=color; style=Paint.Style.STROKE; strokeWidth=1.85f
                strokeCap=Paint.Cap.ROUND; strokeJoin=Paint.Join.ROUND; isAntiAlias=true }
            setBounds(0,0,dp(size),dp(size))
        }
    }
    fun button(value:String,tone:ButtonTone,icon:Glyph?=null,run:()->Unit):Button {
        val dark=tone==ButtonTone.TOOL || tone==ButtonTone.TAB
        val fill=when(tone) {
            ButtonTone.TOOL -> tool
            ButtonTone.TAB -> Color.TRANSPARENT
            ButtonTone.ACCENT -> accent
            ButtonTone.PAPER -> soft
            ButtonTone.INK -> ink
        }
        val fg=if(dark || tone==ButtonTone.INK) onDark else ink
        val disabled=intArrayOf(-android.R.attr.state_enabled)
        val focused=intArrayOf(android.R.attr.state_focused)
        val selected=intArrayOf(android.R.attr.state_selected)
        val activated=intArrayOf(android.R.attr.state_activated)
        val normal=intArrayOf()
        val selectedFill=if(tone==ButtonTone.TOOL) 0xff344e3b.toInt() else accent
        val textColors=ColorStateList(arrayOf(disabled,activated,selected,normal),intArrayOf(
            if(dark || tone==ButtonTone.ACCENT) 0xffa0aaa1.toInt() else 0xff6c786d.toInt(),
            onDark,if(tone==ButtonTone.TOOL) accent else ink,fg))
        val bg=StateListDrawable().apply {
            addState(disabled,surface(if(dark || tone==ButtonTone.ACCENT) 0xff303831.toInt() else 0xffe3e8df.toInt(),10))
            addState(activated,surface(0xff35583d.toInt(),10,accent))
            addState(intArrayOf(android.R.attr.state_selected,android.R.attr.state_focused),surface(selectedFill,10,onDark))
            addState(selected,surface(selectedFill,10,if(tone==ButtonTone.TOOL) 0xff73896b.toInt() else null))
            addState(focused,surface(fill,10,if(dark || tone==ButtonTone.INK) accent else muted))
            addState(normal,surface(fill,10,if(tone==ButtonTone.TOOL) line else null))
        }
        return Button(context).apply {
            text=value; isAllCaps=false; textSize=14f; gravity=Gravity.CENTER
            minWidth=0; minimumWidth=0; minHeight=dp(48); minimumHeight=dp(48)
            includeFontPadding=false; maxLines=2
            typeface=Typeface.create(Typeface.create("sans-serif",Typeface.NORMAL),600,false)
            setPadding(dp(8),dp(5),dp(8),dp(5)); setTextColor(textColors)
            backgroundTintList=null; stateListAnimator=null
            background=RippleDrawable(ColorStateList.valueOf(if(dark || tone==ButtonTone.INK) 0x408fa98c else 0x302c4b33),bg,null)
            if(icon!=null) {
                val symbol=glyph(icon,17,fg)
                val trailing=icon==Glyph.RIGHT
                setCompoundDrawablesRelative(if(trailing) null else symbol,null,if(trailing) symbol else null,null)
                compoundDrawablePadding=dp(5); compoundDrawableTintList=textColors
                fun centerIcon() {
                    if(width<=0) return
                    val inset=((width-symbol.bounds.width()-compoundDrawablePadding-paint.measureText(text.toString()))/2).toInt()
                        .minus(1).coerceAtLeast(dp(3))
                    if(paddingStart!=inset || paddingEnd!=inset) setPaddingRelative(inset,paddingTop,inset,paddingBottom)
                }
                addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> centerIcon() }
            }
            setOnClickListener { run() }
        }
    }
}
