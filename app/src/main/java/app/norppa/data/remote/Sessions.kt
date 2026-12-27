package app.norppa.data.remote

import kotlinx.serialization.Serializable

/** The profile of somebody who is not signed in. Its history and blocked artists are its own too. */
const val GUEST = 0L

/** One signed-in SoundCloud account: the web player's own OAuth token, and its cookies. */
@Serializable
data class Account(
    val id: Long,
    val token: String,
    val cookies: String? = null,
    val username: String? = null,
    val avatarUrl: String? = null,
    val expiryNotified: Boolean = false,
) {
    override fun toString() = "Account(id=$id)"
}

/** Every account on this phone, in the order they were added, and the profile in use. */
@Serializable
data class Sessions(
    val accounts: List<Account> = emptyList(),
    val profile: Long = GUEST,
    /** Somebody chose to look around without an account, so the app does not open on the sign-in page. */
    val guest: Boolean = false,
) {
    val active: Account? get() = accounts.firstOrNull { it.id == profile }

    /** Signing in to an account that is already here renews it in place. */
    fun signedIn(account: Account) = copy(
        accounts = if (accounts.any { it.id == account.id }) {
            accounts.map { if (it.id == account.id) account else it }
        } else {
            accounts + account
        },
        profile = account.id,
    )

    fun switchedTo(id: Long): Sessions = when {
        id == GUEST -> copy(profile = GUEST, guest = true)
        accounts.any { it.id == id } -> copy(profile = id)
        else -> this
    }

    /** Leaving the account in use moves on to the next one, or to nobody. */
    fun signedOut(id: Long): Sessions {
        val left = accounts.filterNot { it.id == id }
        return if (id != profile) copy(accounts = left)
        else copy(accounts = left, profile = left.firstOrNull()?.id ?: GUEST, guest = false)
    }

    fun edited(id: Long, edit: (Account) -> Account) = copy(accounts = accounts.map { if (it.id == id) edit(it) else it })
}


internal fun Sessions.owns(owner: Account) = profile == owner.id && active?.token == owner.token
