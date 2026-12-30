package me.thenano.yamibo.yamibo_app.repository.forum

/** A missing session flag means the read state is unknown. */
data class MessageTabUnread(val messages: Boolean? = null, val notices: Boolean? = null)
