package net.appsvc.bud.learning

import kotlin.random.Random

internal object FamilyPlay {
    const val KEY = "learning.family"
    val labels = linkedMapOf("babble" to "交流故事", "vocabulary" to "实物探索",
        "sounds" to "节奏声音", "math" to "数感推理", "word" to "图词汉字")
    data class Stage(val start:Int,val name:String,val seconds:Int,val mix:String) {
        val weights = labels.keys.zip(mix.map { it.digitToInt() }).toMap().filterValues { it>0 }
        val duration get() = if (seconds<60) "$seconds 秒" else "${seconds/60} 分钟"
    }
    val stages=listOf(
        Stage(0,"0–2 个月",20,"72100"),Stage(3,"3–5 个月",40,"63100"),
        Stage(6,"6–11 个月",60,"53200"),Stage(12,"12–17 个月",120,"44200"),
        Stage(18,"18–23 个月",180,"44200"),Stage(24,"2 岁",180,"43111"),
        Stage(36,"3 岁",300,"33121"),Stage(48,"4 岁",360,"32131"),
        Stage(60,"5 岁",480,"32122"),Stage(72,"6 岁 · 入学衔接",480,"33121")
    )
    fun stage(months:Int) = stages.lastOrNull { it.start<=months && months<84 }
    data class Card(val skill:String,val title:String,val prompt:String,val mode:String,
                    val arg:String,val answer:String,val extra:Boolean) {
        fun spokenText(english:Boolean, revealed:Boolean, count:Int) = when {
            mode=="read" && !revealed -> "看看图片，猜一猜缺了哪个字。"
            mode=="han" && revealed -> answer
            mode=="task" && revealed -> arg
            mode=="picture" && english && revealed -> answer
            mode=="blocks" && count>0 -> numberLabel(count,english)
            else -> prompt
        }
        val target get() = arg.toIntOrNull() ?: 0
        val recordTitle get() = if (extra) "扩展活动" else title
    }
    fun numberLabel(count:Int, english:Boolean):String {
        val n=listOf("零","一","两","三","四","五")[count]
        return if(!english) "${n}块" else listOf("zero","one","two","three","four","five")[count]+if(count==1)" block" else " blocks"
    }
    fun pick(stage:Stage,cards:List<Card>,allowed:Set<String>,recent:List<String>,
             previous:Card?=null,random:Random=Random.Default):Card? {
        val available=cards.filter { it.skill in allowed && it.skill in stage.weights }
        val pool=available.filterNot { it==previous }.ifEmpty { available }
        if (pool.isEmpty()) return null
        val groups=stage.weights.filterKeys { key -> pool.any { it.skill==key } }
        val history=recent.mapNotNull { title -> cards.find { it.title==title } }
            .filter { it.skill in groups }.take(10)
        val total=groups.values.sum()
        val skill=if(history.isEmpty()){
            var ticket=random.nextInt(total)
            groups.keys.first { ticket-=groups.getValue(it);ticket<0 }
        } else groups.keys.shuffled(random).maxBy {
            groups.getValue(it)*(history.size+1)-total*history.count { c -> c.skill==it }
        }
        return pool.filter { it.skill==skill }.shuffled(random).minBy { c -> history.count { it==c } }
    }
}
