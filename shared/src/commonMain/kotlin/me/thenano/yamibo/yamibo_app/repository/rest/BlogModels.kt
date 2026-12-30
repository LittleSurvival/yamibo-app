package me.thenano.yamibo.yamibo_app.repository.rest

import io.github.littlesurvival.rest.model.BlogDetailResponse
import io.github.littlesurvival.rest.model.BlogListResponse
import me.thenano.yamibo.yamibo_app.model.BlogSummary
import me.thenano.yamibo.yamibo_app.model.page.BlogComment
import me.thenano.yamibo.yamibo_app.model.page.BlogInfo
import me.thenano.yamibo.yamibo_app.model.page.BlogPage
import me.thenano.yamibo.yamibo_app.model.page.BlogPageClassInfo
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceBlogPage

internal fun BlogListResponse.toBlogList() = UserSpaceBlogPage(
    blogs = blogs.map { blog ->
        BlogSummary(
            title = blog.subject,
            bId = blog.blogid,
            url = blog.url,
            description = blog.summary,
            author = blog.author.toUser(),
            timeInfo = blog.dateline.toTimeInfo(),
        )
    },
    pageNav = pagination.toPageNav(),
    blogClasses = classes.map { BlogPageClassInfo(it.name, it.classid) },
)

internal fun BlogDetailResponse.toBlogPage() = BlogPage(
    blogInfo = BlogInfo(
        blogId = blog.blogid,
        title = blog.subject,
        totalReplies = blog.replies,
        totalViews = blog.views,
        url = blog.url,
    ),
    rootBlog = BlogComment(
        author = blog.author.toUser(),
        contentHtml = blog.messageHtml,
        timeInfo = blog.dateline.toTimeInfo(),
    ),
    blogComments = comments.map { comment ->
        BlogComment(
            bcId = comment.cid,
            author = comment.author.toUser(),
            contentHtml = comment.messageHtml,
            timeInfo = comment.dateline.toTimeInfo(),
        )
    },
    pageNav = pagination.toPageNav(),
    canComment = permissions.canComment,
)
