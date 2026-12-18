package kz.innlab.starter.notification.dto

import kz.innlab.starter.notification.model.NotificationChannel

data class NotificationPreferenceResponse(
    val push: Boolean,
    val email: Boolean
) {
    companion object {
        /**
         * From the map `NotificationPreferenceService.getPreferences` returns, which holds every
         * channel with its default already applied — the default lives there, not here.
         */
        fun from(preferences: Map<NotificationChannel, Boolean>): NotificationPreferenceResponse =
            NotificationPreferenceResponse(
                push = preferences.getValue(NotificationChannel.PUSH),
                email = preferences.getValue(NotificationChannel.EMAIL)
            )
    }
}
