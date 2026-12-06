package com.jzteam.ledger.auto;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 金额提取。
 * <p>
 * 支付通知里通常不止一个数字：原价、优惠、立减、余额、积分、券后价、实付金额都会出现。
 * 「取第一个数字」在真实文案上必错——「原价30元 优惠7元 实付23.00元」会取到 30。
 * <p>
 * 这里按「标签可信度」打分再选，并把优惠/余额/原价这类语境下的数字直接排除：
 * <ol>
 *   <li>带强标签（实付 / 付款金额 / 交易金额 / 退款金额）的数字，分值最高；</li>
 *   <li>带货币符号 ¥ / ￥ 的数字；</li>
 *   <li>带「元」后缀的数字。</li>
 * </ol>
 * 同一分值取最早出现的一个；候选多于一个时如实上报，让上层降低置信度。
 * <p>
 * 金额一律转成「分」的 long，用 BigDecimal 四舍五入并拒绝溢出，绝不用 double 运算。
 */
public final class AmountParser {

    private AmountParser() {
    }

    /** 解析结果 */
    public static final class Result {
        /** 金额（分）；0 表示没提取到 */
        public long fen;
        /** 命中的原始文本，便于日志与待确认页展示 */
        public String raw = "";
        /** 是否来自强标签（实付/付款金额/交易金额），决定置信度 */
        public boolean labeled;
        /** 有效候选个数，>1 表示文案里有多个可能的金额 */
        public int candidates;
        /** 是否疑似把优惠/余额当成了金额（全被排除后仍取到低分候选时为 true） */
        public boolean suspicious;

        public boolean ok() {
            return fen > 0;
        }
    }

    /** 强标签：紧跟在标签后面的数字基本就是真实交易金额 */
    private static final Pattern LABELED = Pattern.compile(
            "(?:实付金额|实付款|实际支付|实际付款|实付|付款金额|支付金额|交易金额|消费金额|扣款金额|"
                    + "退款金额|收款金额|到账金额|订单金额|金额)"
                    + "\\s*[:：]?\\s*[¥￥]?\\s*(\\d{1,7}(?:,\\d{3})*(?:\\.\\d{1,2})?)");

    /** 带货币符号 */
    private static final Pattern CURRENCY = Pattern.compile(
            "[¥￥]\\s*(\\d{1,7}(?:,\\d{3})*(?:\\.\\d{1,2})?)");

    /** 英文币种前缀：「RMB 23.00」「CNY23」——境外/跨境通知里会出现 */
    private static final Pattern CURRENCY_CODE = Pattern.compile(
            "(?:RMB|rmb|CNY|cny)\\s*(\\d{1,7}(?:,\\d{3})*(?:\\.\\d{1,2})?)");

    /** 带「元」后缀（支付宝与部分微信模板没有货币符号） */
    private static final Pattern SUFFIX = Pattern.compile(
            "(\\d{1,7}(?:,\\d{3})*(?:\\.\\d{1,2})?)\\s*元");

    /**
     * 排除语境：这些词后面紧跟的数字不是交易金额。
     * 覆盖 优惠/立减/减免/折扣/原价/余额/积分/券/额度/限额/免密/红包 等。
     */
    private static final String[] EXCLUDE_WORDS = {
            "优惠", "立减", "减免", "折扣", "原价", "余额", "积分", "抵扣", "抵用",
            "额度", "限额", "免密", "红包", "券", "手续费", "剩余", "可用", "上限"
    };

    /**
     * 排除语境的生效范围：从数字往前找到最近的标点/空格，中间这段算「同一个语义片段」。
     * <p>
     * 早期实现用「数字前 24 个字符」整段查找关键词，结果「原价30元 优惠7元 实付23.00元」
     * 里的 23 也被判成优惠金额——因为它前面 24 字里出现了「优惠」。
     * 按片段切分后，「实付23.00」这一片里没有排除词，正确保留。
     */
    private static final String CLAUSE_DELIMS = " ,，;；。、|/";

    /** 命中的数字前面是否落在排除词的作用范围内 */
    private static boolean isExcluded(String text, int index) {
        int from = index - 1;
        while (from >= 0 && CLAUSE_DELIMS.indexOf(text.charAt(from)) < 0) {
            from--;
        }
        int start = from + 1;
        // 没有分隔符时最多回看 8 个字，避免整段扫描又把别的片段的词带进来
        if (start == 0) {
            start = Math.max(0, index - 8);
        }
        String clause = text.substring(start, index);
        for (String word : EXCLUDE_WORDS) {
            if (clause.contains(word)) {
                return true;
            }
        }
        return false;
    }

    public static Result parse(String text) {
        Result result = new Result();
        if (text == null || text.isEmpty()) {
            return result;
        }
        String s = normalize(text);
        List<Candidate> list = new ArrayList<>();

        collect(LABELED, s, 3, true, list);
        collect(CURRENCY, s, 2, false, list);
        collect(CURRENCY_CODE, s, 2, false, list);
        collect(SUFFIX, s, 1, false, list);

        if (list.isEmpty()) {
            return result;
        }
        result.candidates = list.size();

        Candidate best = null;
        for (Candidate c : list) {
            if (c.fen <= 0) {
                continue;
            }
            if (best == null) {
                best = c;
                continue;
            }
            // 分值更高者胜；同分取更早出现的（文案里通常是先金额后补充说明）
            if (c.score > best.score) {
                best = c;
            } else if (c.score == best.score && c.start < best.start) {
                best = c;
            }
        }
        if (best == null) {
            return result;
        }
        result.fen = best.fen;
        result.raw = best.raw;
        result.labeled = best.score == 3;
        // 有多个候选而最优解只是「元」后缀这种弱证据时，标记为可疑，交给置信度扣分
        result.suspicious = best.score == 1 && list.size() > 1;
        return result;
    }

    /** 把全角、千分位、空白归一，正则才好写 */
    private static String normalize(String text) {
        return text.replace('\u00A0', ' ')
                .replace('，', ',')
                .replace('：', ':')
                .replace('\n', ' ')
                .replace('\r', ' ')
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static void collect(Pattern pattern, String text, int score, boolean labeled,
                                List<Candidate> out) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            String raw = m.group(1);
            if (isExcluded(text, m.start(1))) {
                continue;
            }
            long fen = toFen(raw);
            if (fen <= 0) {
                continue;
            }
            Candidate c = new Candidate();
            c.fen = fen;
            c.raw = labeled ? raw : (labelTail(text, m.start(1)) + raw);
            c.score = score;
            c.start = m.start();
            out.add(c);
        }
    }

    /** 给弱证据候选补一点上下文，待确认页能看出「这是从哪取的数字」 */
    private static String labelTail(String text, int index) {
        int from = Math.max(0, index - 6);
        return text.substring(from, index).trim();
    }

    /** "1,234.56" → 123456 分；非法或溢出返回 0 */
    public static long toFen(String raw) {
        if (raw == null) {
            return 0;
        }
        String s = raw.replace(",", "").replace("¥", "").replace("￥", "")
                .replace("元", "").replace(" ", "").trim();
        if (s.isEmpty()) {
            return 0;
        }
        try {
            // longValueExact 对超范围会抛 ArithmeticException，避免静默回绕成负数写进库
            return new BigDecimal(s).multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP).longValueExact();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static final class Candidate {
        long fen;
        String raw = "";
        int score;
        int start;
    }
}
