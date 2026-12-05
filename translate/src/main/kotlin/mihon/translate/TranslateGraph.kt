package mihon.translate

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo

@ContributesTo(AppScope::class)
interface TranslateGraph {
    val translatePreferences: TranslatePreferences
    val pageTranslationEngine: PageTranslationEngine
    val translateModelManager: TranslateModelManager
    val llmTranslationClient: LlmTranslationClient
    val localModelManager: LocalModelManager
    val voxNexusLocalTranslator: VoxNexusLocalTranslator
}
