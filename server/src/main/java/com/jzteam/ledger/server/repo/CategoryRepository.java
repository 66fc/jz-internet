package com.jzteam.ledger.server.repo;

import com.jzteam.ledger.server.entity.CategoryEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CategoryRepository extends JpaRepository<CategoryEntity, Long> {

    Optional<CategoryEntity> findByUserIdAndTypeAndName(Long userId, int type, String name);

    List<CategoryEntity> findByUserIdAndUpdatedAtGreaterThanOrderByUpdatedAtAsc(Long userId, long since);
}
