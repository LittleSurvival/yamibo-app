package me.thenano.yamibo.yamibo_app.thread.reader.components.post

import YamiboIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Poll
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.model.Viewer
import io.github.littlesurvival.dto.page.RatingPage
import io.github.littlesurvival.dto.page.VotersPage
import io.github.littlesurvival.dto.payload.CreditScore
import io.github.littlesurvival.dto.response.RateFormResponse
import io.github.littlesurvival.dto.value.PollOptionId
import me.thenano.yamibo.yamibo_app.components.text.rememberConvertedText
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkContext
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.repository.thread.hasRatings
import me.thenano.yamibo.yamibo_app.repository.thread.isReadable
import me.thenano.yamibo.yamibo_app.repository.thread.isReaderFile
import me.thenano.yamibo.yamibo_app.repository.thread.lastEditedTime
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.*
import me.thenano.yamibo.yamibo_app.thread.reader.debug.DebugRecomposeProbe
import me.thenano.yamibo.yamibo_app.thread.reader.debug.debugPerfLog
import me.thenano.yamibo.yamibo_app.userspace.IUserSpaceScreen
import me.thenano.yamibo.yamibo_app.util.rememberImageRequest
import me.thenano.yamibo.yamibo_app.webview.IPlatformWebView

enum class PostFooterSection {
    Metadata,
    Navigation,
    Poll,
    Rates,
    Comments,
    Attachments,
    Actions;

    companion object {
        val All: Set<PostFooterSection> = entries.toSet()
    }
}

data class PostFooterRenderOptions(
    val rateRange: IntRange? = null,
    val commentRange: IntRange? = null,
)

/** Discuz can omit the original floor of a pinned reply. */
@Composable
internal fun PostFloorLabel(
    post: Post,
    color: Color,
    fontSize: TextUnit,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
) {
    if (!post.isPinned) {
        if (post.number <= 0) return
        Text("${post.number}#", modifier = modifier, color = color, fontSize = fontSize, fontWeight = fontWeight)
        return
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = YamiboIcons.Pin,
            contentDescription = i18n("置頂帖"),
            modifier = Modifier.size(15.dp),
            tint = color,
        )
        if (post.number > 0) {
            Text("${post.number}#", color = color, fontSize = fontSize, fontWeight = fontWeight, maxLines = 1)
        }
    }
}

@Composable
fun PostRenderer(
    post: Post,
    modifier: Modifier = Modifier,
    threadTitle: String? = null,
    viewer: Viewer? = null,
    poll: Poll? = null,
    onVote: (suspend (List<PollOptionId>) -> Boolean)? = null,
    onLoadVoters: (suspend (PollOptionId?, Int) -> YamiboResult<VotersPage>)? = null,
    onLoadRateOptions: (suspend () -> YamiboResult<RateFormResponse>)? = null,
    onLoadRateResults: (suspend () -> YamiboResult<RatingPage>)? = null,
    onRate: ((List<CreditScore>, String, Boolean) -> Unit)? = null,
    onComment: ((String) -> Unit)? = null,
    onReply: (() -> Unit)? = null,
    networkActions: Boolean = true,
    cachedHeightPx: Int? = null,
    onHeightChanged: ((Int) -> Unit)? = null,
    onImageSuccess: ((String) -> Unit)? = null,
    onImageError: ((String, String) -> Unit)? = null,
    onImageReload: ((String) -> Unit)? = null,
    imageErrorMessageFor: ((String) -> String?)? = null,
    imageRetryKeyFor: ((String) -> Int)? = null,
    imageHasLoadedFor: ((String) -> Boolean)? = null,
    imageCachedHeightFor: ((String) -> Int?)? = null,
    imagePlaceholderAspectRatioFor: ((String) -> Float?)? = null,
    maxImageHeight: Dp? = null,
    onImageHeightChanged: ((String, Int) -> Unit)? = null,
    onImageAspectRatioChanged: ((String, Float) -> Unit)? = null,
    bodyBlocks: List<HtmlBlock>? = null,
    showHeader: Boolean = true,
    showFooter: Boolean = true,
    footerSections: Set<PostFooterSection> = PostFooterSection.All,
    footerRenderOptions: PostFooterRenderOptions = PostFooterRenderOptions(),
    verticalPadding: Dp = 8.dp,
    totalViews: Int? = null,
    totalReplies: Int? = null,
    linkContext: InAppLinkContext = InAppLinkContext(),
    bottomPadding: Dp = verticalPadding,
) {
    DebugRecomposeProbe("PostRenderer", "${post.pid.value}#${post.number}")

    val contentWidthFraction = readerPostContentWidth()
    val density = LocalDensity.current
    val cachedMinHeight = remember(cachedHeightPx, density) {
        cachedHeightPx?.let { with(density) { it.toDp() } } ?: 0.dp
    }

    val heightTrackingModifier = if (cachedHeightPx != null || onHeightChanged != null) {
        Modifier
            .heightIn(min = cachedMinHeight)
            .onSizeChanged { size ->
                if (size.height > 0) {
                    debugPerfLog { "post_height|pid=${post.pid.value}|floor=${post.number}|height=${size.height}" }
                    onHeightChanged?.invoke(size.height)
                }
            }
    } else {
        Modifier
    }
    val convertedThreadTitle = if (threadTitle != null) rememberConvertedText(threadTitle) else null
    if (!showHeader && !showFooter && !bodyBlocks.isNullOrEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .then(heightTrackingModifier),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(contentWidthFraction)
                    .padding(start = 16.dp, end = 16.dp, top = verticalPadding, bottom = bottomPadding)
            ) {
                HtmlBlocksRenderer(
                    blocks = bodyBlocks,
                    linkContext = linkContext,
                    onImageSuccess = onImageSuccess,
                    onImageError = onImageError,
                    onImageReload = onImageReload,
                    imageErrorMessageFor = imageErrorMessageFor,
                    imageRetryKeyFor = imageRetryKeyFor,
                    imageHasLoadedFor = imageHasLoadedFor,
                    imageCachedHeightFor = imageCachedHeightFor,
                    imagePlaceholderAspectRatioFor = imagePlaceholderAspectRatioFor,
                    maxImageHeight = maxImageHeight,
                    onImageHeightChanged = onImageHeightChanged,
                    onImageAspectRatioChanged = onImageAspectRatioChanged,
                )
            }
        }
        return
    }

    val readable = post.isReadable()
    val canOpenProfile = post.author.uid.value > 0 && post.author.anonymous != true
    val canOpenManagement = networkActions && viewer?.isLoggedIn == true &&
        (viewer.isModerator == true || viewer.isAdmin == true || (canOpenProfile && viewer.uid == post.author.uid))
    val canRate = networkActions && readable && post.permissions.canRate && onRate != null && onLoadRateOptions != null
    val canComment = networkActions && readable && post.permissions.canComment && onComment != null
    val canReply = networkActions && readable && post.permissions.canReply && onReply != null
    var showRateDialog by remember(post.pid) { mutableStateOf(false) }
    var showRateResultsDialog by remember(post.pid) { mutableStateOf(false) }
    var showCommentDialog by remember(post.pid) { mutableStateOf(false) }
    val navigator = LocalNavigator.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(heightTrackingModifier),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(modifier = Modifier.fillMaxWidth(contentWidthFraction).padding(start = 16.dp, end = 16.dp, top = verticalPadding, bottom = bottomPadding)) {
            if (showHeader) {
                // Title
                if (post.isFirst && !convertedThreadTitle.isNullOrEmpty()) {
                    SelectionContainer {
                        Text(
                            text = convertedThreadTitle,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = YamiboTheme.colors.textDark,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                    }
                    if (totalViews != null || totalReplies != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            totalViews?.let {
                                ThreadReaderStatBadge(icon = YamiboIcons.Views, value = it.toString())
                            }
                            if (totalViews != null && totalReplies != null) Spacer(Modifier.width(10.dp))
                            totalReplies?.let {
                                ThreadReaderStatBadge(icon = YamiboIcons.Comment, value = it.toString())
                            }
                        }
                    }
                }

                // Author Header
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val avatarUrl = post.author.avatarUrl
                    Box(
                        modifier = Modifier.clickable(enabled = canOpenProfile) {
                            navigator.navigate(IUserSpaceScreen(post.author.uid, post.author.name))
                        }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = YamiboIcons.PersonFill,
                                contentDescription = null,
                                modifier = Modifier.size(36.dp),
                                tint = YamiboTheme.colors.textDark.copy(alpha = 0.5f)
                            )
                            if (!avatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = rememberImageRequest(url = avatarUrl, enableCrossfade = false),
                                    contentDescription = "Avatar",
                                    modifier = Modifier.matchParentSize(),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            post.author.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = YamiboTheme.colors.brownPrimary,
                            modifier = Modifier.clickable(enabled = canOpenProfile) {
                                navigator.navigate(IUserSpaceScreen(post.author.uid, post.author.name))
                            }
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(post.timeCreate.text, fontSize = 12.sp, color = YamiboTheme.colors.textDark.copy(alpha = 0.5f))
                    }

                    if (canOpenManagement) {
                        // The SDK exposes no edit or moderation permissions. Let the website list allowed actions.
                        val label = i18n("管理")
                        TextButton(
                            onClick = {
                                val path = "forum.php?mod=redirect&goto=findpost&ptid=${post.tid.value}&pid=${post.pid.value}"
                                navigator.navigate(IPlatformWebView(link = normalizeYamiboUrl(path), title = label))
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = label,
                                color = YamiboTheme.colors.redAccent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    PostFloorLabel(
                        post = post,
                        color = YamiboTheme.colors.textDark.copy(alpha = if (post.isPinned) 0.55f else 0.5f),
                        fontSize = 12.sp,
                    )
                }
            }

            if (bodyBlocks != null) {
                HtmlBlocksRenderer(
                    blocks = bodyBlocks,
                    linkContext = linkContext,
                    onImageSuccess = onImageSuccess,
                    onImageError = onImageError,
                    onImageReload = onImageReload,
                    imageErrorMessageFor = imageErrorMessageFor,
                    imageRetryKeyFor = imageRetryKeyFor,
                    imageHasLoadedFor = imageHasLoadedFor,
                    imageCachedHeightFor = imageCachedHeightFor,
                    imagePlaceholderAspectRatioFor = imagePlaceholderAspectRatioFor,
                    maxImageHeight = maxImageHeight,
                    onImageHeightChanged = onImageHeightChanged,
                    onImageAspectRatioChanged = onImageAspectRatioChanged,
                )
            } else {
                HtmlRenderer(
                    html = post.contentHtml,
                    linkContext = linkContext,
                    onImageSuccess = onImageSuccess,
                    onImageError = onImageError,
                    onImageReload = onImageReload,
                    imageErrorMessageFor = imageErrorMessageFor,
                    imageRetryKeyFor = imageRetryKeyFor,
                    imageHasLoadedFor = imageHasLoadedFor,
                    imageCachedHeightFor = imageCachedHeightFor,
                    imagePlaceholderAspectRatioFor = imagePlaceholderAspectRatioFor,
                    maxImageHeight = maxImageHeight,
                    onImageHeightChanged = onImageHeightChanged,
                    onImageAspectRatioChanged = onImageAspectRatioChanged,
                )
            }

            if (showFooter) {
                // Edited Text
                val lastEditedTime = remember(post.contentHtml) { post.lastEditedTime() }
                if (PostFooterSection.Metadata in footerSections && lastEditedTime != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = if (lastEditedTime.text.firstOrNull()?.isDigit() == true) {
                            i18n("最後編輯於 {}", lastEditedTime.text)
                        } else lastEditedTime.text,
                        fontSize = 12.sp,
                        color = YamiboTheme.colors.textDark.copy(alpha = 0.5f)
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Poll
                if (post.isFirst && readable && PostFooterSection.Poll in footerSections && poll != null) {
                    PollRenderer(
                        poll,
                        onVote = onVote.takeIf { networkActions },
                        onLoadVoters = onLoadVoters.takeIf { networkActions },
                    )
                }

                // Rates
                if (PostFooterSection.Rates in footerSections && readable && post.rateBlock.hasRatings()) {
                    RateRenderer(
                        rateBlock = post.rateBlock,
                        rateRange = footerRenderOptions.rateRange,
                        onShowAllRatings = onLoadRateResults?.takeIf { networkActions }?.let { { showRateResultsDialog = true } },
                    )
                }

                // Comments
                if (readable && PostFooterSection.Comments in footerSections && post.comments.isNotEmpty()) {
                    val visibleComments = footerRenderOptions.commentRange
                        ?.let { range -> post.comments.filterIndexed { index, _ -> index in range } }
                        ?: post.comments
                    CommentRenderer(visibleComments)
                }

                // Attachments
                if (readable && PostFooterSection.Attachments in footerSections && post.attachments.isNotEmpty()) {
                    val files = remember(post.attachments) { post.attachments.filter { it.isReaderFile() } }
                    if (files.isNotEmpty()) AttachmentRenderer(files)
                }

                // Action Buttons Row (Bottom)
                if (PostFooterSection.Actions in footerSections && (canRate || canComment || canReply)) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), thickness = 0.5.dp, color = YamiboTheme.colors.brownPrimary.copy(alpha = 0.15f))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (canRate) {
                            TextButton(onClick = { showRateDialog = true }) {
                                Icon(imageVector = YamiboIcons.Heart, contentDescription = i18n("評分"), modifier = Modifier.size(18.dp), tint = YamiboTheme.colors.brownPrimary)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(i18n("評分"), fontSize = 13.sp, color = YamiboTheme.colors.brownPrimary, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        if (canComment) {
                            TextButton(onClick = { showCommentDialog = true }) {
                                Icon(imageVector = YamiboIcons.Comment, contentDescription = i18n("點評"), modifier = Modifier.size(18.dp), tint = YamiboTheme.colors.brownPrimary)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(i18n("點評"), fontSize = 13.sp, color = YamiboTheme.colors.brownPrimary, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        if (canReply) {
                            TextButton(onClick = onReply) {
                                Icon(imageVector = YamiboIcons.Reply, contentDescription = i18n("回復"), modifier = Modifier.size(18.dp), tint = YamiboTheme.colors.brownPrimary)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(i18n("回復"), fontSize = 13.sp, color = YamiboTheme.colors.brownPrimary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }

    if (networkActions && readable && showRateResultsDialog && onLoadRateResults != null) {
        RateResultsDialog(
            onLoad = onLoadRateResults,
            onDismiss = { showRateResultsDialog = false },
        )
    }

    if (showRateDialog && canRate) {
        RateDialog(
            onLoad = onLoadRateOptions,
            onRate = onRate,
            onDismiss = { showRateDialog = false },
        )
    }

    if (showCommentDialog && canComment) {
        var commentInput by remember { mutableStateOf("") }
        Dialog(onDismissRequest = { showCommentDialog = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = YamiboTheme.colors.creamSurface
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = i18n("點評"),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = YamiboTheme.colors.brownPrimary,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )
                    
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .background(
                                YamiboTheme.colors.creamBackground.copy(alpha = 0.5f),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(8.dp)
                    ) {
                        BasicTextField(
                            value = commentInput,
                            onValueChange = { commentInput = it },
                            modifier = Modifier.fillMaxSize(),
                            textStyle = TextStyle(
                                color = YamiboTheme.colors.textDark,
                                fontSize = 16.sp
                            ),
                            cursorBrush = SolidColor(YamiboTheme.colors.brownPrimary)
                        )
                        if (commentInput.isEmpty()) {
                            Text(
                                i18n("輸入內容..."),
                                color = YamiboTheme.colors.textDark.copy(alpha = 0.4f),
                                fontSize = 16.sp,
                                modifier = Modifier.align(Alignment.TopStart)
                            )
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(24.dp))
                    
                    Button(
                        onClick = {
                            onComment(commentInput)
                            showCommentDialog = false
                        },
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = YamiboTheme.colors.brownDeep,
                            disabledContainerColor = YamiboTheme.colors.brownDeep.copy(alpha = 0.5f)
                        ),
                        enabled = commentInput.isNotBlank()
                    ) {
                        Text(i18n("發布"), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ThreadReaderStatBadge(icon: ImageVector, value: String) {
    val colors = YamiboTheme.colors
    Surface(shape = RoundedCornerShape(12.dp), color = colors.orangeAccent.copy(alpha = 0.15f)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.textOnSurface,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = value,
                fontSize = 11.sp,
                color = colors.textOnSurface,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
