package ie.semyon.franken

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.TranslationsController.RuntimeTranslation
import org.mozilla.geckoview.TranslationsController.SessionTranslation
import java.util.Locale

private val phoneLanguage: String get() = Locale.getDefault().language

// en-US and en-GB are the same language to the translator, which only takes the base code
private fun baseLanguage(tag: String) = Locale.forLanguageTag(tag.replace('_', '-')).language.ifEmpty { tag.lowercase() }
private fun sameLanguage(a: String, b: String) = baseLanguage(a) == baseLanguage(b)

fun languageName(tag: String?): String =
    tag?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.getDefault()).ifBlank { it } } ?: "this language"

// gecko translates on the phone. this holds what it offers and the user's answers
class Translation(private val b: Browser) {
    private val main = Handler(Looper.getMainLooper())

    // sites gecko offered to translate this run. memory only
    private val offeredHosts = HashSet<String>()

    // what gecko can translate into, asked once when the language list first opens
    var targets by mutableStateOf<List<String>?>(null)
        private set

    fun loadTargets() {
        if (targets != null) return
        RuntimeTranslation.listSupportedLanguages().accept(
            { support -> main.post { targets = support?.toLanguages.orEmpty().map { it.code } } },
            { main.post { targets = emptyList() } },
        )
    }

    // on a page that's already translated this brings the original back
    fun translate(tab: Tab, to: String = phoneLanguage) {
        tab.offerTranslate = false
        val translation = tab.session?.sessionTranslation ?: run { b.message = "Translation isn't available on this page"; return }
        if (tab.translated) {
            translation.restoreOriginalPage()
            return
        }
        val from = tab.docLang ?: run { b.message = "Couldn't detect the page language yet"; return }
        if (sameLanguage(from, to)) { b.message = "This page is already in ${languageName(to)}"; return }
        // the size the chip checked is only for the phone's language
        val downloaded = sameLanguage(to, phoneLanguage) && tab.translateSize == 0L
        b.message = if (downloaded) "Translating" else "Translating, the first time downloads a language model"
        translation.translate(from, to, SessionTranslation.TranslationOptions.Builder().downloadModel(true).build())
            .accept({}, { b.message = "Translation failed: ${it?.message}" })
    }

    // a page can still show its original. the saved rule can be reset in settings
    fun always(tab: Tab) {
        val lang = tab.docLang ?: return
        RuntimeTranslation.setLanguageSettings(lang, RuntimeTranslation.ALWAYS)
            .accept({}, { b.message = "Couldn't save this language choice" })
        translate(tab)
    }

    fun dismiss(tab: Tab) {
        tab.offerTranslate = false
        offeredHosts -= tab.host
    }

    // kept by gecko as a site permission, so not offered in private tabs, which would write the site to disk
    fun neverForSite(tab: Tab) {
        dismiss(tab)
        tab.session?.sessionTranslation?.setNeverTranslateSiteSetting(true)
            ?.accept({}, { b.message = "Couldn't save this site choice" })
    }

    // the offer and the detected language arrive in either order
    private fun checkSize(tab: Tab) {
        val from = tab.docLang ?: return
        RuntimeTranslation.checkPairDownloadSize(from, phoneLanguage)
            .accept({ size -> main.post { if (tab.docLang == from) tab.translateSize = size } }, { })
    }

    internal fun delegate(tab: Tab) = object : SessionTranslation.Delegate {
        override fun onTranslationStateChange(session: GeckoSession, state: SessionTranslation.TranslationState?) {
            if (state == null || tab.session !== session) return
            val detected = state.detectedLanguages
            val page = detected?.docLangTag
            val user = detected?.userLangTag
            if (page != null) {
                tab.docLang = page
                // the offer can arrive before the language, so drop it once the page turns out to be in ours
                if (sameLanguage(page, phoneLanguage)) tab.offerTranslate = false
                else if (tab.offerTranslate) checkSize(tab)
            }
            tab.translated = state.requestedTranslationPair != null
            // gecko offers once per site, the chip stays for the site's other pages until it's dismissed
            val readable = page == null || user == null || sameLanguage(page, user) || sameLanguage(page, phoneLanguage)
            if (!readable && !tab.private && !tab.translated && !tab.offerTranslate &&
                detected?.isDocLangTagSupported == true && tab.host in offeredHosts
            ) {
                tab.offerTranslate = true
                checkSize(tab)
            }
            state.error?.let { b.message = "Translation error: $it" }
        }

        override fun onOfferTranslate(session: GeckoSession) {
            if (tab.session !== session || tab.docLang?.let { sameLanguage(it, phoneLanguage) } == true) return
            if (!tab.private) offeredHosts += tab.host
            tab.offerTranslate = true
            checkSize(tab)
        }
    }
}
