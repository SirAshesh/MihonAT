package mihon.translate

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.EnumMap

@Inject
@SingleIn(AppScope::class)
class MlKitOcrEngine {

    private val lock = Any()
    private val recognizers = EnumMap<TranslateSourceLanguage, TextRecognizer>(TranslateSourceLanguage::class.java)

    suspend fun recognize(
        bitmap: Bitmap,
        sourceLanguage: TranslateSourceLanguage,
    ): List<OcrBox> = withContext(Dispatchers.Default) {
        val recognizer = getRecognizer(sourceLanguage)
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        val result = recognizer.process(inputImage).await()

        val rawBoxes = buildList {
            for (block in result.textBlocks) {
                for (line in block.lines) {
                    val rect = line.boundingBox ?: continue
                    val text = line.text
                    if (text.isBlank()) continue
                    add(
                        OcrBox(
                            left = rect.left,
                            top = rect.top,
                            right = rect.right,
                            bottom = rect.bottom,
                            text = text,
                        ),
                    )
                }
            }
        }

        val isVerticalHint = sourceLanguage == TranslateSourceLanguage.JAPANESE ||
            sourceLanguage == TranslateSourceLanguage.CHINESE
        BubbleClusterer.cluster(rawBoxes, isVerticalMangaHint = isVerticalHint)
    }

    private fun getRecognizer(language: TranslateSourceLanguage): TextRecognizer = synchronized(lock) {
        recognizers.getOrPut(language) {
            when (language) {
                TranslateSourceLanguage.JAPANESE ->
                    TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                TranslateSourceLanguage.KOREAN ->
                    TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
                TranslateSourceLanguage.CHINESE ->
                    TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                TranslateSourceLanguage.ENGLISH ->
                    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            }
        }
    }
}
