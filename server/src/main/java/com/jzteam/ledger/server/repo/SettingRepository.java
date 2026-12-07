package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.SettingEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SettingRepository extends JpaRepository<SettingEntity, Long> {

    Optional<SettingEntity> findByUserIdAndSettingKey(Long userId, String settingKey);

    List<SettingEntity> findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(Long userId, long since);

    @Modifying
    @Query("delete from SettingEntity s where s.userId = :userId")
    int deleteByUserId(@Param("userId") Long userId);
}
