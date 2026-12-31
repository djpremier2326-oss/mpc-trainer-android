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
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import kotlinx.coroutines.runBlocking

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
        capture(name)
        ui.onNodeWithText("Бит",substring=true).assertIsDisplayed()
        ui.onNodeWithText("+  Импорт аудио").assertIsDisplayed()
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
        ui.onNodeWithText("Русский").performClick()
        capture("$name-settings")
        ui.onNodeWithText("‹  Шкала").performClick()
        ui.onNodeWithText("Piano Roll").performClick()
        ui.onNodeWithText("+ MIDI").assertExists()
        capture("$name-piano")
        for ((i,title) in listOf("Тембры","Пэды","Sample Lab","MIDI I/O").withIndex()) {
            ui.onNodeWithText(title).performScrollTo().performClick()
            capture("$name-music-$i")
        }
        ui.onNodeWithText("‹  Назад").performClick()
        importAndSplit(name)
    }
    private fun importAndSplit(name:String) {
        val studio = ui.runOnIdle { ViewModelProvider(ui.activity)[Studio::class.java] }
        val original = studio.p
        val wav=File(studio.app.cacheDir,"test-pulse.wav")
        val n=RATE*6
        val noise=java.util.Random(24)
        val data=ByteBuffer.allocate(4*n).order(ByteOrder.LITTLE_ENDIAN)
        repeat(n) { i ->
            val t=(i%(RATE/2)).toDouble()/RATE
            val v=(exp(-t*14)*sin(t*430)*24000+exp(-t*26)*noise.nextGaussian()*2700).roundToInt().coerceIn(-32768,32767).toShort()
            data.putShort(v).putShort(v)
        }
        wav.outputStream().use { out -> out.write(Wav.header(n.toLong(),RATE,16)); out.write(data.array()) }
        ui.runOnIdle { studio.addAudio(Uri.fromFile(wav)) }
        ui.waitUntil(15000) { ui.waitForIdle(); studio.busy.isEmpty() }
        ui.runOnIdle {
            check(studio.clip?.length==n.toLong())
            studio.seek(2L*RATE)
        }
        ui.waitUntil(10000) { ui.waitForIdle(); studio.folder.listFiles().orEmpty().any { it.extension=="peaks" } }
        ui.onNodeWithText("Разрез").performClick()
        ui.runOnIdle { check(studio.track.clips.size==2) }
        capture("$name-wave")
        ui.onNodeWithText("Правка").performClick()
        capture("$name-editor")
        ui.onNodeWithText("‹  Шкала").performClick()
        ui.onNodeWithText("Вывод").performClick()
        ui.onNodeWithText("FLAC").performClick()
        capture("$name-export")
        ui.runOnIdle { studio.page = Page.PROJECTS }
        ui.onNodeWithText("В архив ZIP").performClick()
        ui.onNodeWithText("Что войдёт в ZIP").assertExists()
        ui.onNodeWithText("Отмена").performClick()
        ui.onNodeWithText("Что войдёт в ZIP").assertDoesNotExist()
        ui.runOnIdle { studio.change(original) }
        // Robolectric may reuse filesDir for the next screen configuration.
        // Wait for earlier saves on the serial disk dispatcher before teardown.
        runBlocking(studio.disk) { studio.files.save(original) }
    }

    @Config(qualifiers="w360dp-h720dp-port-mdpi")
    @Test fun phone() = open("phone")
    @Config(qualifiers="w740dp-h360dp-land-mdpi")
    @Test fun landscape() = open("landscape")
    @Config(qualifiers="w1024dp-h768dp-land-mdpi")
    @Test fun tablet() = open("tablet")
}
