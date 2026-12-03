package com.crowleysimon.notes

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * notes and its sibling apps share the family/ui source included build. The
 * landing gate used to crash in family-ui's lint analysis when another app
 * cleaned that shared build directory, so the wrapper now redirects notes'
 * family-ui outputs into this checkout. Keep that wiring from being removed.
 */
class FamilyUiBuildIsolationTest {

    @Test
    fun `wrapper applies the family ui build isolation init script`() {
        val root = repoRoot()
        val wrapper = File(root, "gradlew").readText()
        val scriptPath = "gradle/family-ui-isolation.init.gradle"

        assertTrue(
            "gradlew must apply the family-ui isolation init script",
            wrapper.contains("--init-script") && wrapper.contains(scriptPath),
        )

        val script = File(root, scriptPath).readText()
        assertTrue(
            "the init script must target the family-ui included build",
            script.contains("family-ui-build"),
        )
        assertTrue(
            "the init script must redirect the included build's outputs",
            script.contains("layout.buildDirectory.set"),
        )
        assertTrue(
            "the redirected outputs must live under this checkout",
            script.contains(".gradle/family-ui-build/"),
        )
    }

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        while (!File(dir, "settings.gradle.kts").isFile) {
            dir = dir.parentFile
                ?: error("could not find the repo root from ${System.getProperty("user.dir")}")
        }
        return dir
    }
}
