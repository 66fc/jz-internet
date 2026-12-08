package com.jzteam.ledger.ui.mood

import kotlin.random.Random

/** 小满的四种姿态，对应四张表情图 */
enum class MascotPose { HAPPY, REMIND, SLEEP, CHEER }

data class MascotLine(val text: String, val pose: MascotPose)

/**
 * 小满状态机：决定首页冒泡说什么、摆什么表情。
 *
 * 规则（方案里定的）：
 * - 优先级：空账本 > 超支 > 吃紧 > 雨天 > 夜晚 > 清晨 > 热闹 > 从容；
 * - 文案库共 60+ 条，同一情境下随机挑一条，避免每次进首页都是同一句；
 * - 主动冒泡每天最多 2 次（频控在 HomeRepository 里做），被动响应（成就、彩蛋）不限；
 * - 全局禁闪烁、禁说教：文案只陪伴，不催账。
 */
object MascotBrain {

    private val newUser = listOf(
        "还没有账单呢，记第一笔的时候我会在这儿等你～",
        "账本还是空的，我们从今天开始好不好？",
        "第一笔账记下来，我就能长出小芽啦。"
    )

    private val calm = listOf(
        "今天也记完了，窗外的风都慢下来了。",
        "账本安安静静的，真好。",
        "不用赶，慢慢记就好。",
        "今天的茶还热着，钱包也还稳着。",
        "记得这么顺，我都想给你鼓掌。",
        "花钱有度，日子有光。",
        "今天的节奏刚刚好。",
        "我在这儿陪着你，不着急。"
    )

    private val busy = listOf(
        "今天热闹起来了，一笔一笔都记清了。",
        "记得挺勤快嘛，账本翻得哗哗响。",
        "今天事情不少吧？我都替你记着呢。",
        "花得有点热闹，不过还在计划里。",
        "一笔接一笔，辛苦啦，喝口水。",
        "今天开销挺活跃，晚上回头看看会很有成就感。",
        "记账的手速越来越快了。",
        "我都跟上了，你也可以的。"
    )

    private val tight = listOf(
        "预算快到边了，下一笔我提醒你好不好？",
        "水杯快满了，留一点给后面的日子吧。",
        "快到预算线啦，先缓一缓？",
        "还剩一点额度，够用就好。",
        "有点紧了，不过还来得及。",
        "今天要是再大额支出，记得先想想。",
        "预算在提醒我们了，听它一句？",
        "还差一点点就满了，稳住。"
    )

    private val over = listOf(
        "超支了，没关系，我陪你一起看看。",
        "水杯溢出来了，明天我们再慢慢补回来。",
        "超了一点点，不慌，记账的意义就在这儿。",
        "花超了也没关系，下个月再调整就好。",
        "今天雨有点大，我们在屋里歇一会儿。",
        "超支不是失败，看清了就好办。",
        "别自责，把账记清楚就是进步。",
        "我在呢，我们一起把剩下的日子过稳。"
    )

    private val rain = listOf(
        "外面下雨了，适合窝着记账。",
        "雨天和账本最配了，慢慢记。",
        "雨声里记账，心会静下来。",
        "下雨天，少出门也少花钱。",
        "听，雨在替我们数日子。",
        "雨天也要好好吃饭呀。"
    )

    private val night = listOf(
        "夜深了，记完这一笔就睡吧。",
        "台灯还亮着，账本也还醒着。",
        "这么晚还在记，辛苦啦。",
        "晚安，明天我还在这儿。",
        "夜里的账记得慢一点也没关系。",
        "月亮都替你把灯留着了。"
    )

    private val morning = listOf(
        "早呀，今天也会是清楚的一天。",
        "晨光正好，先记一笔再出门？",
        "早上好，账本也刚睡醒。",
        "新的一天，从记清楚开始。",
        "早起的账本最干净。",
        "今天想记点什么？"
    )

    private val rainbow = listOf(
        "连续记了好几天，天上出彩虹啦！",
        "坚持就是彩虹，我看见了。",
        "连着记这么多天，给你一朵云。"
    )

    private val stageUp = listOf(
        "我长大一点了，都是因为你记得好。",
        "你每记一笔，我就长一片叶子。",
        "又长大啦，谢谢你一直记着。"
    )

    private val easterEgg = listOf(
        "别戳啦别戳啦，叶子都要抖掉了～",
        "嘿嘿，被你发现了。"
    )

    private val badge = listOf(
        "拿到新徽章啦，快去看看。",
        "又一枚徽章，记账的脚印都算数。"
    )

    /**
     * 首页冒泡。
     *
     * @param billCount 累计笔数，0 表示全新用户
     * @param seed 随机种子，调用方传当天日期或当前时间都行
     */
    fun line(mood: Mood, billCount: Long, seed: Long): MascotLine {
        val random = Random(seed)
        return when {
            billCount <= 0L -> pick(newUser, MascotPose.HAPPY, random)
            mood.behavior == BehaviorMood.OVER -> pick(over, MascotPose.REMIND, random)
            mood.behavior == BehaviorMood.TIGHT -> pick(tight, MascotPose.REMIND, random)
            mood.showRainbow -> pick(rainbow, MascotPose.CHEER, random)
            mood.weather == WeatherKind.RAIN -> pick(rain, MascotPose.REMIND, random)
            mood.timeSlot == TimeSlot.NIGHT -> pick(night, MascotPose.SLEEP, random)
            mood.timeSlot == TimeSlot.MORNING -> pick(morning, MascotPose.HAPPY, random)
            mood.behavior == BehaviorMood.BUSY -> pick(busy, MascotPose.HAPPY, random)
            else -> pick(calm, MascotPose.HAPPY, random)
        }
    }

    fun stageUp(seed: Long): MascotLine = pick(stageUp, MascotPose.CHEER, Random(seed))

    fun easterEgg(seed: Long): MascotLine = pick(easterEgg, MascotPose.HAPPY, Random(seed))

    fun badge(seed: Long): MascotLine = pick(badge, MascotPose.CHEER, Random(seed))

    private fun pick(pool: List<String>, pose: MascotPose, random: Random): MascotLine {
        return MascotLine(pool[random.nextInt(pool.size)], pose)
    }
}
