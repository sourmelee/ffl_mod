package io.github.fflmod.fflmod

/** FFLmod's own additions that can be turned off. bit is the number in src/mods.h (SW_...); never renumber. */
enum class Feature(val bit: Int, val title: Int, val text: Int, val touchesSave: Boolean) {
    DASH(0, R.string.feature_dash, R.string.feature_dash_text, false),
    WIDE(1, R.string.feature_wide, R.string.feature_wide_text, false),
    REWARDS(6, R.string.feature_rewards, R.string.feature_rewards_text, false),
    COMBAT(7, R.string.feature_combat, R.string.feature_combat_text, false),
    ENEMIES(8, R.string.feature_enemies, R.string.feature_enemies_text, false),
    JOBLESS(3, R.string.feature_jobless, R.string.feature_jobless_text, false),
    JOBS(2, R.string.feature_jobs, R.string.feature_jobs_text, true),
    GUESTS(4, R.string.feature_guests, R.string.feature_guests_text, true),
    SUMMONS(5, R.string.feature_summons, R.string.feature_summons_text, true),
    CHALLENGE(9, R.string.feature_challenge, R.string.feature_challenge_text, false),
    SHOPS(10, R.string.feature_shops, R.string.feature_shops_text, false),
    WORLDS(11, R.string.feature_worlds, R.string.feature_worlds_text, true);

    val mask get() = 1 shl bit
}
