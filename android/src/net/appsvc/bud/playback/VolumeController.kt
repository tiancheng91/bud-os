package net.appsvc.bud.playback

import android.content.SharedPreferences
import android.media.AudioManager
import android.media.AudioManager.STREAM_MUSIC

internal class VolumeController(
    private val audio:AudioManager, private val prefs:SharedPreferences, private val defaultCap:Int
) {
    private val cap get()=prefs.getInt("cap",defaultCap).coerceIn(0,100)
    private val max get()=audio.getStreamMaxVolume(STREAM_MUSIC)
    private val system get()=prefs.getBoolean("systemVolume",false) && !audio.isVolumeFixed && max>0
    private val current get()=audio.getStreamVolume(STREAM_MUSIC)
    private fun direct(target:String)=target=="media" && system
    private fun key(target:String)=if(direct(target))"system" else target

    fun percent(target:String):Int {
        if(direct(target))return VolumeScale.percent(current,max)
        return prefs.getInt("level.$target",defaultCap).coerceIn(0,if(system)100 else cap)
    }
    fun gain(target:String):Float {
        val sys=system
        return VolumeScale.gain(sys,if(sys)current else 0,if(sys)max else 0,cap,
            if(sys && target=="media")100 else percent(target))
    }
    fun change(target:String, action:String, value:Int=-1, show:Boolean=false):Int? {
        if(target!="voice" && target!="media")return null
        val before=percent(target)
        val saved="beforeMute."+key(target)
        val goal=when(action){
            "up" -> before+5
            "down" -> before-5
            "set" -> value.takeIf{it in 0..100} ?: return null
            "mute" -> 0
            "unmute" -> if(before==0)prefs.getInt(saved,minOf(cap,30)) else before
            else -> return null
        }.coerceIn(0,100)
        if(direct(target)){
            val step=when(action){
                "up" -> current+1
                "down" -> current-1
                else -> VolumeScale.index(goal,max,cap)
            }.coerceIn(0,max*cap/100)
            if(runCatching{audio.setStreamVolume(STREAM_MUSIC,step,
                    if(show)AudioManager.FLAG_SHOW_UI else 0)}.isFailure)return null
        }else{
            prefs.edit().putInt("level.$target",minOf(goal,if(system)100 else cap)).apply()
        }
        val actual=percent(target)
        if(actual==0 && before>0)prefs.edit().putInt(saved,before).apply()
        return actual
    }
}
