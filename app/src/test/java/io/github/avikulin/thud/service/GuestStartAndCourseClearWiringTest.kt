package io.github.avikulin.thud.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GuestStartAndCourseClearWiringTest {

    @Test
    fun serviceStartActivatesGuestUnlessThisRestartIsAProfileSwitch() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val onCreate = functionBody(service, "onCreate")
        val switchFn = functionBody(service, "handleProfileSwitch")

        assertTrue(onCreate.contains("ProfileManager.activateProfileForServiceStart"))
        assertFalse(
            "cold start must not keep the last-used profile",
            onCreate.contains("var activeProfile = ProfileManager.getActiveProfile")
        )
        assertTrue(switchFn.contains("ProfileManager.markProfileSwitchRestart"))
    }

    @Test
    fun launchClearsCourseSelectionInsteadOfRestoringIt() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val onCreate = functionBody(service, "onCreate")

        assertTrue(onCreate.contains("courseModeManager.startSessionWithNoCourse()"))
        assertFalse(onCreate.contains("restoreSelectedCourse"))
    }

    @Test
    fun finishedRunsUnloadTheCourseAndNewRunsKeepAPreselectedCourse() {
        val service = readRepoFile("src/main/java/io/github/avikulin/thud/HUDService.kt")
        val resetFn = functionBody(service, "resetRunState")
        val startFn = functionBody(service, "startNewRun")
        val pauseFn = functionBody(service, "pauseRun")

        assertTrue(resetFn.contains("courseModeManager.unloadCourseAfterFinishedRun()"))

        assertTrue(startFn.contains("courseModeManager.onRunReset()"))
        assertTrue(
            "starting a new run after saving the previous one must drop that run's course",
            startFn.contains("unloadCourseAfterFinishedRun")
        )
        assertFalse(
            "pausing is not finishing; the course stays loaded",
            pauseFn.contains("unloadCourse")
        )
    }

    private fun functionBody(source: String, name: String): String {
        val start = source.indexOf("fun $name(")
        assertTrue("Missing fun $name", start >= 0)
        val brace = source.indexOf('{', start)
        var depth = 0
        for (i in brace until source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(brace, i + 1)
                }
            }
        }
        error("Unclosed fun $name")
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
