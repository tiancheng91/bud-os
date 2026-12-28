import net.appsvc.bud.learning.FamilyPlay as F
import net.appsvc.bud.learning.CoursePack
import java.io.File
import kotlin.random.Random

fun main() {
    val rng=Random(123)
    var n=0
    for ((i,stage) in F.stages.withIndex()) {
        val end=F.stages.getOrNull(i+1)?.start ?: 84
        for (m in stage.start until end) check(F.stage(m)==stage)
        check(stage.weights.values.sum()==10)
        val data=File("courses/starter/${stage.start}.tsv").readBytes()
        val cards=CoursePack.parse(data,stage).cards
        n+=cards.size
        if(stage.start==6) check(cards.size>=24)
        for(card in cards.filter { it.mode=="han" }) {
            check(card.spokenText(false,false,0)==card.prompt)
            check(card.spokenText(false,true,0)==card.answer)
        }
        check(runCatching { CoursePack.parse(data,F.stages[(i+1)%10]) }.isFailure)
        if (stage.start==36) check(cards.filter { it.mode=="picture" }.map { it.arg }.containsAll(listOf("circle","triangle","square")))
        if (stage.start<24) check(cards.all { it.mode=="talk" })
        val all=stage.weights.keys
        for (mask in 0 until (1 shl all.size)) {
            val keys=all.filterIndexed { j,_ -> mask and (1 shl j)!=0 }.toSet()
            var last:F.Card?=null
            repeat(20) {
                val next=F.pick(stage,cards,keys,emptyList(),last,rng)
                check(if(keys.isEmpty()) next==null else next!=null && next.skill in keys)
                if(cards.count { it.skill in keys }>1)check(next!=last)
                last=next
            }
        }
        val history=mutableListOf<F.Card>()
        repeat(10) { history.add(0,F.pick(stage,cards,all,history.map { it.title },random=rng)!!) }
        check(history.groupingBy { it.skill }.eachCount()==stage.weights)
    }
    check(n>=145 && F.stage(-1)==null && F.stage(84)==null)
    for (age in listOf(6,36)) {
        val stage=F.stage(age)!!
        val data=File("courses/extras/$age.tsv").readBytes()
        check(CoursePack.parse(data,stage,true).cards.all { it.extra })
        check(runCatching { CoursePack.verify(data,"0".repeat(64)) }.isFailure)
    }
    CoursePack.verify("abc".toByteArray(),"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    for (bad in listOf("math|数|数量|count|9","word|词|词|picture|url|cat","babble|词|词|script|x","math|减法|数|share|2","babble|词|词\nbabble|词|词")) {
        check(runCatching { CoursePack.parse(("bud-course|1|36|1\n"+bad).replace('|','\t').toByteArray(),F.stage(36)!!,true) }.isFailure)
    }
    check(runCatching { CoursePack.bytes(ByteArray(CoursePack.MAX_BYTES+1).inputStream()) }.isFailure)
    println("10 stages / $n activities / package checks OK")
}
