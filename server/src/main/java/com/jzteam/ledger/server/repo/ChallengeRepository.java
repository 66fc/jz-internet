package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.ChallengeEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ChallengeRepository extends JpaRepository<ChallengeEntity, Long> {

    Optional<ChallengeEntity> findByUserIdAndUuid(Long userId, String uuid);

    List<ChallengeEntity> findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(Long userId, long since);

    @Modifying
    @Query("delete from ChallengeEntity c where c.userId = :userId")
    int deleteByUserId(@Param("userId") Long userId);
}
