package com.jzteam.ledger.ui.mood

/**
 * 情境引擎：把「时间 × 天气 × 记账行为」折算成一个 Mood，
 * 首页头图、问候语、小满的话都从它派生。
 *
 * 纯函数，不碰网络、不碰数据库，方便单测与降级：
 * 天气拿不到时传 [WeatherKind.SUNNY] 即可，其余照常工作。
 */
enum class TimeSlot { MORNING, DAY, DUSK, NIGHT }

/** 天气四档；由 Open-Meteo 的 weather_code 映射而来 */
enum class WeatherKind { SUNNY, CLOUDY, OVERCAST, RAIN }

/** 记账行为四档，由本月预算使用率决定 */
enum class BehaviorMood { CALM, BUSY, TIGHT, OVER }

data class Mood(
    val timeSlot: TimeSlot,
    val weather: WeatherKind,
    val behavior: BehaviorMood,
    val streakDays: Int
) {
    /** 连续记账满 7 天，头图出彩虹 */
    val showRainbow: Boolean get() = streakDays >= 7

    /** 超支时窗外下雨：行为优先级高于真实天气 */
    val effectiveWeather: WeatherKind
        get() = if (behavior == BehaviorMood.OVER) WeatherKind.RAIN else weather
}

object MoodEngine {

    /** 晨 5–10 / 昼 10–17 / 昏 17–20 / 夜 20–5 */
    fun timeSlotOf(hour: Int): TimeSlot = when (hour) {
        in 5..9 -> TimeSlot.MORNING
        in 10..16 -> TimeSlot.DAY
        in 17..19 -> TimeSlot.DUSK
        else -> TimeSlot.NIGHT
    }

    /** 预算使用率 → 行为档：<60% 从容、60–85% 热闹、85–100% 吃紧、>100% 超支 */
    fun behaviorOf(budgetRatio: Double): BehaviorMood = when {
        budgetRatio < 0.6 -> BehaviorMood.CALM
        budgetRatio < 0.85 -> BehaviorMood.BUSY
        budgetRatio <= 1.0 -> BehaviorMood.TIGHT
        else -> BehaviorMood.OVER
    }

    fun of(hour: Int, weather: WeatherKind, budgetRatio: Double, streakDays: Int): Mood =
        Mood(timeSlotOf(hour), weather, behaviorOf(budgetRatio), streakDays)

    /** WMO weather_code → 四档天气；未知代码按晴处理 */
    fun weatherOf(wmoCode: Int): WeatherKind = when (wmoCode) {
        0, 1 -> WeatherKind.SUNNY
        2 -> WeatherKind.CLOUDY
        3, 45, 48 -> WeatherKind.OVERCAST
        else -> WeatherKind.RAIN
    }

    fun greeting(slot: TimeSlot): String = when (slot) {
        TimeSlot.MORNING -> "早上好"
        TimeSlot.DAY -> "下午好"
        TimeSlot.DUSK -> "傍晚好"
        TimeSlot.NIGHT -> "晚上好"
    }
}
