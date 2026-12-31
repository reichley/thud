package io.github.avikulin.thud.service

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pace and Incline sit in the former Climb / TSS slots so the two
 * touchable run controls are next to volume and fan. Climb and TSS
 * take the former left-edge slots. Tile IDs stay the same so tap
 * popups move with the squares.
 */
class HudMetricOrderTest {

    @Test
    fun climbAndTssTakeTheFormerPaceAndInclineSlots() {
        val layout = readRepoFile("src/main/res/layout/hud_top.xml")
        val climb = layout.indexOf("""android:id="@+id/tvClimb"""")
        val tss = layout.indexOf("""android:id="@+id/tssBox"""")
        val hr = layout.indexOf("""android:id="@+id/hrBox"""")
        val pace = layout.indexOf("""android:id="@+id/paceBox"""")
        val incline = layout.indexOf("""android:id="@+id/inclineBox"""")
        val volume = layout.indexOf("""android:id="@+id/volumeBox"""")

        assertTrue("Climb tile missing", climb >= 0)
        assertTrue("TSS tile missing", tss >= 0)
        assertTrue("Climb must lead the metric row", climb < tss)
        assertTrue("TSS must sit where Incline used to, before HR", tss < hr)
        assertTrue("Pace must sit where Climb used to, after the other metrics", hr < pace)
        assertTrue("Incline must follow Pace and take the former TSS slot", pace < incline)
        assertTrue("Incline must sit immediately before volume", incline < volume)
    }

    @Test
    fun paceAndInclineStayTouchableAndKeepTheirPopups() {
        val layout = readRepoFile("src/main/res/layout/hud_top.xml")
        val hud = readRepoFile("src/main/java/io/github/avikulin/thud/service/HUDDisplayManager.kt")
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")

        val paceBlock = tileBlock(layout, "paceBox")
        val inclineBlock = tileBlock(layout, "inclineBox")
        assertTrue(paceBlock.contains("""style="@style/HudBox.Interactive""""))
        assertTrue(inclineBlock.contains("""style="@style/HudBox.Interactive""""))

        assertTrue(hud.contains("paceBox?.setOnClickListener { listener?.onPaceBoxClicked() }"))
        assertTrue(hud.contains("inclineBox?.setOnClickListener { listener?.onInclineBoxClicked() }"))
        assertTrue(service.contains("popupManager.togglePacePopup()"))
        assertTrue(service.contains("popupManager.toggleInclinePopup()"))
    }

    private fun tileBlock(layout: String, id: String): String {
        val start = layout.indexOf("""android:id="@+id/$id"""")
        assertTrue("Missing $id in hud_top.xml", start >= 0)
        val tagStart = layout.lastIndexOf('<', start)
        val end = layout.indexOf("</LinearLayout>", start)
        assertTrue("Unclosed $id tile in hud_top.xml", end > start)
        return layout.substring(tagStart, end)
    }

    private fun readRepoFile(relativeToApp: String): String {
        val startDir = System.getProperty("user.dir") ?: error("user.dir is unset")
        var dir: File? = File(startDir)
        val candidates = mutableListOf<File>()
        repeat(6) {
            if (dir == null) return@repeat
            candidates.add(File(dir, relativeToApp))
            candidates.add(File(dir, "app/$relativeToApp"))
            dir = dir?.parentFile
        }
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not find $relativeToApp from ${System.getProperty("user.dir")}")
        return file.readText()
    }
}
