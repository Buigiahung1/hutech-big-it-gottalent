package com.uth.smsguard

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

class AppearanceTest {
    private fun luminance(c:Int):Double {
        fun part(n:Int):Double {
            val x=((c ushr n) and 255)/255.0
            return if(x<=.04045)x/12.92 else ((x+.055)/1.055).pow(2.4)
        }
        return .2126*part(16)+.7152*part(8)+.0722*part(0)
    }
    @Test fun textContrastInBothModes(){
        for(p in listOf(AppColors(false),AppColors(true))){
            val pairs=listOf(p.ink,p.muted,p.accent,p.red,p.amber,p.green).flatMap { listOf(it to p.card,it to p.paper) }
            for((fg,bg) in pairs+listOf(p.onPrimary to p.primary, -1 to p.hero)){
                val a=luminance(fg);val b=luminance(bg)
                assertTrue("text contrast: $fg on $bg",(maxOf(a,b)+.05)/(minOf(a,b)+.05)>=4.5)
            }
        }
    }
    @Test fun tourIsOptionalAndCanBeReplayed(){
        assertTrue(GuideSteps.auto(true,false,false))
        assertFalse(GuideSteps.auto(false,false,false))
        assertFalse(GuideSteps.auto(true,true,false))
        assertFalse(GuideSteps.auto(true,false,true))
        assertEquals(6,GuideSteps.items.size)
        assertTrue(GuideSteps.items.all{it.title.isNotBlank() && it.note.isNotBlank()})
    }
}
