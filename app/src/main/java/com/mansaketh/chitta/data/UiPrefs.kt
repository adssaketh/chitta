package com.mansaketh.chitta.data

import android.content.Context
import com.mansaketh.chitta.core.domain.HomeLayout
import com.mansaketh.chitta.core.domain.MoreItem
import com.mansaketh.chitta.core.domain.MoreOrder
import com.mansaketh.chitta.core.domain.TabLayout
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.DayOfWeek
import javax.inject.Inject
import javax.inject.Singleton

/**
 * How the person has arranged the app: Home sections, bottom tabs, More shortcuts, and the few switches Home needs. Each is a StateFlow, so
 * screens update the moment a choice is made. These are device choices (DECISIONS D58); they move into the settings that sync between a
 * person's own devices in Phase 7.
 */
@Singleton
class UiPrefs @Inject constructor(@ApplicationContext context: Context) {
    private val p = context.getSharedPreferences("chitta_ui", Context.MODE_PRIVATE)

    private val _home = MutableStateFlow(HomeLayout.decode(p.getString("home", null)))
    val homeLayout: StateFlow<HomeLayout> = _home
    fun setHomeLayout(v: HomeLayout) { _home.value = v; p.edit().putString("home", v.encode()).apply() }

    private val _tabs = MutableStateFlow(TabLayout.decode(p.getString("tabs", null)))
    val tabLayout: StateFlow<TabLayout> = _tabs
    fun setTabLayout(v: TabLayout) { _tabs.value = v; p.edit().putString("tabs", v.encode()).apply() }

    private val _more = MutableStateFlow(MoreOrder.decode(p.getString("more", null)))
    val moreOrder: StateFlow<List<MoreItem>> = _more
    fun setMoreOrder(v: List<MoreItem>) { _more.value = v; p.edit().putString("more", MoreOrder.encode(v)).apply() }

    /** Accounts counted by the cash check ("for spending"). Empty until the person marks some. */
    private val _cash = MutableStateFlow(p.getStringSet("cashAccounts", emptySet()).orEmpty().toSet())
    val cashAccounts: StateFlow<Set<String>> = _cash
    fun setCashAccounts(v: Set<String>) { _cash.value = v; p.edit().putStringSet("cashAccounts", v).apply() }

    /** Lead with the cash check instead of Safe to spend (master section 12). */
    private val _preferCash = MutableStateFlow(p.getBoolean("preferCash", false))
    val preferCash: StateFlow<Boolean> = _preferCash
    fun setPreferCash(v: Boolean) { _preferCash.value = v; p.edit().putBoolean("preferCash", v).apply() }

    /** Show the "<month> in review" row on Home (first days of a month). Customise switch; on by default (D316). */
    private val _showReview = MutableStateFlow(p.getBoolean("showMonthReview", true))
    val showMonthReview: StateFlow<Boolean> = _showReview
    fun setShowMonthReview(v: Boolean) { _showReview.value = v; p.edit().putBoolean("showMonthReview", v).apply() }

    /** The month whose review row was swiped away on Home, as "2026-11". The next month's row shows again (D315). */
    private val _dismissedReview = MutableStateFlow(p.getString("dismissedReviewMonth", null))
    val dismissedReviewMonth: StateFlow<String?> = _dismissedReview
    fun setDismissedReviewMonth(v: String?) { _dismissedReview.value = v; p.edit().apply { if (v == null) remove("dismissedReviewMonth") else putString("dismissedReviewMonth", v) }.apply() }

    /** The budget picked in Home's top bar. Null means the first one that qualifies. */
    private val _heroBudget = MutableStateFlow(p.getString("heroBudget", null))
    val heroBudgetId: StateFlow<String?> = _heroBudget
    fun setHeroBudgetId(v: String?) { _heroBudget.value = v; p.edit().apply { if (v == null) remove("heroBudget") else putString("heroBudget", v) }.apply() }

    /** First day of the week for the heatmap. */
    private val _firstDay = MutableStateFlow(runCatching { DayOfWeek.valueOf(p.getString("firstDay", "MONDAY")!!) }.getOrDefault(DayOfWeek.MONDAY))
    val firstDay: StateFlow<DayOfWeek> = _firstDay
    fun setFirstDay(v: DayOfWeek) { _firstDay.value = v; p.edit().putString("firstDay", v.name).apply() }

    /** Look of the app: "system", "paper" (light), "ink" (dark) or "expressive" (Material 3 Expressive colours). Applied at once by MainActivity. */
    private val _theme = MutableStateFlow(p.getString("theme", "system") ?: "system")
    val themeMode: StateFlow<String> = _theme
    fun setThemeMode(v: String) { _theme.value = v; p.edit().putString("theme", v).apply() }

    /** Light or dark for Material 3 Expressive: "system" (default), "light" or "dark" (D312). The other themes ignore it. */
    private val _expressiveLook = MutableStateFlow(p.getString("expressiveLook", "system") ?: "system")
    val expressiveLook: StateFlow<String> = _expressiveLook
    fun setExpressiveLook(v: String) { _expressiveLook.value = v; p.edit().putString("expressiveLook", v).apply() }

    /** Strength of the app's vibrations: "off", "light", "medium" (default) or "strong". The first version had an on/off switch only; off carries over. */
    private val _vibration = MutableStateFlow(p.getString("vibration", null) ?: if (p.getBoolean("vibrations", true)) "medium" else "off")
    val vibration: StateFlow<String> = _vibration
    fun setVibration(v: String) { _vibration.value = v; p.edit().putString("vibration", v).apply() }

    /** The person's own animations switch, apart from the phone's "Remove animations" (master section 7). On by default. */
    private val _animations = MutableStateFlow(p.getBoolean("animations", true))
    val animations: StateFlow<Boolean> = _animations
    fun setAnimations(on: Boolean) { _animations.value = on; p.edit().putBoolean("animations", on).apply() }

    /** Whether open fixed deposits count in Net worth. Off until switched on (D101). */
    private val _nwDeposits = MutableStateFlow(p.getBoolean("nwDeposits", false))
    val netWorthDeposits: StateFlow<Boolean> = _nwDeposits
    fun setNetWorthDeposits(v: Boolean) { _nwDeposits.value = v; p.edit().putBoolean("nwDeposits", v).apply() }

    /** Whether what is still to pay on instalment loans counts in Net worth. On by default (D102). */
    private val _nwInstalments = MutableStateFlow(p.getBoolean("nwInstalments", true))
    val netWorthInstalments: StateFlow<Boolean> = _nwInstalments
    fun setNetWorthInstalments(v: Boolean) { _nwInstalments.value = v; p.edit().putBoolean("nwInstalments", v).apply() }

    /** Whether mutual funds count in Net worth. On by default (D120). */
    private val _nwFunds = MutableStateFlow(p.getBoolean("nwFunds", true))
    val netWorthFunds: StateFlow<Boolean> = _nwFunds
    fun setNetWorthFunds(v: Boolean) { _nwFunds.value = v; p.edit().putBoolean("nwFunds", v).apply() }

    /** Whether NPS counts in Net worth, as its own line. On by default (D120). */
    private val _nwNps = MutableStateFlow(p.getBoolean("nwNps", true))
    val netWorthNps: StateFlow<Boolean> = _nwNps
    fun setNetWorthNps(v: Boolean) { _nwNps.value = v; p.edit().putBoolean("nwNps", v).apply() }

    /** Whether gold, EPF and PPF count in Net worth, each as its own line. On by default (D159). */
    private val _nwGold = MutableStateFlow(p.getBoolean("nwGold", true))
    val netWorthGold: StateFlow<Boolean> = _nwGold
    fun setNetWorthGold(v: Boolean) { _nwGold.value = v; p.edit().putBoolean("nwGold", v).apply() }
    private val _nwEpf = MutableStateFlow(p.getBoolean("nwEpf", true))
    val netWorthEpf: StateFlow<Boolean> = _nwEpf
    fun setNetWorthEpf(v: Boolean) { _nwEpf.value = v; p.edit().putBoolean("nwEpf", v).apply() }
    private val _nwPpf = MutableStateFlow(p.getBoolean("nwPpf", true))
    val netWorthPpf: StateFlow<Boolean> = _nwPpf
    fun setNetWorthPpf(v: Boolean) { _nwPpf.value = v; p.edit().putBoolean("nwPpf", v).apply() }

    /** Daily fund price fetch (a background job plus a refresh when the app opens). On by default (D118). */
    private val _fundPricesAuto = MutableStateFlow(p.getBoolean("fundPricesAuto", true))
    val fundPricesAuto: StateFlow<Boolean> = _fundPricesAuto
    fun setFundPricesAuto(v: Boolean) { _fundPricesAuto.value = v; p.edit().putBoolean("fundPricesAuto", v).apply() }

    /** The last price fetch: when it last worked, when it last tried, and what to tell the person. Device state, not part of the book. */
    private val _priceStatus = MutableStateFlow(FundPriceStatus(p.getLong("fpOkMs", 0L), p.getLong("fpTryMs", 0L), p.getString("fpNote", null)))
    val fundPriceStatus: StateFlow<FundPriceStatus> = _priceStatus
    fun setFundPriceStatus(v: FundPriceStatus) {
        _priceStatus.value = v
        p.edit().putLong("fpOkMs", v.okMs).putLong("fpTryMs", v.tryMs).apply { if (v.note == null) remove("fpNote") else putString("fpNote", v.note) }.apply()
    }
}

/** [okMs] and [tryMs] are 0 until a fetch has worked or been tried. [note] is the plain-words result of the last try. */
data class FundPriceStatus(val okMs: Long = 0L, val tryMs: Long = 0L, val note: String? = null)
