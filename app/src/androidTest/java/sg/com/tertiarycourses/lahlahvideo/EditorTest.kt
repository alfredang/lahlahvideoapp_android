package sg.com.tertiarycourses.lahlahvideo

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import sg.com.tertiarycourses.lahlahvideo.core.mainClips
import java.io.File

/** The whole journey in the real app: demo, play, split, look, undo, export, home. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class EditorTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        ui.waitForIdle(); Thread.sleep(900)
        val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        File(ui.activity.getExternalFilesDir(null), "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private val model get() = androidx.lifecycle.ViewModelProvider(ui.activity)[AppModel::class.java]

    @Test fun demoToExport() {
        ui.onNodeWithTag("demo").performClick()
        ui.waitUntilAtLeastOneExists(hasTestTag("timeline"), 60_000)
        val e = model.editor!!
        assertEquals(4, e.project.mainClips.size)

        ui.onNodeWithTag("play").performClick()
        ui.waitUntil(30_000) { e.preview.time.value > 1.5 }
        ui.onNodeWithTag("play").performClick()
        ui.waitUntil(5_000) { !e.preview.playing.value }
        shot("1-editor")

        ui.runOnUiThread { e.preview.seek(1.4) }
        ui.onNodeWithTag("tool-Split").performClick()
        ui.waitUntil(5_000) { e.project.mainClips.size == 5 }
        ui.onNodeWithTag("tool-Looks").performScrollTo().performClick()
        ui.onNodeWithTag("choice-noir").performClick()
        ui.waitUntil(5_000) { e.selected?.adjust?.look == "noir" }
        shot("2-looks")
        ui.onNodeWithTag("done").performClick()
        ui.onNodeWithTag("undo").performClick(); ui.onNodeWithTag("undo").performClick()
        ui.waitUntil(5_000) { e.project.mainClips.size == 4 && e.project.mainClips.none { it.adjust.look == "noir" } }

        ui.onNodeWithTag("export").performClick()
        ui.onNodeWithTag("size-720").performClick()
        ui.onNodeWithTag("start-export").performClick()
        ui.waitUntilAtLeastOneExists(hasTestTag("export-done"), 240_000)
        ui.onNodeWithTag("save-gallery").performClick()
        ui.waitUntilAtLeastOneExists(hasText("Saved to your gallery"), 30_000)
        shot("3-export")
        ui.onNodeWithTag("done").performClick()
        ui.onNodeWithTag("back").performClick()
        ui.waitUntilAtLeastOneExists(hasText("Kopi & Coins demo"), 10_000)
        shot("4-home")
    }
}
