package com.urinthh.splasm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Checks the hardware monitor's readers against sample Android output. */
class HudParsingTest {

    @Test
    fun scriptOutputIsSplitByName() {
        val found = sections("@stat\ncpu 1 2\n@gpu\n@focus\nx\n")
        assertEquals("cpu 1 2\n", found["stat"])
        assertEquals("", found["gpu"])
    }

    @Test
    fun cpuUseComesFromTheDifference() {
        val before = cpuTimes("cpu  100 0 100 800 0 0 0 0 0 0")!!
        val after = cpuTimes("cpu  200 0 200 900 0 0 0 0 0 0")!!
        assertEquals(66, cpuPercent(before, after))
        assertNull(cpuTimes("cat: /proc/stat: Permission denied"))
    }

    @Test
    fun sixtyFramesASecond() {
        val step = 16_666_667L
        val lines = (1..90).joinToString("\n") { "${it * step} ${it * step} ${it * step}" }
        val times = presentTimes("16666667\n0 0 0\n$lines\n1 ${Long.MAX_VALUE} 1\n")
        assertEquals(90, times.size)
        assertEquals(60.0, framesPerSecond(times, times.last()), 0.1)
        assertEquals(0.0, framesPerSecond(times, times.last() + 2_000_000_000L), 0.0)
        assertEquals(89, frameGaps(times, 0).size)
    }

    @Test
    fun theGameSurfaceIsPreferred() {
        val game = "SurfaceView[com.game/com.game.Main](BLAST)#4"
        val list = "com.game/com.game.Main#1\nBackground for SurfaceView[com.game/com.game.Main]#3\n" +
            "RequestedLayerState{$game parentId=12 z=0}\ncom.other/x#2\n"
        assertEquals(listOf(game, "com.game/com.game.Main#1"), layersOf(list, "com.game"))
    }

    @Test
    fun onlyTheGameSurfaceCountsAsGameFps() {
        val surface = "SurfaceView[com.game/com.game.Main](BLAST)#4"
        val window = "com.game/com.game.Main#1"
        assertEquals(listOf(surface), gameLayers("$window\n$surface\n", "com.game"))
        assertEquals(listOf("com.mc/com.mc.Main#1"), gameLayers("com.mc/com.mc.Main#1\n", "com.mc"))
        val before = mapOf(window to 100L, surface to 100L)
        assertEquals(30L, framesDrawn(before, mapOf(window to 190L, surface to 130L), "com.game", emptySet()))
        assertEquals(0L, framesDrawn(before, mapOf(window to 190L, surface to 100L), "com.game", emptySet()))
    }

    @Test
    fun theGameIsFoundEvenWithTheWrongApp() {
        val surface = "SurfaceView[com.tencent.ig/com.epicgames.ue4.GameActivity](BLAST)#9"
        val list = "com.urinthh.splasm/com.urinthh.splasm.MainActivity#2\n$surface\n"
        val own = setOf("com.urinthh.splasm")
        assertEquals("com.tencent.ig", appOfLayer(surface))
        assertEquals(listOf(surface), surfaceLayers(list, own))
        assertEquals(40L, framesDrawn(mapOf(surface to 5L), mapOf(surface to 45L), "com.other", own))
    }

    @Test
    fun theResumedAppComesBeforeTheFocusedWindow() {
        val lines = "  mCurrentFocus=Window{2b u0 com.overlay/com.overlay.Bar}\n" +
            "    topResumedActivity=ActivityRecord{1a u0 com.tencent.ig/com.epicgames.ue4.GameActivity t12}\n"
        assertEquals("com.tencent.ig", appOnScreen(lines, emptySet()))
        assertEquals("com.overlay", appOnScreen(lines, setOf("com.tencent.ig")))
        assertNull(appOnScreen("  mCurrentFocus=null", emptySet()))
    }

    @Test
    fun framesAreAddedUpAcrossScreenSpeeds() {
        val dump = "totalFrames = 999\nlayerName = a.b/c#1\ntotalFrames = 40\n" +
            "layerName = x.y/z#2\ntotalFrames = 70\nlayerName = a.b/c#1\ntotalFrames = 5\n"
        assertEquals(mapOf("a.b/c#1" to 45L, "x.y/z#2" to 70L), frameTotals(dump))
    }

    @Test
    fun temperaturesAndGraphicsLoad() {
        val dump = "Cached temperatures:\n Temperature{mValue=99.0, mType=0, mName=old, mStatus=0}\n" +
            "Current temperatures from HAL:\n Temperature{mValue=48.5, mType=0, mName=CPU, mStatus=0}\n" +
            "Current cooling devices from HAL:\n"
        assertEquals(48.5f, thermalFromService(dump, 0)!!, 0.01f)
        assertNull(thermalFromService(dump, 1))
        assertEquals(51f, thermalFromZones("cpu-thmzone 51000\ngpu-thmzone 44000", "cpu")!!, 0.01f)
        assertEquals(45, gpuPercent("45@800000000"))
        assertNull(gpuPercent("cat: permission denied"))
    }
}
