package mihon.translate

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FloresLanguageMapperTest {

    @Test
    fun `maps comic source and target tags to VoxNexus FLORES codes`() {
        FloresLanguageMapper.toFloresCode("ja") shouldBe "jpn_Jpan"
        FloresLanguageMapper.toFloresCode("ko") shouldBe "kor_Hang"
        FloresLanguageMapper.toFloresCode("zh") shouldBe "zho_Hans"
        FloresLanguageMapper.toFloresCode("zh-TW") shouldBe "zho_Hant"
        FloresLanguageMapper.toFloresCode("en") shouldBe "eng_Latn"
        FloresLanguageMapper.toFloresCode("id") shouldBe "ind_Latn"
        FloresLanguageMapper.toFloresCode("ms") shouldBe "zsm_Latn"
    }

    @Test
    fun `returns null for unsupported or empty tags`() {
        FloresLanguageMapper.toFloresCode("").shouldBeNull()
        FloresLanguageMapper.toFloresCode("xx-unknown").shouldBeNull()
    }
}
