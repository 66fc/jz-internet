package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.BillEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BillRepository extends JpaRepository<BillEntity, Long> {

    Optional<BillEntity> findByUserIdAndUuid(Long userId, String uuid);

    List<BillEntity> findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(Long userId, long since);
}
