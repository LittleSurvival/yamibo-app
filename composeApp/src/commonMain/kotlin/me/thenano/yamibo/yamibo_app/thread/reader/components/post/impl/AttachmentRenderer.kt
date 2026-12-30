package me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl

import me.thenano.yamibo.yamibo_app.i18n.i18n

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.model.Attachment
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme

@Composable
fun AttachmentRenderer(
    attachments: List<Attachment>,
    modifier: Modifier = Modifier,
    onOpen: ((Attachment) -> Unit)? = null,
) {
    val colors = YamiboTheme.colors
    if (attachments.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            text = i18n("📎 附件"),
            color = colors.textDark,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        attachments.forEach { attachment ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.creamSurface)
                    .clickable(enabled = onOpen != null && attachment.canDownload && attachment.aid.value > 0) {
                        onOpen?.invoke(attachment)
                    }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // File Icon (Generic)
                Text(
                    text = "📎",
                    fontSize = 24.sp
                )

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = attachment.filename,
                        color = colors.textDark,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = i18n(
                            "{} · {} 次下載",
                            attachment.fileSizeText?.takeIf { it.isNotBlank() } ?: "${attachment.fileSize} B",
                            attachment.downloads,
                        ),
                        color = colors.textDark.copy(alpha = 0.7f),
                        fontSize = 12.sp
                    )
                }
                
                if (onOpen != null && attachment.canDownload && attachment.aid.value > 0) {
                    Text(i18n("下載"), color = colors.brownPrimary, fontSize = 13.sp)
                }
            }
        }
    }
}

