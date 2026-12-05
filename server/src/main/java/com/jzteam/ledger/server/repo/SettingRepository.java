package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.SettingEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SettingRepository extends JpaRepository<SettingEntity, Long> {

    Optional<SettingEntity> findByUserIdAndSettingKey(Long userId, String settingKey);

    List<SettingEntity> findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(Long userId, long since);
}
