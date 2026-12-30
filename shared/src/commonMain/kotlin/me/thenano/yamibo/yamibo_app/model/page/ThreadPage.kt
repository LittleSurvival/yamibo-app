package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.PollOptionId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.ForumSummary
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.Tags
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.User

@Serializable
data class ThreadPage(
    val thread: ThreadInfo,
    val posts: List<Post>,
    val pageNav: PageNav? = null
)

@Serializable
data class ThreadInfo(
    val tid: ThreadId,
    val title: String,
    val forum: ForumSummary,
    val categoryTag: String? = null,
    val totalReplies: Int? = null,
    val totalViews: Int? = null,
    val replyUrl: String? = null,
    val authorId: UserId? = null,
    val canReply: Boolean = true,
)

@Serializable
data class Post(
    val pid: PostId,
    /** A pinned reply without a floor number uses 0. Identify posts by pid. */
    val floor: Int,
    val isPinned: Boolean = false,
    val manageButtons: List<ManageButton> = emptyList(),
    val title: String,
    val author: User,
    val timeCreate: TimeInfo,
    val lastEditedTime: TimeInfo? = null,
    val contentHtml: String,
    val images: List<PostImage> = emptyList(),
    val tags: Tags,
    val poll: Poll?,
    val attachments: List<Attachment> = emptyList(),
    val comments: List<PostComment> = emptyList(),
    val rateBlock: RateBlock = RateBlock(),
    val canReply: Boolean = true,
    val canComment: Boolean = true,
    val canRate: Boolean = true,
)

@Serializable
data class ManageButton(
    val name: String,
    val url: String,
)

@Serializable
data class PostImage(
    val url: String,
    val alt: String? = null
)

@Serializable
data class PostComment(
    val user: User,
    val time: TimeInfo,
    val message: String
)

@Serializable
data class RateBlock(
    val rateParticipatePeople: Int = 0,
    val rateTotalScore: Int = 0,
    val rates: List<PostRate> = emptyList(),
    val isPreview: Boolean = false,
    val creditTotals: List<RateTotal> = emptyList(),
) {
    val hasRatings get() = rates.isNotEmpty() || creditTotals.isNotEmpty()
}

@Serializable
data class RateTotal(val title: String, val score: Int)

@Serializable
data class PostRate(
    val userName: String,
    val score: Int,
    val reason: String? = null,
    val creditTitle: String = "",
)

@Serializable
data class Attachment(
    val name: String,
    val url: String,
    val timeUpload: TimeInfo,
    val fileSize: String,
    val downloadTimes: Int,
)

@Serializable
data class Poll(
    val status: PollStatus,
    val type: PollType,
    val endTime: TimeInfo,
    val pollInfo: String,
    val option: List<PollOption>,
    val maxChoices: Int = if (type == PollType.MultipleChoice) option.size else 1,
    val votersCount: Int? = null,
    val canVote: Boolean = status == PollStatus.NotVoted,
    val resultsVisible: Boolean = status == PollStatus.Voted || option.any { it.percentage != null },
)

@Serializable
data class PollOption(
    val option: PollOptionId,
    val optionName: String,
    val percentage: Float?,
    val totalVoted: Int?,
    val imageUrl: String? = null,
)

@Serializable
enum class PollStatus {
    NotVoted,
    Voted,
    Unknown,
}

@Serializable
enum class PollType {
    SingleChoice,
    MultipleChoice,
}
