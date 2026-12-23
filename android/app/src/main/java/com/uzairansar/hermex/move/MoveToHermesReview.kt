package com.uzairansar.hermex.move

/**
 * What a Move to Hermes froze at Review (#1216), saved once in its journal before anything is
 * sent. Resume works only from this, never from what Review shows later.
 *
 * Android has no `AuthManager` move record yet, so the frozen Review is the only copy: it is
 * written to the journal at [MoveToHermesRunner.start] and read back on every resume.
 */
data class MoveToHermesReview(
    /**
     * True for the first move of this source server; false for Copy Missing Chats Again, which
     * reconciles only the chats it confirms copying.
     */
    val firstMove: Boolean,
    /** The Profile mapping the move holds: only the Profiles whose chats move are listed. */
    val profiles: List<MoveToHermesProfileMapping>,
    /**
     * The source Profiles the user chose to keep on the webui (iOS `MovedWebuiProfile.Destination`
     * `.keepOnWebui`, #562): their chats stay there and are never reconciled.
     */
    val keptOnWebui: List<String> = emptyList(),
    /** Every destination Profile, for the rechecks before each write. */
    val hermesProfiles: List<String>,
    /** Every chat the source's list showed, with where the scan found it. */
    val entries: List<MoveToHermesScan.Entry>,
    /** Set when the source listed only this Profile, so the others went unscanned. */
    val onlyProfile: String? = null,
    /** The run started over a journal that was lost or damaged, so earlier results are unknown. */
    val recovering: Boolean = false,
) {
    /**
     * The destination Profile [chat] maps to, or null when it stays on the source or is unmapped.
     */
    fun destination(chat: MoveToHermesSourceChat): String? =
        profiles.firstOrNull { it.source == chat.profile }?.destination

    /** Every Profile the mapping sends chats to. */
    val destinations: List<String>
        get() = profiles.map { it.destination }.distinct()

    /**
     * The Profiles a journal line may name: the ones Review listed plus every mapping destination,
     * which on a repeat move may be missing from the list Review read.
     */
    val journalProfiles: Set<String>
        get() = (hermesProfiles + destinations).toSet()
}

/** One source Profile, and the destination Profile its chats move to. */
data class MoveToHermesProfileMapping(
    /** The Profile's name as the source lists it. */
    val source: String,
    /** The destination Profile the source's chats go to. */
    val destination: String,
)
