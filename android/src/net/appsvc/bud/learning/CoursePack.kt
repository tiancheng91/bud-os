package net.appsvc.bud.learning

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/** Fixed, bounded data format. A pack cannot supply executable code, layouts or asset URLs. */
internal data class CoursePack(val revision:Int,val cards:List<FamilyPlay.Card>) {
    companion object {
        const val MAX_BYTES=128*1024
        private val pictures = setOf("apple","ball","cat","moon","water","sun","hill")
        fun bytes(input:InputStream):ByteArray {
            val out=ByteArrayOutputStream()
            val buf=ByteArray(4096)
            while(true) {
                val n=input.read(buf)
                if(n<0) return out.toByteArray()
                require(out.size()+n<=MAX_BYTES)
                out.write(buf,0,n)
            }
        }
        fun verify(data:ByteArray,hash:String) {
            require(hash.matches(Regex("[0-9a-fA-F]{64}")))
            val expected=hash.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            require(MessageDigest.isEqual(expected,MessageDigest.getInstance("SHA-256").digest(data)))
        }
        fun parse(data:ByteArray,stage:FamilyPlay.Stage,extra:Boolean=false):CoursePack {
            require(data.size in 1..MAX_BYTES)
            val text=Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString()
            val rows=text.lineSequence().filter { it.isNotBlank() }.take(258).toList()
            require(rows.size in 2..257)
            val header=rows.first().split('\t')
            require(header.size==4 && header.take(3)==listOf("bud-course","1",stage.start.toString()))
            val version=header.last().toInt()
            require(version>0)
            val cards=rows.drop(1).map { line ->
                val fields=line.split('\t')
                require(fields.size in 3..6 && fields.all { value ->
                    value.isNotBlank() && value==value.trim() && value.none {
                        it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'
                    }
                })
                val (key,title,prompt)=fields
                val mode=fields.getOrElse(3){"talk"}
                val arg=fields.getOrNull(4).orEmpty()
                val answer=fields.getOrNull(5).orEmpty()
                require(key in stage.weights && title.length<=16 && title!="扩展活动" && prompt.length<=90)
                val m=stage.start
                require(when(mode){
                    "talk" -> fields.size==3 && key !in setOf("math","word")
                    "task" -> m>=60 && key in setOf("babble","vocabulary") && fields.size==5 && arg.length<=50
                    "picture" -> m>=24 && key=="word" && (arg in pictures || (m>=36 && arg in setOf("circle","square","triangle"))) && answer.matches(Regex("[a-z ]{1,20}"))
                    "han","read" -> m>=(if(mode=="han")48 else 60) && key=="word" && arg in pictures &&
                        answer.matches(Regex("[一-鿿]")) && answer in prompt
                    "count","take","blocks","share" -> key=="math" && fields.size==5 &&
                        m>=when(mode){"count"->24;"blocks"->36;"take"->48;else->60} &&
                        arg.toIntOrNull() in 1..(if(m==24)3 else if(mode=="share")4 else 5)
                    else -> false
                })
                FamilyPlay.Card(key,title,prompt,mode,arg,answer,extra)
            }
            require(cards.distinctBy { it.title }.size==cards.size)
            if(!extra) require(cards.map { it.skill }.toSet()==stage.weights.keys)
            return CoursePack(version,cards)
        }
    }
}
