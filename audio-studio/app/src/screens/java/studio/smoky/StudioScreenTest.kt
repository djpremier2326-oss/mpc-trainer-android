package studio.smoky

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35])
class StudioScreenTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun capture(name:String) {
        ui.waitForIdle()
        ui.runOnIdle {
            val root=ui.activity.window.decorView
            val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val folder=File("build/studio-screens").apply { mkdirs() }
            File(folder,"$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
        }
    }

    private fun open(name:String) {
        ui.waitUntil(15000) { ui.onAllNodesWithText("SMOKY STUDIO").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Бит",substring=true).assertIsDisplayed()
        ui.onNodeWithText("+  Импорт аудио").assertIsDisplayed()
        capture(name)
        ui.onNodeWithText("Микшер").performClick()
        ui.onNodeWithText("Вокал").assertExists()
        capture("$name-mix")
        ui.onNodeWithText("‹  Шкала").performClick()
        ui.onAllNodesWithText("FX").onLast().performClick()
        ui.onNodeWithText("Пресеты").assertExists()
        capture("$name-fx")
        ui.onNodeWithText("Назад").performClick()
        ui.runOnIdle {
            val s=ViewModelProvider(ui.activity)[Studio::class.java]
            s.page=Page.SETTINGS
        }
        ui.onNodeWithText("English").performClick()
        ui.onNodeWithText("Settings").assertExists()
        capture("$name-settings")
    }
    @Config(qualifiers="w360dp-h720dp-port-mdpi")
    @Test fun phone() = open("phone")
    @Config(qualifiers="w740dp-h360dp-land-mdpi")
    @Test fun landscape() = open("landscape")
    @Config(qualifiers="w1024dp-h768dp-land-mdpi")
    @Test fun tablet() = open("tablet")
}
