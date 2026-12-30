package me.thenano.yamibo.yamibo_app.repository.userspace

import io.github.littlesurvival.dto.model.ProfileFieldValue
import io.github.littlesurvival.dto.model.ProfilePrivacy
import io.github.littlesurvival.dto.payload.ProfileBirthdayChange
import io.github.littlesurvival.dto.payload.ProfileFieldChange
import io.github.littlesurvival.dto.payload.ProfilePrivacyChange
import io.github.littlesurvival.dto.payload.UpdateProfilePayload
import io.github.littlesurvival.dto.response.ProfileFormResponse
import io.github.littlesurvival.dto.value.ProfileFieldId

/** Pending replacements are absent from the form. Send only explicit changes to published values. */
fun ProfileFormResponse.profileChanges(
    values: Map<ProfileFieldId, ProfileFieldValue>,
    privacy: Map<ProfileFieldId, ProfilePrivacy>,
    signatureText: String?,
    statusText: String?,
): UpdateProfilePayload? {
    val changes = mutableListOf<ProfileFieldChange>()
    val visibility = mutableListOf<ProfilePrivacyChange>()
    var birthday: ProfileBirthdayChange? = null
    for (field in fields) {
        if (field.readOnly == true) continue
        val id = field.id
        privacy[id]?.takeIf { field.privacy != null && it != field.privacy }?.let {
            visibility += ProfilePrivacyChange(id, it)
        }
        val value = values[id] ?: continue
        if (value == field.value) continue
        when (value) {
            is ProfileFieldValue.Text -> {
                require(field.required != true || value.text.isNotBlank())
                changes += ProfileFieldChange.Text(id, value.text)
            }
            is ProfileFieldValue.Multiple -> {
                require(field.required != true || value.values.isNotEmpty())
                changes += ProfileFieldChange.Multiple(id, value.values)
            }
            is ProfileFieldValue.Date -> {
                val original = field.value as ProfileFieldValue.Date
                birthday = ProfileBirthdayChange(
                    year = value.year.takeIf { it != original.year },
                    month = value.month.takeIf { it != original.month },
                    day = value.day.takeIf { it != original.day },
                )
            }
        }
    }
    val signatureChange = signatureText?.takeIf { signature != null && signatureRaw != null && it != signatureRaw }
    val statusChange = statusText?.takeIf { customStatus != null && it != customStatus }
    if (changes.isEmpty() && visibility.isEmpty() && birthday == null && signatureChange == null && statusChange == null) {
        return null
    }
    return UpdateProfilePayload(
        formHash = formHash,
        fields = changes,
        birthday = birthday,
        privacy = visibility,
        signature = signatureChange,
        customStatus = statusChange,
    )
}
