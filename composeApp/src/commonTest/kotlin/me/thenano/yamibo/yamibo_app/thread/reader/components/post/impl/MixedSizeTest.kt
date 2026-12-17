package me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnitType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MixedSizeTest {
    private fun parse(html: String) = HtmlParser.parseHtml(html).filterIsInstance<HtmlBlock.Text>()

    private fun sizes(t: HtmlBlock.Text) =
        t.annotatedString.indices.map { pos ->
            val spans =
                t.annotatedString.spanStyles.filter {
                    it.item.fontSize.type == TextUnitType.Em && pos in it.start until it.end
                }
            assertTrue(spans.size <= 1, "overlap at position " + pos)
            spans.firstOrNull()?.item?.fontSize?.value ?: 1f
        }

    @Test
    fun nestedDiscuz() {
        val block =
            parse(
                    """A<font size="5"><font color="#ff0000">B<font size="6"><font color="darkorange">C<font size="4"><font color="#0000ff">D<font size="7"><font color="red">E</font></font>F</font></font>G</font></font>H</font></font>I"""
                )
                .single()
        assertEquals("ABCDEFGHI", block.annotatedString.text)
        assertEquals(listOf(1f, 1.5f, 2f, 1.125f, 3f, 1.125f, 2f, 1.5f, 1f), sizes(block))
        assertEquals(
            Color.Red,
            block.annotatedString.spanStyles
                .last { it.start <= 4 && it.end > 4 && it.item.color != Color.Unspecified }
                .item
                .color,
        )
        assertEquals(
            TextUnitType.Unspecified,
            htmlTextLineHeight(16f, 1.5f, block.annotatedString).type,
        )
        assertTrue(htmlTextLineHeight(16f, 1.5f, block.annotatedString, true).value >= 48f)
    }

    @Test
    fun relativeAndAbsolute() {
        val block =
            parse(
                    """<font size="6">A<span style="font-size: 24PX">B</span><span style="font-size:12pt">C</span><span style="font-size:1.5em">D</span><span style="font-size:50%">E</span>F</font>G"""
                )
                .single()
        assertEquals(listOf(2f, 1.5f, 1f, 3f, 1f, 2f, 1f), sizes(block))
    }

    @Test
    fun imageAndLinks() {
        val blocks =
            parse(
                """<font size="6"><a href="https://test.example/">甲</a><img src="/file.jpg"><b>乙</b></font>丙"""
            )
        assertEquals(listOf(2f), sizes(blocks[0]))
        assertEquals(listOf(2f, 1f), sizes(blocks[1]))
        assertEquals(
            "https://test.example/",
            blocks[0].annotatedString.getStringAnnotations("URL", 0, 1).single().item,
        )
    }

    @Test
    fun unchangedPlainBody() {
        val plain = parse("ABC<br>DEF").single()
        assertTrue(plain.annotatedString.spanStyles.isEmpty())
        assertEquals(24f, htmlTextLineHeight(16f, 1.5f, plain.annotatedString).value)
    }
}
