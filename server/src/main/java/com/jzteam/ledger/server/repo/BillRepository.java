package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.BillEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BillRepository extends JpaRepository<BillEntity, Long> {

    Optional<BillEntity> findByUserIdAndUuid(Long userId, String uuid);

    List<BillEntity> findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(Long userId, long since);

    @Modifying
    @Query("delete from BillEntity b where b.userId = :userId")
    int deleteByUserId(@Param("userId") Long userId);
}
