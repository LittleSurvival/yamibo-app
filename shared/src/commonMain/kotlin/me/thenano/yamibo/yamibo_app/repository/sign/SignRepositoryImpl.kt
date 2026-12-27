package me.thenano.yamibo.yamibo_app.repository.sign

import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.SignRepository
import me.thenano.yamibo.yamibo_app.store.sign.SignStatusStore

class SignRepositoryImpl(
    private val signStatusStore: SignStatusStore,
    private val authRepository: AuthRepository,
) : SignRepository {
    override fun getKnownSignedToday(): Boolean? =
        authRepository.currentUser()?.user?.uid?.let { signStatusStore.getToday(it.value.toString())?.isSigned }

    override fun markTodaySigned() {
        val uid = authRepository.currentUser()?.user?.uid ?: return
        signStatusStore.updateToday(uid.value.toString(), isSigned = true)
    }
}
