package com.jzteam.ledger.gamify;

import android.content.Context;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.db.GameDao;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.Prefs;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 游戏化业务规则：打卡 / 成长阶段 / 徽章 / 挑战。
 *
 * <p>DAO（{@link GameDao}）只负责存取，规则全在这里，方便对照方案改阈值：
 * <ul>
 *   <li>成长阶段由「累计记账笔数」驱动：芽 0–19 → 叶 20–99 → 花 100–299 → 果 300+，
 *       阶段只升不降（达成即写 stage_n 徽章，删账单也不会掉回去）；</li>
 *   <li>打卡落表而不是从账单反推，删掉某天的账单也不会让打卡消失；</li>
 *   <li>徽章共 12 枚，达成时间取最早实现「只升不降」；</li>
 *   <li>挑战是用户自建的短期目标，进度每次记一笔、每次进首页都会重算。</li>
 * </ul>
 */
public final class GamifyEngine {

    // ---------------- 徽章 ----------------

    public static final String BADGE_FIRST_BILL = "first_bill";
    public static final String BADGE_STREAK_7 = "streak_7";
    public static final String BADGE_STREAK_30 = "streak_30";
    public static final String BADGE_STREAK_100 = "streak_100";
    public static final String BADGE_BUDGET_KEPT = "budget_kept";
    public static final String BADGE_CATEGORY_MASTER = "category_master";
    public static final String BADGE_FIRST_SCREENSHOT = "first_screenshot";
    public static final String BADGE_EARLY_BIRD = "early_bird";
    public static final String BADGE_NIGHT_OWL = "night_owl";
    public static final String BADGE_FIRST_INCOME = "first_income";
    public static final String BADGE_FIRST_IMPORT = "first_import";
    public static final String BADGE_CHALLENGE_FIRST = "challenge_first";

    public static class BadgeInfo {
        public final String code;
        public final String name;
        public final String desc;

        BadgeInfo(String code, String name, String desc) {
            this.code = code;
            this.name = name;
            this.desc = desc;
        }
    }

    /** 12 枚徽章的定义，顺序即展示顺序 */
    public static List<BadgeInfo> allBadges() {
        List<BadgeInfo> list = new ArrayList<>();
        list.add(new BadgeInfo(BADGE_FIRST_BILL, "第一笔", "记下第一笔账单"));
        list.add(new BadgeInfo(BADGE_STREAK_7, "一周不断", "连续记账 7 天"));
        list.add(new BadgeInfo(BADGE_STREAK_30, "满月坚持", "连续记账 30 天"));
        list.add(new BadgeInfo(BADGE_STREAK_100, "百日账本", "连续记账 100 天"));
        list.add(new BadgeInfo(BADGE_BUDGET_KEPT, "说到做到", "本月支出没有超过预算"));
        list.add(new BadgeInfo(BADGE_CATEGORY_MASTER, "分类达人", "一个月里用到 8 个不同分类"));
        list.add(new BadgeInfo(BADGE_FIRST_SCREENSHOT, "截图记账", "第一次用支付截图记账"));
        list.add(new BadgeInfo(BADGE_EARLY_BIRD, "晨间账房", "清晨 5–8 点记一笔"));
        list.add(new BadgeInfo(BADGE_NIGHT_OWL, "深夜账房", "夜里 23 点后记一笔"));
        list.add(new BadgeInfo(BADGE_FIRST_INCOME, "第一笔收入", "记下第一笔收入"));
        list.add(new BadgeInfo(BADGE_FIRST_IMPORT, "账单导入", "第一次导入官方账单"));
        list.add(new BadgeInfo(BADGE_CHALLENGE_FIRST, "挑战者", "完成第一个自建挑战"));
        return list;
    }

    public static String badgeName(String code) {
        for (BadgeInfo info : allBadges()) {
            if (info.code.equals(code)) {
                return info.name;
            }
        }
        if (code != null && code.startsWith("stage_")) {
            return "成长 · 第 " + code.substring("stage_".length()) + " 阶段";
        }
        return code == null ? "" : code;
    }

    // ---------------- 成长阶段 ----------------

    /** 累计笔数 → 阶段（1 萌芽 / 2 长叶 / 3 开花 / 4 结果） */
    public static int stageForCount(long billCount) {
        if (billCount >= 300) {
            return 4;
        }
        if (billCount >= 100) {
            return 3;
        }
        if (billCount >= 20) {
            return 2;
        }
        return 1;
    }

    /** 升到下一阶段需要的累计笔数；已是最高阶段返回 -1 */
    public static long nextStageCount(int stage) {
        switch (stage) {
            case 1:
                return 20;
            case 2:
                return 100;
            case 3:
                return 300;
            default:
                return -1;
        }
    }

    public static String stageName(int stage) {
        switch (stage) {
            case 1:
                return "萌芽";
            case 2:
                return "长叶";
            case 3:
                return "开花";
            default:
                return "结果";
        }
    }

    // ---------------- 挑战 ----------------

    /** 每天记够 N 笔 */
    public static final String CHALLENGE_DAILY_COUNT = "daily_count";
    /** 连续记账 N 天 */
    public static final String CHALLENGE_STREAK_DAYS = "streak_days";
    /** 某个分类本周支出不超过 N 分；分类名存在 title 里 */
    public static final String CHALLENGE_CATEGORY_WEEK = "category_week";

    public static String challengeName(String code) {
        switch (code) {
            case CHALLENGE_DAILY_COUNT:
                return "每天记几笔";
            case CHALLENGE_STREAK_DAYS:
                return "连续记账";
            case CHALLENGE_CATEGORY_WEEK:
                return "分类周限额";
            default:
                return code == null ? "" : code;
        }
    }

    /** 进度展示用的单位 */
    public static String challengeUnit(String code) {
        switch (code) {
            case CHALLENGE_DAILY_COUNT:
                return "笔";
            case CHALLENGE_STREAK_DAYS:
                return "天";
            case CHALLENGE_CATEGORY_WEEK:
                return "元";
            default:
                return "";
        }
    }

    /** 新建挑战；target 的含义见 {@link #challengeUnit}（分类周限额按「分」存） */
    public static String createChallenge(Context context, String code, String title, long target) {
        GameDao game = new GameDao(context);
        return game.saveChallenge(UUID.randomUUID().toString(), code, title, target);
    }

    public static void giveUpChallenge(Context context, String uuid) {
        new GameDao(context).removeChallenge(uuid);
    }

    // ---------------- 结果 ----------------

    public static class Result {
        public boolean checkedIn;
        /** 本次提升到的阶段；0 表示没有提升 */
        public int newStage;
        public final List<String> newBadges = new ArrayList<>();
        public final List<String> completedChallenges = new ArrayList<>();

        public boolean isEmpty() {
            return !checkedIn && newStage == 0 && newBadges.isEmpty() && completedChallenges.isEmpty();
        }
    }

    /**
     * 记一笔成功后调用：打卡 → 阶段晋升 → 徽章判定 → 挑战进度。
     *
     * <p>必须在子线程（里面有 DB 查询）。
     */
    public static Result onBillSaved(Context context, Bill bill) {
        Result result = new Result();
        BillDao dao = new BillDao(context);
        GameDao game = new GameDao(context);
        Prefs prefs = new Prefs(context);
        String today = DateUtil.today();
        String ym = DateUtil.monthOf(bill == null ? today : bill.date);
        long now = System.currentTimeMillis();

        // 1) 打卡：只要今天记过账就落一行，重复调用不会重复插
        result.checkedIn = game.checkIn(today);

        // 2) 阶段晋升：累计笔数跨过阈值就补发对应徽章（只升不降）
        long billCount = dao.count();
        int target = stageForCount(billCount);
        int current = game.stage();
        for (int stage = current + 1; stage <= target; stage++) {
            if (game.awardBadge(GameDao.stageBadgeCode(stage), now)) {
                result.newStage = stage;
            }
        }

        // 3) 徽章判定
        if (bill != null) {
            if (billCount <= 1) {
                award(game, result, BADGE_FIRST_BILL, now);
            }
            if (bill.type == Bill.TYPE_INCOME) {
                award(game, result, BADGE_FIRST_INCOME, now);
            }
            if (bill.source == Bill.SOURCE_SCREENSHOT) {
                award(game, result, BADGE_FIRST_SCREENSHOT, now);
            }
            if (bill.source == Bill.SOURCE_IMPORT) {
                award(game, result, BADGE_FIRST_IMPORT, now);
            }
            int hour = hourOf(bill);
            if (hour >= 5 && hour <= 8) {
                award(game, result, BADGE_EARLY_BIRD, now);
            }
            if (hour >= 23 || hour <= 4) {
                award(game, result, BADGE_NIGHT_OWL, now);
            }
        }
        int streak = game.currentStreak(today);
        if (streak >= 7) {
            award(game, result, BADGE_STREAK_7, now);
        }
        if (streak >= 30) {
            award(game, result, BADGE_STREAK_30, now);
        }
        if (streak >= 100) {
            award(game, result, BADGE_STREAK_100, now);
        }

        List<Bill> monthExpense = dao.queryByMonth(ym, Bill.TYPE_EXPENSE);
        List<Bill> monthIncome = dao.queryByMonth(ym, Bill.TYPE_INCOME);

        Set<String> categories = new HashSet<>();
        for (Bill b : monthExpense) {
            if (b.countsInStats() && b.category != null) {
                categories.add(b.category);
            }
        }
        if (categories.size() >= 8) {
            award(game, result, BADGE_CATEGORY_MASTER, now);
        }

        // 月度预算达成：只在当月最后一天结算，避免月中「还没花完」就提前发奖
        long budget = prefs.getBudget(ym);
        long expense = dao.sumByMonth(ym, Bill.TYPE_EXPENSE);
        if (budget > 0 && isLastDayOfMonth() && expense <= budget && !monthExpense.isEmpty()) {
            award(game, result, BADGE_BUDGET_KEPT, now);
        }

        // 4) 挑战进度
        ChallengeRefresh refresh = refreshChallenges(context);
        result.completedChallenges.addAll(refresh.completed);
        if (refresh.newChallengeBadge) {
            result.newBadges.add(BADGE_CHALLENGE_FIRST);
        }

        return result;
    }

    public static class ChallengeRefresh {
        /** 本次刚完成的挑战标题 */
        public final List<String> completed = new ArrayList<>();
        /** 本次是否首次拿到「挑战者」徽章 */
        public boolean newChallengeBadge;
    }

    /**
     * 重算所有进行中挑战的进度（进首页、跨天、换设备后都要调一次）。
     */
    public static ChallengeRefresh refreshChallenges(Context context) {
        ChallengeRefresh result = new ChallengeRefresh();
        GameDao game = new GameDao(context);
        String today = DateUtil.today();
        long now = System.currentTimeMillis();
        for (GameDao.ChallengeRow row : game.queryActiveChallenges()) {
            long progress = computeProgress(context, row, today);
            int status = row.status;
            if (progress >= row.target && row.target > 0) {
                status = GameDao.CHALLENGE_DONE;
            }
            if (progress != row.progress || status != row.status) {
                game.updateProgress(row.uuid, progress, status);
            }
            if (status == GameDao.CHALLENGE_DONE) {
                result.completed.add(row.title);
                if (game.awardBadge(BADGE_CHALLENGE_FIRST, now)) {
                    result.newChallengeBadge = true;
                }
            }
        }
        return result;
    }

    /** 单个挑战的当前进度 */
    public static long computeProgress(Context context, GameDao.ChallengeRow row, String today) {
        BillDao dao = new BillDao(context);
        switch (row.code == null ? "" : row.code) {
            case CHALLENGE_DAILY_COUNT: {
                int count = 0;
                String ym = DateUtil.monthOf(today);
                for (Bill b : dao.queryByMonth(ym, Bill.TYPE_EXPENSE)) {
                    if (today.equals(b.date) && b.countsInStats()) {
                        count++;
                    }
                }
                for (Bill b : dao.queryByMonth(ym, Bill.TYPE_INCOME)) {
                    if (today.equals(b.date) && b.countsInStats()) {
                        count++;
                    }
                }
                return count;
            }
            case CHALLENGE_STREAK_DAYS:
                return new GameDao(context).currentStreak(today);
            case CHALLENGE_CATEGORY_WEEK: {
                String[] range = weekRange();
                long sum = 0;
                String ym = DateUtil.monthOf(today);
                for (Bill b : dao.queryByMonth(ym, Bill.TYPE_EXPENSE)) {
                    if (b.date != null && b.date.compareTo(range[0]) >= 0 && b.date.compareTo(range[1]) <= 0
                            && b.countsInStats() && row.title != null && row.title.equals(b.category)) {
                        sum += b.amount;
                    }
                }
                return sum;
            }
            default:
                return row.progress;
        }
    }

    /** 本周一 ~ 本周日（yyyy-MM-dd，闭区间） */
    static String[] weekRange() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        // Calendar 默认周日是第一天，这里换算成周一为一周起点
        int dayOfWeek = c.get(Calendar.DAY_OF_WEEK);
        int offset = dayOfWeek == Calendar.SUNDAY ? -6 : Calendar.MONDAY - dayOfWeek;
        c.add(Calendar.DAY_OF_MONTH, offset);
        String monday = formatDay(c);
        c.add(Calendar.DAY_OF_MONTH, 6);
        String sunday = formatDay(c);
        return new String[]{monday, sunday};
    }

    private static String formatDay(Calendar c) {
        return String.format(java.util.Locale.CHINA, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    private static boolean isLastDayOfMonth() {
        Calendar c = Calendar.getInstance();
        return c.get(Calendar.DAY_OF_MONTH) == c.getActualMaximum(Calendar.DAY_OF_MONTH);
    }

    private static int hourOf(Bill bill) {
        long time = bill.txnTime > 0 ? bill.txnTime : bill.createdAt;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(time > 0 ? time : System.currentTimeMillis());
        return c.get(Calendar.HOUR_OF_DAY);
    }

    private static void award(GameDao game, Result result, String code, long now) {
        if (game.awardBadge(code, now)) {
            result.newBadges.add(code);
        }
    }

    private GamifyEngine() {
    }
}
