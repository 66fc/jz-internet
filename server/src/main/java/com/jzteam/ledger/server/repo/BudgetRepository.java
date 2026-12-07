package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.BudgetEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface BudgetRepository extends JpaRepository<BudgetEntity, Long> {

    Optional<BudgetEntity> findByUserIdAndYm(Long userId, String ym);

    List<BudgetEntity> findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(Long userId, long since);

    @Modifying
    @Query("delete from BudgetEntity b where b.userId = :userId")
    int deleteByUserId(@Param("userId") Long userId);
}
