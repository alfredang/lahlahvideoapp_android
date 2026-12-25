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
        // The music is wider than the screen; it must still be drawn from 0:00, like the first shot.
        fun left(tag: String) = ui.onAllNodesWithTag(tag)[0].getUnclippedBoundsInRoot().left.value
        assertEquals(left("clip-${e.project.mainClips[0].type}"), left("clip-audio"), 1f)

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

    @Test fun tabsAndTheme() {
        shot("tab-create")
        ui.onNodeWithTag("tab-Videos").performClick(); shot("tab-videos")
        ui.onNodeWithTag("tab-Settings").performClick(); shot("tab-settings")
        ui.onNodeWithTag("theme-Light").assertIsSelected() // the default
        ui.onNodeWithTag("theme-Dark").performClick(); shot("settings-dark")
        ui.activityRule.scenario.recreate()
        ui.onNodeWithTag("theme-Dark").assertIsSelected()
        ui.onNodeWithTag("tab-Create").performClick(); shot("create-dark")
        assertEquals("DARK", ui.activity.getSharedPreferences("settings", 0).getString("appearance", null))
        ui.onNodeWithTag("tab-Settings").performClick()
        ui.onNodeWithTag("theme-System").performClick().assertIsSelected()
        ui.onNodeWithTag("theme-Light").performClick().assertIsSelected()
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithTag("new-video").assertExists()
    }

    /** The Google Play screenshots. Run at 1080 x 1920, then pull store-*.png. */
    @Test fun storeScreens() {
        ui.onNodeWithTag("demo").performClick()
        ui.waitUntilAtLeastOneExists(hasTestTag("timeline"), 60_000)
        val e = model.editor!!
        fun done() { ui.onNodeWithTag("done").performClick(); ui.waitUntilDoesNotExist(hasTestTag("done"), 10_000) }
        ui.runOnUiThread { e.preview.seek(6.8) }; Thread.sleep(12_000) // every thumbnail on the timeline
        shot("store-1-editor")
        ui.onNodeWithTag("tool-Text").performClick(); ui.onNodeWithTag("choice-boxed").performClick(); Thread.sleep(1500)
        shot("store-2-text"); done()
        while (e.canUndo) ui.runOnUiThread { e.undo() }
        ui.runOnUiThread { e.selection = e.project.mainClips[2].id }
        ui.onNodeWithTag("tool-Looks").performScrollTo().performClick(); ui.onNodeWithTag("choice-golden-hour").performClick(); Thread.sleep(1500)
        shot("store-3-looks"); done()
        while (e.canUndo) ui.runOnUiThread { e.undo() }
        ui.runOnUiThread { e.selection = null }
        ui.onNodeWithTag("tool-Stickers").performScrollTo().performClick(); Thread.sleep(1000)
        shot("store-4-stickers"); done()
        ui.onNodeWithTag("export").performClick(); Thread.sleep(1000)
        shot("store-5-export")
    }
}
