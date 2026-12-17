package me.thenano.yamibo.yamibo_app.components.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import me.thenano.yamibo.yamibo_app.repository.AndroidChineseConversionRepository
import me.thenano.yamibo.yamibo_app.repository.chineseconversion.ChineseConversionMode.Simplified
import me.thenano.yamibo.yamibo_app.repository.chineseconversion.ChineseConversionMode.Traditional
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlBlock
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlParser

class ConvertedHtmlTest {
    private val repo = AndroidChineseConversionRepository()

    @Test
    fun plainBreaksDoNotNeedASecondHtmlParse() = runBlocking {
        val original = "书<br><br>翻译<br>🍃"
        assertTrue(hasOnlyTextAndBreaks(original))
        assertFalse(hasOnlyTextAndBreaks("abc&amp;def"))
        assertFalse(hasOnlyTextAndBreaks("abc<br id='图'>def"))
        assertEquals("書<br><br>翻譯<br>🍃", repo.convertReaderHtml(original, Traditional))
    }

    @Test
    fun titlePreviewAndBody() = runBlocking {
        val original = "个人翻译<br>原文已完结（共62话）<br>简介：经纪人打开小说阅读器。🍃"
        val target = repo.convertReaderHtml(original, Traditional)
        assertTrue(
            "個人翻譯" in target &&
                "已完結" in target &&
                "簡介" in target &&
                "經紀人" in target &&
                "🍃" in target,
            target,
        )
        val back = repo.convertReaderHtml(target, Simplified)
        assertTrue("经纪人" in back && "个人翻译" in back)
    }

    @Test
    fun preserveLinkAndImageAttributes() = runBlocking {
        val original =
            """<a href="https://example.org/原图?翻译=标题&amp;src=登录"><font size="7">标题</font></a><img src="data/attachment/图片.png" alt="原图"><b>后面</b>"""
        val target = repo.convertReaderHtml(original, Traditional)
        val blocks = HtmlParser.parseHtml(target)
        val first = blocks.first() as HtmlBlock.Text
        assertEquals("標題", first.annotatedString.text)
        assertEquals(
            "https://example.org/原图?翻译=标题&src=登录",
            first.annotatedString.getStringAnnotations("URL", 0, 2).single().item,
        )
        assertEquals(
            "data/attachment/图片.png",
            blocks.filterIsInstance<HtmlBlock.Image>().single().url,
        )
        assertTrue(target.contains("後面"))
    }

    @Test
    fun entitiesAndPlain() = runBlocking {
        val text = repo.convertReaderHtml("&#31616;&#20171; &amp; &#x4e66; &lt;b&gt;", Traditional)
        assertEquals(
            "簡介 & 書 <b>",
            (HtmlParser.parseHtml(text).first() as HtmlBlock.Text).annotatedString.text,
        )
        assertEquals("翻譯", repo.convertReaderHtml("翻译", Traditional))
        assertEquals(
            "<img src='图片.jpg'>",
            repo.convertReaderHtml("<img src='图片.jpg'>", Traditional),
        )
    }

    @Test
    fun unchangedAndSwitchBack() = runBlocking {
        val original = """<p>书本</p><p>恋爱</p><a href="链接地址">读书</a>"""
        repo.setConversionMode(Traditional)
        val rendered = repo.convertReaderHtml(original, Traditional)
        assertTrue("書本" in rendered && "戀愛" in rendered)
        repo.setConversionMode(null)
        assertEquals(original, repo.convert(original))
        assertEquals("简体", repo.convert("簡體", Simplified))
    }
}
