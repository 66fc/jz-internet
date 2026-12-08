package com.jzteam.ledger.server.sync;

import com.jzteam.ledger.server.dto.BadgeDto;
import com.jzteam.ledger.server.dto.BillDto;
import com.jzteam.ledger.server.dto.BudgetDto;
import com.jzteam.ledger.server.dto.CategoryDto;
import com.jzteam.ledger.server.dto.ChallengeDto;
import com.jzteam.ledger.server.dto.SettingDto;
import com.jzteam.ledger.server.dto.StreakDayDto;
import com.jzteam.ledger.server.dto.SyncRequest;
import com.jzteam.ledger.server.dto.SyncResponse;
import com.jzteam.ledger.server.entity.BadgeEntity;
import com.jzteam.ledger.server.entity.BillEntity;
import com.jzteam.ledger.server.entity.BudgetEntity;
import com.jzteam.ledger.server.entity.CategoryEntity;
import com.jzteam.ledger.server.entity.ChallengeEntity;
import com.jzteam.ledger.server.entity.SettingEntity;
import com.jzteam.ledger.server.entity.StreakDayEntity;
import com.jzteam.ledger.server.repo.BadgeRepository;
import com.jzteam.ledger.server.repo.BillRepository;
import com.jzteam.ledger.server.repo.BudgetRepository;
import com.jzteam.ledger.server.repo.CategoryRepository;
import com.jzteam.ledger.server.repo.ChallengeRepository;
import com.jzteam.ledger.server.repo.SettingRepository;
import com.jzteam.ledger.server.repo.StreakDayRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 全量增量同步。
 *
 * 合并规则（最后写入优先）：
 * 1. 客户端把「本地有改动的行」整行推上来，附带各自的 updatedAt；
 * 2. 服务端按业务唯一键找旧行：没有就插入；有就比 updatedAt，不旧于服务端才覆盖；
 * 3. 删除不做物理删除，统一打 deleted 墓碑，防止另一台设备把已删数据又推回来；
 * 4. 回传 since 之后变化的所有行，客户端按同样规则落库。
 *
 * 时钟防漂移：客户端的 updatedAt 一律被夹到 <= 服务端当前时间，
 * 否则客户端时钟快几秒就会让这几秒的数据永远同步不到别的设备。
 *
 * v2.1 起多了游戏化三类（打卡日 / 徽章 / 挑战）。老客户端不带这些字段，
 * 缺省是空列表，服务端照常回传空数组，老客户端解析时直接忽略。
 */
@Service
public class SyncService {

    private final BillRepository bills;
    private final CategoryRepository categories;
    private final BudgetRepository budgets;
    private final SettingRepository settings;
    private final StreakDayRepository streakDays;
    private final BadgeRepository badges;
    private final ChallengeRepository challenges;

    public SyncService(BillRepository bills, CategoryRepository categories,
                       BudgetRepository budgets, SettingRepository settings,
                       StreakDayRepository streakDays, BadgeRepository badges,
                       ChallengeRepository challenges) {
        this.bills = bills;
        this.categories = categories;
        this.budgets = budgets;
        this.settings = settings;
        this.streakDays = streakDays;
        this.badges = badges;
        this.challenges = challenges;
    }

    @Transactional
    public SyncResponse sync(Long userId, SyncRequest req) {
        long now = System.currentTimeMillis();
        long since = Math.max(0L, req == null ? 0L : req.since);

        if (req != null) {
            for (BillDto dto : req.bills) {
                mergeBill(userId, dto, now);
            }
            for (CategoryDto dto : req.categories) {
                mergeCategory(userId, dto, now);
            }
            for (BudgetDto dto : req.budgets) {
                mergeBudget(userId, dto, now);
            }
            for (SettingDto dto : req.settings) {
                mergeSetting(userId, dto, now);
            }
            // 新字段做空值保护：老客户端可能显式传 null
            if (req.streakDays != null) {
                for (StreakDayDto dto : req.streakDays) {
                    mergeStreakDay(userId, dto, now);
                }
            }
            if (req.badges != null) {
                for (BadgeDto dto : req.badges) {
                    mergeBadge(userId, dto, now);
                }
            }
            if (req.challenges != null) {
                for (ChallengeDto dto : req.challenges) {
                    mergeChallenge(userId, dto, now);
                }
            }
        }

        SyncResponse resp = new SyncResponse();
        resp.serverTime = now;

        for (BillEntity e : bills.findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(userId, since)) {
            BillDto dto = new BillDto();
            dto.uuid = e.getUuid();
            dto.type = e.getType();
            dto.category = e.getCategory();
            dto.amount = e.getAmount();
            dto.date = e.getDate();
            dto.note = e.getNote();
            dto.extId = e.getExtId();
            dto.createdAt = e.getCreatedAt();
            dto.updatedAt = e.getUpdatedAt();
            dto.deleted = e.isDeleted();
            resp.bills.add(dto);
        }
        for (CategoryEntity e : categories.findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(userId, since)) {
            CategoryDto dto = new CategoryDto();
            dto.type = e.getType();
            dto.name = e.getName();
            dto.updatedAt = e.getUpdatedAt();
            dto.deleted = e.isDeleted();
            resp.categories.add(dto);
        }
        for (BudgetEntity e : budgets.findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(userId, since)) {
            BudgetDto dto = new BudgetDto();
            dto.ym = e.getYm();
            dto.amount = e.getAmount();
            dto.updatedAt = e.getUpdatedAt();
            resp.budgets.add(dto);
        }
        for (SettingEntity e : settings.findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(userId, since)) {
            SettingDto dto = new SettingDto();
            dto.key = e.getSettingKey();
            dto.value = e.getSettingValue();
            dto.updatedAt = e.getUpdatedAt();
            resp.settings.add(dto);
        }
        for (StreakDayEntity e : streakDays.findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(userId, since)) {
            StreakDayDto dto = new StreakDayDto();
            dto.date = e.getDate();
            dto.updatedAt = e.getUpdatedAt();
            resp.streakDays.add(dto);
        }
        for (BadgeEntity e : badges.findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(userId, since)) {
            BadgeDto dto = new BadgeDto();
            dto.code = e.getCode();
            dto.achievedAt = e.getAchievedAt();
            dto.updatedAt = e.getUpdatedAt();
            resp.badges.add(dto);
        }
        for (ChallengeEntity e : challenges.findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(userId, since)) {
            ChallengeDto dto = new ChallengeDto();
            dto.uuid = e.getUuid();
            dto.code = e.getCode();
            dto.title = e.getTitle();
            dto.target = e.getTarget();
            dto.progress = e.getProgress();
            dto.status = e.getStatus();
            dto.createdAt = e.getCreatedAt();
            dto.updatedAt = e.getUpdatedAt();
            dto.deleted = e.isDeleted();
            resp.challenges.add(dto);
        }
        return resp;
    }

    private void mergeBill(Long userId, BillDto dto, long now) {
        if (dto == null || dto.uuid == null || dto.uuid.isEmpty()) {
            return;
        }
        long updatedAt = clamp(dto.updatedAt, now);
        BillEntity entity = bills.findByUserIdAndUuid(userId, dto.uuid).orElseGet(() -> {
            BillEntity created = new BillEntity();
            created.setUserId(userId);
            created.setUuid(dto.uuid);
            created.setCreatedAt(dto.createdAt > 0 ? dto.createdAt : now);
            return created;
        });
        // 本地版本不旧于服务端才覆盖，否则保留服务端（另一台设备更新过）
        if (entity.getId() != null && updatedAt < entity.getUpdatedAt()) {
            return;
        }
        entity.setType(dto.type);
        entity.setCategory(dto.category == null ? "其他" : dto.category);
        entity.setAmount(dto.amount);
        entity.setDate(dto.date);
        entity.setNote(dto.note);
        entity.setExtId(dto.extId);
        entity.setUpdatedAt(updatedAt);
        entity.setDeleted(dto.deleted);
        bills.save(entity);
    }

    private void mergeCategory(Long userId, CategoryDto dto, long now) {
        if (dto == null || dto.name == null || dto.name.isEmpty()) {
            return;
        }
        long updatedAt = clamp(dto.updatedAt, now);
        CategoryEntity entity = categories.findByUserIdAndTypeAndName(userId, dto.type, dto.name)
                .orElseGet(() -> {
                    CategoryEntity created = new CategoryEntity();
                    created.setUserId(userId);
                    created.setType(dto.type);
                    created.setName(dto.name);
                    return created;
                });
        if (entity.getId() != null && updatedAt < entity.getUpdatedAt()) {
            return;
        }
        entity.setUpdatedAt(updatedAt);
        entity.setDeleted(dto.deleted);
        categories.save(entity);
    }

    private void mergeBudget(Long userId, BudgetDto dto, long now) {
        if (dto == null || dto.ym == null || dto.ym.isEmpty()) {
            return;
        }
        long updatedAt = clamp(dto.updatedAt, now);
        BudgetEntity entity = budgets.findByUserIdAndYm(userId, dto.ym).orElseGet(() -> {
            BudgetEntity created = new BudgetEntity();
            created.setUserId(userId);
            created.setYm(dto.ym);
            return created;
        });
        if (entity.getId() != null && updatedAt < entity.getUpdatedAt()) {
            return;
        }
        entity.setAmount(dto.amount);
        entity.setUpdatedAt(updatedAt);
        budgets.save(entity);
    }

    private void mergeSetting(Long userId, SettingDto dto, long now) {
        if (dto == null || dto.key == null || dto.key.isEmpty()) {
            return;
        }
        long updatedAt = clamp(dto.updatedAt, now);
        SettingEntity entity = settings.findByUserIdAndSettingKey(userId, dto.key).orElseGet(() -> {
            SettingEntity created = new SettingEntity();
            created.setUserId(userId);
            created.setSettingKey(dto.key);
            return created;
        });
        if (entity.getId() != null && updatedAt < entity.getUpdatedAt()) {
            return;
        }
        entity.setSettingValue(dto.value);
        entity.setUpdatedAt(updatedAt);
        settings.save(entity);
    }

    /** 打卡日：只增不删，谁先到都算 */
    private void mergeStreakDay(Long userId, StreakDayDto dto, long now) {
        if (dto == null || dto.date == null || dto.date.isEmpty()) {
            return;
        }
        long updatedAt = clamp(dto.updatedAt, now);
        StreakDayEntity entity = streakDays.findByUserIdAndDate(userId, dto.date)
                .orElseGet(() -> {
                    StreakDayEntity created = new StreakDayEntity();
                    created.setUserId(userId);
                    created.setDate(dto.date);
                    return created;
                });
        if (entity.getId() != null && updatedAt < entity.getUpdatedAt()) {
            return;
        }
        entity.setUpdatedAt(updatedAt);
        streakDays.save(entity);
    }

    /**
     * 徽章：达成时间取「最早的那个」。
     * 两台设备各自达成同枚徽章时，谁先达成谁说了算，晚到的不会把时间改晚。
     */
    private void mergeBadge(Long userId, BadgeDto dto, long now) {
        if (dto == null || dto.code == null || dto.code.isEmpty()) {
            return;
        }
        long updatedAt = clamp(dto.updatedAt, now);
        BadgeEntity entity = badges.findByUserIdAndCode(userId, dto.code)
                .orElseGet(() -> {
                    BadgeEntity created = new BadgeEntity();
                    created.setUserId(userId);
                    created.setCode(dto.code);
                    created.setAchievedAt(now);
                    return created;
                });
        if (entity.getId() != null && updatedAt < entity.getUpdatedAt()) {
            return;
        }
        long incoming = dto.achievedAt > 0 ? dto.achievedAt : now;
        long current = entity.getAchievedAt();
        entity.setAchievedAt(current > 0 ? Math.min(current, incoming) : incoming);
        entity.setUpdatedAt(updatedAt);
        badges.save(entity);
    }

    /** 挑战：规则同账单，uuid 做业务唯一键，删除打墓碑 */
    private void mergeChallenge(Long userId, ChallengeDto dto, long now) {
        if (dto == null || dto.uuid == null || dto.uuid.isEmpty()) {
            return;
        }
        long updatedAt = clamp(dto.updatedAt, now);
        ChallengeEntity entity = challenges.findByUserIdAndUuid(userId, dto.uuid)
                .orElseGet(() -> {
                    ChallengeEntity created = new ChallengeEntity();
                    created.setUserId(userId);
                    created.setUuid(dto.uuid);
                    created.setCreatedAt(dto.createdAt > 0 ? dto.createdAt : now);
                    return created;
                });
        if (entity.getId() != null && updatedAt < entity.getUpdatedAt()) {
            return;
        }
        entity.setCode(dto.code == null ? "" : dto.code);
        entity.setTitle(dto.title);
        entity.setTarget(dto.target);
        entity.setProgress(dto.progress);
        entity.setStatus(dto.status);
        entity.setUpdatedAt(updatedAt);
        entity.setDeleted(dto.deleted);
        challenges.save(entity);
    }

    private long clamp(long updatedAt, long now) {
        if (updatedAt <= 0) {
            return now;
        }
        return Math.min(updatedAt, now);
    }
}
