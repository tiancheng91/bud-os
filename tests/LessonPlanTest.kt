import net.appsvc.bud.learning.chooseRhyme
import net.appsvc.bud.catalog.Song

fun main() {
    val files = listOf(Song("x","小鸭",2),Song("y","小鸭",1),
        Song("1","小鸭去游泳",0),Song("2","小鸭回家",0),Song("3","小猫",0))
    check(chooseRhyme(files.take(2),"小鸭","",1)==null)
    check(chooseRhyme(files,"小鸭","1",2)?.uri=="2")
    check(chooseRhyme(files,"小牛","2",5)?.uri in setOf("1","3"))
    println("PASS local topic song selection, missing and fallback tracks")
}
