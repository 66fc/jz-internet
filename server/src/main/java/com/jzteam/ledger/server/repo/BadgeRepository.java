package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.BadgeEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BadgeRepository extends JpaRepository<BadgeEntity, Long> {

    Optional<BadgeEntity> findByUserIdAndCode(Long userId, String code);

    List<BadgeEntity> findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(Long userId, long since);

    @Modifying
    @Query("delete from BadgeEntity b where b.userId = :userId")
    int deleteByUserId(@Param("userId") Long userId);
}
