package me.thenano.yamibo.yamibo_app.repository

/** The REST SDK has no check-in endpoint. Only record confirmed website results. */
interface SignRepository {
    fun getKnownSignedToday(): Boolean?
    fun markTodaySigned()
}
