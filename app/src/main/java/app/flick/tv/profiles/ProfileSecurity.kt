package app.flick.tv.profiles

import android.content.Context
import de.faserf.profiles.PinLockoutStore
import de.faserf.profiles.Profile as CoreProfile
import de.faserf.profiles.ProfileSecurityCore

class ProfileSecurity(context: Context) {
    private val preferences = context.getSharedPreferences("flick_profile_security", Context.MODE_PRIVATE)
    private val lockoutStore = object : PinLockoutStore {
        override fun getFailures(): Int = preferences.getInt("failures", 0)
        override fun setFailures(count: Int) {
            check(preferences.edit().putInt("failures", count).commit()) { "PIN checks could not be saved" }
        }
        override fun getLockedUntilMs(): Long = preferences.getLong("lockedUntil", 0)
        override fun setLockedUntilMs(timestampMs: Long) {
            check(preferences.edit().putLong("lockedUntil", timestampMs).commit()) { "PIN checks could not be saved" }
        }
    }

    fun verify(profile: Profile, pin: String): Boolean =
        ProfileSecurityCore.verify(profile.toCore(), pin, lockoutStore, System.currentTimeMillis())

    companion object {
        fun protect(profile: Profile, pin: String): Profile {
            val updated = ProfileSecurityCore.protect(profile.toCore(), pin)
            return profile.copy(pinSalt = updated.pinSalt, pinHash = updated.pinHash)
        }

        internal fun matchesPin(profile: Profile, pin: String): Boolean =
            ProfileSecurityCore.matchesPin(profile.toCore(), pin)

        private fun Profile.toCore(): CoreProfile = CoreProfile(
            id = id,
            name = name,
            child = child,
            avatar = avatar,
            allowedApps = allowedApps,
            pinSalt = pinSalt,
            pinHash = pinHash,
            wallpaperUri = wallpaperUri,
            appOrder = appOrder,
        )
    }
}
