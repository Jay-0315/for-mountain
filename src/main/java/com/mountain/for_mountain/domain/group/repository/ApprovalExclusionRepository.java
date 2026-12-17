package com.mountain.for_mountain.domain.group.repository;

import com.mountain.for_mountain.domain.group.model.entity.ApprovalExclusion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ApprovalExclusionRepository extends JpaRepository<ApprovalExclusion, Long> {
}
