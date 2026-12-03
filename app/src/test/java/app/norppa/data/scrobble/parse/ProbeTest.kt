package app.norppa.data.scrobble.parse

import app.norppa.data.scrobble.ScrobbleRules
import org.junit.Test
import java.io.File

class ProbeTest {
    private val model = ScrobbleRules.fromBundled(
        File("src/main/assets/scrobble_model.json").readText(),
    )
    private val parser = TitleParser(model)

    private fun show(title: String, uploader: String = "", publisher: String? = null) {
        val r = parser.parse(TitleInput(title, uploader, publisher))
        println("PROBE «$title» uploader='$uploader' pub='$publisher'")
        println("   artist='${r.artist}' title='${r.title}' conf=${r.confidence} src=${r.source}")
        println("   reasons=${r.reasons}")
    }

    @Test
    fun probe() {
        show("Don Toliver - Cardigan (feat. Lil Durk)", "Don Toliver")
        show("Don Toliver - Cardigan (Lil Durk)", "Don Toliver")
        show("Noisia ft. Foreign Beggars - Shellshock", "Noisia")
        show("Sub Focus - Out the Blue ft. Alice Gold", "Sub Focus")
        show("The Brand New Heavies - Never Stop (feat. N'Dea Davenport) (Radio Edit)", "The Brand New Heavies")
        show("Wilkinson - Take You Higher [feat. Karen Harding]", "Wilkinson")
        show("Crystal Castles - Not in Love ft Robert Smith", "Crystal Castles")
        show("A - Song (X Remix) (feat. Y)", "A")
        show("Song (feat. Y) - A", "A")
    }
}
