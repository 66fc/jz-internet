package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.StreakDayEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StreakDayRepository extends JpaRepository<StreakDayEntity, Long> {

    Optional<StreakDayEntity> findByUserIdAndDate(Long userId, String date);

    List<StreakDayEntity> findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(Long userId, long since);

    @Modifying
    @Query("delete from StreakDayEntity s where s.userId = :userId")
    int deleteByUserId(@Param("userId") Long userId);
}
