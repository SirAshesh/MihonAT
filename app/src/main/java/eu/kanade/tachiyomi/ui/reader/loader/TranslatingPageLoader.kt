package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import mihon.translate.PageTranslationEngine
import java.util.concurrent.ConcurrentHashMap

/**
 * Decorates a [PageLoader] using proxy [ReaderPage] instances so raw network or streaming bytes
 * are never shown before on-device translation completes.
 */
class TranslatingPageLoader(
    val delegate: PageLoader,
    private val chapter: ReaderChapter,
    private val mangaId: Long,
    private val translationEngine: PageTranslationEngine,
) : PageLoader() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val outerToInner = ConcurrentHashMap<ReaderPage, ReaderPage>()
    private val bridgeJobs = ConcurrentHashMap<Int, Job>()

    override val actualLoader: PageLoader
        get() = delegate.actualLoader

    override var isLocal: Boolean
        get() = delegate.isLocal
        set(value) {
            delegate.isLocal = value
        }

    override suspend fun getPages(): List<ReaderPage> {
        val innerPages = delegate.getPages()
        outerToInner.clear()
        return innerPages.map { inner ->
            inner.chapter = chapter
            val outer = ReaderPage(
                index = inner.index,
                url = inner.url,
                imageUrl = inner.imageUrl,
            )
            outerToInner[outer] = inner
            outer
        }
    }

    override suspend fun loadPage(page: ReaderPage) {
        val inner = outerToInner[page] ?: return
        ensureBridge(page, inner)
        delegate.loadPage(inner)
    }

    override fun onPageSelected(page: ReaderPage) {
        val inner = outerToInner[page] ?: return
        ensureBridge(page, inner)
        delegate.onPageSelected(inner)
    }

    override fun retryPage(page: ReaderPage) {
        val inner = outerToInner[page] ?: return
        bridgeJobs.remove(page.index)?.cancel()
        ensureBridge(page, inner)
        delegate.retryPage(inner)
    }

    override fun recycle() {
        super.recycle()
        bridgeJobs.clear()
        outerToInner.clear()
        scope.cancel()
        delegate.recycle()
    }

    private fun ensureBridge(outer: ReaderPage, inner: ReaderPage) {
        bridgeJobs.computeIfAbsent(outer.index) {
            scope.launch {
                inner.statusFlow.collectLatest { state ->
                    when (state) {
                        Page.State.Queue -> outer.status = Page.State.Queue
                        Page.State.LoadPage -> outer.status = Page.State.LoadPage
                        Page.State.DownloadImage -> {
                            outer.status = Page.State.DownloadImage
                            inner.progressFlow.collectLatest { progress ->
                                outer.progress = progress
                            }
                        }
                        is Page.State.Error -> outer.status = state
                        Page.State.Ready -> {
                            val rawStream = inner.stream
                            if (rawStream == null) {
                                outer.status = Page.State.Error(IllegalStateException("Missing page stream"))
                                return@collectLatest
                            }
                            if (!translationEngine.isEnabled()) {
                                outer.stream = rawStream
                                outer.status = Page.State.Ready
                                return@collectLatest
                            }
                            outer.status = Page.State.LoadPage
                            val pageId = "$mangaId/${chapter.chapter.id}/${inner.index}/${inner.imageUrl ?: inner.url}"
                            val translatedStream = translationEngine.translatePageIfEnabled(pageId, rawStream)
                            outer.stream = translatedStream ?: rawStream
                            outer.status = Page.State.Ready
                        }
                    }
                }
            }
        }
    }
}
