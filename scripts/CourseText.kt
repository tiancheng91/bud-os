import net.appsvc.bud.learning.CoursePack
import net.appsvc.bud.learning.FamilyPlay
import java.io.File

fun main() {
    for (stage in FamilyPlay.stages) {
        val file = File("courses/starter/${stage.start}.tsv")
        for (card in CoursePack.parse(file.readBytes(), stage).cards) {
            val lines = mutableSetOf<String>()
            for (english in listOf(false, true)) for (revealed in listOf(false, true)) {
                for (count in 0..5) lines.add(card.spokenText(english, revealed, count))
            }
            for (text in lines) println("family/${stage.start}/${card.title}\t$text")
        }
    }
}
